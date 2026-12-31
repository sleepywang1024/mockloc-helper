#!/usr/bin/env bash
# Offline APK build using the local Android SDK (no Gradle / no network needed).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
w() { cygpath -w "$1"; }

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ]; then
  echo "ERROR: ANDROID_HOME is not set" >&2
  exit 1
fi

BUILD_TOOLS="$SDK/build-tools/36.0.0"
ANDROID_JAR="$SDK/platforms/android-36/android.jar"
[ -f "$ANDROID_JAR" ] || { echo "ERROR: missing $ANDROID_JAR" >&2; exit 1; }

OUT="$ROOT/app/build/manual"
rm -rf "$OUT"
mkdir -p "$OUT/obj" "$OUT/gen" "$OUT/dex"

echo "[1/6] compile resources"
"$BUILD_TOOLS/aapt2.exe" compile --dir "$(w "$ROOT/app/src/main/res")" -o "$(w "$OUT/res.zip")"

echo "[2/6] link manifest"
"$BUILD_TOOLS/aapt2.exe" link \
  -I "$(w "$ANDROID_JAR")" \
  --manifest "$(w "$ROOT/app/src/main/AndroidManifest.xml")" \
  -R "$(w "$OUT/res.zip")" \
  --auto-add-overlay \
  --min-sdk-version 23 --target-sdk-version 36 \
  --java "$(w "$OUT/gen")" \
  -o "$(w "$OUT/base.apk")"

echo "[3/6] javac"
JAVA_SRCS=()
while IFS= read -r f; do JAVA_SRCS+=("$(w "$f")"); done < <(find "$ROOT/app/src/main/java" -name '*.java')
while IFS= read -r f; do JAVA_SRCS+=("$(w "$f")"); done < <(find "$OUT/gen" -name '*.java')
javac --release 17 -cp "$(w "$ANDROID_JAR")" -d "$(w "$OUT/obj")" "${JAVA_SRCS[@]}"

echo "[4/6] d8"
CLASSES=()
while IFS= read -r f; do CLASSES+=("$(w "$f")"); done < <(find "$OUT/obj" -name '*.class')
"$BUILD_TOOLS/d8.bat" --min-api 23 --lib "$(w "$ANDROID_JAR")" --output "$(w "$OUT/dex")" "${CLASSES[@]}"

echo "[5/6] pack classes.dex + zipalign"
python -c "
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(sys.argv[2], 'classes.dex')
" "$(w "$OUT/base.apk")" "$(w "$OUT/dex/classes.dex")"
"$BUILD_TOOLS/zipalign.exe" -f 4 "$(w "$OUT/base.apk")" "$(w "$OUT/aligned.apk")"

echo "[6/6] sign with debug keystore"
KS="${MOCKLOC_KEYSTORE:-$HOME/.android/debug.keystore}"
if [ ! -f "$KS" ]; then
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -v -keystore "$KS" -storepass android -alias androiddebugkey \
    -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null
fi
"$BUILD_TOOLS/apksigner.bat" sign \
  --ks "$(w "$KS")" --ks-pass pass:android --key-pass pass:android \
  --out "$(w "$ROOT/mockloc-helper.apk")" "$(w "$OUT/aligned.apk")"

echo "DONE: $ROOT/mockloc-helper.apk"
"$BUILD_TOOLS/apksigner.bat" verify --print-certs "$(w "$ROOT/mockloc-helper.apk")" | head -5
