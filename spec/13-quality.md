# 13 — Quality: non-functional requirements, tests, release

## Non-functional requirements

| ID | Requirement |
|---|---|
| NFR-001 | Output timing: the interval between published fixes MUST be within ±50 ms of the configured interval (plus configured jitter) on an idle device. |
| NFR-002 | Engine loop work per tick MUST stay < 10 ms for routes ≤ 10 000 points at 20 Hz. |
| NFR-003 | Physics MUST integrate in substeps ≤ 0.1 s regardless of interval × multiplier. |
| NFR-004 | No crash on: network failure, malformed files, missing permissions, revoked mock permission, overlay denied, port in use. Errors are shown as messages/status. |
| NFR-005 | The app MUST keep producing fixes with its activity in the background or destroyed (foreground service). |
| NFR-006 | No API keys, no analytics, no data leaves the device except requests to the configured map/search/routing/elevation services. |
| NFR-007 | Remote API requires a token; ADB entry points require `DUMP`. |
| NFR-008 | Public-service etiquette: User-Agent, rate limits (NET-003), HTTP cache, attribution. |
| NFR-009 | Lint MUST pass with `abortOnError` (disabled checks: MissingTranslation, GradleDependency, NewerVersionAvailable, AndroidGradlePluginVersion). |
| NFR-010 | Accessibility: content descriptions on icon-only controls, ≥ 44 dp targets, text contrast ≥ 4.5:1 on the dark theme. |

## Test catalogue (all MUST pass; `./gradlew testDebugUnitTest`)

| ID | Test class | Covers |
|---|---|---|
| TST-001 | `core.GeoTest` (7) | GEO-001…009 |
| TST-002 | `core.RouteTest` (10) | RTE-*, DOM-020…022, TRC-020/021 |
| TST-003 | `core.SimulatorTest` (13) | SIM-*, SPD-* |
| TST-004 | `core.DegraderTest` (6) | DEG-* |
| TST-005 | `core.TraceParsersTest` (8) | TRC-001…014 |
| TST-006 | `core.ScenarioTest` (3) | SCN-* incl. built-in files parse |
| TST-007 | `net.ProvidersTest` (7) | NET-* with recorded fixtures in `src/test/resources/fixtures/` |
| TST-008 | `net.LiveServicesTest` (5, opt-in `-Dpossim.live=true`) | real public services |
| TST-009 | `engine.EngineIntegrationTest` (6, Robolectric API 31) | ENG-*, OUT-010/011/020, CMD-*, API-011/012, shutdown |
| TST-010 | `ui.UiSmokeTest` (6, Robolectric + Compose) | every panel and settings section composes and reacts |
| TST-011 | `ui.ScreenshotTest` (5, opt-in `-Dpossim.screenshots=<dir>`, native graphics) | renders screens to PNG |

Test infrastructure rules:
- Robolectric tests use `@Config(sdk=[31])`; UI tests use a `TestApp` overriding `initMapRenderer()`
  (MapLibre native code cannot load on the JVM).
- Robolectric does not deliver `LocationManager` test-provider fixes to listeners; integration tests
  assert the `Location` objects via `MockLocationOutput.onPublished`.
- The engine clock is injected (`System.nanoTime()/1e6`) because Robolectric pauses `SystemClock`.
- Gradle forwards `possim.live`, `possim.screenshots` and `robolectric.repo`
  (→ `robolectric.dependency.repo.url`) to the test JVM.

## Manual acceptance on a device (REL gate)

| ID | Step | Expected |
|---|---|---|
| MAN-001 | Install, `appops … mock_location allow`, set a position, stream 1 s | A location-reading app shows the position, updating every second |
| MAN-002 | Calculate a route, start drive ×1, open the nav app | Nav app follows the vehicle along the road at the road's limit; service notification visible |
| MAN-003 | Trigger Deviate during the drive | Nav app reroutes |
| MAN-004 | Tunnel 20 s | No fixes for 20 s, then resumes ahead |
| MAN-005 | Enable remote, open the URL on a phone | Page shows live state; buttons act |
| MAN-006 | ADB `setPosition` broadcast with the app closed | Position applied (or warning with the service alternative) |
| MAN-007 | Reboot with autoResume | Streaming resumes at the last position |
| MAN-008 | Map renders tiles, markers, route, vehicle; attribution visible | |

## Release (REL)

- REL-001 `./gradlew lintDebug testDebugUnitTest assembleRelease` succeeds.
- REL-002 Artifacts: `PosSim-<ver>-{universal,arm64-v8a,x86_64,armeabi-v7a}.apk` + `SHA256SUMS.txt`;
  signed with APK Signature Scheme v2; `apksigner verify` passes.
- REL-003 `aapt2 dump badging` shows only the PLT-001 permissions (no fine/coarse location).
- REL-004 versionCode = major·10000 + minor·100 + patch (1.0.0 → 10000).
