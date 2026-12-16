# 14 — Implementation plan

Tasks are ordered; each depends on all earlier tasks in its column unless noted. An agent SHOULD
complete one task per change set, with its tests, and keep the build green.

**Definition of Done (every task):** code compiles; listed tests exist and pass; `lintDebug` passes;
no `android.*` import in `core`; public behaviour matches the cited requirement IDs; no TODOs left
for in-scope behaviour.

| # | Task | Spec | Tests | Depends |
|---|---|---|---|---|
| T01 | Gradle project, versions, signing config, ABI splits, ProGuard rules, `.gitignore` | 01 ARC-001…004 | build succeeds | — |
| T02 | `Geo` | 03 GEO-* | TST-001 | T01 |
| T03 | `Route`, `EdgeAttr`, `Maneuver`, `Deviation`, `Route.with` | 02, 03 RTE-* | TST-002 (minus JSON) | T02 |
| T04 | `SpeedModel` | 03 SPD-* | part of TST-003 | T03 |
| T05 | `Simulator`, `VehicleState` | 03 SIM-* | TST-003 | T04 |
| T06 | `Degrader`, `DegradeConfig`, `Fix` | 03 DEG-* | TST-004 | T05 |
| T07 | `TraceParsers`, `Trace`, `RouteJson` | 04 | TST-005, TST-002 JSON | T03 |
| T08 | `Scenario`, `ScenarioRunner`, built-in scenario assets | 05 | TST-006 | T01 |
| T09 | `Http`, `HostRateLimiter` | 06 NET-001…005 | TST-007 limiter/UA | T01 |
| T10 | Geocoders, routers, elevation; record fixtures | 06 NET-010…033 | TST-007, TST-008 | T07, T09 |
| T11 | `Settings`, `SettingsRepository`, `Storage` | 10 STO-*, 12 | via T13/T16 | T07, T08 |
| T12 | `MockLocationOutput`, `Recorder` | 07, 08 ENG-150…152 | via T13 | T06 |
| T13 | `SimController` (loop, publish, commands, scenarios) | 08 | TST-009 | T05–T12 |
| T14 | `CommandDispatcher` | 09 CMD-* | TST-009 | T13 |
| T15 | Manifest, `PosSimApp`, `SimService`, notification, receivers, boot | 10 PLT-*, 09 API-001…003 | TST-009, MAN-006/007 | T14 |
| T16 | `RemoteServer` + web page | 09 API-010…014, WEB-* | TST-009, MAN-005 | T14 |
| T17 | Theme, `Fmt`, components | 11 UI-001…005 | TST-010 | T01 |
| T18 | `MapPane` (MapLibre layers, gestures) | 11 UI-030, 06 NET-040/041 | MAN-008 | T17, T13 |
| T19 | `MainActivity`, status bar, tab layout, picked-point actions | 11 UI-010/020/030 | TST-010 | T18 |
| T20 | Position tab + `PlaceSearch` + places dialog | 11 UI-040/045 | TST-010, MAN-001 | T19 |
| T21 | Route tab (plan, drive, manual, dialogs) | 11 UI-050 | TST-010, MAN-002…004 | T19 |
| T22 | Scenario tab + step editor | 11 UI-060 | TST-010 | T19 |
| T23 | Signal tab + inspector | 11 UI-070 | TST-010 | T19 |
| T24 | Settings screen (8 sections) | 11 UI-080 | TST-010 | T19 |
| T25 | Overlay mini controller | 10 PLT-030 | manual | T15 |
| T26 | Screenshot test, README, release packaging | 13 TST-011, REL-* | REL-001…004 | all |

## Agent working notes

- Implement `core` first and keep it framework-free: it carries most of the logic and is fastest to test.
- Record real service responses once (T10) and test parsers against the fixtures; live tests stay opt-in.
- Chain dependent engine operations inside one command (ARC-023).
- When a requirement cannot be met on a platform version, degrade gracefully (NFR-004) and record an OPEN item.
