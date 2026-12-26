#!/usr/bin/env bash
# Timeline als WebView-APK: javac -> d8 -> aapt2 (mit -A assets) -> dex-Injektion
# -> zipalign -> apksigner. Keine Ressourcen ausser assets.
set -euo pipefail

VERSION_CODE=121
VERSION_NAME="0.28.14"

BASE_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$BASE_DIR"

# Toolchain paths come from the environment; the defaults only derive from $HOME.
ANDROID_SDK="${ANDROID_SDK:-$HOME/opt/android-sdk}"
JDK="${JDK:-$HOME/opt/jdk17}"
JAVA_HOME="$JDK"
PATH="$JDK/bin:$PATH"
export JAVA_HOME PATH

BUILD_TOOLS="$ANDROID_SDK/android-14"
ANDROID_JAR="$ANDROID_SDK/platforms/android-34/android.jar"
# THRU_DEBUG_WEB=1: Prüf-Variante mit WebView-Remote-Debugging, eigener Dateiname.
THRU_DEBUG_WEB="${THRU_DEBUG_WEB:-0}"
if [ "$THRU_DEBUG_WEB" = "1" ]; then VARIANT="debugweb-"; else VARIANT=""; fi
OUT="deploy/thru-${VARIANT}v${VERSION_NAME}.apk"

rm -rf build
mkdir -p build/classes build/dex deploy

# Serverdatei und Netzwerk-Richtlinie auch nach einem Abbruch wiederherstellen.
CONFIG_BACKUP=""
restore_server_files() {
    rm -f assets/packs_server.txt
    if [ -n "$CONFIG_BACKUP" ] && [ -f "$CONFIG_BACKUP" ]; then
        mv "$CONFIG_BACKUP" res/xml/pack_server_config.xml
    fi
}
trap restore_server_files EXIT

# Paketserver-Adresse: die echte Adresse liegt in packs_server.local (privat, nie
# im Repository) und kommt nur als Build-Asset ins Paket (Flo, 24.12.).
if [ -f packs_server.local ]; then
    cp packs_server.local assets/packs_server.txt
fi

# Netzwerk-Richtlinie: Cleartext nur für den konfigurierten Paketserver-Host.
# Der Host kommt aus packs_server.local, wird in die Ressource injiziert und
# der eingecheckte Platzhalterstand danach wiederhergestellt (kein Repo-Abdruck).
if [ -f packs_server.local ] && [ -f res/xml/pack_server_config.xml ]; then
    PACK_HOST=$(sed -E 's#https?://([^/:]+).*#\1#' packs_server.local)
    cp res/xml/pack_server_config.xml build/pack_server_config.orig.xml
    sed -i "s#<domain includeSubdomains=\"false\">localhost</domain>#<domain includeSubdomains=\"false\">${PACK_HOST}</domain>#" res/xml/pack_server_config.xml
    CONFIG_BACKUP="build/pack_server_config.orig.xml"
fi

find src -name '*.java' > build/sources.txt
# Prüf-Variante: THRU_DEBUG_WEB=1 schaltet das WebView-Remote-Debugging ein
# (chrome://inspect). Die Release-APK bleibt ohne Debugging (Standard).
THRU_DEBUG_WEB="${THRU_DEBUG_WEB:-0}"
mkdir -p build/debugflag/de/ggvalueinc/thru
printf 'package de.ggvalueinc.thru;\n\n/** Vom Build gesetzt; nicht von Hand ändern. */\nfinal class DebugFlag {\n    static final boolean WEB = %s;\n}\n' \
    "$([ "$THRU_DEBUG_WEB" = "1" ] && echo true || echo false)" > build/debugflag/de/ggvalueinc/thru/DebugFlag.java
echo "build/debugflag/de/ggvalueinc/thru/DebugFlag.java" >> build/sources.txt
# Zug von oben (Flo 24.12.): Das native SwipeRefreshLayout kommt aus der
# AndroidX-Bibliothek. Die Kleinklassen liegen als Jars in libs/, die R-
# Tabelle und die Ressourcen der Kernbibliothek kommen aus ihrer AAR.
if [ -f libs/androidx-core-1.1.0.aar ]; then
    rm -rf build/core-res && mkdir -p build/core-res
    unzip -o -q libs/androidx-core-1.1.0.aar -d build/core-res
