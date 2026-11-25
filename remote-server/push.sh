#!/usr/bin/env bash
# 在飞牛 NAS 上跑：把 data/updates/ 里的 APK 登记为「在线更新」，并刷新 /config 策略。
# 不用重启容器、不用 recreate、不用改 yml。
set -euo pipefail
cd "$(dirname "$0")"
if [ -f .env ]; then set -a; . ./.env; set +a; fi
TOKEN="${NP_ADMIN_TOKEN:-0d88d1ce78abbb7f8013879eb98932e7ff552ef083815657}"
API="http://127.0.0.1:18080"
FILE="NewsPulse-v3.8.30.apk"
test -f "data/updates/$FILE" || { echo "✗ 缺 data/updates/$FILE"; exit 1; }
H="X-Admin-Token: $TOKEN"
J="Content-Type: application/json"

echo "① 登记为在线 APK 更新"
curl -fsS -X POST -H "$H" -H "$J" \
  -d '{"has":true,"kind":"apk","ver":"3.8.30","file":"NewsPulse-v3.8.30.apk","notes":"退出登录归默认 / 本地+在线双账号 / 昵称编号可改 UUID 可复制 / 信号实时联动"}' \
  "$API/admin/api/update-meta"; echo

echo "② 合并下发配置（不覆盖你已有的草稿）"
bash apply-config.sh

echo "③ 验证"
curl -s "$API/update/check?app=27&uid=verify"; echo
curl -s "$API/health"; echo
echo "✓ 手机：检查更新 → 更新，即可在线下载安装"
