#!/usr/bin/env python3
"""Schneidet ein Kartenpaket für ein Gebiet und legt es in packs/ ab.

Ein Paket ist eine JSON-Datei mit Straßennetz, Ortsverzeichnis und den Angaben,
die die App zum Einsortieren braucht:

    {"id","name","level","parent","bbox","roads":[[stufe,[[lat,lon],…]],…],
     "places":[[lat,lon,art,name],…],"generated"}

Aufruf:
    make_pack.py --id vilsbiburg --name Vilsbiburg --level city \
                 --parent Bayern --bbox 48.395,12.275,48.505,12.44
    make_pack.py --id vilsbiburg --from-existing
"""
import argparse
import datetime
import json
import math
import os
import re
import sys
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PACKS = os.path.join(HERE, "packs")
ASSETS = os.path.join(HERE, "android", "assets")

MIRRORS = [
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://overpass-api.de/api/interpreter",
]

ROAD_LEVELS = {
    0: "motorway|trunk",                      # Fernstraßen
    1: "primary|secondary",                   # Hauptstraßen
    2: "tertiary|residential|unclassified|living_street|pedestrian",
}
EPS = {0: 0.00005, 1: 0.00007, 2: 0.00009}

PLACE_TAGS = ["shop", "amenity", "tourism", "leisure", "office", "healthcare", "craft", "building"]
DROP_AMENITY = {"bench", "waste_basket", "bicycle_parking", "drinking_water", "fountain", "shelter",
                "clock", "post_box", "recycling", "vending_machine", "bbq", "grit_bin",
                "hunting_stand", "smoking_area", "watering_place", "toilets"}


def overpass(body, timeout=600):
    data = urllib.parse.urlencode({"data": body}).encode()
    last = None
    for m in MIRRORS:
        try:
            req = urllib.request.Request(m, data=data, headers={"User-Agent": "timeline-packs/1.0"})
            with urllib.request.urlopen(req, timeout=timeout) as r:
                raw = r.read()
            return json.loads(raw.decode())
        except Exception as ex:
            last = ex
            print(f"  {m.split('/')[2]}: {ex}", file=sys.stderr)
    raise SystemExit(f"kein Mirror erreichbar: {last}")


def rdp(points, eps):
    """Douglas-Peucker: wirft Punkte weg, die weniger als eps von der Linie abweichen."""
    if len(points) < 3:
        return points
    lat0 = math.radians(sum(p[0] for p in points) / len(points))
    kx = math.cos(lat0)

    def proj(p):
        return (p[1] * kx, p[0])

    a, b = proj(points[0]), proj(points[-1])
    dx, dy = b[0] - a[0], b[1] - a[1]
    norm = math.hypot(dx, dy)
    best, best_i = -1.0, 0
    for i in range(1, len(points) - 1):
        px, py = proj(points[i])
        if norm == 0:
            d = math.hypot(px - a[0], py - a[1])
        else:
            d = abs(dy * px - dx * py + b[0] * a[1] - b[1] * a[0]) / norm
        if d > best:
            best, best_i = d, i
    if best > eps:
        return rdp(points[:best_i + 1], eps)[:-1] + rdp(points[best_i:], eps)
    return [points[0], points[-1]]


def fetch_roads(bbox):
    s, w, n, e = bbox
    box = f"{s},{w},{n},{e}"
    ways = []
    for tier, pattern in ROAD_LEVELS.items():
        body = f'[out:json][timeout:600];way["highway"~"^({pattern})$"]({box});out geom;'
        print(f"  Straßen Stufe {tier} …", file=sys.stderr)
        js = overpass(body)
        for el in js.get("elements", []):
            geom = el.get("geometry") or []
            pts = [[round(g["lat"], 5), round(g["lon"], 5)] for g in geom if g]
            if len(pts) < 2:
                continue
            ways.append([tier, rdp(pts, EPS[tier])])
    return ways


