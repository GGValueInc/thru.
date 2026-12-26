# Where your day went — but on your phone

An offline-first location timeline for Android. The app records where you are, groups the
day into stays and trips, names the places, and keeps everything in a local database. There
is no account, no backend, and no upload.

Status: **0.28.5** (December 2026). Early build-and-test phase; APK snapshots go to the
project chat first, and a tagged [release](https://github.com/GGValueInc/thru./releases)
follows once a device test confirms the build. Pull the home screen down to re-sync
from Health Connect; the spinner runs until the import answers.

## What it does

- **Stays and trips.** Raw GPS and network fixes become stops (a circle on the map) and
  trips (a line). A gap rule of 120 seconds separates a pause from a new segment.
- **Places with names.** The map package carries 358 place names for the built-in area;
  the user can rename any place, and the name sticks to the position from then on.
- **Steps from Health Connect.** Per stay and per trip, read locally, never transmitted.
- **Map packages.** One JSON file per area: city, state or country. The list is sorted by
  the distance to the first position the app ever recorded, so the nearest package is on
  top. Downloading a package is the only moment the app opens a connection.
- **Export.** The day as JSON or GPX through the Android share sheet.
- **Local API.** A read-only `ContentProvider` (`de.ggvalueinc.thru.provider`) with the paths
  `visits`, `trips`, `samples` and `days`, protected by one install-time and three runtime
  permissions. No writes, no network, every query is logged. See `docs/Timeline_API.md`.

## What it does not do

- No user account and no backend for the timeline: recorded data never leaves the
  phone. A connection is opened only for optional map package downloads (see
  "Map data" below) — the request carries just the asked-for package and ordinary
  network metadata such as your IP address; no timeline data, location, or
  account ever leaves the phone. Cleartext HTTP is restricted by a network
  security policy to the configured map package server only; every other
  connection must use TLS.
- No cloud, no telemetry, no analytics, no crash reporting.
- No Google Play Services and no Google Maps; the map is drawn on the phone (MapLibre) from
  bundled OpenStreetMap data and the map packages.
- Health Connect is Google code, but it is a local aggregator on the device: the user
  decides, and the data stays in the app's own database.

## Map data

The map packages are derived from OpenStreetMap data (© OpenStreetMap contributors),
region extracts by Geofabrik. They carry the Open Database Licence (ODbL 1.0): the source
files in `packs/` keep that licence, any published work built on them must name the
source, and the app shows "© OpenStreetMap" on the map.

## Build

The app is built with Gradle 8.7 (Android Gradle Plugin 8.5.2); `build.sh` runs it and then
checks the APK (no Play Services, signature, manifest summary).

```bash
cd android
bash build.sh          # writes deploy/<name>-v<version>.apk
```

The map is drawn by MapLibre Native 11.13.5 (arm64-v8a only) from
`android/map-assets/map/vilsbiburg.pmtiles`, a Protomaps basemap extract (build 20261225,
bbox 12.275,48.395,12.44,48.505, © OpenStreetMap, ODbL) made with `pmtiles extract` from
go-pmtiles. Outside the extract it shows the roads of the installed map packages.

Requirements:

- JDK 17
- Gradle 8.7 (`GRADLE`, default `$HOME/opt/gradle-8.7/bin/gradle`)
- Android SDK platform 34 and build-tools 34.0.0
- The toolchain paths resolve from the environment: set `ANDROID_SDK` and `JDK`,
  or keep the defaults under `$HOME/opt`. Nothing in `build.sh` points at someone
  else's machine.
- A signing key: for local sideload builds `build.sh` creates a throwaway debug
  keystore on demand; any real signing key stays outside the repository.
- Node.js with an npm install for the UI tests: run `npm ci` once to get the
  pinned toolchain (`playwright-core` sits in devDependencies).

Third-party build inputs come from Maven: MapLibre Native (BSD 2-Clause) with its
dependencies, and AndroidX (Apache License 2.0). `SwipeRefreshLayout` is vendored under
`android/src/androidx/`.

## Versioning

`MAJOR.MINOR.PATCH`, with the version code increasing independently:

- `X.0.0` — a major step
- `0.X.0` — a new feature
- `0.0.X` — a bug fix

## Tests

`tests/` runs the real `android/assets/app.html` in Chromium against a stubbed Android
bridge (`playwright-core`); `tests/java/` holds JVM probes that reuse the production
classes, `tests/maestro/` the device flows.

```bash
node tests/layout_sizes.mjs      # overflow scan over five screen sizes
node tests/calendar_probe.mjs    # calendar sheet: state checks over three sizes
node tests/feedback_probe.mjs    # feedback sheet: category, send/cancel, stacking over three sizes
node tests/shapes_audit.mjs      # round-control radius audit
```

## Layout

```
android/src/de/ggvalueinc/thru/   Java sources (service, database, bridge, provider, setup)
android/assets/app.html        the whole user interface, one file
android/assets/pack_vilsbiburg.json   built-in map package
packs/                         package sources and the catalog
tools/                         generators for packages, place lists and the launcher icon
docs/                          API contract and the running development notes
design/                        screenshots and logo drafts
tests/                         browser probes (Chromium) and the JVM link test
scripts/                       CDP driver for the WebView under test
```

## License

The code is released under the MIT license (see [LICENSE](LICENSE)). Map packages are
OpenStreetMap derivatives and stay under the ODbL — see "Map data" above. GitHub access
setup for collaborators is described in `docs/AUTH.md`.
