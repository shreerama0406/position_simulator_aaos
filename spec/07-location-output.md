# 07 — Location output (`MockLocationOutput`)

## Test providers

- OUT-001 Providers come from settings: `gps` (`providerGps`), `fused` (`providerFused`),
  `network` (`providerNetwork`); all on by default.
- OUT-002 `configure(wanted)`: remove providers no longer wanted; for each new one: try
  `removeTestProvider` (ignore errors), `addTestProvider`, `setTestProviderEnabled(true)`.
  `SecurityException` → status error "Not selected as mock-location app"; other exceptions → message.
- OUT-003 Provider properties (API 31+ `ProviderProperties.Builder`, else the deprecated overload
  with the same values): network requirement only for `network`; satellite requirement only for
  `gps`; no cell / cost; altitude support except `network`; speed and bearing support;
  power HIGH for `gps` else LOW; accuracy COARSE for `network` else FINE.
- OUT-004 `isMockAppSelected()` = `AppOpsManager.unsafeCheckOpNoThrow(OPSTR_MOCK_LOCATION, myUid,
  packageName) == MODE_ALLOWED`. The engine caches it for 2 s.
- OUT-005 `removeAll()` disables and removes every added provider (restores real GNSS).
- OUT-006 `push(fix, truth, extras?)` calls `setTestProviderLocation` for every active provider,
  returns the number that accepted it, refreshes statuses on errors, and invokes the optional
  `onPublished(provider, location)` observer (diagnostics and tests).

## Location field mapping (OUT-010)

| `Location` field | Value |
|---|---|
| provider | provider name |
| latitude, longitude | fix.position |
| accuracy | fix.hAcc; for `network`: max(3·hAcc, 25); invalid fix → 0 |
| altitude, verticalAccuracyMeters | fix.altitudeM, fix.vAcc |
| speed, speedAccuracyMetersPerSecond | fix.speedMps, fix.speedAcc |
| bearing, bearingAccuracyDegrees | fix.bearingDeg, fix.bearingAcc |
| time | `System.currentTimeMillis() − timeOffsetMs` |
| elapsedRealtimeNanos | `SystemClock.elapsedRealtimeNanos() − timeOffsetMs·10⁶` |
| elapsedRealtimeUncertaintyNanos | 1 ms (API 33+) |
| mslAltitudeMeters / Accuracy | extras `possim.msl_altitude` / vAcc (API 34+) |
| extras | the extras bundle (if enabled) + `satellites` always |

- OUT-011 Every published `Location` MUST satisfy `Location.isComplete()`.

## Extras bundle (OUT-020, when `extrasEnabled`)

| Key | Type | Content |
|---|---|---|
| `satellites` | Int | fix satellites, 0 in outage |
| `possim.seq` | Long | fixesSent + 1 |
| `possim.gnss_state` | String | OK / DEGRADED / OUTAGE / DEAD_RECKONING |
| `possim.sim_time` | Double | s |
| `possim.mode` | String | STATIC / ROUTE / TRACE / MANUAL |
| `possim.truth_lat`, `possim.truth_lon`, `possim.truth_speed` | Double | truth before errors |
| `possim.accel_long`, `possim.yaw_rate`, `possim.curvature` | Double | m/s², °/s, 1/m |
| `possim.speed_limit` | Double | km/h, when known |
| `possim.road_class`, `possim.road_name` | String | when known |
| `possim.lane_count` | Int | when known |
| `possim.in_tunnel`, `possim.on_bridge` | Boolean | |
| `possim.grade_pct` | Double | when elevation known |
| `possim.lateral_offset` | Double | m |
| `possim.route_offset`, `possim.route_length` | Double | only with a route |
| `possim.next_maneuver`, `possim.next_maneuver_dist` | String, Double | when known |
| `possim.msl_altitude` | Double | altitude (DEM ≈ MSL) |

- OUT-021 Null values are omitted. The UI inspector shows the same map (lat/lon keys with 7 decimals,
  other doubles 4).

## Vehicle-state broadcast (OUT-030, when `vehicleBroadcast`)

Action `com.possim.sim.VEHICLE_STATE`, sent every tick (also during outages), restricted with
`setPackage(vehicleBroadcastPackage)` when set. Extras: `timeMs` (Long), `speedMps`, `accelMps2`,
`yawRateDps`, `headingDeg`, `lat`, `lon`, `altitudeM` (Double), `gear` ("D" when moving or not
static, else "P"), `gnssState`, `speedLimitKmh?`, `roadClass?`, `inTunnel`, `routeOffsetM?`, `routeLengthM?`.

## Limits that MUST be documented in UI and README (OUT-040)

GnssStatus/satellite list, NMEA listener, GnssMeasurements, VHAL vehicle speed/gear/ignition and IMU
sensors cannot be faked by an unsigned app; `Location.isMock()` is always true.
