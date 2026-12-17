#!/usr/bin/env bash
# Manual lightweight Android build: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# No Gradle, no AndroidX, no external dependencies.
set -euo pipefail

APP_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_ROOT="$HOME/workspace/android-build"
export JAVA_HOME="$BUILD_ROOT/jdk-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
export JAVA_TOOL_OPTIONS="-Xmx512m"

SDK="$BUILD_ROOT/sdk"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
WORK="$APP_DIR/build"
OUT_APK="$APP_DIR/AbedFlow.apk"
KEYSTORE="$APP_DIR/debug.keystore"

rm -rf "$WORK"
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/gen"

echo "== aapt2 compile =="
"$BT/aapt2" compile --dir "$APP_DIR/res" -o "$WORK/res.zip"

echo "== aapt2 link =="
"$BT/aapt2" link -o "$WORK/unsigned.apk" \
    -I "$ANDROID_JAR" \
    --manifest "$APP_DIR/AndroidManifest.xml" \
    --min-sdk-version 26 \
    --target-sdk-version 34 \
    --version-code 4 \
    --version-name "1.3" \
    --java "$WORK/gen" \
    "$WORK/res.zip"

echo "== javac =="
find "$APP_DIR/src" "$WORK/gen" -name "*.java" > "$WORK/sources.txt"
javac -source 8 -target 8 -encoding UTF-8 \
    -bootclasspath "$ANDROID_JAR" \
    -d "$WORK/classes" \
    @"$WORK/sources.txt"

echo "== d8 =="
find "$WORK/classes" -name "*.class" > "$WORK/classes.txt"
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 \
    --output "$WORK/dex" \
    @"$WORK/classes.txt"

echo "== package =="
cp "$WORK/unsigned.apk" "$WORK/with-dex.apk"
(cd "$WORK/dex" && zip -q "$WORK/with-dex.apk" classes.dex)

echo "== zipalign =="
"$BT/zipalign" -f 4 "$WORK/with-dex.apk" "$WORK/aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
    echo "== generating debug keystore =="
    keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Android Debug,O=Android,C=US"
fi

echo "== sign =="
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android \
    --key-pass pass:android --ks-key-alias androiddebugkey \
    --out "$OUT_APK" "$WORK/aligned.apk"

echo "== verify =="
"$BT/apksigner" verify --verbose "$OUT_APK"
"$BT/aapt2" dump badging "$OUT_APK" > "$WORK/badging.txt"
head -8 "$WORK/badging.txt"
ls -la "$OUT_APK"
echo "BUILD OK: $OUT_APK"
