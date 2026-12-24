#!/usr/bin/env python3
"""Baut aus OpenStreetMap ein Ortsverzeichnis für die Timeline.

Ergebnis ist eine Textdatei mit einer Zeile je Ort:

    <lat>,<lon>,<art>,<name>

Sie liegt als Asset im Paket und wird beim Start gelesen. Kein Netz, keine
Kacheln, kein Google — nur eine Liste von Namen mit Koordinaten.
"""
import json
import os
import sys
import urllib.parse
import urllib.request

MIRRORS = [
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://overpass-api.de/api/interpreter",
]

TAGS = [
    ("shop", None), ("amenity", None), ("tourism", None), ("leisure", None),
    ("office", None), ("healthcare", None), ("craft", None), ("building", None),
]

# Arten, die als Aufenthaltsort nichts taugen
DROP_AMENITY = {
    "bench", "waste_basket", "bicycle_parking", "drinking_water", "fountain",
    "shelter", "clock", "post_box", "recycling", "vending_machine", "bbq",
    "grit_bin", "hunting_stand", "smoking_area", "watering_place", "toilets",
}


def query(bbox):
    s, w, n, e = bbox
    box = f"{s},{w},{n},{e}"
    parts = []
    for key, val in TAGS:
        parts.append(f'node["{key}"]["name"]({box});')
        parts.append(f'way["{key}"]["name"]({box});')
    body = f"[out:json][timeout:120];({''.join(parts)});out center tags;"
    data = urllib.parse.urlencode({"data": body}).encode()

    last = None
    for m in MIRRORS:
        try:
            req = urllib.request.Request(m, data=data, headers={"User-Agent": "timeline-places/1.0"})
            with urllib.request.urlopen(req, timeout=180) as r:
                return json.loads(r.read().decode())
        except Exception as ex:                     # Mirror kaputt oder gedrosselt
            last = ex
            print(f"  {m.split('/')[2]}: {ex}", file=sys.stderr)
    raise SystemExit(f"kein Mirror erreichbar: {last}")


def kind_of(tags):
    for k in ("shop", "amenity", "tourism", "leisure", "office", "healthcare", "craft"):
        if k in tags:
            return f"{k}={tags[k]}"
    if tags.get("building") not in (None, "yes"):
        return f"building={tags['building']}"
    return "building"


def main():
    bbox = (48.395, 12.275, 48.505, 12.44)
    name = "vilsbiburg"
    if len(sys.argv) > 1:
        name = sys.argv[1]
    if len(sys.argv) > 5:
        bbox = tuple(float(x) for x in sys.argv[2:6])

    print(f"Lade Orte für {name} …")
    js = query(bbox)
    rows = {}
    for el in js.get("elements", []):
        tags = el.get("tags") or {}
        nm = (tags.get("name") or "").strip()
        if not nm:
            continue
        lat = el.get("lat") or (el.get("center") or {}).get("lat")
        lon = el.get("lon") or (el.get("center") or {}).get("lon")
        if lat is None or lon is None:
            continue
        kind = kind_of(tags)
        if kind.startswith("amenity=") and kind.split("=", 1)[1] in DROP_AMENITY:
            continue
        key = (round(lat, 5), round(lon, 5), nm)
        rows[key] = kind

    out = [f"# Ortsverzeichnis {name} · Daten von OpenStreetMap, ODbL"]
    for (lat, lon, nm), kind in sorted(rows.items(), key=lambda x: x[0][2]):
        safe = nm.replace(",", " ").replace("\n", " ")
        out.append(f"{lat:.5f},{lon:.5f},{kind},{safe}")

    out_dir = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "android", "assets")
    path = os.path.join(out_dir, f"places_{name}.txt")
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(out) + "\n")
    print(f"{len(rows)} Orte → {path} ({len('\n'.join(out))/1024:.0f} KB)")


if __name__ == "__main__":
    main()
