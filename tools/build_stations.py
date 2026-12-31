#!/usr/bin/env python3
"""Builds the public transport station list of a map package from a GTFS feed.

Output: packs/<package>.stations.txt next to the package, tab separated, and the entry
"stations" of the package in packs/catalog.json. The list is a file of its own because
timetables change often and the roads need not be downloaded again for that.

    # thru stations 1 <version>
    S <short name> <name> <licence> <licence url> <timetable period> <time zone> [<retrieved> [<note>]]
    L <line id> <kind> <line name> <hours>
    H <station id> <name> <line id,line id,...> <lat> <lon> [<lat> <lon> ...]

<version> is the start of the SHA-256 of everything after the first line. The app
compares it with the catalog to find a new timetable and to refuse a broken download.

S starts the section of one source; L and H belong to the section they stand in. Run the tool
once per feed; sections of other sources stay in the file.

<kind> is a GTFS route_type, reduced to 0 tram, 1 subway, 2 train, 3 bus, 4 ferry, 6 cable
car, 7 funicular, 12 monorail and 109 S-Bahn. <hours> is a hexadecimal mask of the hours of
the day, bit 0 = midnight to 1 am, in which the line runs anywhere on any day. It tells a
night bus from the tram on the same street. There are no departures in the file.

A station has more than one position when its platforms lie apart: a ride ends at a
platform, not at the centre. Platforms belong together by parent_station; where the feed
leaves that empty, by the first three parts of the stop id (DHID: country:district:stop),
and an id that is no DHID stands for itself.

The lists come from the two free feeds of gtfs.de, local transport (nv_free) and regional rail
(rv_free), both made from the DELFI data for all of Germany. Each feed is a source of its own
because their route ids overlap. Always build all lists from one download: the ids change from
one to the next. The feeds cover 30 days, so the lists need a new build every month.

Usage (from the repository root):
    for f in local:nv_free rail:rv_free; do
      python3 tools/build_stations.py --gtfs <unpacked ${f#*:}> --source "gtfs.de ${f%:*}" \\
        --name "gtfs.de, data from DELFI e.V." --licence "CC BY 4.0" \\
        --licence-url https://creativecommons.org/licenses/by/4.0/ --retrieved <YYYY-MM-DD> \\
        --note "line shapes © OpenStreetMap contributors (ODbL)" \\
        packs/{franken,niederbayern,oberbayern,oberpfalz,schwaben}.json
    done
"""
import argparse
import collections
import csv
import datetime
import hashlib
import json
import math
import os
import re

# Platforms closer than this to a position already kept add nothing.
PLATFORM_M = 30
HEAD = "# thru stations 1 "


def metres(a, b):
    dy = (a[0] - b[0]) * 111195
    dx = (a[1] - b[1]) * 111195 * math.cos(math.radians(a[0]))
    return math.hypot(dx, dy)


def clean(text):
    return " ".join(text.split())


def pack_head(path):
    """The fields before the roads; the file itself can be huge."""
    with open(path, encoding="utf-8") as f:
        head = f.read(8192)
    out = {k: re.search(rf'"{k}"\s*:\s*"([^"]*)"', head).group(1)
           for k in ("id", "name", "level", "parent")}
    out["bbox"] = json.loads(re.search(r'"bbox"\s*:\s*(\[[^\]]*\])', head).group(1))
    return out


def rows_of(gtfs, name):
    path = os.path.join(gtfs, name)
    if not os.path.exists(path):      # several files are optional in GTFS
        return
    with open(path, encoding="utf-8-sig", newline="") as f:
        yield from csv.DictReader(f)


def station_key(row):
    if row.get("parent_station") or row.get("location_type") == "1":
        return row.get("parent_station") or row["stop_id"]
    return ":".join(row["stop_id"].split(":")[:3])


def read_stations(gtfs):
    names, groups = {}, collections.defaultdict(list)
    for row in rows_of(gtfs, "stops.txt"):
        if row.get("location_type") in ("3", "4"):     # path nodes, may have no position
            continue
        key, name = station_key(row), clean(row["stop_name"])
        if row.get("location_type") == "1":
            names[key] = name
            continue
        names.setdefault(key, name)
        groups[key].append((float(row["stop_lat"]), float(row["stop_lon"])))
    out = []
    for key, platforms in groups.items():
        kept = []
        for p in sorted(set(platforms)):
            if all(metres(p, q) >= PLATFORM_M for q in kept):
                kept.append(p)
        out.append((key, names[key], kept))
    return sorted(out)


