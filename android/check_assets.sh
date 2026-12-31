#!/usr/bin/env bash
# usage: check_assets.sh <apk or folder of merged assets>
# Fails unless exactly the expected assets are inside: the app, the world map and the station
# lists of the areas in packs/catalog.json. Anything else, a map or a place list of a small
# area above all, must not be handed out.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"

if [ -d "$1" ]; then
    FOUND=$(cd "$1" && find . -type f | sed 's|^\./||')
else
    # dexopt/ is written by the Android Gradle plugin itself.
    FOUND=$(unzip -Z1 "$1" 'assets/*' | sed 's|^assets/||' | grep -v '^dexopt/baseline\.profm\?$')
fi
EXPECTED=$(
    printf '%s\n' app.html map/style.json map/style-offline.json map/style-online.json map/world.pmtiles
    python3 -I -c 'import json, sys
for p in json.load(open(sys.argv[1], encoding="utf-8"))["packages"]: print("stations/%s.stations.txt" % p["id"])' "$HERE/../packs/catalog.json"
    if [ -f "$HERE/packs_server.local" ]; then echo packs_server.txt; fi
)
if ! diff <(LC_ALL=C sort <<<"$EXPECTED") <(LC_ALL=C sort <<<"$FOUND"); then
    echo "assets differ from the expected ones in $1 (< missing, > not allowed)" >&2
    exit 1
fi
echo "assets as expected: $(wc -l <<<"$FOUND") files"
