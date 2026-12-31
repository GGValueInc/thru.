# Releasing map packages and station lists

The app downloads its packages from `<address>/<file>`. The address is private build
configuration (`android/packs_server.local`, see the README) and does not belong into this
repository. It is meant for the assets of a GitHub release:

```
https://github.com/<org>/<repo>/releases/latest/download/
```

## Files

A release has no folders. The names differ from those in `packs/`:

| Asset | From | Needed |
|---|---|---|
| `catalog.json` | `packs/catalog.json` | always |
| `pack-<id>.json` | `packs/<id>.json` | for every package in the catalog |
| `pack-<id>.stations.txt` | `packs/<id>.stations.txt` | for every package with `stations` in the catalog |

`tools/make_release.py` writes them into an empty folder and stops if a file is missing or
does not match the size or version in the catalog:

```bash
python3 tools/make_release.py <empty folder>
```

An entry of the catalog has `id` (letters, digits, `_`, `-`), `name`, `level` (`city`,
`state` or `country`), `parent`, `bbox`, `size`, and with a station list `stations` with its
`version` and `size`. The app reads the catalog from the release, so a new area appears
without an app update.

## Rules

- `latest` points to one release only. Every release therefore carries all files, also those
  that did not change.
- `latest` is the newest full release of the repository, whatever it contains. If app
  versions are released in the same repository, the newest app release hides the packages.
  Use a repository of its own for them.
- The repository has to be public; the app sends no token.
- An asset may have up to 2 GiB.

## First release

1. Run `tools/make_release.py`.
2. Create the release as a draft and upload all files.
3. Publish it as the latest release. Drafts and pre-releases are not reachable by `latest`.
4. Open `catalog.json` and one package under the address above without being logged in.
5. Put the address into `android/packs_server.local` and build the app.

Versions of the app built before the change ask the old address for `packs/<id>.json`. Keep
that server until they are updated.

## New timetable

The feeds cover 30 days, so this is due every month, with fresh downloads of both feeds.

1. Run `tools/build_stations.py` for both feeds and all areas (see the README). It writes the
   lists and their versions in the catalog. Never mix lists from different downloads.
2. Make a new release with all files as above. Publishing the draft switches everything at
   once. Do not replace single assets of a published release: until the last one is up,
   catalog and lists do not match. The app refuses such a list and keeps the old one.
3. The next APK contains the new lists as well, because the build takes them from `packs/`.

Installed apps look for a new timetable about once a month when they are opened, and when
the user opens "Add an area". With a release a month, for example for works and replacement
services, a change arrives after two months at the latest if the app is used. A
list with another version is fetched, but taken only if it is not older than the list in use
(`Stations.older`: day of download, then timetable period). Versions up to 0.30 store an older
one, though they do not use it. Give `--retrieved` for every feed, and publish the packages
before an APK with the same lists.

## Overlapping packages

The map draws a tile of 0.02 degrees from one installed package only: the one with the newest
`generated`, unless another has over 10 % more roads there, as at the border of an area. Place
names come from all installed packages. Up to 32 MB they are read into memory, for a larger
package the app writes an index (`<id>.places`) next to it once, in the background.

## Removing an area

**Apps delete an installed package whose id is not in `catalog.json`**, with its roads in the
tile index; a user who still needs it has to download another area. So take an id out only on
purpose, never publish a catalog that lacks an area by mistake, and publish the packages that
replace an old one first. This happens whenever the app reads the catalog: in the monthly
check, when the user opens "Add an area", and at the first start after an update from a
version without this. A catalog that is empty, damaged or has an entry without a valid id
deletes nothing. Recorded days, names, settings and the station lists in the APK are not touched.

## Local test server

The same folder works on the development machine. An app built without
`android/packs_server.local` asks `http://localhost:8099/`:

```bash
python3 -m http.server 8099 --directory <folder>
adb reverse tcp:8099 tcp:8099
```
