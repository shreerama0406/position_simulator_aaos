# PosSim — vehicle position simulator for Android Automotive

PosSim feeds simulated vehicle positions into Android's `LocationManager` so that navigation and
electronic-horizon (eHorizon) apps behave as if the car were really driving. It is a normal,
independently installable app (no platform signature, no root), in the spirit of Fake-GPS / Lockito,
built for AAOS head units (tested target: Android 12, API 31; runs on API 29+).

## Specification

The complete, requirement-numbered specification for rebuilding PosSim (spec-driven / agentic development) is in [`spec/`](spec/README.md), with JSON Schemas in `spec/schemas/`.

## Features

| Area | What it does |
|---|---|
| **Position** | Search (Photon / Nominatim), long-press on map, or type coordinates (decimal, DMS, `lat, lon`, `geo:` URIs); heading, speed, altitude; favourites & recents |
| **Streaming** | Re-sends the position every 0.05–10 s with fresh timestamps |
| **Route drive** | Route via Valhalla or OSRM (with start heading), waypoints with dwell time, speed models *Constant / Speed limits / Realistic* (curve braking, look-ahead), end behaviour *Stop / Loop / Reverse*, pause / seek / skip / time ×0.5–×10, speed override |
| **Trace replay** | Import GPX, KML (incl. `gx:Track`), GeoJSON, NMEA 0183 (RMC/GGA, checksums), CSV (incl. PosSim logs); replay with original timing or with the speed model |
| **Manual drive** | Free driving with target speed and turn rate |
| **Test actions** | Deviate at next turn (reroute test), U-turn / wrong way, stop for N s, tunnel outage, jump, off-road drift, teleport, reroute via point, mark event |
| **GNSS degradation** | Presets *Open sky / Urban canyon / Bad antenna*; noise σ, bias drift, reported accuracy, timing jitter, dropouts; outage behaviour *stop / freeze / dead-reckon*; automatic tunnel outages; one-shot spike, stale time, bearing flip, invalid fix |
| **eHorizon data** | All `Location` fields (+ `mslAltitude` on API 34+) and an extras bundle (see below); optional vehicle-state broadcast |
| **Scenarios** | JSON timelines with triggers (time, after previous, route %, route distance, tunnel entry, route end) and 19 action types; editor in the app; repeat runs; 3 built-in samples |
| **Background operation** | Foreground service, notification controls, optional floating mini controller, auto-resume after reboot |
| **Remote control** | Web remote page + REST API (token-protected), ADB broadcast / service commands |
| **Recording** | Per session CSV (truth vs. sent, events) and GPX |
| **No API keys** | All default services are free and keyless; URLs are configurable for self-hosted servers |

## Screenshots

Head-unit layout (1920×720). These are rendered by the JVM screenshot test (`ScreenshotTest`), so the
map area shows a placeholder: the MapLibre map only renders on a device.

**Position:** search, coordinates and periodic streaming
![Position tab](docs/screenshots/1_position.png)

**Route: simulated driving** with playback controls and live test actions
![Route tab while driving](docs/screenshots/3_route_drive.png)

**Scenario:** scripted test timeline
![Scenario tab](docs/screenshots/4_scenario.png)

**Signal:** GNSS degradation and the live fix inspector (truth vs. sent, extras bundle)
![Signal tab with fix inspector](docs/screenshots/5_signal.png)

**Settings:** setup checks and mock-location outputs
![Settings screen](docs/screenshots/6_settings.png)

## Install & first-time setup (once per head unit)

The universal APK runs everywhere; the per-ABI APKs are smaller (use `arm64-v8a` on most head units,
`x86_64` on the AAOS emulator).

```bash
adb install -r PosSim-1.0.0-arm64-v8a.apk
```

Allow PosSim to provide mock locations. Developer options are often hidden on production AAOS builds,
so the adb form is the reliable one. The current Android user is usually 10 on head units with a
headless system user (`adb shell am get-current-user`):

```bash
adb shell appops set --user 10 com.possim.sim android:mock_location allow
```

Optional, recommended:

```bash
# keep running in the background without being restricted
adb shell dumpsys deviceidle whitelist +com.possim.sim
# floating mini controller over the navigation app (if the OEM build supports overlays)
adb shell appops set --user 10 com.possim.sim SYSTEM_ALERT_WINDOW allow
# location must be on, otherwise apps receive no fixes at all
adb shell cmd location set-location-enabled true
```

*Settings › Outputs & permissions* shows all checks with copyable commands.

**Your apps under test** must not discard mock fixes (`Location.isMock()` is `true` for every injected
fix; that is set by Android and cannot be avoided by an unsigned app).

## Using it while the navigation app is in front

PosSim keeps simulating in a foreground service. Control it without switching apps via:

