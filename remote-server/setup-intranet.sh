#!/usr/bin/env bash
# NewsPulse 在线服务 · 内网测试一键
# 用法：bash setup-intranet.sh [飞牛内网IP 或 完整地址]
#   默认 10.31.3.10 —— App 明文白名单已放行这个域名，可直接 http，不用证书
#   例：bash setup-intranet.sh               → http://10.31.3.10:18080
#       bash setup-intranet.sh 192.168.1.8  → http://192.168.1.8:18080
#       bash setup-intranet.sh https://fuxinnas.sytes.net → 走公网反代
#
# 做：生成/沿用 .env → 把 server_url 写成内网地址 → 起容器 → 首次发布 → 打印手机端三栏
# 不碰路由器、不碰 DDNS、不配证书；纯内网验证「服务端能不能干活」。
set -euo pipefail
cd "$(dirname "$0")"

ARG="${1:-10.31.3.10}"
case "$ARG" in
  http://*|https://*) BASE="${ARG%/}" ;;
  *) BASE="http://${ARG}:18080" ;;
esac

echo "引导地址（会由 /config 下发给手机）：$BASE"
case "$BASE" in
  http://10.31.3.10*|http://fuxinnas.sytes.net*|http://netfujidevpro.e.zwz.hk*|https://*)
    echo "✓ 这个地址 App 允许连" ;;
  http://*)
    echo "⚠️ 注意：App 的明文白名单只放行 10.31.3.10 / fuxinnas.sytes.net / netfujidevpro.e.zwz.hk。"
    echo "   你填的是 $BASE，App 会拒绝 http 明文（Cleartext not permitted），服务灯不会亮。"
    echo "   内网测试请改用 10.31.3.10，或走 https:// + 可信证书（自签不行）。"
    echo "   仍要继续起服务端也可以，下面照跑，只是手机端连不上。"
    ;;
esac

command -v curl >/dev/null || { echo "✗ 缺 curl，先在飞牛装：apt install -y curl"; exit 1; }

# ---- 1/4 .env（随包已带一份随机值；重跑不换，手机端填过的不用重填）----
if [ ! -f .env ]; then
  if command -v openssl >/dev/null 2>&1; then
    K="$(openssl rand -hex 32)"; T="$(openssl rand -hex 24)"
  else
    K="$(head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n')"
    T="$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')"
  fi
  printf 'NP_HMAC_KEY=%s\nNP_ADMIN_TOKEN=%s\n' "$K" "$T" > .env
  chmod 600 .env
  echo "✓ 1/4 已生成 .env"
else
  echo "✓ 1/4 沿用随包 .env（密钥不变）"
fi
set -a
. ./.env
set +a
[ -n "${NP_HMAC_KEY:-}" ] && [ -n "${NP_ADMIN_TOKEN:-}" ] || {
  echo "✗ .env 两个值不能为空（也不能是中文占位文字）"; exit 1; }

# ---- 2/4 草稿地址写成内网 ----
sed -i -E "s|\"server_url\": *\"[^\"]*\"|\"server_url\": \"$BASE\"|" data/draft.json
echo "✓ 2/4 data/draft.json 的 server_url → $BASE"

# ---- 3/4 起容器（这一步之前报的错，就是缺 .env）----
SUDO=""
if ! docker info >/dev/null 2>&1; then SUDO="sudo"; fi
if $SUDO docker compose version >/dev/null 2>&1; then DC="$SUDO docker compose"
elif command -v docker-compose >/dev/null 2>&1; then DC="$SUDO docker-compose"
else echo "✗ 没找到 docker compose；也可在飞牛 Docker → Compose 图形界面新建项目"; exit 1; fi
$DC up -d
echo "✓ 3/4 容器已启动"

API="http://127.0.0.1:18080"
OK=0
for _ in $(seq 1 40); do
  if curl -fsS "$API/health" >/dev/null 2>&1; then OK=1; break; fi
  sleep 1
done
if [ "$OK" != 1 ]; then
  echo "✗ /health 40 秒没通，看日志：$DC logs newspulse-remote"; exit 1
fi
bash publish.sh "$API"
echo "✓ 4/4 首次版本已发布并放量"

echo ""
echo "--- /health ---"; curl -fsS "$API/health"; echo ""
echo "--- /config（app=25 = 3.8.28 的 versionCode）---"
curl -fsS "$API/config?app=25&uid=intratest"; echo ""
echo ""
echo "========== 手机端 · 关于本应用 → 远端更新自检 =========="
echo "  引导地址 ： $BASE"
echo "  验签密钥 ： $NP_HMAC_KEY"
echo "  后台Token： $NP_ADMIN_TOKEN"
echo "========================================================"
echo "三栏填好点「跑完整链路」。手机需连同一个内网 WiFi。"
echo "之后切公网：bash setup-intranet.sh https://你的DDNS域名（密钥不变，手机只改引导地址）。"
