#!/usr/bin/env bash
# 给已有的未签名 APK 补签名：zipalign -> apksigner sign -> verify
# 用法：bash scripts/sign-apk.sh <输入.apk> [输出.apk] [密码] [别名]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
IN="${1:-}"
OUT="${2:-$ROOT/NewsPulseClassic-signed.apk}"
PASS="${3:-}"
ALIAS="${4:-newspulse}"

if [ -z "$IN" ] || [ ! -f "$IN" ]; then
    echo "用法：bash scripts/sign-apk.sh <输入.apk> [输出.apk] [密码] [别名]" >&2
    echo "示例：bash scripts/sign-apk.sh app/build/outputs/apk/release/app-release-unsigned.apk" >&2
    exit 1
fi

# 从 local.properties 读密钥（不传密码时）
LOCAL="$ROOT/local.properties"
if [ -f "$LOCAL" ]; then
    if [ -z "$PASS" ]; then
        PASS="$(grep '^keystore.password=' "$LOCAL" | head -n1 | cut -d= -f2- || true)"
    fi
    CFG_ALIAS="$(grep '^keystore.alias=' "$LOCAL" | head -n1 | cut -d= -f2- || true)"
    if [ -n "$CFG_ALIAS" ]; then
        ALIAS="$CFG_ALIAS"
    fi
fi
KS="$(grep '^keystore.file=' "$LOCAL" 2>/dev/null | head -n1 | cut -d= -f2- || true)"
KS="${KS:-$ROOT/keystore/newspulse-release.p12}"

if [ ! -f "$KS" ]; then
    echo "找不到密钥 $KS，先跑：bash scripts/generate-keystore.sh" >&2
    exit 1
fi
if [ -z "$PASS" ]; then
    echo "缺少密码，请作为第 3 个参数传入" >&2
    exit 1
fi

# 定位 build-tools（取版本号最大的一个）
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
BT="$(ls -1 "$SDK/build-tools" 2>/dev/null | sort -V | tail -n1 || true)"
if [ -z "$BT" ]; then
    echo "找不到 Android build-tools，先装：sdkmanager \"build-tools;34.0.0\"" >&2
    exit 1
fi
ZIPALIGN="$SDK/build-tools/$BT/zipalign"
APKSIGNER="$SDK/build-tools/$BT/apksigner"

ALIGNED="$ROOT/.aligned.tmp.apk"
echo "① 对齐：$ZIPALIGN"
"$ZIPALIGN" -p -f 4 "$IN" "$ALIGNED"

echo "② 签名：$APKSIGNER"
"$APKSIGNER" sign \
    --ks "$KS" \
    --ks-key-alias "$ALIAS" \
    --ks-pass "pass:$PASS" \
    --key-pass "pass:$PASS" \
    --min-sdk-version 23 \
    --v1-signing-enabled true \
    --v2-signing-enabled true \
    --out "$OUT" "$ALIGNED"
rm -f "$ALIGNED"

echo "③ 验证"
"$APKSIGNER" verify --verbose --min-sdk-version 23 "$OUT"

echo ""
echo "✅ 已签名：$OUT"
echo "   v1 签名必须保留 —— minSdk 23（Android 6.0）只认 v1，纯 v2 包装不上。"
