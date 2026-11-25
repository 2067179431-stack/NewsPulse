#!/usr/bin/env bash
# 拾闻 Classic v2.5 · 一键把改动落到你的 GitHub 仓库
#
# 前提：这台机器能访问 GitHub，且 git 已登录「有写权限」的账号（我这边连你仓库是 403，只能你跑）。
#
# 最省事（zip 和本脚本一起放 ~/ 或 /sdcard/Download/）：
#     bash 一键更新仓库.sh
# 指定 zip / 源码目录：
#     bash 一键更新仓库.sh /sdcard/Download/NewsPulse-v2.5.zip
# 只本地提交、先不推：
#     NO_PUSH=1 bash 一键更新仓库.sh
#
# 会做：建备份分支 → 暂存原有未提交改动 → 用 v2.5 覆盖工作区（保留 .git）→ 补 .gitignore → commit → push。
set -euo pipefail

say() { printf '\n\033[1;36m== %s ==\033[0m\n' "$*"; }
ok()  { printf '\033[1;32m  ✓ %s\033[0m\n' "$*"; }
warn(){ printf '\033[1;33m  ! %s\033[0m\n' "$*"; }
die() { printf '\n\033[1;31m✗ %s\033[0m\n\n' "$*" >&2; exit 1; }

REPO_URL="${REPO_URL:-https://github.com/2067179431-stack/NewsPulse.git}"
REPO_DIR="${REPO_DIR:-$PWD/NewsPulse}"
NO_PUSH="${NO_PUSH:-0}"
COMMIT_MSG="${COMMIT_MSG:-v2.5 网络判定 / 直播详情两套UI / 真二维码 / 测试模式自检}"

command -v git >/dev/null || die "没装 git。Termux：pkg install -y git；Debian：sudo apt install -y git"

# 解压到固定缓存目录、复用不删：部分环境删 /tmp 下大量小文件会卡住，缓存反而让重跑更快。
SRC_CACHE="${SRC_CACHE:-$HOME/.np-v25-src}"

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
SRC=""

# ---------- 1/5 定位 v2.5 源码 ----------
ARG="${1:-}"
if [ -n "$ARG" ]; then
    [ -e "$ARG" ] || die "指定的路径不存在：$ARG"
    if [ -d "$ARG" ]; then SRC="$ARG"; else ZIP="$ARG"; fi
fi

if [ -z "$SRC" ] && [ -z "${ZIP:-}" ]; then
    for d in \
        "$SCRIPT_DIR" \
        "$HOME/NewsPulse-v2.5" \
        "$PWD/NewsPulse-v2.5" \
        "/sdcard/Download/NewsPulse-v2.5"; do
        if [ -z "$SRC" ] && [ -f "$d/settings.gradle" ] && [ -f "$d/app/build.gradle" ]; then SRC="$d"; fi
    done
fi

if [ -z "$SRC" ]; then
    if [ -z "${ZIP:-}" ]; then
        for p in \
            "$SCRIPT_DIR/NewsPulse-v2.5.zip" \
            "$PWD/NewsPulse-v2.5.zip" \
            "/sdcard/Download/NewsPulse-v2.5.zip" \
            "$HOME/Download/NewsPulse-v2.5.zip" \
            "$HOME/NewsPulse-v2.5.zip"; do
            if [ -z "${ZIP:-}" ] && [ -f "$p" ]; then ZIP="$p"; fi
        done
    fi
    [ -n "${ZIP:-}" ] || die "没找到 v2.5 源码。把 NewsPulse-v2.5.zip 和本脚本放同一目录再跑，或：
bash 一键更新仓库.sh /完整路径/NewsPulse-v2.5.zip"
    command -v unzip >/dev/null || die "缺 unzip，先装：pkg install -y unzip"
    unzip -tq "$ZIP" >/dev/null 2>&1 || die "zip 不完整，重新下载：$ZIP"
    mkdir -p "$SRC_CACHE"
    unzip -q -o "$ZIP" -d "$SRC_CACHE"
    SRC="$SRC_CACHE/NewsPulse-v2.5"
    [ -d "$SRC" ] || die "zip 里没有 NewsPulse-v2.5/ 目录，结构不对：$ZIP"
fi

SRC_ABS="$(cd "$SRC" && pwd -P)"
[ -f "$SRC_ABS/settings.gradle" ] || die "$SRC 不是完整工程（缺 settings.gradle）"
ok "源码：$SRC_ABS"

# ---------- 2/5 准备仓库 ----------
say "1/5 准备仓库"
if [ ! -d "$REPO_DIR/.git" ]; then
    git clone "$REPO_URL" "$REPO_DIR" \
        || die "连不上 GitHub（403 / 网络 / 没权限）。把本脚本和 zip 拷到能上网、且已登录你自己 GitHub 账号的机器再跑。
兜底：GitHub 网页 → Add files → Upload files → 把解压出来的文件整个拖进去提交。"
    ok "已克隆：$REPO_DIR"
