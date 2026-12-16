# 06 — External services (package `net`)

## HTTP stack (`Http`)

- NET-001 One shared OkHttp client: connect 15 s, read 30 s, call 60 s; 50 MB disk cache in
  `cacheDir/http`.
- NET-002 Every request MUST carry `User-Agent: PosSim/<versionName> (Android Automotive position
  simulator[; <contact>])`, contact from settings.
- NET-003 `HostRateLimiter` MUST space requests per host: hosts containing `nominatim` 1100 ms,
  `opentopodata` 1100 ms, `photon.komoot` 250 ms, `openstreetmap.de` or `project-osrm` 500 ms, others 0.
- NET-004 `get(url)` / `postJson(url, json)` are suspend functions on `Dispatchers.IO`, cancellable;
  non-2xx → `HttpException(code, "HTTP <code>: <first 300 chars of body or message>")`.
- NET-005 MapLibre tile requests MUST use a separate OkHttp client that sets the same User-Agent
  (`HttpRequestUtil.setOkHttpClient`).

## Geocoding (`Geocoder`: `id`, `supportsAutocomplete`, `search(query, near?, lang?)`, `reverse(p, lang?)`)

| ID | Provider | Default base URL | Requests | Parsing |
|---|---|---|---|---|
| NET-010 | Photon (`supportsAutocomplete = true`) | `https://photon.komoot.io` | `/api/?q=&limit=8[&lat=&lon=][&lang=en|de|fr|it]`; `/reverse?lat=&lon=` | GeoJSON features: name = `name` ?: "street housenumber" ?: `city`; detail = street (if ≠ name), "postcode city", `countrycode` ?: `country`, comma-joined |
| NET-011 | Nominatim (`supportsAutocomplete = false`) | `https://nominatim.openstreetmap.org` | `/search?format=jsonv2&limit=8&q=[&accept-language=][&viewbox=lon−0.5,lat+0.5,lon+0.5,lat−0.5]`; `/reverse?format=jsonv2&lat=&lon=` | `lat`/`lon` strings; name = `name` ?: first part of `display_name`; detail = rest |

- NET-012 Nominatim MUST NOT be queried while typing (search on submit only); Photon MAY be queried
  400 ms after the last keystroke for queries ≥ 3 characters.
- NET-013 Text that parses as coordinates (GEO-009) MUST be offered directly without a network call.

## Routing (`Router.route(points, profile, lang?, startHeading?)`)

- NET-020 **Valhalla** (default, `https://valhalla1.openstreetmap.de`): `POST /route` with
  `locations` (all `type:"break"`; first gets `heading` and `heading_tolerance: 60` when a start
  heading is known), `costing:"auto"`, `costing_options.auto`: SHORTEST → `shortest:true`,
  AVOID_HIGHWAYS → `use_highways:0.0`, AVOID_TOLLS → `use_tolls:0.0`;
  `directions_options {units:"kilometers", language}`.
  Parse: concatenate leg shapes (polyline6, drop the first point of later legs); maneuvers at
  `begin_shape_index` cumulative distance (+leg offset), `instruction`, `type`, `bearing_before/after`;
  `stopDistances` = leg boundaries except the last; `durationS = trip.summary.time`.
- NET-021 Valhalla attributes: `POST /trace_attributes` with `encoded_polyline` (polyline6),
  `shape_match:"edge_walk"`, `costing:"auto"`, filter include `edge.speed_limit, edge.road_class,
  edge.tunnel, edge.bridge, edge.begin_shape_index, edge.end_shape_index, edge.speed, edge.names,
  edge.lane_count, edge.length, shape`. Send in chunks ≤ 120 km and ≤ 8000 points. On HTTP error
  retry the chunk with `shape_match:"map_snap"`. Edge ranges are computed on the response `shape`
  and scaled to the chunk's own length, offset by the chunk start. `speed_limit` outside 1..200 → null.
  Attribute failure MUST NOT fail routing (route without attrs).
- NET-022 **OSRM** (`https://router.project-osrm.org`): `GET /route/v1/driving/{lon,lat;…}?overview=full
  &geometries=polyline6&steps=true&annotations=distance,speed` + `&exclude=motorway|toll` for the avoid
  profiles + `&bearings=<h>,60;;…` when a start heading is known. `code != "Ok"` → error.
  Attrs from per-segment `distance`/`speed` annotations as `typicalSpeedKmh = speed·3.6·1.1`, merging
  consecutive equal speeds. Maneuver text = "Type modifier onto name". The public OSRM demo does not
  support `annotations=maxspeed` (verified).

## Elevation (`ElevationProvider.elevations(points)`)

- NET-030 Open-Meteo: `GET https://api.open-meteo.com/v1/elevation?latitude=a,b&longitude=a,b`
  (≤ 100 points per request) → `elevation[]`.
- NET-031 OpenTopoData: `GET https://api.opentopodata.org/v1/srtm90m?locations=lat,lon|…`
  (≤ 100 per request) → `results[].elevation`.
- NET-032 `profileFor(route, maxSamples=400)`: sample every max(50 m, L/400) plus the end; drop nulls.
- NET-033 Elevation failure MUST NOT fail routing; show "Elevation unavailable: …".

## Map tiles

- NET-040 Styles: OpenFreeMap dark `https://tiles.openfreemap.org/styles/dark` (default), liberty
  `…/styles/liberty`, OSM raster inline style (`https://tile.openstreetmap.org/{z}/{x}/{y}.png`, glyphs
  from OpenFreeMap), or custom (https/file URL or inline JSON).
- NET-041 Attribution "© OpenStreetMap contributors" (+ "· OpenFreeMap · OpenMapTiles" for
  OpenFreeMap) MUST always be visible on the map.

Acceptance: `ProvidersTest` (fixture parsing for all providers, MockWebServer end-to-end Valhalla with
User-Agent, shortest flag and heading; rate limiter ≥ 400 ms for 3 requests at 200 ms; elevation
profile), `LiveServicesTest` (opt-in, real servers).
