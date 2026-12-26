#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
PARENT_DIR="$(cd "$ROOT_DIR/.." && pwd)"
SDK_DIR="${ANDROID_SDK_ROOT:-$HOME/.local/share/android-sdk}"
BUILD_TOOLS="$SDK_DIR/build-tools/34.0.0"
PLATFORM_JAR="$SDK_DIR/platforms/android-29/android.jar"

JAVA_HOME="$(mise where java@temurin-17)"
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$BUILD_TOOLS:$PATH"

# Reuse launcher icons from watch app
mkdir -p "$ROOT_DIR/res"
for d in mipmap-xhdpi mipmap-xxhdpi mipmap-xxxhdpi; do
  mkdir -p "$ROOT_DIR/res/$d"
  cp -f "$PARENT_DIR/res/$d/ic_launcher.png" "$ROOT_DIR/res/$d/ic_launcher.png"
done

BUILD_DIR="$ROOT_DIR/build"
rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/res_compiled" "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex"

aapt2 compile --dir "$ROOT_DIR/res" -o "$BUILD_DIR/res_compiled/resources.zip"

aapt2 link \
  -I "$PLATFORM_JAR" \
  --manifest "$ROOT_DIR/AndroidManifest.xml" \
  -o "$BUILD_DIR/app-unaligned.apk" \
  --java "$BUILD_DIR/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 29 \
  "$BUILD_DIR/res_compiled/resources.zip"

find "$ROOT_DIR/src" "$BUILD_DIR/gen" -name "*.java" > "$BUILD_DIR/sources.txt"
javac \
  -source 1.8 -target 1.8 \
  -bootclasspath "$PLATFORM_JAR:$BUILD_TOOLS/core-lambda-stubs.jar" \
  -classpath "$PLATFORM_JAR" \
  -d "$BUILD_DIR/classes" \
  @"$BUILD_DIR/sources.txt"

CLASS_FILES=()
while IFS= read -r -d '' f; do
  CLASS_FILES+=("$f")
done < <(find "$BUILD_DIR/classes" -name "*.class" -print0)

d8 \
  --release \
  --min-api 26 \
  --lib "$PLATFORM_JAR" \
  --output "$BUILD_DIR/dex" \
  "${CLASS_FILES[@]}"

(cd "$BUILD_DIR/dex" && zip -q -u "$BUILD_DIR/app-unaligned.apk" classes.dex)
zipalign -f -p 4 "$BUILD_DIR/app-unaligned.apk" "$BUILD_DIR/app-aligned.apk"

[ -f "$PARENT_DIR/.env.local" ] && source "$PARENT_DIR/.env.local"
export KEYSTORE_PASS
KEYSTORE="${KEYSTORE_PATH:-$PARENT_DIR/mir-wallet-hw3.jks}"
KEY_ALIAS="${KEYSTORE_ALIAS:-mirwallet}"
if [ -z "${KEYSTORE_PASS:-}" ]; then
  echo "Set KEYSTORE_PASS env var (or put it in .env.local)" >&2
  exit 1
fi
OUT_APK="$PARENT_DIR/MirPayWatchInstaller.apk"
apksigner sign \
  --ks "$KEYSTORE" \
  --ks-pass env:KEYSTORE_PASS \
  --key-pass env:KEYSTORE_PASS \
  --ks-key-alias "$KEY_ALIAS" \
  --v1-signing-enabled false \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "$OUT_APK" \
  "$BUILD_DIR/app-aligned.apk"

apksigner verify --verbose "$OUT_APK"
ls -lh "$OUT_APK"
