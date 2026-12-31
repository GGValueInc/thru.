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
- **Places with names.** An installed map package of any size brings the place names of its area;
  the user can rename or clear a single stay without touching other stays, and places
  saved in Settings name every stay within their radius.
- **Steps from Health Connect.** Per stay and per trip, read locally, never transmitted.
- **Map packages.** One JSON file per area: city, state or country. The list is sorted by
  the distance to the first position the app ever recorded, so the nearest package is on
  top. It is only loaded when the user opens it.
- **Export.** The day as JSON or GPX through the Android share sheet.
- **Local API.** A read-only `ContentProvider` (`de.ggvalueinc.thru.provider`) with the paths
  `visits`, `trips`, `samples` and `days`, protected by one install-time and three runtime
  permissions. No writes, no network, every query is logged. See `docs/Timeline_API.md`.

## What it does not do

- No user account and no backend for the timeline: recorded data never leaves the
  phone. Connections go to OpenFreeMap for the map picture and, when the user opens
  the list of areas and once a month to look for new timetables, to the address the packages come from (see "Where the packages
  come from") — a package request carries just the asked-for file and ordinary
  network metadata such as your IP address; no timeline data, location, or
  account ever leaves the phone. Cleartext HTTP is restricted by a network
  security policy to a map package server with an `http` address; every other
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

## Public transport stations

A ride that starts and ends at two stations with a common line is classified as `transit` and
shows that line in the movement list, for example "Subway U3". It may start and end up to 60 m
from a stop, and up to 120 m from a platform of a railway station (trains or S-Bahn), where
people wait along the platform and the fix is worse in the hall. Any other ride is a drive, and a
clear bike ride stays a bike ride.

The hint names two lines at most, each kind once: "Bus 36 / 94", "Tram 8 / Bus 36". If more
fit, lines that run in every hour of the ride come first, then those with a number of their own
(a timetable lists trips that change from tram 20 to 29 as "20/29"), then, beyond 2 km, the
kinds that usually move about as fast as the ride did, then the lower number.

Mode and hint are worked out whenever the list is built
and never stored. The matching runs on the device and needs no network.

The feeds split a railway station into its hall, the S-Bahn tunnel, the subway, tram and bus
stops. On the device they are one place with one name, "München Hbf", and the lines of all of
them: every stop within 200 m of a platform of the station that has the same name, or calls
itself station and only leaves out or adds a word. The start of a ride says nothing about the
kind of transport. The lines come from the destination, and kinds that do not move as slowly
or as fast as the ride did are left out.

A stay without a name of up to 30 minutes within 50 m of a station shows the name of the closest one (of the railway station, if the stop is part of one), in the
movement list and in the calendar. Names from the map package or from the user come first,
and a station name is never stored.

The map marks the stations where such a ride starts and ends, and no others. Correct the
ride to another mode and its marks disappear, set it back and they return.

A list, `packs/<area>.stations.txt`, holds stations, the lines that stop there and the hours
of the day in which a line runs, no departures. The build copies all of them into the APK, so
transit works right after the installation, offline and without a map package. About
once a month, when the app is opened, it reads the catalog, compares the versions with its
own lists, also for areas without an installed map, and fetches only what changed. Opening
Settings, "Add an area", does the same and starts a new month. The check is not shown and
does not run before the setup is finished. Without a connection it waits for the next start;
after an error the old lists stay and the next try is a month later. An installed package that is no
longer in the catalog is deleted in the same check, with its roads, never anything recorded; as
long as there is a package the last catalog did not have, the check runs at the next start already. The interval is
`TimetableCheck.DAYS` (30): the feeds behind the lists cover 30 days, so works
and replacement services reach them from month to month. For each area it uses the newer of
the bundled and the downloaded list, by the day the feeds were downloaded or, if that does not
decide, by the timetable period; on a tie the downloaded one. An older list on the server is not
taken, a damaged download falls back to the bundled list. Outside the areas of the lists every ride is a drive.

The lists are reduced from two timetable feeds (GTFS) of [gtfs.de](https://gtfs.de/de/feeds/),
local transport (`nv_free`) and regional rail (`rv_free`). Both are made from the nationwide
data of DELFI e.V. The settings name the source: gtfs.de, data from DELFI e.V.,
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), retrieved 2026-12-31, modified; line
shapes © OpenStreetMap contributors (ODbL).

The free feeds cover 30 days, the present ones 2026-12-26 to 2027-01-25, so the lists need a
new build every month. To rebuild them, unpack both feeds and run from the repository root
(standard library only, Python 3.9 or newer; the feeds need about 2 GB of disk). The tool reads
the area from the package, writes the list next to it and updates `packs/catalog.json`. Build
all lists from the same download, the ids in the feeds change from one to the next.

```bash
for f in local:nv_free rail:rv_free; do
  python3 tools/build_stations.py --gtfs <unpacked ${f#*:}> --source "gtfs.de ${f%:*}" \
    --name "gtfs.de, data from DELFI e.V." --licence "CC BY 4.0" \
    --licence-url https://creativecommons.org/licenses/by/4.0/ --retrieved <YYYY-MM-DD> \
    --note "line shapes © OpenStreetMap contributors (ODbL)" \
    packs/{franken,niederbayern,oberbayern,oberpfalz,schwaben}.json
done
```

Packages and lists are made for large areas only, a Bavarian district or more.
A package outside the area of the feed gets no list, and there is no transit there. A list
ends at the bounds of its package. Lists of the same download work together, so a ride from one
area into another is found; a ride to a station outside all lists is a drive.

### Where the packages come from

The app downloads `catalog.json`, `pack-<id>.json` and `pack-<id>.stations.txt` from one flat
address, meant for the assets of a GitHub release. The address is not in this repository: put
it on a single line into `android/packs_server.local` (ignored by Git), and the build adds it
to the APK. It ends with the folder, for a release

```
https://github.com/<org>/<repo>/releases/latest/download/
```

Without that file the app asks `http://localhost:8099/`. The files of a release, their order
and the local test server are described in `docs/Package_Release.md`.

## Build

The app is built with Gradle 8.7 (Android Gradle Plugin 8.5.2); `build.sh` runs it and then
checks the APK (assets, no Play Services, signature, manifest summary).

```bash
cd android
bash build.sh          # writes deploy/<name>-v<version>.apk
```

The map is drawn by MapLibre Native 11.13.5 (arm64-v8a only) from
`android/map-assets/map/world.pmtiles`, a coarse Protomaps basemap of the world (© OpenStreetMap,
ODbL), with the roads of the installed map packages on top. No map package is part of the APK.

Every build starts from scratch: `build.sh` deletes `android/build-gradle/` first. These are all
the assets of an APK. The build stops if a source folder holds anything else, and
`android/check_assets.sh <apk>` checks the result before it is copied to `deploy/`:

| Asset | Source |
|---|---|
| `app.html` | `android/assets/` |
| `map/style.json`, `map/style-offline.json`, `map/style-online.json` | `android/map-assets/map/` |
| `map/world.pmtiles` | `android/map-assets/map/`, not in the repository |
| `stations/<area>.stations.txt` | `packs/`, one for each area in `packs/catalog.json` |
| `packs_server.txt` | `android/packs_server.local`, if there is one |
| `dexopt/baseline.prof`, `dexopt/baseline.profm` | written by the Android Gradle plugin |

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
packs/                         package sources and the catalog
tools/                         generators for packages, station lists, releases and the launcher icon
docs/                          API contract and the running development notes
design/                        screenshots and logo drafts
tests/                         browser probes (Chromium) and the JVM link test
scripts/                       CDP driver for the WebView under test
```

## License

The code is released under the MIT license (see [LICENSE](LICENSE)). Map packages are
OpenStreetMap derivatives and stay under the ODbL — see "Map data" above. GitHub access
setup for collaborators is described in `docs/AUTH.md`.
