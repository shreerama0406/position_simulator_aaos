# 02 — Domain model

All types are immutable Kotlin `data class`es unless noted. Field order is informative; names are normative.

## LatLon
| Field | Type | Notes |
|---|---|---|
| `lat` | Double | −90..90 |
| `lon` | Double | −180..180 |

- DOM-001 `isValid()` = both finite and in range. `format(decimals=6)` → `"48.137154, 11.576124"` (Locale.US).

## EdgeAttr — road attributes on `[startM, endM)`
`startM, endM: Double` (metres along route) · `speedLimitKmh: Int?` · `roadClass: String?`
(Valhalla classes: motorway, trunk, primary, secondary, tertiary, unclassified, residential,
service_other) · `tunnel: Boolean` · `bridge: Boolean` · `typicalSpeedKmh: Double?` ·
`laneCount: Int?` · `name: String?`

- DOM-010 Attributes of a route MUST be sorted by `startM` and non-overlapping.

## Maneuver
`distanceM: Double` · `instruction: String` · `type: String` · `bearingBefore: Double?` · `bearingAfter: Double?`

## Route (class, immutable)
Constructor: `rawPoints: List<LatLon>`, `attrs`, `maneuvers`, `stopDistances: List<Double>`
(intermediate stops, metres), `name`, `source` (e.g. "Valhalla", "OSRM", "GPX"),
`elevations: List<Pair<distanceM, altitudeM>>` ascending, `durationS: Double?`,
`timesMs: List<Long>?` (same size as rawPoints, for timed replay).

- DOM-020 Construction MUST drop invalid points and consecutive points closer than 0.05 m (dropping
  the matching timestamps), and MUST throw if fewer than 2 points remain.
- DOM-021 `cum: DoubleArray` = cumulative haversine distance; `length = cum.last()`.
- DOM-022 `hasTiming` = timestamps present and last > first. `timedDurationS = (last−first)/1000`.
- Derived API (see `03-core-algorithms.md`): `locate, positionAt, bearingAt, resolve, curvatureAt,
  attrAt, inTunnel, tunnelRanges, altitudeAt, gradePercentAt, nextManeuver, nextTurn,
  distanceAtTime, project, pointsFrom, reversed`, extension `with(name, elevations, stopDistances, source)`.

## VehicleState — truth produced by the simulator
| Field | Type | Meaning |
|---|---|---|
| `position` | LatLon | incl. lateral offset |
| `altitudeM` | Double | from route elevation, else static altitude |
| `speedMps`, `bearingDeg` | Double | |
| `accelMps2`, `yawRateDps` | Double | finite differences over the last step |
| `curvature` | Double | 1/m, positive = right turn, sign follows driving direction |
| `distanceM`, `routeLengthM` | Double | 0 when no route |
| `speedLimitKmh` | Double? | explicit limit, else model-derived limit when attrs exist |
| `roadClass`, `roadName` | String? | |
| `inTunnel`, `onBridge` | Boolean | |
| `gradePct` | Double? | signed by direction |
| `laneCount` | Int? | |
| `simTimeS` | Double | |
| `mode` | SimMode | STATIC, ROUTE, TRACE, MANUAL |
| `finished`, `paused`, `wrongWay` | Boolean | |
| `nextManeuver`, `distToManeuverM` | Maneuver?, Double? | forward direction only |
| `holdRemainingS`, `lateralOffsetM` | Double | |

`progress = distanceM / routeLengthM` clamped to [0,1], 0 when no route.

## Fix — what is published
`position, altitudeM, speedMps, bearingDeg, horizontalAccuracyM, verticalAccuracyM,
speedAccuracyMps, bearingAccuracyDeg, satellites: Int, timeOffsetMs: Long` (positive = timestamp in
the past), `gnssState: GnssState` (OK, DEGRADED, OUTAGE, DEAD_RECKONING), `invalid: Boolean`.

## Configuration types
- `SpeedConfig(mode=LIMITS, constantKmh=50, limitFactorPct=100, maxAccelMps2=2.0, maxDecelMps2=3.0,
  lateralAccelMps2=2.5, defaultLimitKmh=50, overrideKmh: Double?=null)`; `SpeedMode {CONSTANT, LIMITS, REALISTIC}`.
- `EndBehavior {STOP, LOOP, REVERSE}`.
- `DegradeConfig(enabled=false, noiseSigmaM=3.0, biasDriftMps=0.5, reportedAccuracyM=8.0,
  jitterMs=80.0, dropoutPct=2.0, outageMode=STOP_SENDING, autoTunnelOutage=true, preset="Urban canyon")`;
  `OutageMode {STOP_SENDING, FREEZE, DEAD_RECKON}`.
- Presets (DEG-030): see `03-core-algorithms.md`.

## Planning and engine types
- `PlanStop(label: String, position: LatLon)`.
- `RoutePlan(start: PlanStop? = null /* null = current vehicle position */, vias: List<PlanStop>, destination: PlanStop?)`.
- `ProviderStatus(name, enabled, ok, error: String?)`.
- `EngineState` — see `08-engine.md` ENG-040.
- `Place(name, detail, position)`; `label = detail.isBlank() ? name : "$name, $detail"`.
- `SavedPlace(name, position, favorite, timeMs)`; `FileEntry(name, file: File?, builtIn)`.
- `RouteProfile {FASTEST, SHORTEST, AVOID_HIGHWAYS, AVOID_TOLLS}` (labels: Fastest, Shortest, No highways, No tolls).
