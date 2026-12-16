# 03 — Core algorithms (package `core`, pure Kotlin)

## Geodesy (`Geo`)

- GEO-001 Earth radius R = 6 371 008.8 m (spherical model).
- GEO-002 `distance(a,b)`: haversine. `bearing(a,b)`: initial great-circle bearing in [0,360).
- GEO-003 `destination(p, bearing, d)`: great-circle forward problem; longitude normalised to [−180,180).
- GEO-004 `interpolate(a,b,f)`: linear in lat/lon with antimeridian-aware longitude delta.
- GEO-005 `bearingDiff(a,b)`: signed smallest difference in (−180, 180].
- GEO-006 `lateralOffset(p, bearing, rightM)` = `destination(p, bearing+90, rightM)` (negative = left).
- GEO-007 `offsetEN(p, eastM, northM)`: small-offset equirectangular shift.
- GEO-008 `decodePolyline(s, precision)` / `encodePolyline(points, precision)`: Google algorithm;
  precision 5 (OSRM/Google) and 6 (Valhalla, PosSim route files).
- GEO-009 `parseCoordinates(text): LatLon?` MUST accept: `"48.137154, 11.576124"`, whitespace-separated
  pair, `;`-separated pair, DMS `48°8'13.8"N 11°34'34.0"E`, degree-minutes `N 48° 8.230' E 11° 34.567'`,
  hemisphere suffix `33.8688S 151.2093E`, `W`/`S` negative, `O` accepted as East, `geo:lat,lon[?…]`.
  Typographic primes (′ ″ ’) are normalised. Minutes/seconds MUST be in [0,60); degrees with
  fractional part MUST NOT have minutes. Returns null for anything invalid or out of range.

Acceptance: `GeoTest` (Munich–Berlin ≈ 504 km ±2 km; destination round trip < 1 cm; Google
reference polyline `_p~iF~ps|U_ulLnnqC_mqNvxq\`@` decodes to (38.5,−120.2),(40.7,−120.95),(43.252,−126.453)).

## Route queries

- RTE-001 `locate(d)` → (segment index, fraction) by binary search on `cum`, `d` clamped to [0, length].
- RTE-002 `positionAt(d)` interpolates within the segment.
- RTE-003 `bearingAt(d, window=4 m)` = bearing from `positionAt(d−w)` to `positionAt(d+w)` (clamped);
  if the two points are < 1 cm apart, use the containing segment's bearing.
- RTE-004 `curvatureAt(d, window=15 m)`: 0 if length < 2w; else with c clamped to [w, L−w],
  `rad(bearingDiff(b(c−w→c), b(c→c+w))) / mean(segment lengths)`; positive = right turn.
- RTE-005 `attrAt(d)`: binary search over attrs on `[startM, endM)`; for `d ≥ length` returns the last attr.
- RTE-006 `tunnelRanges()`: merge consecutive tunnel attrs whose gap ≤ 1 m.
- RTE-007 `altitudeAt(d)`: linear interpolation of elevation samples, clamped at the ends; null if none.
  `gradePercentAt(d, window=50)` = Δalt/Δd·100 over [d−w, d+w] clamped.
- RTE-008 `distanceAtTime(tS)`: inverse of timestamps by binary search + linear interpolation.
- RTE-009 `project(p, from, to)`: closest point over segments using local equirectangular metres.
- RTE-010 `reversed()`: points reversed, attrs mirrored (`start' = L−end`), stops mirrored, elevations
  mirrored, maneuvers dropped, name suffixed " (reverse)".
- RTE-011 `nextTurn(d, minTurn=30°)`: first maneuver with distance > d+20 whose
  |bearingDiff(before, after)| ≥ 30°; otherwise scan geometry from d+30 in 10 m steps comparing
  bearings over ±30 m; returns a synthetic `Maneuver(x, "turn", "geometry", before, after)` or null.
- RTE-012 `Deviation.target(route, d, straightM=450)`: the point `straightM` beyond the next turn
  along the incoming bearing (maneuver `bearingBefore`, else `bearingAt(turn−15)`).
- RTE-013 `Deviation.syntheticDetour(route, d, current, bearing)`: offline fallback polyline:
  current → route points between d and turn → turn point → 300 m straight beyond it → route from
  turn+600 m (clamped) to end.

