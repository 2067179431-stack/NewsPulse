#!/usr/bin/env bash
# 生成 release 签名密钥（PKCS12），并把配置写进 local.properties。
# 用法：bash scripts/generate-keystore.sh [密码] [别名]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
STORE_DIR="$ROOT/keystore"
PASS_ARG="${1:-}"
PASS="${PASS_ARG:-newspulse123}"
ALIAS="${2:-newspulse}"
OUT="$STORE_DIR/newspulse-release.p12"
LOCAL="$ROOT/local.properties"

mkdir -p "$STORE_DIR"

if [ -f "$OUT" ]; then
    echo "密钥已存在：$OUT（不覆盖，避免已发布的 APK 换签名后无法覆盖安装）"
    # 重跑 setup 时别用默认密码覆盖用户自定义的配置
    if [ -z "$PASS_ARG" ] && [ -f "$LOCAL" ] && grep -q '^keystore.password=' "$LOCAL"; then
        echo "沿用 local.properties 里已有的密钥配置，不改动"
        exit 0
    fi
else
    echo "正在生成密钥：$OUT"
    keytool -genkeypair -v \
        -keystore "$OUT" \
        -alias "$ALIAS" \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storetype PKCS12 \
        -storepass "$PASS" -keypass "$PASS" \
        -dname "CN=NewsPulse Classic, OU=Personal, O=NewsPulse, L=Fuxin, ST=Liaoning, C=CN"
fi

# 写入 local.properties（保留已有的 sdk.dir，去掉旧的 keystore 项再追加）
if [ -f "$LOCAL" ]; then
    grep -v '^keystore\.' "$LOCAL" > "$LOCAL.tmp" || true
    mv "$LOCAL.tmp" "$LOCAL"
fi
cat >> "$LOCAL" <<EOF
keystore.file=$OUT
keystore.password=$PASS
keystore.alias=$ALIAS
keystore.keyPassword=$PASS
EOF

echo "已写入 $LOCAL"
echo "⚠️ 这个密钥决定应用的身份：请备份到离线安全处，并改掉默认密码。"
echo "   丢失后无法给已发布的应用做覆盖升级，只能换包名重装。"
