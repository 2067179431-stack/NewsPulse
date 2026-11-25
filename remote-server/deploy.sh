#!/usr/bin/env bash
# NewsPulse 在线服务 · 飞牛 fnOS 一键部署
# 用法：bash deploy.sh https://你的DDNS域名
# 例：  bash deploy.sh https://fuxinnas.sytes.net
# 做四件事：生成密钥 → 起容器 → 首次发布并放量 → 打印手机端要填的三栏
set -euo pipefail
cd "$(dirname "$0")"

BASE="${1:-}"
if [ -z "$BASE" ]; then
  echo "用法：bash deploy.sh https://你的DDNS域名"
  echo "例：  bash deploy.sh https://fuxinnas.sytes.net"
  echo "      （还没配好反代、只想先在局域网验证，可填 http://飞牛内网IP:18080）"
  exit 1
fi
BASE="${BASE%/}"
case "$BASE" in
  http://*|https://*) ;;
  *) echo "✗ 地址必须以 http:// 或 https:// 开头"; exit 1 ;;
esac

command -v curl >/dev/null || { echo "✗ 缺 curl，先在飞牛装：apt install -y curl"; exit 1; }

# ---- 1/5 密钥（只生成一次，重跑不换，已填进手机的不用重填）----
if [ ! -f .env ]; then
  if command -v openssl >/dev/null 2>&1; then
    K="$(openssl rand -hex 32)"
    T="$(openssl rand -hex 24)"
  else
    K="$(head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n')"
    T="$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')"
  fi
  printf 'NP_HMAC_KEY=%s\nNP_ADMIN_TOKEN=%s\n' "$K" "$T" > .env
  chmod 600 .env
  echo "✓ 1/5 已生成 .env（随机密钥 + 后台 Token，权限 600）"
else
  echo "✓ 1/5 沿用已有 .env（密钥不变）"
fi
set -a
. ./.env
set +a
[ -n "${NP_HMAC_KEY:-}" ] && [ -n "${NP_ADMIN_TOKEN:-}" ] || {
  echo "✗ .env 里两个值不能为空"; exit 1; }

# ---- 2/5 把公网地址写进草稿（可重复跑）----
sed -i -E "s|\"server_url\": *\"[^\"]*\"|\"server_url\": \"$BASE\"|" data/draft.json
echo "✓ 2/5 草稿 server_url = $BASE"

# ---- 3/5 起容器 ----
SUDO=""
if ! docker info >/dev/null 2>&1; then SUDO="sudo"; fi
if $SUDO docker compose version >/dev/null 2>&1; then
  DC="$SUDO docker compose"
elif command -v docker-compose >/dev/null 2>&1; then
  DC="$SUDO docker-compose"
else
  echo "✗ 没找到 docker compose；也可以在飞牛 Docker → Compose 图形界面手动新建项目"
  exit 1
fi
$DC up -d
echo "✓ 3/5 容器已启动"

# ---- 4/5 等 /health，再走 草稿 → 校验 → 发布 → 放量 ----
API="http://127.0.0.1:18080"
OK=0
for _ in $(seq 1 40); do
  if curl -fsS "$API/health" >/dev/null 2>&1; then OK=1; break; fi
  sleep 1
done
if [ "$OK" != 1 ]; then
  echo "✗ 40 秒内 /health 没通，看日志：$DC logs newspulse-remote"
  exit 1
fi
bash publish.sh "$API"
echo "✓ 4/5 首次版本已发布并放量到 100%"

# ---- 5/5 自检 + 打印手机端 ----
echo ""
echo "--- /health ---"
curl -fsS "$API/health"
echo ""
echo "--- /config（app=26 对应 3.8.29 的 versionCode）---"
curl -fsS "$API/config?app=26&uid=selftest"
echo ""
echo "--- pages.zip ---"
curl -fsS -o /tmp/np_pages.zip -w 'HTTP %{http_code} · %{size_download} B\n' "$API/pages/pages.zip?uid=selftest"
echo ""
echo "========== 手机端 · 测试模式 → 远端更新自检 =========="
echo "  引导地址 ： $BASE"
echo "  验签密钥 ： $NP_HMAC_KEY"
echo "  后台Token： $NP_ADMIN_TOKEN"
echo "========================================================"
echo "三栏填好点「跑完整链路」；服务灯应亮绿，下方真渲染出一页。"
echo "管理面板：$BASE/admin/ （右上角填后台 Token）"
echo "改完 data/draft.json 想发新版：bash publish.sh"
echo "回滚上一版：curl -s -X POST -H 'X-Admin-Token: $NP_ADMIN_TOKEN' -d '{}' $API/admin/rollback"
