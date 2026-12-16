# 08 — Engine (`SimController`)

Constructor: `(context, settings: SettingsRepository, storage: Storage, http: Http,
clock: () -> Long = SystemClock::elapsedRealtime)`. The clock is injectable for tests.

## Startup

- ENG-001 Restore the static position from settings (`lastLat/lastLon/lastAlt/lastBearing`), apply
  settings, collect settings changes (re-apply + emit), start the loop.
- ENG-002 Applying settings sets: speed config (keeping an active override), end behaviour, lane
  offset, waypoint dwell, degrade config; reconfigures providers if outputs are active.

## Definitions

- ENG-010 `producing` = streaming OR mode ≠ STATIC OR a scenario is running.
- ENG-011 `sessionActive` = producing OR `remoteEnabled`.
- ENG-012 Provider selection, geocoder, router and elevation provider are resolved from current
  settings at each use (changes apply immediately).

## Loop and tick

- ENG-020 Loop: dtReal = (clock − lastTick)/1000 clamped to [0, 30]; tick; then wait
  `interval·1000 + jitter` ms (≥ 20) when producing, else 1000 ms. Any command wakes the loop early
  (conflated channel). Exceptions in a tick are logged and surfaced as a message, never crash the loop.
- ENG-021 Tick, in order:
  1. dtSim = 0 if paused, else dtReal × (multiplier when moving, else 1).
  2. `state = simulator.step(dtSim)`.
  3. Scenario: accumulate elapsed (unless paused), tick runner, execute fired actions, handle
     finish/repeat (SCN-021).
  4. Due sim-time timers (e.g. degrade revert) fire.
  5. Arrival: if the step finished a ROUTE/TRACE → log + toast "Arrived at destination",
     `simulator.stop()`, streaming = `keepStreamingIdle`, stop auto-recording when no scenario.
  6. If producing: fix = degrader.process(truth, dt) and publish (ENG-030).
  7. Every 10 s persist the position to settings.
  8. Emit `EngineState`.
- ENG-022 Interval range 0.05–10 s. Multiplier range 0.1–50.

## Publish

- ENG-030 `gnssState` = fix?.state ?: OUTAGE. When a fix exists: configure providers if not active,
  push with extras (if enabled); on ≥ 1 accepted provider increment `fixesSent`, remember last fix
  and wall time. Always: record (fix or no-fix row), vehicle broadcast if enabled.
- ENG-031 `publishNow()` publishes the current state immediately without advancing time
  (used by setPosition, setStreaming(true), resume).

## EngineState (ENG-040)

`sessionActive, streaming, intervalS, multiplier, vehicle: VehicleState (with accel/yaw of the last
step), lastFix, lastFixWallMs, fixesSent, gnssState, route (active), plan: RoutePlan, planRoute,
planTimed, planBusy, planError, outputs: List<ProviderStatus>, mockAllowed, recording (file base or
null), scenarioName, scenarioStep, scenarioTotal, scenarioNext ("<trigger> · <action>"), degrade,
speedOverrideKmh, message, messageSeq (increments per toast), extras: Map<String,String>, busyAction`.

- ENG-041 On sessionActive changes (only once the callback is attached) invoke
  `onSessionActiveChanged`. On `producing` changes persist `lastSessionActive`.

## Commands (all thread-safe, posted to the engine thread)

