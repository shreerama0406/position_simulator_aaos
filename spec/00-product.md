# 00 — Product

## Problem

Navigation and electronic-horizon (eHorizon / ADASIS-style path prediction) apps on Android
Automotive must be tested with realistic vehicle motion, but bench head units do not move. Testers
need to place the vehicle anywhere, drive it along real roads at realistic speeds, and inject GNSS
faults — while the app under test stays in the foreground.

## Users

| Persona | Needs |
|---|---|
| **Bench tester** | Set a position quickly, drive a route, trigger tunnels and reroutes by hand from the head unit or a phone |
| **Developer** (nav / eHorizon) | Repeatable drives, exact control of speed and heading, rich motion data (acceleration, yaw rate, speed limit, road class) |
| **Test-automation engineer** | Scriptable control over ADB/REST, scenario files, logs to compare against the app's map-matched output |

## Goals

- PRD-001 The app MUST inject positions through Android's `LocationManager` so that any app reading
  `LocationManager` (or Play-services fused location built on it) receives them.
- PRD-002 The app MUST NOT require a platform signature, system privileges or root; it MUST be
  installable as a normal APK (like Fake GPS / Lockito).
- PRD-003 The app MUST keep simulating while another app is in the foreground (real head-unit use).
- PRD-004 The app MUST work without any API key; all default online services MUST be keyless, and
  every service URL MUST be configurable (self-hosting).
- PRD-005 The app MUST provide all motion data an unsigned app can provide to eHorizon consumers.
- PRD-006 The app MUST be controllable without its own UI (notification, overlay, web remote, ADB).
- PRD-007 The app SHOULD run on any Android 10+ device; the UI is optimised for landscape head units.

## In scope (feature summary)

1. Position: search, map pick, typed coordinates (decimal/DMS/pasted), heading, speed, altitude,
   favourites and recents. → `11-ui.md`, `08-engine.md`
2. Periodic streaming at 0.05–10 s. → `08-engine.md`
3. Route planning (start, waypoints, destination, profile) and simulated driving with speed models,
   end behaviour, playback controls. → `03`, `06`, `08`
4. Trace replay from GPX/KML/GeoJSON/NMEA/CSV, optionally with original timing. → `04`
5. Manual (free) drive. → `03`
6. Live test actions: deviate, U-turn, stop, tunnel, jump, drift, teleport, reroute via, mark. → `08`
7. GNSS degradation and one-shot faults. → `03`
8. Scenarios (timed/triggered scripts). → `05`
9. Background controls: notification, overlay, boot resume. → `10`
10. Remote control: web page, REST, ADB. → `09`
11. Recording (CSV + GPX). → `08`
12. Settings incl. service URLs, units, defaults. → `12`

## Out of scope / non-goals

- Faking `GnssStatus`, NMEA listener output, `GnssMeasurements`, VHAL properties (speed, gear,
  ignition) or IMU sensors — impossible without platform privileges. The app MUST state this in the UI.
- Turn-by-turn navigation of its own (the simulated route only shows its next maneuver).
- Offline routing engine on device (offline is supported via imported traces and custom tile styles).
- Phone-portrait-optimised layout (see `15-open-questions.md`).

## Constraints

- Platform: Android API 29–35, `minSdk 29`, `targetSdk 34`, `compileSdk 35`. Primary target AAOS 12 (API 31).
- Distribution: sideloaded APK; per-ABI and universal APKs.
- Public services: must respect fair-use policies (identifying User-Agent, rate limits, caching,
  attribution "© OpenStreetMap contributors").
- Every injected fix is marked mock by Android (`Location.isMock() == true`); apps under test must accept it.

## Glossary

| Term | Meaning |
|---|---|
| Fix | One `Location` published to the providers |
| Truth | Simulator ground-truth state before GNSS errors |
| Tick | One iteration of the engine loop (= one output interval) |
| Sim time | Simulated seconds; advances at real time × multiplier while driving |
| Multiplier | Time scale factor for driving (0.1–50; UI offers 0.5, 1, 2, 5, 10) |
| Route | Polyline with cumulative distances, optional attributes, maneuvers, stops, elevation, timestamps |
| Trace | Imported recorded track; becomes a Route |
| Attribute (edge) | Road data valid over a distance range: speed limit, road class, tunnel, bridge, lanes, name |
| Outage | Period without GNSS fixes (tunnel or forced) |
| Session active | Engine streaming, driving, running a scenario, or remote control enabled |
