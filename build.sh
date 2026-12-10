#!/usr/bin/env bash
# Compila o KGF Remote em um APK assinado (debug), sem Gradle/Android Studio.
set -e

ROOT="$(cd "$(dirname "$0")" && pwd)"
APP="$ROOT/app"
SDK="$ROOT/sdk/android-34/android.jar"
OUT="$ROOT/build"
APK="$ROOT/KGF-Remote.apk"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "[1/6] compilando recursos (aapt2)"
aapt2 compile --dir "$APP/res" -o "$OUT/res.zip"

echo "[2/6] linkando APK base (aapt2)"
aapt2 link -o "$OUT/base.apk" -I "$SDK" \
  --manifest "$APP/AndroidManifest.xml" \
  -R "$OUT/res.zip" \
  --java "$OUT/gen" \
  -A "$APP/assets" \
  --auto-add-overlay

echo "[3/6] compilando Java (javac)"
find "$APP/src" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -source 8 -target 8 -bootclasspath "$SDK" -d "$OUT/classes" @"$OUT/sources.txt"

echo "[4/6] convertendo para DEX (d8)"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
d8 --lib "$SDK" --min-api 24 --output "$OUT/dex" @"$OUT/classes.txt"

echo "[5/6] empacotando classes.dex"
cd "$OUT"
cp base.apk unsigned.apk
zip -q -j unsigned.apk "$OUT/dex/classes.dex"
unzip -l unsigned.apk | grep -E 'classes.dex|resources.arsc' || true

echo "[6/6] assinando (apksigner)"
if [ ! -f "$ROOT/debug.keystore" ]; then
  keytool -genkeypair -keystore "$ROOT/debug.keystore" -alias androiddebugkey \
    -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
apksigner sign --ks "$ROOT/debug.keystore" --ks-pass pass:android --key-pass pass:android \
  --out "$APK" "$OUT/unsigned.apk"
apksigner verify --print-certs "$APK" | head -4

ls -la "$APK"
echo "BUILD_DONE"
