#!/usr/bin/env bash
# 离线构建：javac + d8 + aapt2 + zipalign + apksigner，不依赖 Gradle / 网络。
# 产物：dist/hyper-island-pad.apk（libxposed Modern Xposed API 102）
set -euo pipefail
cd "$(dirname "$0")"

OUT_NAME="hyper-island-pad.apk"

SDK="${ANDROID_SDK_ROOT:-/opt/android-sdk/sdk}"
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
ANDROID_JAR="$SDK/platforms/android-36/android.jar"
API_JAR="vendor/libxposed-api-102.0.0.jar"
MIN_SDK=35
TARGET_SDK=36

[ -x "$BT/aapt2" ] || { echo "!!! 找不到 build-tools: $BT" >&2; exit 1; }
[ -f "$ANDROID_JAR" ] || { echo "!!! 找不到 android.jar: $ANDROID_JAR" >&2; exit 1; }
[ -f "$API_JAR" ] || { echo "!!! 缺少 $API_JAR" >&2; exit 1; }

VERSION_CODE="$(( $(date +%s) / 60 ))"
SRC_HASH="$(cat AndroidManifest.xml $(find src meta res -type f | sort) | sha256sum | cut -c1-7)"
VERSION_NAME="$(date +%Y%m%d)_${SRC_HASH}"
echo "[version] versionName=$VERSION_NAME versionCode=$VERSION_CODE"

rm -rf build
mkdir -p build/classes build/dex build/res build/apk dist

echo "[1/5] 编译 Java 源码"
javac -source 11 -target 11 -encoding UTF-8 -nowarn \
      -cp "$ANDROID_JAR:$API_JAR" -d build/classes $(find src -name '*.java' | sort)

echo "[2/5] d8 转 dex"
"$BT/d8" --release --min-api "$MIN_SDK" --lib "$ANDROID_JAR" \
      --output build/dex $(find build/classes -name '*.class')

echo "[3/5] 编译资源与清单"
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -I "$ANDROID_JAR" \
      --manifest AndroidManifest.xml \
      --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
      --min-sdk-version "$MIN_SDK" --target-sdk-version "$TARGET_SDK" \
      -o build/apk/unsigned.apk build/res.zip

echo "[4/5] 打包 classes.dex 与 META-INF/xposed 并对齐"
python3 - <<'PY'
import os, zipfile
apk = "build/apk/unsigned.apk"
with zipfile.ZipFile(apk, "a", zipfile.ZIP_STORED) as z:
    z.write("build/dex/classes.dex", "classes.dex")
    meta = "meta"
    for root, _, names in os.walk(meta):
        for n in sorted(names):
            full = os.path.join(root, n)
            z.write(full, os.path.relpath(full, meta))
PY
"$BT/zipalign" -f -p 4 build/apk/unsigned.apk build/apk/aligned.apk

echo "[5/5] 签名与校验"
[ -f keystore/hyper-island-pad.pass ] || { echo "!!! 缺少 keystore/hyper-island-pad.pass" >&2; exit 1; }
HIP_KS_PASS="$(head -n 1 keystore/hyper-island-pad.pass)"
HIP_KEY_PASS="$HIP_KS_PASS"
export HIP_KS_PASS HIP_KEY_PASS

"$BT/apksigner" sign \
      --v1-signing-enabled true --v2-signing-enabled true \
      --v3-signing-enabled true --v4-signing-enabled false \
      --ks keystore/hyper-island-pad.jks \
      --ks-key-alias hyper-island-pad \
      --ks-pass env:HIP_KS_PASS \
      --key-pass env:HIP_KEY_PASS \
      --out "dist/$OUT_NAME" build/apk/aligned.apk
"$BT/apksigner" verify --print-certs "dist/$OUT_NAME" | head -3

echo
echo "产物: dist/$OUT_NAME"
ls -l "dist/$OUT_NAME"
sha256sum "dist/$OUT_NAME"
