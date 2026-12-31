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
chain drawing, action bar per row, profile marker, profile switching, export with
format and range, linking two legs, place linking, name editor via the pencil.

`node tests/calendar_probe.mjs` checks the calendar sheet (state of 24 Dec):
15 state assertions per viewport in three sizes — each place once with total time
and visits, month grid instead of a day
list, selection, the TODAY jump (local date), heat in app green, and no inline
colors on the selected cell.

`node tests/layout_sizes.mjs` walks five viewport sizes and requires that the
content never overflows the document (360/393/412/480/600 px).

`node tests/neo_calendar_load_probe.mjs` checks the calendar on a day with location jumps: visits
and steps per place agree with Home, nothing is rebuilt at rest, the close button stays in reach.

`node tests/feedback_probe.mjs` checks the feedback sheet (state of 24 Dec):
the sheet opens on top of and instead of the settings sheet, the category
dropdown (Bug/Feature/Other) reaches the bridge as the second argument, empty
note hint, Send shows the result line and closes, Cancel keeps the draft.

`node tests/journal_probe.mjs` checks the journal surface against a mocked
bridge at two widths: plus button, choice and recording sheet, media list, delete
confirmation. Camera and microphone need a device.

`node tests/journal_import_probe.mjs` checks attaching existing files: the two
extra menu entries, the target row on an earlier day and the visible capture
time. The system pickers need a device.

`node tests/saved_places_probe.mjs` checks "Places I care about" in Settings:
typed coordinates, last-position fallback, rejected input, list and delete.

`node tests/places_source_probe.mjs` checks that the saved places list shows only
form entries, that names given on day rows stay at the stay, and the old-table
fallback (same Java harness and JDK as below).

`node tests/place_name_unified_probe.mjs` checks that the pencil names or clears
exactly one stay, also with several stays at one spot, that saved places name every
stay in their radius, and the takeover of old names. Its bridge runs the real
`OwnPlaces.java` and `StayNames.java` through `tests/java/PlaceHarness.java`, so it
needs the JDK (`JAVA_HOME` or `PATH`).

`node tests/row_actions_probe.mjs` checks the row action bar at 360 and 393 px:
second line below the text, flush right, 44 px targets, no horizontal overflow.

`node tests/gap_link_probe.mjs` checks the link symbol on "no GPS" rows and the
calls for gap + gap and gap + leg. The merge itself is covered by `LinkTest`.

`node tests/visual_probe.mjs` checks the place cards (lighter than the day card,
text and icon contrast) and that movement lines end 12 px short of the place
markers, at 360, 393 and 320 px, also with the name editor and in linking mode.

`node tests/escaping_probe.mjs` feeds place names with quotes, apostrophes, angle
brackets and entities through rows, linking, the name editor, suggestions, the
calendar day view and the saved places list.

`node tests/neo_station_names_probe.mjs` checks that Home shows the station name of a stay and
that neither Save nor Link stores it.

`node tests/neo_retired_pack_probe.mjs` checks that a package the app deletes while the page is
open leaves the list and the map.

`node tests/neo_station_sources_probe.mjs` checks the licence line per station source in the
settings and transit rows with their line hints in the movement list.
`node tests/escape_catalog_probe.mjs` feeds ids, names and sizes with quotes and
script tags through the package list and the download list.

`node tests/map_probe.mjs` checks the page side of the native map: data, stations and camera
calls over the bridge, the station layers of both styles, the transparent hole, and who gets the touches. MapLibre itself and the
gestures need a device.

`node tests/perf_probe.mjs` counts redraws and map updates on unchanged refreshes
and checks in the source that the day build creates no extra
`Db` objects. `tests/java/TilesTest.java` (run from the repository root) builds
and reads the road index and checks refused package ids.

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
| `tests/java/SegGapTest.java` | the day distance stays correct across bridged radio gaps (1998 m bridged, nothing discarded); a correction of the last gap ends at the last recorded point |
| `tests/java/PlacesSourceTest.java` | listed (manual) versus unlisted (auto) places, old-table fallback, classification of old rows |
| `tests/java/StayNamesTest.java` | a name belongs to one stay: same spot, growing, merged and split rows, delete |
| `tests/java/PlacesTest.java` | place matching from the package catalog (stay duration, points per place) |
| `tests/java/ProfilesTest.java` | movement-mode classification with tuned expectations (drive/cycle/unclear, confidences) |
| `tests/java/neo_TransitTest.java` | rides in one piece, transit and its line hint by common stations, stays without distance, broken sensor frequencies (packaged: run as `de.ggvalueinc.thru.neo_TransitTest`) |
| `tests/java/neo_PlaceTest.java` | the stops of a railway station are one place, the destination and the pace tell the lines, two of them at most, poor fixes in the hall, Munich main station from the packaged lists (packaged: run as `de.ggvalueinc.thru.neo_PlaceTest`) |
| `tests/java/neo_StationNameTest.java` | stays of up to 30 minutes without a name take the name of the closest station, beside a transit ride also instead of a name from the map package (packaged: run as `de.ggvalueinc.thru.neo_StationNameTest`) |
| `tests/java/neo_TimetableCheckTest.java` | when the monthly timetable check is due (packaged: run as `de.ggvalueinc.thru.neo_TimetableCheckTest`) |
| `tests/java/neo_CatalogTest.java` | ids of the catalog; a doubtful one gives none, so that nothing is deleted (packaged: run as `de.ggvalueinc.thru.neo_CatalogTest`) |
| `tests/java/neo_PlaceIndexTest.java` | place names of a large package: reading, the same answers as a full search, outdated and damaged files (packaged: run as `de.ggvalueinc.thru.neo_PlaceIndexTest`) |
| `tests/java/neo_ListAgeTest.java` | which of two station lists is older, from either side (packaged: run as `de.ggvalueinc.thru.neo_ListAgeTest`) |
| `tests/java/FixFilterTest.java` | a resting phone draws no route; walk, drive, network-only ride and stay duration survive the filter |
| `tests/java/neo_LineThinnerTest.java` | the thinned map line keeps its shape within a few metres, its ends and its colors; the line breaks at a gap of more than 3 km and goes on after it, a single stray fix is left out (packaged: run as `de.ggvalueinc.thru.neo_LineThinnerTest`) |
| `tests/java/TrackSmootherTest.java` | the drawn line: no spikes from network fixes, no lag on drives, drawn parts stay put, recorded points unchanged, distance measured along that line |
| `tests/java/JournalTest.java` | journal folders, file names and media matching (packaged: run as `de.ggvalueinc.thru.JournalTest`) |
| `tests/java/JournalImportTest.java` | imported files: names without overwriting, copy, EXIF time and fallbacks, target row, nothing left after a failure (packaged: run as `de.ggvalueinc.thru.JournalImportTest`) |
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
retired with the old `test/` directory.
