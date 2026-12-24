#!/usr/bin/env bash
# Timeline als WebView-APK: javac -> d8 -> aapt2 (mit -A assets) -> dex-Injektion
# -> zipalign -> apksigner. Gradle-frei, keine Ressourcen ausser assets.
set -euo pipefail

VERSION_CODE=108
VERSION_NAME="0.28.1"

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
OUT="deploy/thru-v${VERSION_NAME}.apk"

rm -rf build
mkdir -p build/classes build/dex deploy

# Paketserver-Adresse: die echte Adresse liegt in packs_server.local (privat, nie
# im Repository) und kommt nur als Build-Asset ins Paket (Flo, 24.12.).
if [ -f packs_server.local ]; then
    cp packs_server.local assets/packs_server.txt
fi

# Netzwerk-Richtlinie: Cleartext nur für den konfigurierten Paketserver-Host.
# Der Host kommt aus packs_server.local, wird in die Ressource injiziert und
# der eingecheckte Platzhalterstand danach wiederhergestellt (kein Repo-Abdruck).
CONFIG_BACKUP=""
if [ -f packs_server.local ] && [ -f res/xml/pack_server_config.xml ]; then
    PACK_HOST=$(sed -E 's#https?://([^/:]+).*#\1#' packs_server.local)
    cp res/xml/pack_server_config.xml build/pack_server_config.orig.xml
    sed -i "s#<domain includeSubdomains=\"false\">localhost</domain>#<domain includeSubdomains=\"false\">${PACK_HOST}</domain>#" res/xml/pack_server_config.xml
    CONFIG_BACKUP="build/pack_server_config.orig.xml"
fi

find src -name '*.java' > build/sources.txt
"$JDK/bin/javac" --release 8 -cp "$ANDROID_JAR" -d build/classes @build/sources.txt

find build/classes -name '*.class' > build/classes.txt
"$JDK/bin/java" -cp "$BUILD_TOOLS/lib/d8.jar" com.android.tools.r8.D8 \
    --release --min-api 28 --lib "$ANDROID_JAR" --output build/dex @build/classes.txt

"$BUILD_TOOLS/aapt2" compile --dir res -o build/res.zip

"$BUILD_TOOLS/aapt2" link -o build/unsigned.apk -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml build/res.zip \
    -A assets \
    --min-sdk-version 28 --target-sdk-version 34 \
    --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"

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
rm -f assets/packs_server.txt
if [ -n "$CONFIG_BACKUP" ]; then
    mv "$CONFIG_BACKUP" res/xml/pack_server_config.xml
fi
ls -lh "$OUT"
