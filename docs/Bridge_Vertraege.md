# Bridge contracts: UI layer ↔ Android (state of 24 Dec 2026, before the first move step)

This document records which bridge calls the web UI uses, what they return, and what they do on errors. It is the foundation for the step-by-step decomposition (recorded in the agent session on 24 December): every move of Java code must keep these names and return shapes unchanged; what gets verified is not the text but the JSON shape and the error states.

## Ground rules for moving code

The UI reaches Android exclusively through the object `window.Android`, which `app.html` pulls from a static constant `A`. The bridge is `Bridge.java` with 66 annotated methods; the annotation appears in two spellings (`@JavascriptInterface` and `@android.webkit.JavascriptInterface`) — both work, but a move must not lose a single annotation, otherwise the method becomes invisible to JavaScript. The UI queries results synchronously and polls afterwards; the only genuine push from Java toward the UI covers the resume case (`window.__onResume`, called from `MainActivity` when the activity resumes). Existing names and JSON responses stay unchanged (standing direction, 24 Dec); input is validated at the bridge boundary, and errors must not come back silently disguised as success.

The UI's central access loader is the helper `read(fn, arg)` in `app.html`: it calls `A[fn]()`, parses the answer as JSON, and replaces a failure with the fixed error object carrying `date: "—"`, the method name in the `error` field, and empty lists — sample data is deliberately no longer substituted; the message appears on screen. Direct calls without the parser (such as `A.note`, `A.setStayName`, `A.prepareTiles`) expect plain text states (`"ok"`, `"bad"`, `"noserver"`).

## Push channel and tickers

Two things are pushed from Java, both in `MainActivity`: `window.__onResume&&window.__onResume()` (two call sites, on resume) and `window.__refresh&&window.__refresh()` when old packages were deleted or the place names of a large one became available (`Packs.setListener`). Everything else is polling from the UI: catalog and download state (`refreshCatalog` kicks off, `downloadState` is polled), sync progress (`syncHealthDays` starts asynchronously, `syncProgress` returns `{done, total, message}` with `done:-1` as the completion signal), tile index building (`prepareTiles` kicks off, `tilesState` reports `building:<id>` or `idle`). Whoever moves a domain must carry these status fields along — a new class writing into the old fields would leave the polling looking at nothing.

## The bridge by domain

The groups are the intended target responsibilities (direction of 24 Dec). "Caller" describes how the UI uses the method today; "—" means: no current call site in `app.html` (cleanup candidates later; still carried through a move unchanged).

### Recording and permissions (13)

| Caller | Method | Return |
|---|---|---|
| direct | `start()`, `stop()` | `"ok"` or `"failed: <ExceptionType>"` / `"failed"` |
| direct | `running()` | `boolean` |
| direct | `setupState()` | state JSON from `Setup` (permissions, setup finished) |
| direct | `setupDone()`, `setupReset()` | void |
| direct | `askCore()` | void (asks for notifications, location, motion) |
| direct | `openBackground()`, `openAutostart()` | void (opens system pages) |
| direct | `openSettings()` | `"ok"` or `"noactivity"` |
| direct | `openUrl(url)` | void (opens the system browser; Support/Ko-Fi, Flo 24.12.) |
| direct | `sendFeedback(text, cat)` | `"sent"`, `"queued"` (local queue, retry on next start/send) or `"too-long"`; note travels to `https://valueinc.de/feedback` with only the note kind (`cat` = `bug`/`feature`/`other`, anything else posts as `other`), version and time, no identity |
| direct | `setListTop(top)` | `void`; the layer reports whether every inner sheet sits at its top edge — Java lets the pull-to-sync gesture through only while `true` (pull refresh, 0.28.4). |
| direct | `home()` | `{lat, lon}` rounded to 5 places, or `{}` without an anchor point |
| direct | `note(msg)` | void (log line from the UI) |
| direct | `diag()` | diagnostics text, one line each |

### Day view and timeline (10)

