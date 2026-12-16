# 09 — Control interfaces

## Command dispatcher (`CommandDispatcher.execute(command, params: Map<String,String>): JSONObject`)

- CMD-001 Command names are case-insensitive; aliases listed below. Success → `{"ok":true,"command":"<name>"}`.
- CMD-002 Missing/invalid numeric parameter → `CommandException("Parameter '<k>' is required (number)")`;
  unknown command → `CommandException("Unknown command '<x>'. Use 'help'.")`.
- CMD-003 Numbers accept `,` as decimal separator. Booleans: true/1/on/yes.

| Command (aliases) | Parameters | Maps to |
|---|---|---|
| `state` (`status`) | — | returns state JSON (CMD-010) |
| `help` | — | `{ok, commands[], help{}}` |
| `setPosition` (`position`, `teleport`) | lat, lon, heading?, speedKmh?, altitude?, label? | ENG-100 |
| `stream` | on=true, interval? | ENG-102/101 |
| `interval` | seconds | ENG-102 |
| `route` (`calculateRoute`) | destLat, destLon, viaLat?/viaLon?, startLat?/startLon?, label?, start=false | ENG-103 + ENG-104(autoStart) |
| `startDrive` (`drive`, `start`) | — | ENG-107 |
| `loadTrace` (`trace`) | name, timed=true, start=false | ENG-105 |
| `loadRoute` | name, start=false | ENG-106 |
| `pause`, `resume` (`play`), `togglePause`, `stop` (`stopDrive`), `restart`, `skip` (`skipManeuver`) | — | ENG-109–111 |
| `seek` | fraction or percent | ENG-111 |
| `multiplier` (`timescale`) | value | ENG-111 |
| `speed` | kmh? (absent clears) | ENG-112 |
| `speedMode` | mode, kmh? | ENG-112 |
| `endBehavior` | value | ENG-112 |
| `deviate`; `wrongWay` (`uturn`) meters; `stopFor` (`hold`) seconds; `tunnel` (`outage`) seconds; `jump` meters; `drift` meters | | ENG-113/115 |
| `spike` meters; `staleTime`; `bearingFlip`; `invalidFix` | | ENG-116 |
| `rerouteVia` (`via`) | lat, lon | ENG-114 |
| `mark` | text | ENG-116 |
| `degrade` | preset? and/or enabled, noise, bias, accuracy, jitter, dropout | ENG-117 |
| `scenario` (`runScenario`) | name (file or scenario name), repeats=0 | ENG-119 |
| `stopScenario`, `record` (on, label), `manual`, `manualControl` (`steer`) kmh, steer, `shutdown` (`exit`) | | |

- CMD-010 State JSON (schema `schemas/state.schema.json`): `ok, sessionActive, streaming, intervalS,
  multiplier, mode, paused, lat, lon, altitudeM, speedKmh, headingDeg, accelMps2, distanceM,
  routeLengthM, progressPct, speedLimitKmh?, roadClass?, inTunnel, nextManeuver?, nextManeuverDistM?,
  gnssState, fixesSent, lastFixAgeMs (−1 if none), mockAllowed, outputs[{name,ok,error}], recording,
  scenario, scenarioStep, scenarioTotal, routeName, planReady, degradePreset ("Off" when disabled),
  message, routeGeometry? ([[lat,lon]…], ≤ ~300 points, only with an active route)`.

## ADB (always available)

- API-001 Broadcast receiver `CommandReceiver` for action `com.possim.sim.COMMAND`, exported,
  protected by `android.permission.DUMP` (held by the adb shell, not by normal apps).
  `cmd` extra selects the command; all other extras become string parameters.
  The JSON result is returned as ordered-broadcast result data. Missing `cmd` → `{ok:false,error}`.
- API-002 If the service is not running and the command is not state/help, the receiver tries to start
  it; if Android refuses a background start it adds a `warning` explaining the
  `am start-foreground-service` alternative.
- API-003 `SimService` is exported with the same permission and handles action `com.possim.sim.COMMAND`
  with the same extras (adb may always start it).

Example: `adb shell am broadcast -a com.possim.sim.COMMAND -p com.possim.sim --es cmd setPosition --ed lat 48.137 --ed lon 11.575`

## REST server (`RemoteServer`, NanoHTTPD, when `remoteEnabled`)

- API-010 Listens on `remotePort` (default 8765), all interfaces, socket timeout default.
- API-011 `GET /` and `/index.html` serve `assets/web/index.html` without auth. All `/api/*` require the
  token via query `t` or header `X-PosSim-Token` (constant-time compare) → else 401 `{ok:false,error}`.
- API-012 Endpoints:
  `GET /api/state` → CMD-010 · `GET /api/help` ·
  `GET|POST /api/cmd/<name>` (query params + JSON body merged; errors → 400) ·
  `GET /api/files` → `{import[], routes[], scenarios[], logs[], ok}` ·
  `POST /api/upload?name=<file>` raw body ≤ 20 MB → saved by type (STO-010) → `{ok, saved:"<folder>/<file>"}` ·
  `GET /api/logs/<file>` → download (`text/csv` or `application/gpx+xml`, attachment).
  Unknown → 404. Exceptions → 500 JSON.
- API-013 Responses are JSON UTF-8 with `Cache-Control: no-store`.
- API-014 The server starts/stops with the setting (port or token changes restart it) inside `SimService`.
  Bind failure is logged, not fatal.

## Web remote page (`assets/web/index.html`, single file, no external resources)

- WEB-001 Dark, phone-first (max width 560 px), ≥ 48 px controls.
- WEB-002 Token from `?t=` or localStorage; on 401 show a token form.
- WEB-003 Poll `/api/state` every 1 s; show mode pill, speed, heading, progress, position, GNSS state,
  fixes, tunnel, next maneuver; draw the route and vehicle arrow on a canvas.
- WEB-004 Controls: pause/resume, stop, multiplier −/+ over [0.5,1,2,5,10]; deviate, tunnel 20 s,
  jump 500 m, U-turn 300 m, stop 20 s, drift 30 m; teleport / route-and-drive / stream toggle from a
  "lat, lon" field; run/stop scenario; drive imported trace (timed); upload file; GNSS preset;
  record toggle; mark; links to the 6 newest logs; API help; OSM attribution.
