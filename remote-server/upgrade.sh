#!/usr/bin/env bash
# NewsPulse 在线服务 · 代码升级（覆盖新包之后跑这一条）
#
# 用法：把新版 zip 解压覆盖到本目录 → bash upgrade.sh
# 做四件事：备份 data 里的关键配置 → 校验静态文件齐全 → 强制重建容器 → 等 /health
# 注意：只动代码，不动 .env 密钥、不动 data 里的账号/版本/审计/草稿。
set -euo pipefail
cd "$(dirname "$0")"

echo "① 检查静态文件"
for f in server.py admin.html docker-compose.yml; do
  [ -f "$f" ] || { echo "✗ 缺 $f，先把新版包解压覆盖到本目录"; exit 1; }
done
grep -q './admin.html:/app/admin.html:ro' docker-compose.yml || {
  echo "✗ docker-compose.yml 还是旧版（没挂 admin.html），面板会 500"; exit 1; }
echo "   OK：server.py / admin.html / compose 都在，admin.html 挂载已就位"

echo "② 备份 data（不含 updates/ 大文件）"
STAMP="$(date +%Y%m%d-%H%M%S)"
BK="backup-$STAMP"
mkdir -p "$BK"
cp -a data/state.json data/accounts.json data/update_meta.json data/draft.json "$BK/" 2>/dev/null || true
cp -a data/versions "$BK/" 2>/dev/null || true
cp -a data/pages "$BK/" 2>/dev/null || true
echo "   → $BK/（账号、历史版本、审计、草稿都可回退）"

echo "③ 强制重建容器（compose 变了，restart 不够，必须 recreate）"
SUDO=""
if ! docker info >/dev/null 2>&1; then SUDO="sudo"; fi
if $SUDO docker compose version >/dev/null 2>&1; then
  DC="$SUDO docker compose"
elif command -v docker-compose >/dev/null 2>&1; then
  DC="$SUDO docker-compose"
else
  echo "✗ 没找到 docker compose；也可在飞牛「Docker → Compose」里点「重新创建项目」"
  exit 1
fi
$DC up -d --force-recreate
echo "   容器已重建（镜像不用重新 build，python 代码是 bind mount）"

echo "④ 等 /health"
API="http://127.0.0.1:18080"
OK=0
for _ in $(seq 1 30); do
  if curl -fsS "$API/health" >/dev/null 2>&1; then OK=1; break; fi
  sleep 1
done
[ "$OK" = 1 ] || { echo "✗ /health 没通，看日志：$DC logs newspulse-remote"; exit 1; }
curl -fsS "$API/health"; echo ""

echo "⑤ 面板自检"
CODE="$(curl -s -o /dev/null -w '%{http_code}' "$API/admin/")"
echo "   /admin/ → HTTP $CODE"
[ "$CODE" = "200" ] || { echo "✗ 面板没起来，多半是 admin.html 没挂进去"; exit 1; }

echo ""
echo "✓ 升级完成。密钥没变、账号与历史版本都保留、手机端不用重装 App。"
echo "  管理面板：$API/admin/（右上角填后台 Token）"
echo "  如果发布状态乱了，跑一次：bash publish.sh"