| Caller | Method | Return |
|---|---|---|
| `read('day')` | `day(date)` | day chain JSON (chain with stops/legs/segments; `kind` `station` marks a stop of up to 30 minutes named after a station, a name for display that is never stored; totals, `stepsState`, `path`, `stations`: `[lat, lon, name]` for both ends of every ride shown as transit, each station once, all stops of a railway station being one under its name); an unparseable date falls back to `today()`, parseable but fabricated dates ROLL (lenient calendar: `2001-02-31` yields `2001-03-03`, no error object — emulator proof 24 Dec); parse errors show the error object |
| `read('monthSummary')` | `monthSummary(ym)` | `{ym, days:[{d, km, n}], km, active}`; `{}` without data — basis of the calendar heat map; cached per day until its points, a change by the user, the station lists or the installed packages differ |
| direct | `today()` | like `day` for today |
| — | `days()` | array of historical day dates (caller went away with the 24 Dec calendar rework) |
| — | `pointCount()` | `int` |
| direct | `lastPoint()` | `{lat, lon, ts}` or `{}` (anchor for "Add here") |
| direct | `setMode(start, end, mode)` | `"ok"` or `"badrange"` (`"auto"` reverts the correction); a correction ends at the last recorded point of the day, so one of the last gap never reaches what is recorded later |
| — | `autoMode(start, end)` | detected mode as text; `"error: <text>"` |
| — | `clear()` | void |
| — | `dayLabels(year, month, day)` | `{start: verdict}` or `{}` (day markers) |

### Health Connect (5)

| Caller | Method | Return |
|---|---|---|
| direct in the sync tick | `stepsState()` | `"ok"`, `"denied"`, `"unavailable"` or `"error"` |
| direct | `syncHealthDays()` | notice text (`"Pulling N day(s)…"`, `"No days with data yet."`, grant notice); starts the catch-up loop asynchronously |
| polled | `syncProgress()` | `{done, total, message}`; `done:-1` = finished |
| direct | `clearSyncMessage()` | void |
| direct | `requestSteps()` | `"ok"`, `"noactivity"`, `"unavailable"` or `"missing"` (grant surface absent) |

### Places and links (11)

| Caller | Method | Return |
|---|---|---|
| direct | `suggest(lat, lon)` | suggestion array, own names plus package places within a 300 m radius, sorted by distance |
| direct | `setStayName(start, end, lat, lon, name)` | `"ok"` or `"bad"`; names only the stay with this time span (table `stay_names`), ahead of any area name; an empty name deletes the name of this stay |
| direct | `favoritesJson()` | array of the manually added places (source `manual`) with 7-day statistics, `[]` if there are none |
| direct | `addFavorite(name, lat, lon, radius)` | ID as text |
| direct | `delFavorite(id)` | void |
| — | `setLabel(start, end, kind, verdict, note, lat, lon)` | set/clear a training marker (empty verdict clears; test phase only) |
| direct | `linkLegs(aStart, bStart)`, `linkStops(aStart, bStart)` | `"ok"` or `"bad"` |
| — | `unlinkLegs(aStart, bStart)`, `unlinkStops(aStart, bStart)` | `"ok"` or `"bad"` |

### Map packages (12)

| Caller | Method | Return |
|---|---|---|
| direct | `packs()` | list of installed areas (from `Packs`) |
| direct | `catalog()` | catalog JSON from the `Fetcher` cache |
| direct | `setMapRect(l, t, r, b, touchable, blockers)` | none; place of the native map as fractions of the viewport |
| direct | `mapData(json)` | none; `{path, stations, home, sources}` for the native map |
| direct | `mapZoom(factor)`, `mapCenter(lat, lon)` | none; camera of the native map |
| direct | `packTiles(id)` | `"1"`/`"0"` (tile index ready?) |
| direct | `prepareTiles(id)` | `"ready"`, `"busy:<id>"`, otherwise a build-start notice |
| — | `tilesState()` | `"building:<id>"` or `"idle"` |
| direct | `deletePack(id)` | `"ok"`, `"no"` |
| direct | `stationSources()` | list of `{source, name, licence, url, retrieved, note}` (`retrieved`: day of the download, `note`: further credit, both empty unless the list names them), one per publisher and licence in the station lists, bundled or downloaded |
| direct | `refreshCatalog()` | `"started"` or `"noserver"` |
| direct | `downloadPack(id)` | `"ok"`, `"noserver"` or `"badid"` (id outside `[a-zA-Z0-9_-]+`; `prepareTiles` answers the same) |
| polled | `downloadState()` | state JSON of the `Fetcher` |

### Export and import (8)

| Caller | Method | Return |
|---|---|---|
| direct | `exportRange(format, from, days)`, `exportDay(format)` | void (Android share dialog with the real file; abort without an activity happens silently — see below) |
| direct | `backup()` | void (shares the complete `timeline.db` as a file) |
| direct | `importFiles()` | void (imports day exports of the old app) |
| direct | `shareLog(range)` | void (shares the log as a text file) |
| direct | `clearLog()` | void |
| — | `logTail(bytes)`, `logRange(range)` | log text (device-side inspection aid, no UI call today) |