## Speed model (`SpeedModel`)

- SPD-001 Legal limit at d: `attr.speedLimitKmh` ?: `attr.typicalSpeedKmh` ?: road-class default ?:
  `defaultLimitKmh`. Class defaults (km/h): motorway 120, trunk 100, primary 80, secondary 70,
  tertiary 60, unclassified 50, residential 30, service_other/service 20, living_street 10.
- SPD-002 Base target (m/s): override if set; CONSTANT → constantKmh; LIMITS → legal × factor%;
  REALISTIC → min(legal × factor%, curve speed), curve speed = √(lateralAccel / |κ|) when |κ| ≥ 1e-4,
  floored at 3 m/s.
- SPD-003 With an override, `targetSpeed` returns the override immediately (no look-ahead).
- SPD-004 Look-ahead braking uses decel = 0.7 × maxDecel. LIMITS and REALISTIC: for every attribute
  whose boundary lies ahead within 300 m (LIMITS) / 400 m (REALISTIC) in the driving direction,
  v ≤ √(v_next² + 2·decel·distanceToBoundary) — using the exact boundary distance.
  REALISTIC additionally samples every 5 m up to 400 m: v ≤ √(v_base(x)² + 2·decel·la).
- SPD-005 Stop/end braking (all modes): `stopDist = min(stopAheadM, distanceToRouteEnd)`,
  v ≤ √(2·decel·max(stopDist − 1, 0)).
- SPD-006 `approach(current, target, dt)`: accelerate ≤ maxAccel·dt, decelerate ≤ maxDecel·dt.

Acceptance: `SimulatorTest.limitsModeFollowsSpeedLimitsAndBrakesAhead` (≤ 30 km/h + 0.6 m/s at a
100→30 boundary), `realisticSlowsForCurves` (< 40 km/h at a 90° corner with default limit 100).

## Simulator (`Simulator`, single-threaded)

State: `mode`, `speedConfig`, `endBehavior`, `laneOffsetM`, `waypointDwellS`, static pose
(`staticPosition, staticAltitudeM=520, staticBearingDeg, staticSpeedMps`), `route`, `distanceM`,
`speedMps`, `direction (±1)`, `simTimeS`, `paused`, `finished`, plus action state
(hold, wrong-way, drift, manual inputs).

- SIM-001 `setStatic(pos, alt?, bearing?, speed?)` → STATIC, clears route and all actions.
- SIM-002 `startRoute(route, startDistance=0, timed=false)` → TRACE if timed and route has timing,
  else ROUTE; resets direction, dwell bookkeeping, actions; not paused, not finished.
- SIM-003 `replaceRoute(route)` → ROUTE from distance 0 keeping current speed (reroute/detour).
- SIM-004 `startManual()` → MANUAL from the current state; target speed = current speed, steer 0.
- SIM-005 `stop()` → `setStatic(current position, altitude, bearing, speed 0)`.
- SIM-006 `seek(d)`: ROUTE clamps; TRACE finds the time by 40-step bisection of `distanceAtTime`.
  `jump(m)` = seek(d + m·direction) on routes, or moves the static/manual position along its bearing.
- SIM-007 `skipToNextManeuver()` = seek(max(d, nextTurn − 80 m)).
- SIM-008 `holdFor(s)`: decelerate to 0 then wait s seconds (countdown only while speed < 0.2).
- SIM-009 `wrongWay(m)`: decelerate to ≤ 2 m/s (target 2), reverse direction, drive m metres back
  (target capped 30 km/h, `wrongWay=true`), then decelerate again and reverse to forward. Reaching
  distance 0 backwards ends the manoeuvre. Not available in TRACE.
- SIM-010 `drift(m, rampS=8, holdS=10)`: lateral offset ramps linearly to m, holds, ramps back to 0
  at |m|/8 m/s. Lateral offset applied = `laneOffsetM + drift`, to the right of travel direction.
- SIM-011 `step(dtS)`: if not paused, `simTimeS += dt` and integrate in ⌈dt/0.1⌉ equal substeps.
  Then accel = Δspeed/dt (clamped ±15), yaw = bearingDiff/dt only when speed > 0.3 (clamped ±90).
  Paused → no motion, dt treated as 0.
