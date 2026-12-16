# 01 — Architecture

## Technology stack (normative versions for v1.0.0)

| Concern | Choice |
|---|---|
| Language | Kotlin 2.0.21, JVM target 17 |
| Build | Gradle 8.14.3 (wrapper), Android Gradle Plugin 8.7.3, Kotlin Compose compiler plugin |
| UI | Jetpack Compose (BOM 2024.12.01), Material 3, material-icons-extended, activity-compose 1.9.3 |
| Lifecycle | androidx.lifecycle runtime-compose / service 2.8.7, core-ktx 1.15.0 |
| Concurrency | kotlinx-coroutines-android 1.9.0 |
| HTTP | OkHttp 4.12.0 |
| Map | MapLibre Native Android `org.maplibre.gl:android-sdk:11.13.5` |
| Embedded HTTP server | NanoHTTPD 2.3.1 |
| JSON | `org.json` (platform); tests add `org.json:json` |
| Tests | JUnit 4, MockWebServer, Robolectric 4.14.1 (API 31), Compose ui-test |

- ARC-001 Package name / applicationId MUST be `com.possim.sim` (debug build: suffix `.debug`).
- ARC-002 Release builds MUST use R8 minification and resource shrinking, with keep rules for
  `org.maplibre.**` and `fi.iki.elonen.**`.
- ARC-003 Release signing MUST read `keystore/keystore.properties` (`storeFile`, `storePassword`,
  `keyAlias`, `keyPassword`); without it the release APK is unsigned. Keystore files MUST be git-ignored.
- ARC-004 ABI splits MUST produce `arm64-v8a`, `x86_64`, `armeabi-v7a` and a universal APK.

## Module layout (single Gradle module `:app`)

```text
com.possim.sim
├── core/      Pure Kotlin. NO android.* imports (org.json and javax.xml allowed). JVM-unit-testable.
│   Geo, Route (+EdgeAttr, Maneuver, Deviation, Route.with), RouteJson, SpeedModel, Simulator,
│   Degradation (Degrader, DegradeConfig, Fix), TraceParsers, Scenario (+Runner)
├── net/       Http (OkHttp + rate limiter), Providers (Geocoder, Router, ElevationProvider impls)
├── data/      Settings (+SettingsRepository), Storage (files, places)
├── engine/    SimController, MockLocationOutput, Recorder, CommandDispatcher
├── service/   SimService, OverlayController, CommandReceiver, BootReceiver
├── remote/    RemoteServer (+ assets/web/index.html)
├── ui/        MainActivity, Theme/Fmt, Components, MapPane, Position/Route/Scenario/Signal panels, Settings
└── PosSimApp  Application: composition root
```

- ARC-010 `core` MUST NOT depend on any other package. `net` depends on `core`. `engine` depends on
  `core`, `net`, `data`. `service`, `remote`, `ui` depend on `engine` and below. No cycles.
- ARC-011 `PosSimApp` MUST construct, in order: `SettingsRepository`, `Storage`, `Http`,
  map renderer init (`initMapRenderer()`, overridable for tests), notification channel,
  `SimController`, `CommandDispatcher`, then set `controller.onSessionActiveChanged`
  to start `SimService` when a session becomes active.
- ARC-012 There is exactly one `SimController` per process (owned by `PosSimApp`).

## Threading model

- ARC-020 All simulation state MUST be mutated on one single-threaded coroutine dispatcher
  (`Dispatchers.Default.limitedParallelism(1)`), the *engine thread*.
- ARC-021 Public controller methods MUST be callable from any thread; they enqueue work on the
  engine thread (`post {}`) and return immediately.
- ARC-022 Network/disk work MUST run on `Dispatchers.IO` and resume on the engine thread.
- ARC-023 Commands that must be chained atomically (calculate-then-start, load-then-start) MUST be
  single commands with an `autoStart` flag, because separately posted commands may interleave
  across suspension points.
- ARC-024 UI observes `StateFlow<EngineState>` and `StateFlow<Settings>`; it never mutates engine
  state directly.

## Data flow

```text
UI / Notification / Overlay / REST / ADB
          │ commands
          ▼
   CommandDispatcher ──► SimController (engine thread)
                             │ tick every interval
                             ├─ Simulator.step(dtSim)  → VehicleState (truth)
                             ├─ ScenarioRunner.tick    → actions
                             ├─ Degrader.process       → Fix? (null = no fix)
                             ├─ MockLocationOutput.push(Fix, extras) → LocationManager test providers
                             ├─ Recorder.fix/event     → logs/*.csv, *.gpx
                             ├─ VEHICLE_STATE broadcast (optional)
                             └─ emit EngineState       → UI, notification, overlay, REST
```
