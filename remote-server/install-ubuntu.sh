#!/usr/bin/env bash
# NewsPulse 在线服务 · Ubuntu / Debian 一键部署（SSH 版）
# 用法：bash install-ubuntu.sh [端口]
# 默认端口 18080；重复执行就是升级/重启，数据保留。
set -euo pipefail
cd "$(dirname "$0")"
PORT="${1:-18080}"

echo "==> 1/5 安装依赖"
if command -v apt-get >/dev/null 2>&1; then
  export DEBIAN_FRONTEND=noninteractive
  ${SUDO:-sudo} apt-get update -qq
  ${SUDO:-sudo} apt-get install -y -qq python3 curl >/dev/null
fi
command -v python3 >/dev/null || { echo "✗ 没有 python3"; exit 1; }

echo "==> 2/5 生成密钥（已存在则沿用）"
if [ ! -f .env ]; then
  K="$(head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n')"
  T="$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')"
  printf 'NP_HMAC_KEY=%s\nNP_ADMIN_TOKEN=%s\n' "$K" "$T" > .env
  chmod 600 .env
fi
set -a; . ./.env; set +a

echo "==> 3/5 写入 systemd 服务"
UNIT=/etc/systemd/system/newspulse-remote.service
${SUDO:-sudo} tee "$UNIT" >/dev/null <<EOF
[Unit]
Description=NewsPulse remote server
After=network.target

[Service]
Type=simple
WorkingDirectory=$(pwd)
Environment=NP_PORT=${PORT}
Environment=NP_HMAC_KEY=${NP_HMAC_KEY}
Environment=NP_ADMIN_TOKEN=${NP_ADMIN_TOKEN}
ExecStart=$(command -v python3) -u server.py
Restart=always
RestartSec=3

[Install]
WantedBy=multi-user.target
EOF
${SUDO:-sudo} systemctl daemon-reload
${SUDO:-sudo} systemctl enable --now newspulse-remote >/dev/null

echo "==> 4/5 自检 /health"
OK=0
for _ in $(seq 1 20); do
  if curl -fsS "http://127.0.0.1:${PORT}/health" >/dev/null 2>&1; then OK=1; break; fi
  sleep 1
done
[ "$OK" = 1 ] || { echo "✗ 服务没起来，看日志：journalctl -u newspulse-remote -f"; exit 1; }

echo "==> 5/5 完成"
IP="$(hostname -I 2>/dev/null | awk '{print $1}')"
echo ""
echo "服务地址 ： http://${IP:-127.0.0.1}:${PORT}"
echo "管理面板 ： http://${IP:-127.0.0.1}:${PORT}/admin/"
echo "SSH 管理 ： systemctl {start|stop|restart|status} newspulse-remote"
echo "查看日志 ： journalctl -u newspulse-remote -f"
echo "发布新版 ： bash publish.sh"
echo "手机端填 ： 服务器地址 http://${IP:-127.0.0.1}:${PORT}"
