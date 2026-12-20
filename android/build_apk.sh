#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BUILD="$ROOT/build"
GEN="$BUILD/gen"
CLASSES="$BUILD/classes"
RES_FLAT="$BUILD/res_flat"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$SDK" || ! -d "$SDK" ]]; then
    echo "ERROR: ANDROID_HOME / ANDROID_SDK_ROOT is not set or does not exist." >&2
    exit 1
fi

BUILD_TOOLS="$(find "$SDK/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
PLATFORM_DIR="$(find "$SDK/platforms" -mindepth 1 -maxdepth 1 -type d -name 'android-*' | sort -V | tail -n 1)"
if [[ -z "$BUILD_TOOLS" || -z "$PLATFORM_DIR" ]]; then
    echo "ERROR: Android build-tools or platform jar not found under $SDK" >&2
    exit 1
fi

ANDROID_JAR="$PLATFORM_DIR/android.jar"
AAPT2="$BUILD_TOOLS/aapt2"
D8="$BUILD_TOOLS/d8"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"

echo "Using build-tools: $BUILD_TOOLS"
echo "Using platform:    $PLATFORM_DIR"

rm -rf "$BUILD"
mkdir -p "$GEN" "$CLASSES" "$RES_FLAT"

echo "[1/6] Compiling resources..."
"$AAPT2" compile --dir "$ROOT/res" -o "$RES_FLAT/res.zip"

echo "[2/6] Linking resources..."
UNSIGNED_APK="$BUILD/unsigned.apk"
"$AAPT2" link \
    -o "$UNSIGNED_APK" \
    -I "$ANDROID_JAR" \
    --manifest "$ROOT/AndroidManifest.xml" \
    --java "$GEN" \
    --min-sdk-version 26 \
    --target-sdk-version 35 \
    "$RES_FLAT/res.zip"

echo "[3/6] Compiling Java sources..."
mapfile -t JAVA_FILES < <(find "$ROOT/src" "$GEN" -name '*.java')
javac --release 11 -cp "$ANDROID_JAR" -d "$CLASSES" "${JAVA_FILES[@]}"

echo "[4/6] Dexing with d8..."
mapfile -t CLASS_FILES < <(find "$CLASSES" -name '*.class')
"$D8" --min-api 26 --lib "$ANDROID_JAR" --output "$BUILD" "${CLASS_FILES[@]}"

echo "[5/6] Packaging & zipaligning..."
(cd "$BUILD" && jar uf "$UNSIGNED_APK" classes.dex)
ALIGNED_APK="$BUILD/aligned.apk"
"$ZIPALIGN" -f -p 4 "$UNSIGNED_APK" "$ALIGNED_APK"

echo "[6/6] Signing APK..."
KEYSTORE="${KEYSTORE_PATH:-$ROOT/debug.keystore}"
KS_PASS="${KEYSTORE_PASS:-android}"
KEY_ALIAS="${KEY_ALIAS:-n3joystick}"
KEY_PASS="${KEY_PASS:-android}"

if [[ ! -f "$KEYSTORE" ]]; then
    keytool -genkeypair -v -keystore "$KEYSTORE" \
        -storepass "$KS_PASS" -keypass "$KEY_PASS" \
        -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=N3Joystick,O=Community,C=US" >/dev/null 2>&1
fi

OUT_APK="$ROOT/N3Joystick.apk"
"$APKSIGNER" sign \
    --ks "$KEYSTORE" \
    --ks-pass "pass:$KS_PASS" \
    --key-pass "pass:$KEY_PASS" \
    --ks-key-alias "$KEY_ALIAS" \
    --out "$OUT_APK" \
    "$ALIGNED_APK"

"$APKSIGNER" verify --verbose "$OUT_APK"
echo "SUCCESS: $OUT_APK ($(wc -c < "$OUT_APK") bytes)"
