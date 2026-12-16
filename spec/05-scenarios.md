# 05 — Scenarios

A scenario is an ordered list of steps; each step has a trigger and an action. Schema:
`schemas/scenario.schema.json`.

```json
{"format":"possim-scenario","version":1,"name":"Tunnel and reroute","description":"…",
 "steps":[{"trigger":{"type":"time","value":0},"action":{"type":"setPosition","lat":"48.1373","lon":"11.5754"}}]}
```

- SCN-001 Action parameters are serialised as strings; blank parameters are omitted. Readers MUST
  accept numbers/booleans and convert them to strings.
- SCN-002 Unknown trigger or action types MUST fail loading with "Step N: unknown …".

## Triggers (`TriggerType`, JSON name = lower-case enum name)

| Type | Value | Fires when (evaluated each tick) | Display |
|---|---|---|---|
| `time` | s | scenario elapsed ≥ value | `mm:ss` |
| `after_previous` | s | elapsed − time the previous step fired (or wait end) ≥ value | `+N s` |
| `progress` | % | a route is active and progress·100 ≥ value | `@ N %` |
| `distance` | m | a route is active and distance ≥ value | `@ N m` |
| `tunnel` | — | the vehicle enters a tunnel (false→true edge) | `@ tunnel` |
| `route_end` | — | route finished, or a route was active earlier in this run and the mode is now STATIC | `@ end` |

- SCN-010 Elapsed time is **simulated** time (advances with the multiplier; frozen while paused).
- SCN-011 Steps are armed strictly in order; several steps MAY fire in the same tick.
- SCN-012 A `wait` action blocks arming of later steps until elapsed ≥ fire time + durationS (default 10);
  `after_previous` after a wait counts from the end of the wait.

## Actions (`ActionType`, 19 types)

| Key | Parameters | Effect |
|---|---|---|
| `setPosition` | lat, lon, heading?, speedKmh?, altitude? | static position, degrader reset |
| `startRoute` | destLat, destLon, viaLat?, viaLon? · or routeFile · or traceFile + timed | route from current position (online) / saved route / imported trace; starts driving |
| `setSpeedMode` | mode (CONSTANT/LIMITS/REALISTIC), kmh? | persisted setting |
| `setSpeed` | kmh? | speed override (absent = clear) |
| `setMultiplier` | value | 0.1–50 |
| `setInterval` | seconds | 0.05–10 |
| `degrade` | preset, durationS? | apply preset; after durationS (sim time) restore previous config |
| `outage` | durationS (10) | forced GNSS outage |
| `deviate` | — | as live action; failure is logged and skipped |
| `wrongWay` | meters (300) | U-turn |
| `stop` | durationS (20) | hold |
| `jump` | meters (500) | jump |
| `drift` | meters (30), durationS (10 hold) | drift |
| `spike` | meters (50) | one-shot spike |
| `wait` | durationS (10) | see SCN-012 |
| `pause` / `resume` | — | pause / resume simulation |
| `stopSimulation` | — | stop driving (static) |
| `mark` | text | event line in the log |

- SCN-020 Each fired step MUST be logged: `Scenario step: <trigger> <action description>`.
- SCN-021 The scenario finishes when all steps fired and no timers are pending. With repeats > 0 it
  restarts (new runner, elapsed 0); otherwise it ends with a toast "Scenario “<name>” finished".
- SCN-022 Running a scenario sets streaming on, configures outputs and (if `recordByDefault`) starts recording.
- SCN-023 Built-in scenarios ship in `assets/scenarios/`: `01_tunnel_and_reroute.json`,
  `02_gnss_stress.json`, `03_wrong_way_and_stops.json`. User scenarios in the scenarios folder
  override built-ins with the same file name.

Acceptance: `ScenarioTest.runnerSequencing`, `jsonRoundTrip`, `builtInScenariosParse`;
`EngineIntegrationTest.scenarioRunsActionsInOrder`.
