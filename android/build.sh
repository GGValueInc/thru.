#!/usr/bin/env bash
# thru. release build: Gradle (needed for MapLibre), then the checks every APK has to
# pass before it is handed out. Settings live in build.gradle; versions live here.
set -euo pipefail

VERSION_CODE=136
VERSION_NAME="0.30"

BASE_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$BASE_DIR"

# Toolchain paths come from the environment; the defaults only derive from $HOME.
export ANDROID_HOME="${ANDROID_SDK:-$HOME/opt/android-sdk}"
export JAVA_HOME="${JDK:-$HOME/opt/jdk17}"
export PATH="$JAVA_HOME/bin:$PATH"
GRADLE="${GRADLE:-$HOME/opt/gradle-8.11.1/bin/gradle}"
BUILD_TOOLS="$ANDROID_HOME/build-tools/34.0.0"

# THRU_DEBUG_WEB=1: test variant with WebView remote debugging, own file name.
# Build secrets live outside the repo (chmod 600), never in this file.
[ -f "$HOME/.config/thru/build.env" ] && . "$HOME/.config/thru/build.env" && export THRU_DEBUG_PASS
if [ "${THRU_DEBUG_WEB:-0}" = "1" ]; then VARIANT="debugweb-"; else VARIANT=""; fi
OUT="deploy/thru-${VARIANT}v${VERSION_NAME}.apk"

if [ ! -f debug.keystore ]; then
    "$JAVA_HOME/bin/keytool" -genkeypair -v -keystore debug.keystore -alias app \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass "$THRU_DEBUG_PASS" -keypass "$THRU_DEBUG_PASS" \
        -dname "CN=thru., OU=Flo, O=privat"
fi

# Always from scratch: nothing of an earlier build can end up in the APK.
rm -rf build-gradle
"$GRADLE" --console=plain -q assembleRelease
bash check_assets.sh build-gradle/outputs/apk/release/thru-release.apk
mkdir -p deploy
cp build-gradle/outputs/apk/release/thru-release.apk "$OUT"

# No Google Play Services: neither as a file nor as a class in any dex file.
if unzip -l "$OUT" | grep -qi 'com/google/android/gms'; then
    echo "Play Services files in $OUT" >&2; exit 1
fi
# A class definition counts; MapLibre 's own references to absent types would not.
CLASSES=$("$BUILD_TOOLS/dexdump" "$OUT" | grep "Class descriptor" || true)
if grep -q 'Lcom/google/android/gms/' <<<"$CLASSES"; then
    echo "Play Services classes in $OUT" >&2; exit 1
fi
# v2 on, v3 off: Android 11+ needs v2 for targetSdk 30+.
"$BUILD_TOOLS/apksigner" verify --print-certs "$OUT"
"$BUILD_TOOLS/aapt2" dump badging "$OUT"
ls -lh "$OUT"
