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

`node tests/feedback_probe.mjs` checks the feedback sheet (state of 24 Dec):
the sheet opens on top of and instead of the settings sheet, the category
dropdown (Bug/Feature/Other) reaches the bridge as the second argument, empty
note hint, Send shows the result line and closes, Cancel keeps the draft.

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

| Probe | Covers |
|---|---|
| `tests/java/LinkTest.java` | `StopLinks.apply` and `LegLinks.apply` merging at the computer (packaged: run as `de.ggvalueinc.thru.LinkTest`) |
| `tests/java/SegGapTest.java` | the day distance stays correct across bridged radio gaps (1998 m bridged, nothing discarded) |
| `tests/java/PlacesTest.java` | place matching from the package catalog (stay duration, points per place) |
| `tests/java/ProfilesTest.java` | movement-mode classification with tuned expectations (drive/cycle/unclear, confidences) |
| `tests/java/LogInitTest.java` | `Log.init` writes into the app files dir (packaged; uses the android stubs) |

Compile and run pattern (all of them):

```
javac --release 8 -sourcepath android/src:tests/java/jvm-stubs -d /tmp/tt tests/java/<Test>.java
java -cp /tmp/tt <Test>       # packaged probes: java -cp /tmp/tt de.ggvalueinc.thru.<Test>
```

Prerequisite: JDK 17 on the `PATH` (or set `JAVA_HOME`); the tests call
`javac` directly from that toolchain. The small android
stubs under `tests/java/jvm-stubs/` stand in for the framework so the pure
classes compile on any checkout. Legacy expectations that have drifted were
retired with the old `test/` directory; `LinkTest` also verifies the real
package file (1460 roads from `pack_vilsbiburg.json`).