1. the **notification** (pause / resume / stop / tunnel),
2. the **floating mini controller** (Settings › Background & controls),
3. the **web remote** from a phone/laptop on the same network (Settings › Remote control: URL + token),
   or over USB: `adb forward tcp:8765 tcp:8765` and open `http://localhost:8765/?t=<token>`,
4. **ADB commands** (below), e.g. from test automation.

## ADB and REST commands

```bash
adb shell am broadcast -a com.possim.sim.COMMAND -p com.possim.sim --es cmd help
adb shell am broadcast -a com.possim.sim.COMMAND -p com.possim.sim --es cmd setPosition --ed lat 48.137 --ed lon 11.575 --ed heading 90
adb shell am broadcast -a com.possim.sim.COMMAND -p com.possim.sim --es cmd stream --ez on true --ed interval 0.5
adb shell am broadcast -a com.possim.sim.COMMAND -p com.possim.sim --es cmd route --ed destLat 48.2188 --ed destLon 11.6247 --ez start true
adb shell am broadcast -a com.possim.sim.COMMAND -p com.possim.sim --es cmd multiplier --ed value 5
adb shell am broadcast -a com.possim.sim.COMMAND -p com.possim.sim --es cmd deviate
adb shell am broadcast -a com.possim.sim.COMMAND -p com.possim.sim --es cmd scenario --es name "GNSS stress test"
adb shell am broadcast -a com.possim.sim.COMMAND -p com.possim.sim --es cmd state
```

The JSON result is printed as the broadcast's `data`. If Android refuses to start PosSim's service from
the background (the app was never opened since boot), use the service form, which adb is always
allowed to start:

```bash
adb shell am start-foreground-service -n com.possim.sim/.service.SimService -a com.possim.sim.COMMAND --es cmd stream --ez on true
```

Both entry points are protected by `android.permission.DUMP`, which the adb shell holds and normal
apps cannot obtain.

REST (enable in Settings › Remote control): `GET /api/state`, `GET|POST /api/cmd/<command>` (parameters
as query or JSON body), `GET /api/files`, `POST /api/upload?name=<file>` (raw body), `GET /api/logs/<file>`.
Authenticate with `?t=<token>` or header `X-PosSim-Token`.

```bash
curl -X POST "http://HEADUNIT:8765/api/cmd/route?t=TOKEN" -H 'Content-Type: application/json' \
     -d '{"destLat":48.2188,"destLon":11.6247,"start":true}'
```

| Command | Parameters |
|---|---|
| `state`, `help` | — |
| `setPosition` | `lat, lon, [heading, speedKmh, altitude, label]` |
| `stream` / `interval` | `on, [interval]` / `seconds` |
| `route` | `destLat, destLon, [viaLat, viaLon, startLat, startLon, start]` |
| `startDrive`, `loadTrace`, `loadRoute` | — / `name, [timed, start]` / `name, [start]` |
| `pause`, `resume`, `togglePause`, `stop`, `restart`, `skip` | — |
| `seek` | `fraction` (0–1) or `percent` |
| `multiplier`, `speed`, `speedMode`, `endBehavior` | `value` / `kmh` / `mode, [kmh]` / `value` |
| `deviate`, `wrongWay`, `stopFor`, `tunnel`, `jump`, `drift`, `rerouteVia` | — / `meters` / `seconds` / `seconds` / `meters` / `meters` / `lat, lon` |
| `spike`, `staleTime`, `bearingFlip`, `invalidFix` | — |
| `degrade` | `preset` or `enabled, noise, bias, accuracy, jitter, dropout` |
| `scenario`, `stopScenario` | `name, [repeats]` |
| `record`, `mark` | `on, [label]` / `text` |
| `manual`, `manualControl` | — / `kmh, steer` |
| `shutdown` | stop everything, remove mock providers |

## Data delivered to the apps under test

Standard `Location` fields: latitude, longitude, altitude, speed, bearing, horizontal / vertical / speed /
bearing accuracy, time, elapsedRealtimeNanos (+ `mslAltitude` on API 34+). Providers: `gps`, `fused`,
`network` (coarse copy), each switchable.

Extras bundle (Settings › Outputs, on by default):

| Key | Meaning |
|---|---|
| `satellites` | Simulated satellites in use (0 in outages) |
| `possim.seq`, `possim.sim_time`, `possim.mode`, `possim.gnss_state` | Sequence, simulated time, STATIC/ROUTE/TRACE/MANUAL, OK/DEGRADED/OUTAGE/DEAD_RECKONING |
| `possim.truth_lat`, `possim.truth_lon`, `possim.truth_speed` | Ground truth before GNSS errors |
| `possim.accel_long`, `possim.yaw_rate`, `possim.curvature` | m/s², °/s, 1/m (positive = right) |
| `possim.speed_limit`, `possim.road_class`, `possim.road_name`, `possim.lane_count` | From routing data (Valhalla) |
| `possim.in_tunnel`, `possim.on_bridge`, `possim.grade_pct` | Road attributes / slope from elevation |
| `possim.route_offset`, `possim.route_length`, `possim.lateral_offset` | Metres along / across the route |
| `possim.next_maneuver`, `possim.next_maneuver_dist` | Next maneuver on the simulated route |

