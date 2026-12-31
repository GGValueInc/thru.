#!/usr/bin/env python3
"""Writes the files of a package release into an empty folder, with flat names.

    packs/catalog.json         -> catalog.json
    packs/<id>.json            -> pack-<id>.json
    packs/<id>.stations.txt    -> pack-<id>.stations.txt

Stops if a file is missing or differs from the catalog. Nothing is uploaded; see
docs/Package_Release.md.

Usage: python3 tools/make_release.py <empty folder>
"""
import hashlib
import json
import os
import shutil
import sys

PACKS = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "packs")


def problems(catalog):
    for p in catalog["packages"]:
        path = os.path.join(PACKS, p["id"] + ".json")
        if not os.path.exists(path):
            yield f"{path} is missing"
        elif os.path.getsize(path) != p["size"]:
            yield f"{path} has not the size in the catalog"
        path = os.path.join(PACKS, p["id"] + ".stations.txt")
        if os.path.exists(path) != ("stations" in p):
            yield f"{path}: file and catalog disagree"
        elif "stations" in p:
            with open(path, "rb") as f:
                head, body = f.read().split(b"\n", 1)
            version = hashlib.sha256(body).hexdigest()[:16]
            if version != p["stations"]["version"] or not head.endswith(version.encode()):
                yield f"{path} has not the version in the catalog"


def main():
    if len(sys.argv) != 2 or sys.argv[1].startswith("-"):
        sys.exit(__doc__)
    out = sys.argv[1]
    with open(os.path.join(PACKS, "catalog.json"), encoding="utf-8") as f:
        catalog = json.load(f)
    found = list(problems(catalog))
    if found:
        sys.exit("\n".join(found))
    os.makedirs(out, exist_ok=True)
    if os.listdir(out):
        sys.exit(f"{out} is not empty")
    names = {}
    for p in catalog["packages"]:
        for end in [".json"] + ([".stations.txt"] if "stations" in p else []):
            names["pack-" + p["id"] + end] = p["id"] + end
    names["catalog.json"] = "catalog.json"
    for target, source in names.items():
        shutil.copyfile(os.path.join(PACKS, source), os.path.join(out, target))
        print(f"{os.path.getsize(os.path.join(out, target)):>12}  {target}")


if __name__ == "__main__":
    main()