# gtfs.de files nearly every bus and two of the three subway lines of Nuremberg as trams. The
# trams there are 4 to 8, 10, 11 and D; check this when the city opens a new line.
NOT_ALL_TRAMS = {"VerkehrsAG Nürnberg": r"\d|1\d|D"}


def kind_of(route_type, name, agency=""):
    """Basic and extended GTFS route types; None for what has no fixed line (air, taxi)."""
    t = int(route_type)
    if t == 0 and agency in NOT_ALL_TRAMS and not re.fullmatch(NOT_ALL_TRAMS[agency], name):
        return 1 if re.fullmatch(r"U ?\d+", name) else 3
    if t == 109 or ((t == 2 or 100 <= t < 200) and re.fullmatch(r"S ?\d+", name)):
        return 109
    if t in (0, 1, 2, 3, 4, 6, 7, 12):
        return t
    if t < 100:
        return {5: 0, 11: 3}.get(t)
    if t == 405:
        return 12
    return {1: 2, 2: 3, 4: 1, 7: 3, 8: 3, 9: 0, 10: 4, 12: 4, 13: 6, 14: 7}.get(t // 100)


def root(parent, x):
    while parent[x] != x:
        parent[x] = x = parent[parent[x]]
    return x


def read_lines(gtfs):
    """Lines by id as [kind, name, hour mask], and the line ids of every station.

    One route of the feed can hold lines of the same number in towns far apart, two buses 3 of
    one operator. Stations no chain of trips connects belong to different lines, so such a
    route is split and its parts are numbered.
    """
    agencies = {a.get("agency_id", ""): a["agency_name"] for a in rows_of(gtfs, "agency.txt")}
    routes = {}
    for r in rows_of(gtfs, "routes.txt"):
        name = clean(r.get("route_short_name") or r.get("route_long_name") or "")
        kind = kind_of(r["route_type"], name, agencies.get(r.get("agency_id", ""), ""))
        if kind == 2:
            name = re.sub(r"^(RB|RE|RS|MEX)(?=\d)", r"\1 ", name)
        if kind is not None:
            routes[r["route_id"]] = (kind, name)
    trips = {t["trip_id"]: t["route_id"] for t in rows_of(gtfs, "trips.txt")
             if t["route_id"] in routes}
    station_of = {s["stop_id"]: station_key(s) for s in rows_of(gtfs, "stops.txt")}
    parent = collections.defaultdict(dict)      # by route: station -> a connected station
    hours = collections.defaultdict(int)        # by route and station
    first = {}                                  # by trip
    for s in rows_of(gtfs, "stop_times.txt"):
        trip = s["trip_id"]
        route = trips.get(trip)
        if route is None:
            continue
        station, tree = station_of[s["stop_id"]], parent[route]
        tree.setdefault(station, station)
        a, b = root(tree, first.setdefault(trip, station)), root(tree, station)
        if a != b:
            tree[b] = a
        time = s.get("departure_time") or s.get("arrival_time")
        if time:                      # stops between two timed ones may have none
            hours[route, station] |= 1 << int(time.split(":")[0]) % 24
    # Trips given as "every ten minutes from 5 to 23": stop_times holds only a pattern.
    for f in rows_of(gtfs, "frequencies.txt"):
        if f["trip_id"] in first:
            start, end = (int(f[k].split(":")[0]) for k in ("start_time", "end_time"))
            for h in range(start, end + 2):
                hours[trips[f["trip_id"]], first[f["trip_id"]]] |= 1 << h % 24
    lines, at = {}, collections.defaultdict(set)
    for route, tree in parent.items():
        parts = collections.defaultdict(list)
        for station in sorted(tree):
            parts[root(tree, station)].append(station)
        lid = re.sub(r"[\s,]+", "_", route)
        for i, members in enumerate(parts.values()):
            part = lid if len(parts) == 1 else f"{lid}.{i + 1}"
            mask = 0
            for station in members:
                mask |= hours[route, station]
                at[station].add(part)
            lines[part] = [*routes[route], mask]
    return lines, at


def period(gtfs):
    days = [r[k] for r in rows_of(gtfs, "calendar.txt") for k in ("start_date", "end_date")]
    days = days or [r["date"] for r in rows_of(gtfs, "calendar_dates.txt")]
    return min(days) + "-" + max(days)


def section(head, box, stations, lines, at):
    s, w, n, e = box
    rows = [st for st in stations if at.get(st[0])
            and any(s <= la <= n and w <= lo <= e for la, lo in st[2])]
    if not rows:
        return 0, ""
    out = ["\t".join(["S"] + head)]
    for lid in sorted({lid for st in rows for lid in at[st[0]]}):
        kind, name, hours = lines[lid]
        out.append(f"L\t{lid}\t{kind}\t{name}\t{hours:x}")
    for sid, name, pos in rows:
        out.append("\t".join(["H", sid, name, ",".join(sorted(at[sid]))]
                             + [f"{c:.5f}" for p in pos for c in p]))
    return len(rows), "\n".join(out) + "\n"


def other_sections(path, source):
    """The sections of all other sources by short name."""
    out = {}
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            for part in re.split(r"^(?=S\t)", f.read(), flags=re.M)[1:]:
                out[part.split("\t")[1]] = part
    out.pop(source, None)
    return out


def write_catalog(path, pack, size, entry):
    """Sets the station list of a package; a package the catalog lacks is added."""
    cat = {"version": 1, "packages": []}
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            cat = json.load(f)
    old = json.dumps(cat)
    p = next((p for p in cat["packages"] if p["id"] == pack["id"]), None)
    if p is None:
        p = {**pack, "size": size}
        cat["packages"].append(p)
    p.pop("stations", None)
    if entry:
        p["stations"] = entry
    if json.dumps(cat) != old:
        cat["updated"] = datetime.date.today().isoformat()
        with open(path, "w", encoding="utf-8") as f:
            json.dump(cat, f, indent=1, ensure_ascii=False)


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--gtfs", required=True, help="directory with the unpacked feed")
    ap.add_argument("--source", required=True, help="short name shown in the app")
    ap.add_argument("--name", required=True, help="full name of the publisher")
    ap.add_argument("--licence", required=True)
    ap.add_argument("--licence-url", required=True)
    ap.add_argument("--retrieved", type=datetime.date.fromisoformat, metavar="YYYY-MM-DD",
                    help="day of the download")
    ap.add_argument("--note", default="", help="further credit, shown at the end of the line")
    ap.add_argument("packs", nargs="+", help="map package files (only the head is read)")
    a = ap.parse_args()

    stations = read_stations(a.gtfs)
    lines, at = read_lines(a.gtfs)
    zone = next(rows_of(a.gtfs, "agency.txt"))["agency_timezone"]
    head = [clean(x) for x in (a.source, a.name, a.licence, a.licence_url,
                               period(a.gtfs), zone)]
    if a.retrieved or a.note:
        head.append(a.retrieved.isoformat() if a.retrieved else "")
    if a.note:
        head.append(clean(a.note))
    for path in a.packs:
        pack = pack_head(path)
        folder = os.path.dirname(path)
        target = os.path.join(folder, pack["id"] + ".stations.txt")
        parts = other_sections(target, head[0])
        count, text = section(head, pack["bbox"], stations, lines, at)
        if text:
            parts[head[0]] = text
        entry = None
        if parts:
            body = "".join(parts[k] for k in sorted(parts)).encode()
            version = hashlib.sha256(body).hexdigest()[:16]
            blob = f"{HEAD}{version}\n".encode() + body
            with open(target, "wb") as f:
                f.write(blob)
            entry = {"version": version, "size": len(blob)}
        elif os.path.exists(target):
            os.remove(target)
        write_catalog(os.path.join(folder, "catalog.json"), pack, os.path.getsize(path), entry)
        print(f"{pack['id']}: {count} stations of {head[0]}, "
              + (f"{entry['size']} bytes, version {entry['version']}" if entry else "no file"))


if __name__ == "__main__":
    main()
