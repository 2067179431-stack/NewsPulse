#!/usr/bin/env bash
# 拾闻 Classic v2.5 · 一键出包
#
# 手机 Termux：把「NewsPulse-v2.5.zip」和本脚本一起放进 /sdcard/Download/，然后只敲这一行：
#     cd /sdcard/Download && bash 一键出包.sh
# 电脑 Linux ：同样一行，自动走 release 签名包。
#
# 脚本负责：找 zip → 解压 → 补依赖 → 调 setup-termux.sh / setup-debian.sh → 把 APK 放好。
# 已经解压过、已经构建过也能重跑：用覆盖式解压，保留 gradle-wrapper.jar / local.properties / 缓存。
set -euo pipefail

say() { printf '\n\033[1;36m== %s ==\033[0m\n' "$*"; }
ok()  { printf '\033[1;32m  ✓ %s\033[0m\n' "$*"; }
warn(){ printf '\033[1;33m  ! %s\033[0m\n' "$*"; }
die() { printf '\n\033[1;31m✗ %s\033[0m\n\n' "$*" >&2; exit 1; }

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
SRC=""

# ---------- 1/4 找源码 ----------
# 情况 A：本脚本就放在已解压的工程里（从仓库 clone 下来后直接跑）
if [ -f "$SCRIPT_DIR/settings.gradle" ] && [ -f "$SCRIPT_DIR/app/build.gradle" ]; then
    SRC="$SCRIPT_DIR"
fi

# 情况 B：找 zip
ZIP=""
for p in \
    "$SCRIPT_DIR/NewsPulse-v2.5.zip" \
    "$PWD/NewsPulse-v2.5.zip" \
    "/sdcard/Download/NewsPulse-v2.5.zip" \
    "$HOME/Download/NewsPulse-v2.5.zip" \
    "$HOME/NewsPulse-v2.5.zip"; do
    if [ -z "$ZIP" ] && [ -f "$p" ]; then ZIP="$p"; fi
done

if [ -z "$SRC" ]; then
    [ -n "$ZIP" ] || die "没找到 NewsPulse-v2.5.zip。把它和本脚本一起放进 /sdcard/Download/（电脑放 ~/Download/）再跑这一行：
cd /sdcard/Download && bash 一键出包.sh"
    command -v unzip >/dev/null || die "缺 unzip。Termux 先跑：pkg install -y unzip"
    unzip -tq "$ZIP" >/dev/null 2>&1 || die "zip 不完整（多半是下载断了），重新下载一次：$ZIP"

    say "1/4 解压源码"
    DEST="$HOME/NewsPulse-v2.5"
    mkdir -p "$DEST"
    # -o 覆盖式：保留上次构建生成的 wrapper jar / local.properties / keystore / build 缓存，重跑更快
    unzip -q -o "$ZIP" -d "$HOME"
    [ -d "$DEST" ] || die "解压后没找到 $DEST，zip 目录结构不对"
    SRC="$DEST"
    ok "工程目录：$SRC"
else
    ok "已解压工程：$SRC"
fi

[ -f "$SRC/settings.gradle" ] || die "$SRC 里没有 settings.gradle，不是完整工程"
[ -f "$SRC/app/build.gradle" ] || die "$SRC 里没有 app/build.gradle，不是完整工程"

# ---------- 2/4 判断环境 ----------
IS_TERMUX=0
if { [ -n "${PREFIX:-}" ] && [[ "$PREFIX" == *"com.termux"* ]]; } || [ -d /data/data/com.termux/files/usr ]; then
    IS_TERMUX=1
fi
OS="$(uname -s 2>/dev/null || echo unknown)"

