#!/usr/bin/env bash
# 拾闻 Classic v2.5 · Termux 总入口（文件名全英文，手机上不用打中文）
#
# 只需要两个文件放一起：go.sh + NewsPulse-v2.5.zip，都丢进 /sdcard/Download/
# 然后一条一条敲：
#     termux-change-repo
#     termux-setup-storage
#     cd /sdcard/Download && bash go.sh
# 菜单里按数字即可，中文脚本名由本文件代劳，不用手打。
set -uo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$DIR"
ZIP="$DIR/NewsPulse-v2.5.zip"
SRC="${NP_SRC:-$HOME/NewsPulse-v2.5}"

say()  { printf '\033[1;36m%s\033[0m\n' "$*"; }
ok()   { printf '\033[1;32m  ✓ %s\033[0m\n' "$*"; }
warn() { printf '\033[1;33m  ! %s\033[0m\n' "$*"; }
line() { printf '\n\033[1;36m──────────────────────────────\033[0m\n'; }

# 幂等：已解压就秒过，没解压就从同目录 zip 解出来（覆盖式，重跑很快）
ensure_src() {
    if [ -f "$SRC/settings.gradle" ] && [ -f "$SRC/app/build.gradle" ]; then
        return 0
    fi
    if [ ! -f "$ZIP" ]; then
        warn "同目录没找到 NewsPulse-v2.5.zip"
        warn "把 go.sh 和 NewsPulse-v2.5.zip 一起放进 /sdcard/Download/ 再跑"
        return 1
    fi
    command -v unzip >/dev/null || { warn "缺 unzip，先敲：pkg install -y unzip"; return 1; }
    unzip -tq "$ZIP" >/dev/null 2>&1 || { warn "zip 不完整，重新下载一次"; return 1; }
    say "解压源码到 $SRC …"
    unzip -q -o "$ZIP" -d "$HOME" || { warn "解压失败"; return 1; }
    [ -f "$SRC/settings.gradle" ] || { warn "zip 结构不对，没找到 $SRC/settings.gradle"; return 1; }
    ok "源码就绪：$SRC"
    return 0
}

# 存储授权（只需要一次）
if [ ! -d /sdcard/Download ]; then
    command -v termux-setup-storage >/dev/null && termux-setup-storage || true
    mkdir -p /sdcard/Download 2>/dev/null || true
fi

line
say "拾闻 Classic v2.5 · Termux 菜单"
printf '  工程目录：%s\n' "$SRC"
command -v termux-wake-lock >/dev/null && printf '  提示：第一次构建要下 SDK，别锁屏\n'

while true; do
    line
    printf '  \033[1m1\033[0m) \033[1;32m本地编译出 APK ← 主路径，按这个就行\033[0m\n'
    printf '  \033[1m2\033[0m) 提交到 GitHub（可选，跟出包无关）\n'
    printf '  \033[1m3\033[0m) 查看完整操作说明\n'
    printf '  \033[1m4\033[0m) 只解压源码到 ~/NewsPulse-v2.5\n'
    printf '  \033[1m0\033[0m) 退出\n'
    printf '\n输入数字后回车：'
    read -r c || { printf '\n'; break; }
    case "$c" in
        1)
            ensure_src || continue
            say "开始出包（第一次约 10~30 分钟，看到 ✅ 完成！已拷出 才算好）"
            bash "$SRC/一键出包.sh" || warn "没跑完：重跑本菜单选 1 即可，缓存会复用，不用重下"
            ;;
        2)
            ensure_src || continue
            if ! command -v git >/dev/null; then
                say "补装 git"
                pkg install -y git || { warn "git 装不上，先跑 termux-change-repo 换源"; continue; }
            fi
            if [ -z "$(git config --global user.name 2>/dev/null)" ]; then
                git config --global user.name "2067179431-stack" 2>/dev/null || true
                git config --global user.email "2067179431-stack@users.noreply.github.com" 2>/dev/null || true
            fi
            printf 'GitHub 用户名（直接回车用 2067179431-stack）：'
            read -r u || u=""
            u="${u:-2067179431-stack}"
            printf 'Personal Access Token（ghp_ 开头；留空则 push 时手动登录）：'
            read -r t || t=""
            if [ -n "$t" ]; then
                export REPO_URL="https://${u}:${t}@github.com/${u}/NewsPulse.git"
                ok "已用 token 免交互推送（token 只在本机用，别贴群里）"
            else
                export REPO_URL="https://github.com/${u}/NewsPulse.git"
                warn "没填 token：push 会要交互登录；手机更省事是网页 Add files → Upload files"
            fi
            bash "$SRC/一键更新仓库.sh" || warn "提交没完成，把上面报错贴回来"
            line
            say "部署文件已进仓库的话：GitHub → Actions → 拾闻 Classic v2.5 · 云编译出包 → Run workflow"
            say "跑完下载 artifact NewsPulse-v2.5-APKs，手机上不用本地编译也能装"
            ;;
        3)
            ensure_src || continue
            line
            if [ -f "$SRC/接下来怎么操作.md" ]; then
                cat "$SRC/接下来怎么操作.md"
            else
                warn "没找到 接下来怎么操作.md"
            fi
            ;;
        4)
            ensure_src || continue
            ok "源码在：$SRC"
            ok "手动构建：cd $SRC && bash setup-termux.sh"
            ;;
        0|q|Q|exit)
            break
            ;;
        *)
            warn "只认 0 / 1 / 2 / 3 / 4"
            ;;
    esac
done

line
ok "退出菜单。回来只要：cd /sdcard/Download && bash go.sh"