- SIM-012 ROUTE substep: target = 0 when holding, 2 when a U-turn is pending, else
  `targetSpeed(route, d, cfg, direction, stopAhead)`; speed = approach(); move speed·h·direction.
  Intermediate stops (when `waypointDwellS > 0`, forward only): when d ≥ stop OR (stop − d < 3 m
  and speed < 0.5) → snap to stop, speed 0, hold = dwell, mark stop done.
- SIM-013 End of route (forward): when d ≥ L or (L − d < 3 m and speed < 0.5) → d = L, then
  STOP: `finished=true`, speed 0 · LOOP: d = 0, stops reset · REVERSE: route = `reversed()`, d = 0.
- SIM-014 TRACE substep: traceTime += h, d = distanceAtTime, speed = Δd/h; at the end LOOP restarts,
  otherwise finished. Holding freezes trace time.
- SIM-015 MANUAL substep: speed approaches `manualTargetKmh/3.6` (clamped 0..250); bearing += steer·h
  when speed > 0.1 (steer clamped ±45 °/s); position = destination(position, bearing, speed·h).
- SIM-016 `state()` for routes: bearing = `bearingAt(d)` (+180 backwards); position = lateral offset of
  `positionAt(d)`; next maneuver only when forward.

Acceptance: `SimulatorTest.*` (13 cases incl. dwell ≥ 19 s of 20, wrong way returns 180–260 m for
200 m, timed trace at 20 m/s, manual 100 m in 10 s at 36 km/h).

## GNSS degradation (`Degrader`)

- DEG-001 `process(truth, dtS): Fix?` — null means "send nothing this tick".
- DEG-002 Outage = forced outage remaining > 0 OR (autoTunnelOutage AND truth.inTunnel). Forced
  outage counts down by dtS. During outage, by `outageMode`:
  STOP_SENDING → null · FREEZE → last fix with speed 0, satellites 0, state OUTAGE (null if none yet) ·
  DEAD_RECKON → integrate from the last position with bearing+1.5° error; accuracy = last accuracy +
  accumulated error (0.03·distance + 0.2 m/s); vertical 30 m, speed acc 1, bearing acc 10, state
  DEAD_RECKONING.
- DEG-003 Disabled: truth passes through; hAcc 3, vAcc 5, speedAcc 0.2, bearingAcc 1 (30 if speed ≤ 1),
  satellites 12, state OK; one-shots still apply. Note: tunnel outage applies even when disabled.
- DEG-004 Enabled: drop with probability dropoutPct → null. Bias random walk per axis:
  step = N(0,1)·biasDrift·√dt, clamped to ±max(3σ, 1 m). Position = truth + bias + N(0,σ²) per axis.
  Altitude noise σ·1.5; speed noise N·min(0.5, 0.05σ), floor 0; bearing noise N·min(10, 0.5σ) when
  speed > 2 else N·20. Reported: hAcc = max(0.5, reportedAccuracy), vAcc = max(1, 1.5·that),
  speedAcc = max(0.1, 0.1σ), bearingAcc = max(0.5, 0.6σ) when speed > 2 else 45.
  Satellites: σ ≤ 1.5 → 12–15; σ ≤ 5 → 6–9; else 4–6. State DEGRADED if σ > 1.5 else OK.
- DEG-005 One-shots (consumed by the next produced fix): `spike(m)` random-direction jump,
  `staleTime(ms=5000)` timeOffset, `bearingFlip()` +180°, `invalidFix()` invalid=true & hAcc 0.
- DEG-006 `nextJitterMs()`: 0 when disabled; else N(0,1)·jitter clamped to [−2·jitter, 3·jitter].
- DEG-007 `reset()` clears bias, outage, last fix, DR state and pending one-shots.
- DEG-030 Presets: Open sky (σ1.0, bias 0.05, acc 3, jitter 20, dropout 0), Urban canyon
  (3.0, 0.5, 8, 80, 2), Bad antenna (8.0, 1.5, 20, 250, 10); "Off" disables; "Custom" keeps values.

Acceptance: `DegraderTest` (RMS radial error = σ·√2 ± 0.4 over 4000 fixes, outage modes, tunnel,
one-shots, 100 % dropout).
