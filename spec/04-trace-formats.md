# 04 — Trace import and route files

## Dispatcher

- TRC-001 `TraceParsers.parse(fileName, bytes): Trace` selects the parser by extension:
  `gpx`; `kml`; `geojson`/`json`; `nmea`/`nma`/`log`; `csv`/`txt` (NMEA if text starts with `$`);
  otherwise sniff the first 512 chars (`<gpx`, `<kml`, `{`, `$`, else CSV). A leading UTF-8 BOM is ignored.
- TRC-002 Fewer than 2 points → `TraceParseException("No usable track points in <file>")`.
- TRC-003 `Trace(name, points: List<TracePoint(position, timeMs?, altitudeM?, speedMps?)>, format)`.
  `hasTiming` = ≥ 2 points, all timed, non-decreasing, last > first.
  `toRoute()` builds a `Route` with timestamps when timed and an elevation profile from point altitudes.
- TRC-004 Time parsing: ISO-8601 `Instant`, then `OffsetDateTime`, then a number (> 1e11 → ms, else s).
- TRC-005 XML parsing MUST disable DOCTYPE declarations (XXE protection), namespace-unaware.

## Formats

| ID | Format | Rules |
|---|---|---|
| TRC-010 | GPX | Use the first of `trkpt`, `rtept`, `wpt` that yields ≥ 2 points; read `lat`/`lon` attributes, `ele`, `time`, `speed`. Name = first `<name>` else file name. |
| TRC-011 | KML | Prefer `gx:Track` (`gx:coord` "lon lat alt" paired by index with `when`); else all `LineString/coordinates` tuples "lon,lat[,alt]"; else any `coordinates`. |
| TRC-012 | GeoJSON | FeatureCollection / Feature / bare geometry; LineString, MultiLineString, Point; times from `properties.coordTimes` or `properties.times`. |
| TRC-013 | NMEA 0183 | Lines may have leading junk before `$`. Verify checksum when present (XOR between `$` and `*`). `GGA` field 9 = altitude (remembered). `RMC` with status `A`: lat/lon from ddmm.mmmm + hemisphere, speed knots × 0.514444, date ddmmyy + time hhmmss.ss → UTC ms (carry last date when missing). Others ignored. |
| TRC-014 | CSV | Separator: `;` if more `;` than `,` in the first line, tab if present, else `,`. Header detected if any cell has a letter. Columns (case-insensitive): lat ∈ {lat, latitude, truth_lat, sent_lat}, lon ∈ {lon, lng, long, longitude, truth_lon, sent_lon}, time ∈ {time, timestamp, utc, datetime, wall_time_ms, time_ms}, alt ∈ {alt, altitude, ele, elevation}, speed ∈ {speed, speed_mps}. Without header: lat, lon, time, alt. Lines starting with `#` ignored. PosSim's own log CSV MUST be importable. |

Acceptance: `TraceParsersTest` (8 cases incl. bad-checksum and no-fix NMEA lines skipped).

## PosSim route file (lossless)

- TRC-020 `RouteJson.toJson/fromJson` — schema `schemas/route.schema.json`:
  `format="possim-route"`, `version=1`, `name`, `source`, `durationS?`, `polyline6`, `stops[]`,
  `attrs[] {s,e,limit?,class?,tunnel?,bridge?,speed?,lanes?,name?}`,
  `maneuvers[] {d,text,type,bb?,ba?}`, `elev[] [[d,alt],…]`.
- TRC-021 `fromJson` MUST reject other `format` values. Round trip MUST preserve length (±0.5 m),
  attributes, maneuvers, stops, elevation, duration (`RouteTest.routeJsonRoundTrip`).
- TRC-022 Saved planned routes MAY also be exported as GPX 1.1 (`TraceParsers.toGpx`), creator "PosSim".
