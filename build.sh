#!/usr/bin/env bash
# 拾页 APK 构建：aapt(v1) + javac + d8 + zipalign + apksigner
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${SDK:-/usr/lib/android-sdk}"
AJ="$(ls -1 "$SDK"/platforms/*/android.jar 2>/dev/null | tail -1)"
[ -n "$AJ" ] || { echo "找不到 android.jar"; exit 1; }

BUILD="$ROOT/build"
rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/obj" "$BUILD/dex"

echo "==> android.jar: $AJ"

echo "==> 生成 R.java"
aapt package -f -m -J "$BUILD/gen" \
  -M "$ROOT/AndroidManifest.xml" -S "$ROOT/res" -I "$AJ"

echo "==> 编译 Java"
find "$ROOT/java" "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options \
  -bootclasspath "$AJ" -classpath "$AJ" \
  -d "$BUILD/obj" @"$BUILD/sources.txt" 2>&1 | grep -v 'bootstrap class path' || true

echo "==> dex"
if command -v d8 >/dev/null 2>&1; then
  d8 --release --lib "$AJ" --min-api 24 --output "$BUILD/dex" \
    $(find "$BUILD/obj" -name '*.class')
else
  java -jar /usr/lib/android-sdk/build-tools/debian/lib/dx.jar --dex \
    --output="$BUILD/dex/classes.dex" "$BUILD/obj"
fi

echo "==> 打包资源"
aapt package -f \
  -M "$ROOT/AndroidManifest.xml" -S "$ROOT/res" -A "$ROOT/assets" \
  -I "$AJ" -F "$BUILD/app.unsigned.apk"

( cd "$BUILD/dex" && zip -q -j "$BUILD/app.unsigned.apk" classes.dex )

echo "==> 对齐"
zipalign -f -p 4 "$BUILD/app.unsigned.apk" "$BUILD/app.aligned.apk"

KS="$ROOT/release.keystore"
if [ ! -f "$KS" ]; then
  echo "==> 生成签名密钥"
  keytool -genkeypair -v -keystore "$KS" -alias pickpage \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass dshpickpage -keypass dshpickpage \
    -dname "CN=PickPage, OU=DSH, O=DSH, L=Local, S=Local, C=CN" >/dev/null 2>&1
fi

echo "==> 签名"
apksigner sign --ks "$KS" --ks-pass pass:dshpickpage --key-pass pass:dshpickpage \
  --out "$ROOT/pickpage.apk" "$BUILD/app.aligned.apk"

echo "==> 校验"
apksigner verify --print-certs "$ROOT/pickpage.apk" | head -4
ls -lh "$ROOT/pickpage.apk"
