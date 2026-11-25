#!/usr/bin/env bash
# 在 Termux 编译成功后跑：把 APK 推到飞牛，并自动登记为在线更新。
# 用法：bash push-to-server.sh [APK路径]
# 前置：pkg install openssh（一次）；飞牛 SSH 已开；本机能 ssh 到 NAS。
set -euo pipefail
APK="${1:-$HOME/NewsPulse-v2.5/app/build/outputs/apk/debug/app-debug.apk}"
NAS_USER="${NAS_USER:-infinite}"
NAS_HOST="${NAS_HOST:-10.31.3.10}"
NAS_DIR="${NAS_DIR:-/vol2/1000/Server/newspulse-remote}"
FILE="NewsPulse-v3.8.32.apk"
test -f "$APK" || { echo "✗ 找不到 APK：$APK"; exit 1; }
echo "① 传 APK 到飞牛"
scp "$APK" "$NAS_USER@$NAS_HOST:$NAS_DIR/data/updates/$FILE"
echo "② 在飞牛登记在线更新 + 刷新配置"
ssh "$NAS_USER@$NAS_HOST" "cd $NAS_DIR && bash push.sh"
echo "✓ 完成。手机点「检查更新 → 更新」即可在线下载安装，不用手动传包到手机"
