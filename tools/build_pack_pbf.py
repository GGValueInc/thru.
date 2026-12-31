#!/usr/bin/env python3
"""Baut ein Kartenpaket direkt aus einem Geofabrik-Auszug (*.osm.pbf).

Hintergrund (14.12.): Die Overpass-Spiegel liefern fuer grosse Gebiete nur noch
504/502, deshalb der Weg ueber den regionalen PBF-Auszug und pyosmium.

Aufruf:
    .venv-tools/bin/python tools/build_pack_pbf.py \
        --pbf niederbayern.osm.pbf --id niederbayern --name Niederbayern \
        --level state --parent Bayern --bbox 48.0,11.55,49.2,13.95 --out packs/

Liegt im Zielordner ein catalog.json, wird der Eintrag des Gebiets darin erneuert. Die
Stationsliste kommt danach von build_stations.py; vorher ist das Gebiet nicht fertig.

Ausgabeformat identisch zu tools/make_pack.py:
    {"id","name","level","parent","bbox","generated","roads":[[stufe,[[lat,lon],...]],...],
     "places":[[lat,lon,art,name],...]}
"""
import argparse
import datetime
import json
import math
import os

import osmium

LEVELS = {
    "motorway": 0, "motorway_link": 0, "trunk": 0, "trunk_link": 0,
    "primary": 1, "primary_link": 1, "secondary": 1, "secondary_link": 1,
    "tertiary": 2, "residential": 2, "unclassified": 2, "living_street": 2, "pedestrian": 2,
}
EPS = {0: 0.00005, 1: 0.00007, 2: 0.00009}

POI_TAGS = ["shop", "amenity", "tourism", "leisure", "office", "healthcare", "craft"]
DROP_AMENITY = {"bench", "waste_basket", "bicycle_parking", "drinking_water", "fountain",
                "shelter", "clock", "post_box", "recycling", "vending_machine", "bbq",
                "grit_bin", "hunting_stand", "smoking_area", "watering_place", "toilets"}


def simplify(coords, eps):
    """Douglas-Peucker light: Punkte naeher als eps am vorigen wegwerfen."""
    if len(coords) < 3:
        return coords
    out = [coords[0]]
    for lat, lon in coords[1:-1]:
        plat, plon = out[-1]
        if abs(lat - plat) > eps or abs(lon - plon) > eps:
            out.append((lat, lon))
    out.append(coords[-1])
    return out


class Builder(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.roads = {0: [], 1: [], 2: []}
        self.places = []
        self.ways = 0
        self.nodes = 0

    def way(self, w):
        hw = w.tags.get("highway")
        lvl = LEVELS.get(hw)
        if lvl is None:
            return
        try:
            coords = [(n.lat, n.lon) for n in w.nodes]
        except Exception:
            return
        if len(coords) < 2:
            return
        for lat, lon in coords:
            if lat == 0 and lon == 0:
                return
        coords = simplify(coords, EPS[lvl])
        self.roads[lvl].append([[round(lat, 5), round(lon, 5)] for lat, lon in coords])
        self.ways += 1

    def node(self, n):
        tags = n.tags
        art = None
        for key in POI_TAGS:
            val = tags.get(key)
            if val is None or val in DROP_AMENITY:
                continue
            art = val
            break
        if art is None:
            return
        name = tags.get("name")
        if not name:
            return
        self.places.append([round(n.location.lat, 5), round(n.location.lon, 5), art, name])
        self.nodes += 1


def update_catalog(out, pack, size):
    path = os.path.join(out, "catalog.json")
    if not os.path.exists(path):
        return
    with open(path, encoding="utf-8") as f:
        cat = json.load(f)
    entry = {k: pack[k] for k in ("id", "name", "level", "parent")}
    entry.update(size=size, bbox=pack["bbox"], points=sum(len(r[1]) for r in pack["roads"]),
                 roads=len(pack["roads"]), places=len(pack["places"]))
    for p in cat["packages"]:
        if p["id"] == pack["id"] and "stations" in p:
            entry["stations"] = p["stations"]
    cat["packages"] = sorted([p for p in cat["packages"] if p["id"] != pack["id"]] + [entry],
                             key=lambda p: p["name"])
    cat["updated"] = datetime.date.today().isoformat()
    with open(path, "w", encoding="utf-8") as f:
        json.dump(cat, f, indent=1, ensure_ascii=False)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pbf", required=True,
                    help="eine oder mehrere Dateien, mit Komma getrennt")
    ap.add_argument("--id", required=True)
    ap.add_argument("--name", required=True)
    ap.add_argument("--level", default="state", choices=["city", "state", "country"])
    ap.add_argument("--parent", default="")
    ap.add_argument("--bbox", required=True, help="latMin,lonMin,latMax,lonMax")
    ap.add_argument("--out", default="packs")
    args = ap.parse_args()

    b = Builder()
    for one in [x.strip() for x in args.pbf.split(",") if x.strip()]:
        before = (b.ways, b.nodes)
        b.apply_file(one, locations=True)
        print(f"  {one}: +{b.ways - before[0]} Strassen, +{b.nodes - before[1]} Orte")
    roads = []
    for lvl in (0, 1, 2):
        for line in b.roads[lvl]:
            roads.append([lvl, line])
    bbox = [float(x) for x in args.bbox.split(",")]
    pack = {
        "id": args.id,
        "name": args.name,
        "level": args.level,
        "parent": args.parent,
        "bbox": bbox,
        "generated": datetime.date.today().isoformat(),
        "roads": roads,
        "places": b.places,
    }
    os.makedirs(args.out, exist_ok=True)
    path = os.path.join(args.out, args.id + ".json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump(pack, f, separators=(",", ":"), ensure_ascii=False)
    size = os.path.getsize(path)
    update_catalog(args.out, pack, size)
    print(f"{path}: {size/1048576:.1f} MB, {len(roads)} Strassen, "
          f"{len(b.places)} Orte, Stufen " + str({k: len(v) for k, v in b.roads.items()}))


if __name__ == "__main__":
    main()
