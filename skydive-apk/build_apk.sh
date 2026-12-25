#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
LATEST_BT="$(ls -1 "$ANDROID_HOME/build-tools" | sort -V | tail -n 1)"
BUILD_TOOLS="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/$LATEST_BT}"
ANDROID_JAR="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-34/android.jar}"

rm -rf build dist
mkdir -p build/gen build/classes build/dex dist

echo "[1/6] Compiling resources with aapt2 ($LATEST_BT)..."
"$BUILD_TOOLS/aapt2" compile --dir res -o build/res.zip

"$BUILD_TOOLS/aapt2" link \
  -o build/unaligned.apk \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  --java build/gen \
  --auto-add-overlay \
  build/res.zip

echo "[2/6] Compiling Java sources (strict -Xlint:all -Werror)..."
mapfile -t JAVA_FILES < <(find build/gen src -name "*.java" | sort)
javac -source 11 -target 11 -Xlint:all,-options -Werror -encoding UTF-8 -cp "$ANDROID_JAR" -d build/classes "${JAVA_FILES[@]}"

echo "[3/6] Dexing bytecode with d8..."
mapfile -t CLASS_FILES < <(find build/classes -name "*.class" | sort)
"$BUILD_TOOLS/d8" --lib "$ANDROID_JAR" --min-api 26 --output build/dex "${CLASS_FILES[@]}"

python3 - <<'PY'
import zipfile
with zipfile.ZipFile("build/unaligned.apk", "a", compression=zipfile.ZIP_DEFLATED) as zf:
    zf.write("build/dex/classes.dex", "classes.dex")
PY

echo "[4/6] Aligning APK..."
"$BUILD_TOOLS/zipalign" -f -p 4 build/unaligned.apk build/aligned.apk

echo "[5/6] Signing APK (v1 + v2 + v3) -> dist/17.apk & dist/SkyDive-Freefall.apk..."
keytool -genkeypair \
  -keystore build/skydive.keystore \
  -storepass skydive123 \
  -keypass skydive123 \
  -alias skydive \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -dname "CN=17 AI,O=Freefall,C=TR" >/dev/null 2>&1

"$BUILD_TOOLS/apksigner" sign \
  --ks build/skydive.keystore \
  --ks-pass pass:skydive123 \
  --key-pass pass:skydive123 \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out dist/17.apk \
  build/aligned.apk

cp -f dist/17.apk dist/SkyDive-Freefall.apk

echo "[6/6] Verifying APK..."
"$BUILD_TOOLS/apksigner" verify --verbose dist/17.apk
"$BUILD_TOOLS/aapt2" dump badging dist/17.apk | awk 'NR<=20'
ls -lh dist/17.apk dist/SkyDive-Freefall.apk
