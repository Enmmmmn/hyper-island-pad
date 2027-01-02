#!/usr/bin/env bash
# 离线构建：javac + d8 + aapt2 + zipalign + apksigner，不依赖 Gradle / 网络。
# 产物：dist/hyper-island-pad.apk（libxposed Modern Xposed API 102）
# 可通过环境变量覆盖：ANDROID_SDK_ROOT / ANDROID_HOME、ANDROID_JAR、KS_PATH、KS_ALIAS、KS_PASS_FILE
set -euo pipefail
cd "$(dirname "$0")"

OUT_NAME="hyper-island-pad.apk"
API_JAR="vendor/libxposed-api-102.0.0.jar"
MIN_SDK=35
TARGET_SDK=36

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK" ]; then
    for cand in "$HOME/Android/Sdk" "$HOME/Library/Android/sdk" "/usr/lib/android-sdk"; do
        if [ -d "$cand" ]; then
            SDK="$cand"
            break
        fi
    done
fi
[ -n "$SDK" ] && [ -d "$SDK" ] || {
    echo "!!! 找不到 Android SDK，请设置 ANDROID_SDK_ROOT 或 ANDROID_HOME" >&2
    exit 1
}

BT=""
if [ -d "$SDK/build-tools" ]; then
    BT_LIST="$(find "$SDK/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V)"
    BT="$(printf '%s\n' "$BT_LIST" | awk 'END { print }')"
fi
[ -n "$BT" ] && [ -x "$BT/aapt2" ] || { echo "!!! 找不到 build-tools: ${BT:-$SDK/build-tools}" >&2; exit 1; }

if [ -z "${ANDROID_JAR:-}" ]; then
    if [ -f "$SDK/platforms/android-${TARGET_SDK}/android.jar" ]; then
        ANDROID_JAR="$SDK/platforms/android-${TARGET_SDK}/android.jar"
    elif [ -d "$SDK/platforms" ]; then
        PLAT_LIST="$(find "$SDK/platforms" -mindepth 2 -maxdepth 2 -name android.jar | sort -V)"
        ANDROID_JAR="$(printf '%s\n' "$PLAT_LIST" | awk 'END { print }')"
    fi
fi
[ -n "${ANDROID_JAR:-}" ] && [ -f "$ANDROID_JAR" ] || {
    echo "!!! 找不到 android.jar，请设置 ANDROID_JAR 或安装 SDK platform" >&2
    exit 1
}
[ -f "$API_JAR" ] || { echo "!!! 缺少 $API_JAR" >&2; exit 1; }

KS_PATH="${KS_PATH:-keystore/hyper-island-pad.jks}"
KS_ALIAS="${KS_ALIAS:-hyper-island-pad}"
KS_PASS_FILE="${KS_PASS_FILE:-keystore/hyper-island-pad.pass}"

[ -f "$KS_PATH" ] || {
    echo "!!! 缺少签名密钥库: $KS_PATH（可通过 KS_PATH / KS_ALIAS / KS_PASS_FILE 覆盖）" >&2
    exit 1
}
if [ -z "${HIP_KS_PASS:-}" ]; then
    [ -f "$KS_PASS_FILE" ] || {
        echo "!!! 缺少签名密码文件: $KS_PASS_FILE（或通过环境变量 HIP_KS_PASS 提供）" >&2
        exit 1
    }
    HIP_KS_PASS="$(head -n 1 "$KS_PASS_FILE")"
fi
HIP_KEY_PASS="${HIP_KEY_PASS:-$HIP_KS_PASS}"
export HIP_KS_PASS HIP_KEY_PASS

VERSION_CODE="$(( $(date +%s) / 60 ))"
mapfile -d '' HASH_FILES < <(find src meta res -type f -print0 | LC_ALL=C sort -z)
HASH_SUM="$(cat AndroidManifest.xml "${HASH_FILES[@]}" | sha256sum)"
SRC_HASH="${HASH_SUM:0:7}"
VERSION_NAME="$(date +%Y%m%d)_${SRC_HASH}"
echo "[version] versionName=$VERSION_NAME versionCode=$VERSION_CODE"

rm -rf build
mkdir -p build/classes build/dex build/res build/apk dist

echo "[1/5] 编译 Java 源码"
mapfile -d '' JAVA_FILES < <(find src -name '*.java' -print0 | LC_ALL=C sort -z)
javac -source 11 -target 11 -encoding UTF-8 -Xlint:all,-options,-serial,-processing,-classfile \
      -cp "$ANDROID_JAR:$API_JAR" -d build/classes "${JAVA_FILES[@]}"

echo "[2/5] d8 转 dex"
mapfile -d '' CLASS_FILES < <(find build/classes -name '*.class' -print0 | LC_ALL=C sort -z)
"$BT/d8" --release --min-api "$MIN_SDK" --lib "$ANDROID_JAR" --classpath "$API_JAR" \
      --output build/dex "${CLASS_FILES[@]}"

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
"$BT/apksigner" sign \
      --v1-signing-enabled true --v2-signing-enabled true \
      --v3-signing-enabled true --v4-signing-enabled false \
      --ks "$KS_PATH" \
      --ks-key-alias "$KS_ALIAS" \
      --ks-pass env:HIP_KS_PASS \
      --key-pass env:HIP_KEY_PASS \
      --out "dist/$OUT_NAME" build/apk/aligned.apk
VERIFY_OUT="$("$BT/apksigner" verify --print-certs "dist/$OUT_NAME")"
printf '%s\n' "$VERIFY_OUT" | sed -n '1,3p'

echo
echo "产物: dist/$OUT_NAME"
ls -l "dist/$OUT_NAME"
sha256sum "dist/$OUT_NAME"
