# 10 — Android platform integration

## Manifest (PLT-001)

- Features (all `required=false`): `android.hardware.type.automotive`, `android.hardware.location.gps`,
  `android.hardware.touchscreen`.
- Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_MOCK_LOCATION`, `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`,
  `SYSTEM_ALERT_WINDOW`, `WAKE_LOCK`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.
  `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` merged from libraries MUST be removed
  (`tools:node="remove"`): the app does not read location.
- Application: `allowBackup=false`, `usesCleartextTraffic=true` (self-hosted http services), dark
  window theme `#0E1116`.
- `MainActivity`: launcher, `singleTask`, resizeable, handles orientation/size/density/uiMode/
  keyboard config changes itself, `adjustResize`.
- `SimService`: `foregroundServiceType="specialUse"` with property
  `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE`, exported, permission `DUMP`, action filter
  `com.possim.sim.COMMAND`.
- `CommandReceiver` (exported, `DUMP`), `BootReceiver` (BOOT_COMPLETED, USER_UNLOCKED, MY_PACKAGE_REPLACED).

## Foreground service (`SimService`, LifecycleService)

- PLT-010 `startForeground` with type SPECIAL_USE on API 34+, type 0 below (avoids manifest-type
  checks on API 29–33).
- PLT-011 Started by `PosSimApp` when the session becomes active (from a foreground context) and by
  receivers; `start()` catches background-start refusals and returns false.
- PLT-012 Holds a partial wake lock (`PosSim:engine`, ≤ 1 h, re-acquired) while the session is active.
- PLT-013 Stops itself (removing the notification) when the session is inactive and remote control is off.
- PLT-014 Hosts the REST server (API-014) and the overlay (PLT-030).
- PLT-015 Intents: `STOP_ALL` (shutdown, disable remote, stop), `TOGGLE_PAUSE`, `STOP_DRIVE`,
  `TUNNEL` (20 s), `COMMAND` (API-003), `RESUME_SESSION`. Returns `START_STICKY`.

## Notification (PLT-020)

- Channel `status`, importance LOW, no badge, silent, ongoing, only-alert-once, category SERVICE,
  immediate FGS behaviour, small icon `ic_notification`, tap opens `MainActivity`.
- Text: driving → "Driving|Paused · N % · speed · route name"; manual → "Manual drive · speed";
  streaming → "Streaming <lat, lon> every <interval>"; remote only → "Remote control ready on port P";
  else "Idle"; + " · Scenario: <name>".
- Actions: while driving Pause/Resume, Stop, Tunnel 20 s; otherwise "Stop & restore GPS".
- Updates throttled: at most 1/s and identical text at most every 15 s.

## Overlay mini controller (PLT-030)

- Only when `overlayEnabled` AND `Settings.canDrawOverlays`; `TYPE_APPLICATION_OVERLAY`, not focusable,
  plain Views (no Compose), dark rounded bar initially at (480 dp, 16 dp).
- Content: status label ("● <speed> ×<mult>" driving, "● Static" streaming, "○ Idle"), Pause/Play
  (disabled when static), Stop, −×, +× (steps 0.5/1/2/5/10), Deviate, Tunnel, Jump (warning style),
  Open (launches the activity), — (collapse).
- Collapsed: 64 dp round bubble showing speed (or "P" when static); tap expands. Drag via the status
  label or the bubble. Removed when disabled or the service stops.

## Boot / resume (PLT-040)

- On BOOT_COMPLETED, USER_UNLOCKED or MY_PACKAGE_REPLACED: if `autoResume` and `lastSessionActive`
  → `resumeLastSession()` and start the service; else if `remoteEnabled` → start the service.

## Storage (`Storage`)

- STO-001 User-visible folders under `getExternalFilesDir(null)` (fallback `filesDir`):
  `import/`, `routes/`, `scenarios/`, `logs/` (no storage permission needed; adb push/pull).
- STO-002 Places in `filesDir/places.json`: favourites unlimited, recents ≤ 20 (deduplicated by
  5-decimal position), newest first. Writes are atomic (temp file + rename).
- STO-003 Imports: extensions `gpx, kml, geojson, json, nmea, nma, log, csv, txt`, newest first.
- STO-004 Routes: `routes/<safeName>.json` (RouteJson). `safeName` = trim, `[^A-Za-z0-9 ._-]`→`_`,
  space→`_`, ≤ 60 chars, "unnamed" if empty.
- STO-005 Scenarios: user files first, then built-ins from assets not shadowed by a user file.
  `loadScenario(name)` matches file name or display name, case-insensitive.
- STO-010 Upload: file name sanitised to `[A-Za-z0-9._-]`; `.json` containing `possim-scenario`
  (first 400 bytes) → scenarios/, `possim-route` → routes/, everything else → import/;
  unsupported extensions rejected.
- STO-020 Settings in SharedPreferences `possim_settings` (see `12-settings.md`).