else
    ok "复用已有仓库：$REPO_DIR"
    if command -v timeout >/dev/null; then
        timeout 20 git -C "$REPO_DIR" fetch --all --quiet 2>/dev/null \
            || warn "fetch 超时/失败（离线也能继续覆盖）"
    else
        git -C "$REPO_DIR" fetch --all --quiet 2>/dev/null || warn "fetch 失败（离线也能继续覆盖）"
    fi
fi

REPO_ABS="$(cd "$REPO_DIR" && pwd -P)"
[ "$SRC_ABS" != "$REPO_ABS" ] || die "源码目录和仓库目录是同一个，请把 zip 单独放一处再跑。"
cd "$REPO_ABS"

CUR_BRANCH="$(git rev-parse --abbrev-ref HEAD)"
BACKUP="backup/v2.5-$(date +%Y%m%d-%H%M%S)"
git branch "$BACKUP" HEAD 2>/dev/null && ok "已建备份分支：$BACKUP（回滚：git checkout $BACKUP）" \
    || warn "备份分支没建成（不影响覆盖，但建议先手动 git branch backup/手动备份）"

if [ -n "$(git status --porcelain)" ]; then
    # 不用 git stash：脏仓库里 stash -u 容易长时间卡住。直接把整个工作区打包到仓库外，更直观也更稳。
    BK="$REPO_ABS/../NewsPulse-worktree-$(date +%Y%m%d-%H%M%S).tar.gz"
    if tar -czf "$BK" -C "$REPO_ABS" --exclude=.git . 2>/dev/null; then
        ok "原有未提交改动已打包备份：$BK"
    else
        die "工作区有改动、自动备份失败。先手动备份 $REPO_ABS 再跑，别直接覆盖。"
    fi
fi

# ---------- 3/5 覆盖工作区 ----------
say "2/5 用 v2.5 覆盖工作区（保留 .git）"
find "$REPO_ABS" -mindepth 1 -maxdepth 1 ! -name '.git' -exec rm -rf {} \;
# 用 tar 管道而不是 cp -Rp：跨设备/跨挂载更稳，隐藏文件、中文名、可执行权限都不会丢，
# 且从源头就排除 .git（避免把源仓库的 .git 覆盖进来）、密钥与 APK。
( cd "$SRC_ABS" && tar -cf - \
    --exclude=.git --exclude=keystore --exclude=local.properties \
    --exclude=build --exclude=.gradle --exclude='*.apk' --exclude='*.jks' \
    . ) | ( cd "$REPO_ABS" && tar -xf - ) \
    || die "复制源码失败：检查 $SRC_ABS 是否可读、$REPO_ABS 是否可写。"
ok "文件已覆盖"

# 清掉不该进仓库的东西
rm -rf "$REPO_ABS/keystore" "$REPO_ABS/build" "$REPO_ABS/.gradle" \
       "$REPO_ABS/app/build" "$REPO_ABS/.idea"
find "$REPO_ABS" \( -name 'local.properties' -o -name '*.jks' -o -name '*.keystore' \
                    -o -name '*.apk' -o -name '.DS_Store' \) -type f -delete 2>/dev/null || true
ok "已剔除密钥 / local.properties / 构建产物"

if [ ! -f .gitignore ]; then
    cat > .gitignore <<'EOF'
local.properties
keystore/
*.jks
*.keystore
*.apk
build/
.gradle/
.idea/
.DS_Store
EOF
    ok "补了 .gitignore，以后不会误提交密钥和 APK"
fi

# ---------- 4/5 提交 ----------
say "3/5 提交改动"
if [ -z "$(git config user.name)" ] || [ -z "$(git config user.email)" ]; then
    die "git 还没配身份，先跑：
git config --global user.name '你的名字'
git config --global user.email '你的邮箱'"
fi

git add -A
if git diff --cached --quiet; then
    ok "内容和仓库现有版本一致，没有需要提交的改动"
else
    git --no-pager diff --cached --stat | tail -n 8
    git commit -m "$COMMIT_MSG" || die "commit 失败，把上面报错贴回来。"
    ok "已提交：$(git log -1 --oneline)"
fi

# ---------- 5/5 推送 ----------
if [ "$NO_PUSH" = 1 ]; then
    say "4/5 按 NO_PUSH=1 跳过推送"
    warn "手动推：cd $REPO_ABS && git push origin $CUR_BRANCH"
else
    say "4/5 推送到 $REPO_URL（分支 $CUR_BRANCH）"
    git push origin "$CUR_BRANCH" \
        || die "push 失败：确认已登录你自己的 GitHub 账号、对该仓库有写权限。
也可以先 NO_PUSH=1 bash 一键更新仓库.sh 只本地提交，再手动推。"
    ok "已推送，去仓库页面刷新即可看到"
fi

printf '\n\033[1;36m========== 完成 ==========\033[0m\n'
printf '  仓库目录：%s\n' "$REPO_ABS"
printf '  备份分支：%s\n' "$BACKUP"
printf '  回滚办法：cd %s && git checkout %s\n' "$REPO_ABS" "$BACKUP"
printf '  未提交改动备份：仓库同级的 NewsPulse-worktree-*.tar.gz（有改动时才会生成）\n\n'
