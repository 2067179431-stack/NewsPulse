#!/usr/bin/env bash
# 发布当前 data/draft.json：保存 → 静态校验 → 生成不可变版本 → 放量 100%
# 日常改完草稿跑这一条即可，版本号自动 +1（App 端禁止降级，必须递增）。
# 用法：bash publish.sh [容器地址，默认 http://127.0.0.1:18080]
set -euo pipefail
cd "$(dirname "$0")"
[ -f .env ] || { echo "✗ 先跑 deploy.sh 生成 .env"; exit 1; }
set -a
. ./.env
set +a
API="${1:-http://127.0.0.1:18080}"
H="X-Admin-Token: ${NP_ADMIN_TOKEN:-}"
J="Content-Type: application/json"

echo "① 保存草稿"
curl -fsS -X POST -H "$H" -H "$J" --data-binary @data/draft.json "$API/admin/draft"
echo ""
echo "② 静态校验"
V="$(curl -fsS -X POST -H "$H" -H "$J" -d '{}' "$API/admin/validate")"
echo "$V"
echo "$V" | grep -q '"ok": *true' || { echo "✗ 草稿校验没过，已停在发布前"; exit 1; }

echo "③ 发布（挂为候选，指针暂不动）"
curl -fsS -X POST -H "$H" -H "$J" -d '{}' "$API/admin/publish"
echo ""
echo "④ 放量 100%（指针切到新版本）"
curl -fsS -X POST -H "$H" -H "$J" -d '{"percent":100}' "$API/admin/gray"
echo ""
echo "✓ 已生效。想先灰度：把 ④ 换成 -d '{\"percent\":5}'，看 /admin/versions 再放量。"
echo "  版本列表：curl -s -H '$H' $API/admin/versions"
