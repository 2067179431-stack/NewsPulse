#!/data/data/com.termux/files/usr/bin/bash
# NewsPulse 在线服务 · Termux（手机 Linux）一键部署
# 用法：bash install-termux.sh [端口]
# 重复执行 = 升级重启；数据保留在 ./data。
set -euo pipefail
cd "$(dirname "$0")"
PORT="${1:-18080}"

echo "==> 1/4 安装依赖"
pkg install -y python curl >/dev/null 2>&1 || pkg update -y >/dev/null && pkg install -y python curl >/dev/null

echo "==> 2/4 生成密钥（已存在则沿用）"
if [ ! -f .env ]; then
  K="$(head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n')"
  T="$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')"
  printf 'NP_HMAC_KEY=%s\nNP_ADMIN_TOKEN=%s\n' "$K" "$T" > .env
  chmod 600 .env
fi
set -a; . ./.env; set +a

echo "==> 3/4 起服务（后台常驻）"
pkill -f "python.*server.py" >/dev/null 2>&1 || true
mkdir -p data
nohup python -u server.py > data/server.log 2>&1 &
echo $! > data/server.pid

cat > start.sh <<'EOF'
#!/data/data/com.termux/files/usr/bin/bash
cd "$(dirname "$0")"
set -a; . ./.env; set +a
pkill -f "python.*server.py" >/dev/null 2>&1 || true
nohup python -u server.py > data/server.log 2>&1 &
echo $! > data/server.pid
echo "已启动：http://127.0.0.1:${NP_PORT:-18080}"
EOF
cat > stop.sh <<'EOF'
#!/data/data/com.termux/files/usr/bin/bash
cd "$(dirname "$0")"
[ -f data/server.pid ] && kill "$(cat data/server.pid)" 2>/dev/null
pkill -f "python.*server.py" >/dev/null 2>&1 || true
echo "已停止"
EOF
chmod +x start.sh stop.sh

echo "==> 4/4 自检 /health"
OK=0
for _ in $(seq 1 20); do
  if curl -fsS "http://127.0.0.1:${PORT}/health" >/dev/null 2>&1; then OK=1; break; fi
  sleep 1
done
[ "$OK" = 1 ] || { echo "✗ 服务没起来，看日志：cat data/server.log"; exit 1; }

IP="$(ifconfig 2>/dev/null | awk '/inet / && $2 != "127.0.0.1" {print $2; exit}')"
echo ""
echo "本机地址 ： http://127.0.0.1:${PORT}"
[ -n "${IP:-}" ] && echo "局域网   ： http://${IP}:${PORT}"
echo "管理面板 ： http://127.0.0.1:${PORT}/admin/"
echo "SSH/命令 ： ./start.sh 启动 · ./stop.sh 停止 · cat data/server.log 看日志"
echo "防杀后台 ： Termux 通知栏点「Acquire wakelock」，并在系统电池里允许后台"