fi
LIBS_JARS=""
for j in libs/*.jar; do [ -f "$j" ] && LIBS_JARS="$LIBS_JARS:$j"; done
CP="$ANDROID_JAR$LIBS_JARS"
[ -f build/core-res/classes.jar ] && CP="$CP:build/core-res/classes.jar"
"$JDK/bin/javac" --release 8 -cp "$CP" -d build/classes @build/sources.txt

# Bibliotheks-R-Klasse (androidx.core.R): Die Namen stehen in der R-Tabelle
# der AAR, die Werte erst nach dem Einlinken der Bibliotheks-Ressourcen ins
# App-Paket (--emit-ids). Ohne diese Klasse stuerzt ViewCompat im Klassenlader ab.
if [ -d build/core-res/res ]; then
    "$BUILD_TOOLS/aapt2" compile --dir res -o build/res.zip
    "$BUILD_TOOLS/aapt2" compile --dir build/core-res/res -o build/core-res.zip
    RES_MERGED="build/res.zip build/core-res.zip"
else
    "$BUILD_TOOLS/aapt2" compile --dir res -o build/res.zip
    RES_MERGED="build/res.zip"
fi

"$BUILD_TOOLS/aapt2" link -o build/unsigned.apk -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml $RES_MERGED \
    -A assets \
    --emit-ids build/resources.ids \
    --min-sdk-version 28 --target-sdk-version 34 \
    --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"

if [ -f build/core-res/R.txt ]; then
python3 - build/core-res/R.txt build/resources.ids build/gen <<'PYGENLIBR'
# Erzeugt androidx/core/R: Namen entstammen der R-Tabelle der AAR, Werte der
# Id-Tabelle des App-Abgleichs. Stilistische Felder der Bibliothek, die keinen
# Namen im Abgleich haben, bleiben auf ihrem Platzhalterwert stehen.
import re, sys, os
rtxt, idsf, outdir = sys.argv[1:4]
ids = {}
for line in open(idsf):
    s = line.strip()
    m = re.match(r'^(?:[^:]+:)?(\w+)/(\w+)\s*=\s*(0x[0-9a-fA-F]+)\s*$', s) or \
        re.match(r'^(\w+)\s+(\w+)\s+(0x[0-9a-fA-F]+)\s*$', s)
    if m: ids[(m.group(1), m.group(2))] = int(m.group(3), 16)
groups, arrays, idxlines = {}, [], []
for line in open(rtxt):
    s = line.strip()
    m = re.match(r'^int\[\]\s+styleable\s+(\w+)\s+\{(.*)\}$', s)
    if m:
        arrays.append([m.group(1), [int(v.strip(), 16) for v in m.group(2).split(',')]])
        continue
    m = re.match(r'^int\s+styleable\s+(\w+)_(\w+)\s+(\d+)$', s)
    if m:
        idxlines.append((m.group(1), m.group(2), int(m.group(3))))
        continue
    m = re.match(r'^int\s+(\w+)\s+(\w+)\s+(0x[0-9a-fA-F]+|\d+)$', s)
    if m:
        typ, name = m.group(1), m.group(2)
        if typ == 'styleable': continue
        v = ids.get((typ, name))
        if v is not None: groups.setdefault(typ, []).append((name, v))
idxmap = {}
for sn, fname, i in idxlines: idxmap.setdefault(sn, {})[i] = fname
lines = ['package androidx.core;', 'public final class R {']
for typ in sorted(groups):
    if typ == 'styleable': continue
    lines.append('    public static final class %s {' % typ)
    for name, v in groups[typ]:
        lines.append('        public static int %s = 0x%x;' % (name, v))
    lines.append('    }')
lines.append('    public static final class styleable {')
for name, vals in arrays:
    names = idxmap.get(name, {})
    out = []
    for i, v in enumerate(vals):
        if v == 0:
            fname = names.get(i, '')
            attr = fname[len('android_'):] if fname.startswith('android_') else fname
            v = ids.get(('attr', attr), 0)
        out.append('0x%x' % v)
    lines.append('        public static int[] %s = { %s };' % (name, ', '.join(out)))
for sn, fname, i in idxlines:
    lines.append('        public static int %s_%s = %d;' % (sn, fname, i))
lines.append('    }')
lines.append('}')
path = os.path.join(outdir, 'androidx', 'core')
os.makedirs(path, exist_ok=True)
open(os.path.join(path, 'R.java'), 'w').write('\n'.join(lines) + '\n')
PYGENLIBR
"$JDK/bin/javac" --release 8 -cp "$ANDROID_JAR" -d build/classes $(find build/gen -name '*.java')
fi

find build/classes -name '*.class' > build/classes.txt
DEX_ARGS=""
for j in libs/*.jar; do [ -f "$j" ] && DEX_ARGS="$DEX_ARGS $j"; done
[ -f build/core-res/classes.jar ] && DEX_ARGS="$DEX_ARGS build/core-res/classes.jar"
"$JDK/bin/java" -cp "$BUILD_TOOLS/lib/d8.jar" com.android.tools.r8.D8 \
    --release --min-api 28 --lib "$ANDROID_JAR" --output build/dex \
    @build/classes.txt $DEX_ARGS

cd build/dex
python3 - "$BASE_DIR/build/unsigned.apk" "classes.dex" <<'PY'
import sys, zipfile
apk_path = sys.argv[1]
entry = sys.argv[2]
with zipfile.ZipFile(apk_path, 'a', compression=zipfile.ZIP_STORED) as zf:
    zf.write(entry, entry)
PY
cd "$BASE_DIR"
unzip -l build/unsigned.apk | grep -E 'classes.dex|assets/'

"$BUILD_TOOLS/zipalign" -f 4 build/unsigned.apk build/aligned.apk

if [ ! -f debug.keystore ]; then
    "$JDK/bin/keytool" -genkeypair -v -keystore debug.keystore -alias app \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass timeline -keypass timeline \
        -dname "CN=thru., OU=Flo, O=privat"
fi

"$BUILD_TOOLS/apksigner" sign --ks debug.keystore --ks-pass pass:timeline \
    --min-sdk-version 28 --v1-signing-enabled true --v2-signing-enabled true \
    --v3-signing-enabled false \
    --out "$OUT" build/aligned.apk
# v2 muss an sein und v3 aus: apksigner 0.9 schreibt bei aktivem v3 nur das
# v3-Schema, und der Package-Installer von Android 11+ verlangt für Apps mit
# targetSdk 30+ ein v2-Schema. v3-only endet dort als „Paket ungültig".
"$BUILD_TOOLS/apksigner" verify --print-certs "$OUT"
$BUILD_TOOLS/aapt2 dump badging "$OUT"
ls -lh "$OUT"
