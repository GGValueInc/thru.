"""Baut die Offline-Karte (Straßennetz als Vektor) aus OpenStreetMap.

Aufruf:  python3 tools/gen_map_asset.py [name] [lat1] [lon1] [lat2] [lon2]

Ergebnis: assets/map_<name>.js  mit  window.MAPDATA={name,bbox,roads:[[tier,[[lat,lon],...]],...]}
Die Datei wird als Skript eingebunden, damit der WebView sie ohne Dateizugriff laden kann.
"""
import json
import math
import os
import sys
import time
import urllib.request

TIER = {
    "motorway": 0, "trunk": 0, "primary": 0,
    "secondary": 1, "tertiary": 1,
    "residential": 2, "unclassified": 2, "living_street": 2, "pedestrian": 2,
}
EPS = {0: 0.00004, 1: 0.00005, 2: 0.00007}   # Douglas-Peucker in Grad (~4-8 m)
MIRRORS = [
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://overpass-api.de/api/interpreter",
]


def fetch(lat1, lon1, lat2, lon2):
    q = ('[out:json][timeout:180];'
         'way["highway"~"^(motorway|trunk|primary|secondary|tertiary|residential'
         '|unclassified|living_street|pedestrian)$"](%f,%f,%f,%f);out geom;'
         % (lat1, lon1, lat2, lon2))
    for host in MIRRORS:
        try:
            req = urllib.request.Request(host, data=q.encode(),
                                         headers={"User-Agent": "timeline-map-builder/1.0"})
            return json.loads(urllib.request.urlopen(req, timeout=240).read())["elements"]
        except Exception as ex:
            print("  %s: %s" % (host.split("/")[2], type(ex).__name__))
            time.sleep(5)
    raise SystemExit("kein Overpass erreichbar")


def simplify(pts, eps):
    """Douglas-Peucker, iterativ. pts = [(lat, lon), ...]"""
    if len(pts) < 3:
        return pts
    keep = [False] * len(pts)
    keep[0] = keep[-1] = True
    stack = [(0, len(pts) - 1)]
    while stack:
        a, b = stack.pop()
        ax, ay = pts[a]
        bx, by = pts[b]
        dx, dy = bx - ax, by - ay
        norm = math.hypot(dx, dy)
        best, bi = -1, None
        for i in range(a + 1, b):
            px, py = pts[i]
            d = math.hypot(px - ax, py - ay) if norm == 0 else abs(dy * (px - ax) - dx * (py - ay)) / norm
            if d > best:
                best, bi = d, i
        if best > eps and bi is not None:
            keep[bi] = True
            stack.append((a, bi))
            stack.append((bi, b))
    return [p for p, k in zip(pts, keep) if k]


def main():
    name = sys.argv[1] if len(sys.argv) > 1 else "vilsbiburg"
    bbox = [float(x) for x in sys.argv[2:6]] if len(sys.argv) >= 6 else [48.395, 12.275, 48.505, 12.44]
    here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    out = os.path.join(here, "android", "assets", "map_%s.js" % name)

    print("Lade Wege für %s ..." % name)
    els = fetch(*bbox)
    roads, raw = [], 0
    for e in els:
        tier = TIER.get(e.get("tags", {}).get("highway"))
        if tier is None:
            continue
        geom = [(round(n["lat"], 5), round(n["lon"], 5)) for n in (e.get("geometry") or []) if n.get("lat") is not None]
        if len(geom) < 2:
            continue
        raw += len(geom)
        simp = simplify(geom, EPS[tier])
        if len(simp) >= 2:
            roads.append([tier, [[p[0], p[1]] for p in simp]])

    data = {"name": name.capitalize(), "bbox": bbox, "roads": roads}
    txt = "window.MAPDATA=" + json.dumps(data, separators=(",", ":")) + ";\n"
    with open(out, "w") as f:
        f.write(txt)
    print("Wege: %d | Punkte roh: %d | vereinfacht: %d | Datei: %d KB"
          % (len(roads), raw, sum(len(r[1]) for r in roads), len(txt) // 1024))
    print(out)


if __name__ == "__main__":
    main()
