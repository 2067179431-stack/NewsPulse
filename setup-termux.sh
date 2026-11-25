#!/usr/bin/env bash
# Termux 手机端一键：SDK -> Gradle -> 构建 -> 拷出 APK
# 用法：cd ~/NewsPulse-v2.5 && bash setup-termux.sh
#      或从 zip 一条命令：unzip -o /sdcard/Download/NewsPulse-v3.3.zip -d ~ && bash ~/NewsPulse-v2.5/setup-termux.sh
# 依赖缺什么自己装，不用手动 pkg install；只有全新 Termux 才需要先 termux-change-repo 换源。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

# 别锁屏，避免被系统杀掉
termux-wake-lock 2>/dev/null || true

echo "========== 拾闻 Classic · Termux 一键 =========="

echo "== 0/6 检查依赖（缺什么自动装，不用手动敲） =="
MISSING=0
for c in java aapt2 wget unzip zip git; do
    command -v "$c" >/dev/null || MISSING=1
done
if [ "$MISSING" = 1 ]; then
    echo "  缺依赖，自动装：openjdk-17 aapt2 wget unzip zip git"
    if command -v pkg >/dev/null; then
        pkg install -y openjdk-17 aapt2 wget unzip zip git || {
            echo "✗ 依赖装不上：先跑 termux-change-repo 换国内源，再重跑这条命令"
            exit 1
        }
    else
        echo "✗ 没找到 pkg，请在 Termux 里跑本脚本"
        exit 1
    fi
fi
command -v java >/dev/null || { echo "✗ java 仍不可用，把上面报错贴回来"; exit 1; }
java -version 2>&1 | head -n1
echo "  ✓ 依赖就绪"

# 关键：Android cmdline-tools 的 sdkmanager 只认 JAVA_HOME，不认 PATH 里的 java。
# Termux 里 java 能跑，但 sdkmanager 会报 "JAVA_HOME is not set"，必须显式导出。
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME}/bin/java" ]; then
    J="$(readlink -f "$(command -v java)" 2>/dev/null || true)"
    JH=""
    if [ -n "$J" ]; then
        JH="$(dirname "$(dirname "$J")")"
    fi
    if [ -z "$JH" ] || [ ! -x "$JH/bin/java" ]; then
        REAL="$(find "$PREFIX" -type f -path '*/bin/java' 2>/dev/null | head -n1 || true)"
        [ -n "$REAL" ] && JH="$(dirname "$(dirname "$REAL")")"
    fi
    if [ -z "$JH" ] || [ ! -x "$JH/bin/java" ]; then
        echo "✗ 找不到 JDK 的 bin/java，先跑：pkg install -y openjdk-17"
        exit 1
    fi
    export JAVA_HOME="$JH"
fi
export PATH="$JAVA_HOME/bin:$PATH"
echo "  ✓ 依赖就绪 · JAVA_HOME=$JAVA_HOME"

echo "== 1/6 共享存储 =="
[ -d /sdcard/Download ] || termux-setup-storage
mkdir -p /sdcard/Download
echo "  ✓ /sdcard/Download 可用"

