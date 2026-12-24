# Tests

## Overview

All probes run without a device in Chromium or on the JVM; the APK gate before
every delivery is the separate emulator walkthrough on the test rig
(working emulator, installation, and a manual pass through the screens).
The bridge contracts between the UI layer and Android live in
`docs/Bridge_Vertraege.md`.

## UI surface (Chromium, no device)

`node tests/ui_test.mjs` loads the real `android/assets/app.html` in Chromium and
replays the 17 Dec day chain against a rebuilt Android bridge (`window.Android`):
chain drawing, yellow stars, profile marker, profile switching, export with
format and range, linking two legs, place linking, adding a favorite.

`node tests/calendar_probe.mjs` checks the calendar sheet (state of 24 Dec):
14 state assertions per viewport in three sizes — month grid instead of a day
list, selection, the TODAY jump (local date), heat in app green, and no inline
colors on the selected cell.

`node tests/layout_sizes.mjs` walks five viewport sizes and requires that the
content never overflows the document (360/393/412/480/600 px).

`node tests/shapes_audit.mjs` compares state colors and shapes against the
design standards; `node tests/gap_row.mjs` checks day rows that contain radio
gaps; `node tests/material_standards.mjs`, `design_settings.mjs`, and
`design_shots.mjs` are design checks and captures of the settings surfaces.
The `probe_*.mjs` scripts (linkbtn, node, parents) are node- and
parent-element helper probes for the linking surface.

Prerequisites for all of these: `npm ci` (or `npm install`) from the repository root,
and a Chromium (set `CHROME_PATH`; the default is the host's Playwright cache).

Important: `ui_test.mjs` pauses the tick timers and closes the first-start map.
Both would otherwise swallow every click — and that is exactly why a tap on the
device can appear to do nothing.

## Java core (JVM)

`Seg`, `Stays`, and `RoadParser` are free of Android dependencies and can be
checked with javac: a stop with coarse location (15 minutes at 120 m accuracy
produce a stay), a drive with six radio gaps (producing one row), and the real
package file (1460 of 1460 roads from `pack_vilsbiburg.json`).
Prerequisite: JDK 17 on the `PATH` (or set `JAVA_HOME`); the tests call
`javac` directly from that toolchain.