if [ "$IS_TERMUX" = 1 ]; then
    # ---------- 3/4 Termux：debug 包 ----------
    say "2/4 识别到 Termux · 走 debug 包路线"

    if [ ! -d /sdcard/Download ]; then
        command -v termux-setup-storage >/dev/null && termux-setup-storage || true
        mkdir -p /sdcard/Download 2>/dev/null || true
    fi
    termux-wake-lock 2>/dev/null || true
    trap 'termux-wake-unlock 2>/dev/null || true' EXIT

    NEED=0
    for c in java aapt2 wget unzip zip git; do
        command -v "$c" >/dev/null || NEED=1
    done
    if [ "$NEED" = 1 ]; then
        say "3/4 补装依赖（openjdk-17 / aapt2 / wget / unzip / zip / git）"
        pkg install -y openjdk-17 aapt2 wget unzip zip git \
            || die "依赖装不上。先跑 termux-change-repo 换国内源，再重跑本脚本。"
        ok "依赖就绪"
    else
        ok "依赖已齐全，跳过安装"
    fi

    say "4/4 开始构建（第一次要下 Android SDK + Gradle，别锁屏）"
    cd "$SRC"
    bash setup-termux.sh || die "构建失败。把上面冒 e: 的行连同行号整段贴回来即可。"
    APK="/sdcard/Download/NewsPulseClassic-debug.apk"
    [ -f "$APK" ] || die "没产出 $APK，把上面构建日志贴回来。"
    ok "APK 已就位：$APK"
    ok "去手机文件管理器点它安装（开「未知来源」）；debug 包自带签名，不用碰密钥。"

else
    # ---------- 3/4 电脑：release 签名包 ----------
    say "2/4 识别到 $OS · 走 release 签名包路线"
    [ "$OS" = "Linux" ] || die "macOS / Windows 请用 Android Studio 打开 $SRC 目录点 Build APK；或丢进 Linux 虚拟机跑本脚本。"
    command -v sudo >/dev/null || warn "没找到 sudo；若已是 root，setup-debian.sh 里的 apt 可能会报错，可自行注释 sudo。"

    say "3/4 装环境 + 构建（JDK 17 / SDK 34 / Gradle 8.7 / 签名）"
    cd "$SRC"
    bash setup-debian.sh || die "构建失败。把上面冒 e: 的行连同行号整段贴回来即可。"

    APK=""
    for p in \
        "$SRC/app/build/outputs/apk/release/app-release.apk" \
        "$SRC/NewsPulseClassic-signed.apk"; do
        if [ -z "$APK" ] && [ -f "$p" ]; then APK="$p"; fi
    done
    [ -n "$APK" ] || die "没找到 APK 产物，列一下 $SRC/app/build/outputs/apk/release/ 里的文件贴回来。"
    ok "APK 已就位：$APK"

    if command -v adb >/dev/null 2>&1; then
        DEVICES="$(adb devices 2>/dev/null || true)"
        if printf '%s\n' "$DEVICES" | grep -qE '^[^[:space:]]+[[:space:]]+device$'; then
            say "检测到已连接设备，直接安装"
            adb install -r "$APK" || warn "adb 安装没成，把 APK 传到手机点一下也一样。"
        fi
    fi
fi

# ---------- 收尾：验收清单 ----------
printf '\n\033[1;36m========== 装完重点验这 6 处 ==========\033[0m\n'
cat <<'EOF'
  1. 横过来界面不转、直播检测不中断
  2. 直播详情：广播流=唱片+波形，视频流=16:9 预览，进去两套播放页
  3. 连外网 WiFi 显示「WiFi 外网 · 网络不允许」并弹 8091；内网/VPN 专网才能播
  4. 首页点进详情能出正文；底部有「↗ 分享这条新闻」
  5. 身份验证器二维码：用系统相机真扫一下，能识别出 otpauth 账号才算数
  6. 测试模式加一条源 → 保存不退出且首页生效 → 点退出重跑「初始化中」自检
EOF
printf '\n  验收 OK 后，跑 \033[1;33mbash 一键更新仓库.sh\033[0m 把改动提交到你的 GitHub。\n'
printf '  编译报错：把冒 \033[1;31me:\033[0m 的行连同行号贴回来，按行号改。\n'
printf '  首次构建会多拉一个纯 Java 依赖 com.google.zxing:core:3.5.3（真二维码要用）。\n\n'
