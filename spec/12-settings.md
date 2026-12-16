# 12 — Settings

- SET-001 `Settings` is an immutable data class exposed by `SettingsRepository` as `StateFlow`;
  `update(transform)` is synchronized and persists only when the value changed.
- SET-002 Persisted in SharedPreferences `possim_settings`; doubles stored as strings, enums by name;
  unknown enum names fall back to defaults.
- SET-003 A random 10-character token (alphabet `abcdefghjkmnpqrstuvwxyz23456789`, SecureRandom) is
  generated on first start.

| Key | Type | Default | Effect |
|---|---|---|---|
| providerGps / providerFused / providerNetwork | Boolean | true / true / true | OUT-001 |
| extrasEnabled | Boolean | true | OUT-020 |
| keepStreamingIdle | Boolean | true | keep streaming after a drive ends/stops |
| intervalS | Double | 1.0 | output interval 0.05–10 |
| laneOffsetM | Double | 0.0 | SIM-010 (positive = right) |
| restoreRealOnStop | Boolean | true | remove test providers when idle |
| overlayEnabled | Boolean | false | PLT-030 |
| autoResume | Boolean | true | PLT-040 |
| remoteEnabled | Boolean | false | API-010 |
| remotePort | Int | 8765 | |
| remoteToken | String | generated | API-011 |
| vehicleBroadcast | Boolean | false | OUT-030 |
| vehicleBroadcastPackage | String | "" | |
| tileSource | OPENFREEMAP_DARK, OPENFREEMAP_LIBERTY, OSM_RASTER, CUSTOM | OPENFREEMAP_DARK | NET-040 |
| customStyleUrl | String | "" | |
| geocoder | PHOTON, NOMINATIM | PHOTON | |
| photonUrl / nominatimUrl | String | public defaults | blank → default |
| router | VALHALLA, OSRM | VALHALLA | |
| valhallaUrl / osrmUrl | String | public defaults | blank → default |
| elevation | OPEN_METEO, OPENTOPODATA, OFF | OPEN_METEO | |
| userAgentContact | String | "" | NET-002 |
| biasSearchNearVehicle | Boolean | true | pass vehicle position to geocoders |
| units | METRIC, IMPERIAL | METRIC | UI-005 |
| recordByDefault | Boolean | false | auto-record drives and scenarios |
| routeProfile | RouteProfile | FASTEST | |
| speedMode | SpeedMode | LIMITS | |
| constantKmh | Double | 50 | |
| limitFactorPct | Double | 100 | |
| endBehavior | EndBehavior | STOP | |
| waypointDwellS | Double | 30 | |
| degrade.* (`dg.enabled, dg.noise, dg.bias, dg.acc, dg.jitter, dg.dropout, dg.outage, dg.tunnel, dg.preset`) | DegradeConfig | see DOM | |
| lastLat / lastLon / lastAlt / lastBearing | Double | 48.137154 / 11.576124 / 520 / 0 | session restore |
| lastSessionActive | Boolean | false | = producing; PLT-040 |