def fetch_places(bbox):
    s, w, n, e = bbox
    box = f"{s},{w},{n},{e}"
    parts = []
    for key in PLACE_TAGS:
        parts.append(f'node["{key}"]["name"]({box});')
        parts.append(f'way["{key}"]["name"]({box});')
    body = f"[out:json][timeout:600];({''.join(parts)});out center tags;"
    print("  Orte …", file=sys.stderr)
    js = overpass(body)
    out = {}
    for el in js.get("elements", []):
        tags = el.get("tags") or {}
        name = (tags.get("name") or "").strip()
        if not name:
            continue
        lat = el.get("lat") or (el.get("center") or {}).get("lat")
        lon = el.get("lon") or (el.get("center") or {}).get("lon")
        if lat is None or lon is None:
            continue
        kind = ""
        for k in PLACE_TAGS[:-1]:
            if k in tags:
                kind = f"{k}={tags[k]}"
                break
        if kind.startswith("amenity=") and kind.split("=", 1)[1] in DROP_AMENITY:
            continue
        if not kind:
            kind = "building"
        out[(round(lat, 5), round(lon, 5))] = [round(lat, 5), round(lon, 5), kind, name.replace(",", " ")]
    return list(out.values())


def from_existing():
    """Baut das Paket aus den schon vorhandenen Assets, ohne Overpass zu fragen."""
    js = open(os.path.join(ASSETS, "map_vilsbiburg.js"), encoding="utf-8").read()
    m = re.search(r"window\.MAPDATA\s*=\s*(\{.*\})\s*;?\s*$", js, re.S)
    data = json.loads(m.group(1))
    places = []
    path = os.path.join(ASSETS, "places_vilsbiburg.txt")
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split(",", 3)
            if len(parts) < 4:
                continue
            places.append([float(parts[0]), float(parts[1]), parts[2], parts[3]])
    return data["roads"], places, data["bbox"], data["name"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--id", required=True)
    ap.add_argument("--name")
    ap.add_argument("--level", default="city", choices=["city", "state", "country"])
    ap.add_argument("--parent", default="")
    ap.add_argument("--bbox")
    ap.add_argument("--from-existing", action="store_true")
    a = ap.parse_args()

    os.makedirs(PACKS, exist_ok=True)
    if a.from_existing:
        roads, places, bbox, name = from_existing()
        name = a.name or name
    else:
        if not a.bbox:
            raise SystemExit("--bbox fehlt")
        bbox = [float(x) for x in a.bbox.split(",")]
        name = a.name or a.id
        roads = fetch_roads(bbox)
        places = fetch_places(bbox)

    pack = {
        "id": a.id,
        "name": name,
        "level": a.level,
        "parent": a.parent,
        "bbox": bbox,
        "generated": datetime.date.today().isoformat(),
        "roads": roads,
        "places": places,
    }
    path = os.path.join(PACKS, f"{a.id}.json")
    blob = json.dumps(pack, separators=(",", ":"), ensure_ascii=False)
    with open(path, "w", encoding="utf-8") as f:
        f.write(blob)
    kb = len(blob.encode()) / 1024
    print(f"{a.id}: {len(roads)} Straßenzüge, {len(places)} Orte, {kb:.0f} KB → {path}")

    # Katalog fortschreiben
    cat_path = os.path.join(PACKS, "catalog.json")
    cat = {"version": 1, "updated": datetime.date.today().isoformat(), "packages": []}
    if os.path.exists(cat_path):
        cat = json.load(open(cat_path, encoding="utf-8"))
    cat["packages"] = [p for p in cat["packages"] if p["id"] != a.id]
    cat["packages"].append({
        "id": a.id, "name": name, "level": a.level, "parent": a.parent,
        "size": len(blob.encode()), "bbox": bbox,
        "points": sum(len(p[1]) for p in roads),
    })
    cat["packages"].sort(key=lambda p: (["country", "state", "city"].index(p["level"]), p["name"]))
    with open(cat_path, "w", encoding="utf-8") as f:
        json.dump(cat, f, indent=1, ensure_ascii=False)
    print("Katalog:", len(cat["packages"]), "Pakete")


if __name__ == "__main__":
    main()