### Profile (2)

| Caller | Method | Return |
|---|---|---|
| direct | `getProfile()` / `setProfile(name)` | profile JSON or void (`sparsam`, `normal`, `genau`) |

### Journal import (`window.Journal`, 2)

A second object next to `window.Android`, implemented in `Journal.java`. `target` is the JSON of the tapped row (`{type,start,end,lat,lon}`).

| Caller | Method | Return |
|---|---|---|
| plus menu | `pickPhotos(target)` | void (opens the system picker for `image/*`, several files allowed) |
| plus menu | `pickAudio(target)` | void (opens the system picker for audio files, several files allowed) |

The result arrives through `window.__journal(event, message)`: `busy` while copying, `saved` when at least one file was added, `error` when none was. A cancelled picker sends nothing.

## Error conventions today

Three patterns are in play and stay unchanged. First, the access loader's error object: when the call or the JSON parsing fails, `read()` returns the empty day scaffold with `date: "—"` and the error text in the `error` field, and `say(...)` additionally writes a log line (`note`). Second, short state strings (`"ok"`, `"bad"`, `"badrange"`, `"noserver"`, `"unavailable"`, `"noactivity"`, `"missing"`, `"builtin"`) that the UI compares character by character. Third, hand-built JSON in Java strings: note when taking over `syncProgress` and `home` — messages there pass through `replace("\"", "'")` before being interpolated — so the construction is fragile (quotation marks, numbers without type checks). For a move, the format counts as the contract; a cleaner JSON builder can be offered by a later step as long as the shape stays identical.

One silent emptiness exists in the export methods: when no activity is available at call time, `exportDay/exportRange/backup/importFiles/shareLog` return without any message (a bare `return` in the branch). The UI cannot distinguish this from success — document it when moving, do not rebuild it.

## Test net as safety net (existing, runnable)

These probes run on the build host without a device (prerequisites: `npm install playwright-core`, Chromium from the Playwright cache, `CHROME_PATH` when needed):

| Probe | Covers |
|---|---|
| `tests/ui_test.mjs` | 17 Dec day chain with a stub bridge: drawing, action bar, profile switch, export with format/range, linking, name editor |
| `tests/saved_places_probe.mjs` | saved places in Settings: typed entry, list, delete at three widths |
| `tests/neo_calendar_load_probe.mjs` | calendar: visits and steps as on Home, no rebuild at rest, close button in reach |
| `tests/calendar_probe.mjs` | calendar sheet (new 24 Dec): 15 state assertions × 3 viewports, places summed per day, selection, TODAY jump, heat colors |
| `tests/layout_sizes.mjs` | overflow freedom in five viewport sizes |
| `tests/shapes_audit.mjs` | state colors/shapes against the design standards |
| `tests/gap_row.mjs` | day rows with radio gaps |
| `tests/material_standards.mjs`, `design_settings.mjs`, `design_shots.mjs` | design checks and captures of the settings surfaces |
| `tests/probe_linkbtn.mjs`, `probe_node.mjs`, `probe_parents.mjs` | node/parent helper probes for the linking surface |

JVM core: `tests/java/LinkTest.java` compiles `Seg`, `Stays`, and `RoadParser` without Android (`javac --release 8`): stand still from coarse location, a drive with six radio gaps, the roads of a package. The APK gate before every delivery runs separately in an emulator on the test rig; prerequisites there: running emulator, installation, and a hand pass through the screens.

## Missing coverage = targeted additions for the first move step

The three requested cases from the review are not yet covered by probes and come with the first extraction:

1. Invalid place data: `setStayName` with an empty span or unparseable coordinates, and radius bounds; `suggest` without an installed package (only own names).
2. Missing map package: `packTiles` for a not-installed ID, `downloadState` without a configured server (`noserver`).
3. Missing Health Connect access: `stepsState()` after denial, `syncHealthDays()` in the locked state, `syncProgress()` with the `done:-1` completion.

The first two cases can be checked as a JVM replica against `Packs`/`Places`; the third needs a stub of the health query. They serve as the before/after comparison for the map-package extraction (step 3), not as their own project.

## Step-1 completion criterion

This document plus the extended `tests/README.md` record the understood state; the three targeted probes arrive with the first extraction step. Only with both sheets in place is the safety net considered captured — the next step (extracting the CSS without changing styles) may then start.