| ID | Method | Behaviour |
|---|---|---|
| ENG-100 | `setPosition(p, alt?, bearing?, speedKmh?, label?)` | invalid → error; static; log; add to recents; degrader reset; publish now; persist |
| ENG-101 | `setStreaming(on)` | on → configure providers, publish now; off while static with no scenario and `restoreRealOnStop` → remove providers |
| ENG-102 | `setInterval(s)` | persist clamped setting, wake loop |
| ENG-103 | `setPlan(transform)` | update plan, clear planRoute and planError |
| ENG-104 | `calculateRoute(autoStart=false)` | requires destination; points = start ?: vehicle, vias, destination; start heading = vehicle bearing when plan start is current position and speed > 1 m/s; route + elevation; name "<start label or 'Current position'> → <dest label>"; planTimed=false; log "Route calculated: X km, N tunnels (source)"; error → planError "Routing failed: …"; autoStart → start drive |
| ENG-105 | `loadTrace(name, timed?=true, autoStart)` | parse from import dir, add elevation if missing, planTimed = hasTiming && timed, plan = trace start/end |
| ENG-106 | `loadSavedRoute(name, autoStart)`, `savePlanRoute(name)` | routes folder; save uses planRoute ?: active route |
| ENG-107 | `startDrive()` | requires planRoute; degrader reset; startRoute(timed=planTimed); streaming on; auto-record if enabled; configure providers; log |
| ENG-108 | `startManual()`, `manualControl(kmh?, steerDps?)` | MANUAL drive, streaming on |
| ENG-109 | `togglePause()`, `setPaused(b)` | ignored when static; log |
| ENG-110 | `stopDrive()` | stop if moving; streaming = keepStreamingIdle; stop scenario and timers; stop auto-recording; remove providers if not streaming and restoreRealOnStop |
| ENG-111 | `restartDrive()`, `seekFraction(f)`, `skipManeuver()`, `setMultiplier(m)` | |
| ENG-112 | `setSpeedOverride(kmh?)`, `setSpeedMode(mode, kmh?)`, `setEndBehavior(b)` | override 0–300; mode/end persisted |
| ENG-113 | `deviate()` | requires active route and an upcoming turn; busy "Deviating…"; route current → Deviation.target → route end with current bearing; on failure synthetic detour + toast "Routing unavailable — using an off-road detour" |
| ENG-114 | `rerouteVia(p)` | route current → p → end; busy "Rerouting…" |
| ENG-115 | `wrongWay(m=300)`, `stopFor(s=20)`, `tunnel(s=20)`, `jump(m=500)`, `drift(m=30)` | simulator/degrader actions, each logged |
| ENG-116 | `spike(m=50)`, `staleTime()`, `bearingFlip()`, `invalidFix()`, `mark(text)` | one-shots / log + toast |
| ENG-117 | `setDegrade(transform)`, `applyPreset(name)` | persisted; "off" disables; unknown preset → error |
| ENG-118 | `startRecording(label)`, `stopRecording()` | toast "Recording to logs/<base>.csv" / "Recording saved" |
| ENG-119 | `runScenario(s, repeats)`, `stopScenario()` | SCN-022 |
| ENG-120 | `refreshOutputs()` | invalidate mock cache; reconfigure if producing (called on activity resume) |
| ENG-121 | `shutdown()` | stop scenario, stop moving, streaming off, stop recorder, remove providers, persist, lastSessionActive=false |
| ENG-122 | `resumeLastSession()` | static at last saved pose, streaming on, publish now |

- ENG-130 Every command failure MUST be caught, logged and surfaced as `message`.

## Recording (`Recorder`)

- ENG-150 Files `logs/<yyyyMMdd_HHmmss>_<label>.csv` and `.gpx` (label sanitised to `[A-Za-z0-9_-]`, ≤ 30).
- ENG-151 CSV header: `wall_time_ms,utc,sim_time_s,seq,event,truth_lat,truth_lon,sent_lat,sent_lon,
  alt_m,speed_mps,bearing_deg,h_acc_m,gnss_state,satellites,route_m,speed_limit_kmh,in_tunnel,
  accel_mps2,yaw_rate_dps`; one row per tick (sent columns empty and state NO_FIX without a fix);
  event rows carry only time + event text (commas replaced by `;`). Flush every 20 rows and on events.
- ENG-152 GPX 1.1 `trkpt` per sent fix with `ele`, `time` (minus time offset), `speed`, `course`;
  events as XML comments; closed properly on stop.
