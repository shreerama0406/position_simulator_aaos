# 15 — Open questions and known gaps

| ID | Topic | Status / proposal |
|---|---|---|
| OPEN-001 | Not yet verified on a real AAOS head unit or emulator (MAN-* pending) | Run the manual acceptance table before declaring a release "verified". |
| OPEN-002 | Phone portrait layout | Proposal: map full-screen with the panel as a bottom sheet when width < 840 dp. |
| OPEN-003 | Altitude reference | Altitude comes from a DEM (≈ MSL) and is also reported as WGS84 altitude; no geoid model. Proposal: optional geoid offset setting or EGM96 table. |
| OPEN-004 | Auto-resume after reboot on Android 14+ | Background FGS start rules may require opening the app once; verify per OEM. |
| OPEN-005 | Overlay on AAOS | Many builds block "display over other apps"; notification and web remote are the fallbacks. |
| OPEN-006 | Localisation | UI strings are English and mostly inline; move to string resources for translation. |
| OPEN-007 | Rotary controller | Compose focus works with D-pad events; dedicated AAOS rotary nudging not tuned. |
| OPEN-008 | Route attributes for OSRM | Public OSRM gives no speed limits/road class/tunnels; only typical speeds. |
| OPEN-009 | Long Valhalla routes | trace_attributes chunked at 120 km / 8000 points; very long routes not load-tested. |
| OPEN-010 | Steering-wheel media keys | Dropped from v1.0 (would take over media focus). |
