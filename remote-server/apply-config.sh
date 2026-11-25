#!/usr/bin/env bash
# 把 v2.1 的 4 个策略字段合并进当前草稿再发布，不整份覆盖用户已有草稿。
set -euo pipefail
cd "$(dirname "$0")"
if [ -f .env ]; then set -a; . ./.env; set +a; fi
TOKEN="${NP_ADMIN_TOKEN:-0d88d1ce78abbb7f8013879eb98932e7ff552ef083815657}"
API="http://127.0.0.1:18080"
H="X-Admin-Token: $TOKEN"
J="Content-Type: application/json"
python3 - <<'PY' > /tmp/np_draft.json
import json, urllib.request
TOKEN = "0d88d1ce78abbb7f8013879eb98932e7ff552ef083815657"
API = "http://127.0.0.1:18080"
req = urllib.request.Request(API + "/admin/preview", headers={"X-Admin-Token": TOKEN})
d = json.load(urllib.request.urlopen(req, timeout=5))
c = d.setdefault("config", {})
c["min_app"] = 27
c["status_label"] = "已登录"
c["signal_interval_ms"] = 8000
c["rename_limit_day"] = 1
c["rename_limit_month"] = 3
c.setdefault("switches", {})["account_rename"] = True
c["ver"] = max(int(c.get("ver", 1)), 3)
print(json.dumps(d, ensure_ascii=False))
PY
echo "  草稿已合并 min_app / status_label / signal_interval_ms / 限次"
curl -fsS -X POST -H "$H" -H "$J" --data-binary @/tmp/np_draft.json "$API/admin/draft" > /dev/null
V="$(curl -fsS -X POST -H "$H" -H "$J" -d '{}' "$API/admin/validate")"
echo "$V" | grep -q '"ok": *true' || { echo "✗ 校验没过，停在发布前"; exit 1; }
curl -fsS -X POST -H "$H" -H "$J" -d '{}' "$API/admin/publish" > /dev/null
curl -fsS -X POST -H "$H" -H "$J" -d '{"percent":100}' "$API/admin/gray" > /dev/null
echo "  配置已发布并放量，/config 现在带新策略"
