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
- No Google Play Services and no Google Maps; the map is drawn from the package's own
  street data.
- Health Connect is Google code, but it is a local aggregator on the device: the user
  decides, and the data stays in the app's own database.

## Map data

The map packages are derived from OpenStreetMap data (© OpenStreetMap contributors),
region extracts by Geofabrik. They carry the Open Database Licence (ODbL 1.0): the source
files in `packs/` keep that licence, any published work built on them must name the
source, and the app shows "© OpenStreetMap" on the map.

## Build

No Gradle. The build script runs `javac`, `d8`, `aapt2`, `zipalign` and `apksigner`
directly, which keeps the APK small and the toolchain transparent.

```bash
cd android
bash build.sh          # writes deploy/<name>-v<version>.apk
```

Requirements:

- JDK 17
- Android SDK platform 34 (`android.jar`) and build-tools with `aapt2`, `d8`, `zipalign`,
  `apksigner`
- The toolchain paths resolve from the environment: set `ANDROID_SDK` and `JDK`,
  or keep the defaults under `$HOME/opt`. Nothing in `build.sh` points at someone
  else's machine.
- A signing key: for local sideload builds `build.sh` creates a throwaway debug
  keystore on demand; any real signing key stays outside the repository.
- Node.js with an npm install for the UI tests: run `npm ci` once to get the
  pinned toolchain (`playwright-core` sits in devDependencies).

Third-party build inputs: the pull-to-sync container uses `SwipeRefreshLayout`
plus its core dependencies from AndroidX (`android.libs/` — small prebuilt jars and
one AAR from the Google Maven repository, all under the Apache License 2.0).
The build script links their resources and writes their `R` class, so no
resource conflicts stay hidden behind a toolchain.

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
