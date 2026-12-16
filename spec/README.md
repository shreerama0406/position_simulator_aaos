---
spec: possim
version: 1.0.0
status: baseline
audience: [human-engineers, ai-coding-agents]
---

# PosSim specification

This folder specifies **PosSim**, a vehicle position simulator for Android Automotive (AAOS) and
Android, completely enough to rebuild it from scratch. It is the source of truth: code follows the
spec, and a change of behaviour starts with a change here.

## How to use this spec (agents and humans)

1. Read `00-product.md` (what and why) and `01-architecture.md` (how it is cut) first.
2. Implement in the order of `14-implementation-plan.md`. Each task lists the spec files and
   requirement IDs it covers and its Definition of Done.
3. Before closing a task, every requirement it covers must have a passing test named in
   `13-quality.md` or a checked manual acceptance step.
4. Do not invent behaviour. Where this spec is silent, pick the simplest option, record it as an
   `OPEN-xxx` item in `15-open-questions.md`, and continue.

## Conventions

- **Requirement IDs**: `<AREA>-<NNN>` (e.g. `SIM-012`). IDs are stable; retired IDs are never reused.
- **Keywords** (RFC 2119): MUST, MUST NOT, SHOULD, MAY.
- **Acceptance criteria**: `Given / When / Then`, each testable.
- **Units**: SI unless stated (m, s, m/s, m/s², degrees). Bearings are degrees clockwise from true
  north in [0, 360). Speeds shown to users are km/h or mph per the units setting.
- **Coordinates**: WGS84 decimal degrees, latitude first in prose and APIs (`lat, lon`), longitude
  first only inside GeoJSON and encoded-polyline libraries that require it.
- **Code identifiers** in `backticks` are normative names (classes, keys, commands, files).
- Machine-readable contracts live in `schemas/` (JSON Schema 2020-12).

## Files

| File | Content | Area prefixes |
|---|---|---|
| `00-product.md` | Vision, users, scope, constraints, glossary | PRD |
| `01-architecture.md` | Stack, modules, threading, data flow | ARC |
| `02-domain-model.md` | Core data types and invariants | DOM |
| `03-core-algorithms.md` | Geodesy, route, speed model, simulator, GNSS degradation | GEO, RTE, SPD, SIM, DEG |
| `04-trace-formats.md` | GPX, KML, GeoJSON, NMEA, CSV import; route file | TRC |
| `05-scenarios.md` | Scenario file format and runner semantics | SCN |
| `06-external-services.md` | HTTP stack, geocoding, routing, elevation | NET |
| `07-location-output.md` | Mock providers, `Location` mapping, extras, vehicle broadcast | OUT |
| `08-engine.md` | Simulation controller, state, lifecycle | ENG |
| `09-control-interfaces.md` | Command catalogue, ADB, REST, web remote | CMD, API, WEB |
| `10-android-platform.md` | Manifest, service, notification, overlay, boot, storage | PLT, STO |
| `11-ui.md` | Screens, components, interactions | UI |
| `12-settings.md` | Every setting, default and effect | SET |
| `13-quality.md` | Non-functional requirements, test catalogue, release | NFR, TST, REL |
| `14-implementation-plan.md` | Ordered tasks with dependencies and DoD | — |
| `15-open-questions.md` | Known gaps and decisions to revisit | OPEN |
| `schemas/*.json` | Scenario, route file, REST state, command request | — |

Visual reference: HMI mockups (canvas) and `docs/screenshots/*.png` in this repository.