Vehicle-state broadcast (`com.possim.sim.VEHICLE_STATE`, Settings › Remote): `timeMs, speedMps,
accelMps2, yawRateDps, headingDeg, gear (P/D), lat, lon, altitudeM, gnssState, speedLimitKmh,
roadClass, inTunnel, routeOffsetM, routeLengthM` — set a target package to deliver it only to your
test build. GnssStatus, NMEA, GnssMeasurements, VHAL and IMU sensors cannot be faked by an unsigned app.

## Scenario format

```json
{
  "format": "possim-scenario", "version": 1, "name": "My test", "description": "…",
  "steps": [
    {"trigger": {"type": "time", "value": 0},           "action": {"type": "setPosition", "lat": "48.137", "lon": "11.575"}},
    {"trigger": {"type": "after_previous", "value": 5}, "action": {"type": "startRoute", "destLat": "48.2188", "destLon": "11.6247"}},
    {"trigger": {"type": "progress", "value": 40},      "action": {"type": "degrade", "preset": "Urban canyon", "durationS": "60"}},
    {"trigger": {"type": "tunnel", "value": 0},         "action": {"type": "mark", "text": "tunnel entry"}},
    {"trigger": {"type": "route_end", "value": 0},      "action": {"type": "wait", "durationS": "120"}}
  ]
}
```

Triggers: `time` (s since start), `after_previous` (s), `progress` (%), `distance` (m), `tunnel`,
`route_end`. Actions: `setPosition, startRoute (destLat/destLon | routeFile | traceFile+timed),
setSpeedMode, setSpeed, setMultiplier, setInterval, degrade, outage, deviate, wrongWay, stop, jump,
drift, spike, wait, pause, resume, stopSimulation, mark`. Times are simulated time (they scale with
the time multiplier).

## Files (exchange with `adb push` / `adb pull` or the web remote)

```text
/sdcard/Android/data/com.possim.sim/files/import/      traces to replay
/sdcard/Android/data/com.possim.sim/files/routes/      saved routes (possim-route JSON)
/sdcard/Android/data/com.possim.sim/files/scenarios/   scenarios
/sdcard/Android/data/com.possim.sim/files/logs/        recordings (CSV + GPX)
```

## Map, search and routing services (no API keys)

| Service | Default | Notes |
|---|---|---|
| Tiles | OpenFreeMap (vector) | or OSM raster (light use only), or any style URL / `file://` style with PMTiles/MBTiles for offline use |
| Search | Photon (as-you-type) | or Nominatim (search on submit, max 1 request/s) |
| Routing | Valhalla, FOSSGIS server | speed limits, road class, tunnels, bridges, lanes; or OSRM demo |
| Elevation | Open-Meteo | or OpenTopoData, or off |

PosSim sends an identifying User-Agent (add a contact in Settings), rate-limits per host, and caches
responses. For heavy team or CI use, self-host Valhalla / Photon / a tile server and enter their URLs.
Map data © OpenStreetMap contributors.

## Building

Requirements: JDK 17+, Android SDK (platform 35, build-tools 35).

```bash
./gradlew testDebugUnitTest          # unit + Robolectric (API 31) integration tests
./gradlew testDebugUnitTest -Dpossim.live=true --tests '*LiveServicesTest*'   # against the public services
./gradlew testDebugUnitTest -Dpossim.screenshots=docs/screenshots --tests '*ScreenshotTest*'   # render UI screenshots
./gradlew lintDebug assembleRelease
```

If Maven Central rate-limits Robolectric's runtime downloads, add `-Drobolectric.repo=<maven mirror URL>`.

Release signing reads `keystore/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`,
`keyPassword`); without it the release APK is unsigned. Replace the bundled development key with your
own before distributing to OEMs.

## Architecture

```text
core/     pure Kotlin, JVM-tested: Geo, Route, SpeedModel, Simulator, Degrader, TraceParsers, Scenario
net/      Http (User-Agent, per-host rate limit, cache), Photon/Nominatim, Valhalla/OSRM, elevation
engine/   SimController (single-threaded engine loop), MockLocationOutput, Recorder, CommandDispatcher
service/  SimService (foreground), notification, OverlayController, CommandReceiver, BootReceiver
remote/   RemoteServer (NanoHTTPD) + assets/web/index.html
ui/       Jetpack Compose head-unit UI (map + Position / Route / Scenario / Signal + Settings)
```