echo "== 2/6 Android SDK（这步最慢，别锁屏） =="
SDK="$HOME/android-sdk"
ZIP="$HOME/c.zip"
if [ ! -f "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
    mkdir -p "$SDK"

    # 上次下载断了会留半截包，先清掉，别拿去解压
    if [ -f "$ZIP" ] && ! unzip -tq "$ZIP" >/dev/null 2>&1; then
        echo "  发现没下完的残包，删掉重下"
        rm -f "$ZIP"
    fi

    # 手机浏览器下好的 zip 放 Download 就能直接复用（Google 源慢时的最省事路径）
    if [ ! -f "$ZIP" ]; then
        for f in /sdcard/Download/commandlinetools*.zip /sdcard/Download/cmdline-tools*.zip /sdcard/Download/c.zip; do
            if [ -f "$f" ]; then
                echo "  复用已下载：$f"
                cp "$f" "$ZIP"
                break
            fi
        done
    fi

    if [ ! -f "$ZIP" ]; then
        echo "  下载 cmdline-tools（约 130M，Google 源，能看到进度）…"
        if ! wget -c --show-progress \
            https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip \
            -O "$ZIP"; then
            rm -f "$ZIP"
            echo "✗ 下载失败。最省事：手机浏览器打开"
            echo "  https://developer.android.google.cn/studio#command-line-tools-only"
            echo "  下好 zip 丢进 /sdcard/Download/，重跑本脚本会自动复用。"
            exit 1
        fi
    fi

    if ! unzip -tq "$ZIP" >/dev/null 2>&1; then
        echo "✗ 压缩包不完整（多半是下载断了），已删掉，重跑一次会重新下"
        rm -f "$ZIP"
        exit 1
    fi

    cd "$SDK"
    unzip -q -o "$ZIP"
    rm -f "$ZIP"
    rm -rf cmdline-tools/latest
    mv cmdline-tools latest
    mkdir -p cmdline-tools
    mv latest cmdline-tools/latest
    chmod -R 755 "$SDK"
    cd "$ROOT"
fi
export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"
export PATH="$SDK/cmdline-tools/latest/bin:$SDK/platform-tools:$PATH"
# 只加这一段：三个组件都装过了就跳过 sdkmanager 联网检查。
# 旧脚本每次都跑一遍 Fetch remote repository，干等最久的就是这步；
# 现在重编会秒过，并且下面照样有「✓ SDK 就绪」的显示，不会变成黑屏干等。
if [ -d "$SDK/platform-tools" ] && [ -d "$SDK/platforms/android-34" ] && [ -d "$SDK/build-tools/34.0.0" ]; then
    echo "  ✓ SDK 组件已装，跳过联网检查（秒过）"
else
    yes | sdkmanager --licenses >/dev/null 2>&1 || true
    if ! sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0"; then
        echo "✗ SDK 组件安装失败，把上面这几行报错贴出来"
        exit 1
    fi
fi
echo "  ✓ SDK 就绪：$SDK"

echo "== 3/6 Gradle 8.7（多源自动切换） =="
G="$HOME/gradle-8.7"
GZ="$HOME/g87.zip"
if [ ! -x "$G/bin/gradle" ]; then
    # 手机浏览器下好的 zip 丢进 Download 就直接复用（镜像全挂时的最省事路径）
    if [ ! -f "$GZ" ] || ! unzip -tq "$GZ" >/dev/null 2>&1; then
        rm -f "$GZ"
        for f in /sdcard/Download/gradle-8.7-bin.zip /sdcard/Download/gradle-8.7*.zip; do
            if [ -f "$f" ] && unzip -tq "$f" >/dev/null 2>&1; then
                echo "  复用已下载：$f"
                cp "$f" "$GZ"
                break
            fi
        done
    else
        echo "  复用本地已下载且完整的包"
    fi

    if [ ! -f "$GZ" ]; then
        # 单一镜像可能没同步 8.7 / 缺 sha256 / 直接 404，逐个试，通一个就走
        URLS=(
            "https://repo.huaweicloud.com/gradle/gradle-8.7-bin.zip"
            "https://mirrors.huaweicloud.com/gradle/gradle-8.7-bin.zip"
            "https://mirrors.cloud.tencent.com/gradle/gradle-8.7-bin.zip"
            "https://services.gradle.org/distributions/gradle-8.7-bin.zip"
        )
        echo "  镜像顺序：华为云 → 腾讯云 → 官方（第一个能通就用）"
        for u in "${URLS[@]}"; do
            echo "  尝试：$u"
            rm -f "$GZ"   # 换源必须删干净，否则 -c 会把两个源的内容拼成坏包
            if wget --show-progress "$u" -O "$GZ" && unzip -tq "$GZ" >/dev/null 2>&1; then
                echo "  ✓ 下载完整"
                break
            fi
            rm -f "$GZ"
        done
        if [ ! -f "$GZ" ]; then
            echo "✗ 四个源都没下成。最省事：手机浏览器打开"
            echo "  https://services.gradle.org/distributions/gradle-8.7-bin.zip"
            echo "  下好丢进 /sdcard/Download/，重跑本脚本会自动复用。"
            exit 1
        fi
    fi

    unzip -q -o "$GZ" -d "$HOME"
    rm -f "$GZ"
fi
# 补 wrapper jar（源码包不含二进制）；gradle wrapper 会重写 properties，之后修回国内源
if [ ! -f gradle/wrapper/gradle-wrapper.jar ]; then
    "$G/bin/gradle" wrapper --gradle-version 8.7 --distribution-type bin >/dev/null
fi
sed -i 's|services.gradle.org/distributions|repo.huaweicloud.com/gradle|' \
    gradle/wrapper/gradle-wrapper.properties
chmod +x gradlew
echo "  ✓ Gradle 8.7 就绪"

echo "== 4/6 本机配置 =="
echo "sdk.dir=$SDK" > local.properties
mkdir -p "$HOME/.gradle"
PROP="$HOME/.gradle/gradle.properties"
touch "$PROP"
sed -i '/^android\.aapt2FromMavenOverride=/d; /^org\.gradle\.jvmargs=/d' "$PROP"
# 关键：用 Termux 的 arm64 aapt2，别让 AGP 去拉 x86_64 版（会 Exec format error）
printf '\nandroid.aapt2FromMavenOverride=%s/bin/aapt2\n' "$PREFIX" >> "$PROP"
printf 'org.gradle.jvmargs=-Xmx1024m -Dfile.encoding=UTF-8\n' >> "$PROP"
echo "  ✓ aapt2 override + 内存上限已写入 ~/.gradle/gradle.properties"

echo "== 5/6 构建 debug APK =="
# 直接用本地 Gradle，跳过 wrapper 再下一遍发行版
if ! "$G/bin/gradle" --no-daemon --console=plain assembleDebug; then
    echo "✗ 构建失败，把上面这段报错贴出来（常见：aapt2 override 没生效 / 内存被杀）"
    exit 1
fi

APK="app/build/outputs/apk/debug/app-debug.apk"
if [ ! -f "$APK" ]; then
    echo "✗ 没找到 $APK，把上面报错贴出来"
    exit 1
fi

echo "== 6/6 拷到下载目录 =="
cp "$APK" /sdcard/Download/NewsPulseClassic-debug.apk
echo "  ✓ 已拷出"
echo ""
echo "✅ 完成！去手机文件管理器点这个装："
echo "   /sdcard/Download/NewsPulseClassic-debug.apk"
echo ""
echo "   debug 包自带签名，不用管 keystore。"
echo "   跑完可以：termux-wake-unlock"
