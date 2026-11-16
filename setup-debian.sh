#!/usr/bin/env bash
# Debian 一键：装环境 -> 补 wrapper -> 生成密钥 -> 打 release 签名包 -> 验证
# 用法：cd NewsPulseClassic && bash setup-debian.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
GRADLE_HOME_DIR="$HOME/gradle-8.7"

echo "========== 拾闻 Classic · 打包签名 =========="

# ---------- 1. JDK 17 ----------
if java -version 2>&1 | grep -q 'version "17'; then
    echo "[1/6] JDK 17 已就绪"
else
    echo "[1/6] 安装 JDK 17…"
    sudo apt update
    sudo apt install -y openjdk-17-jdk unzip wget curl
fi
java -version 2>&1 | head -n1

# ---------- 2. Android SDK ----------
mkdir -p "$SDK/cmdline-tools"
if [ ! -f "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
    echo "[2/6] 安装 Android cmdline-tools…"
    cd "$SDK/cmdline-tools"
    wget -q https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -O c.zip
    unzip -q -o c.zip
    rm -rf latest
    mv cmdline-tools latest
    rm -f c.zip
    cd "$ROOT"
fi
export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"
export PATH="$SDK/cmdline-tools/latest/bin:$SDK/platform-tools:$PATH"

echo "[3/6] 安装 platform-34 / build-tools 34.0.0…"
yes | sdkmanager --licenses >/dev/null 2>&1 || true
sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0" >/dev/null

# ---------- 3. Gradle 8.7（不用 apt 的老版本）----------
if [ ! -x "$GRADLE_HOME_DIR/bin/gradle" ]; then
    echo "[4/6] 下载 Gradle 8.7…"
    wget -q https://services.gradle.org/distributions/gradle-8.7-bin.zip -O /tmp/gradle-8.7-bin.zip
    unzip -q -o /tmp/gradle-8.7-bin.zip -d "$HOME"
    rm -f /tmp/gradle-8.7-bin.zip
else
    echo "[4/6] Gradle 8.7 已就绪"
fi
GRADLE="$GRADLE_HOME_DIR/bin/gradle"

# ---------- 4. 补 wrapper jar + local.properties ----------
if [ ! -f gradle/wrapper/gradle-wrapper.jar ]; then
    echo "      补齐 gradle-wrapper.jar…"
    "$GRADLE" wrapper --gradle-version 8.7 --distribution-type bin >/dev/null
fi
chmod +x gradlew

if ! grep -q '^sdk.dir=' local.properties 2>/dev/null; then
    echo "sdk.dir=$SDK" >> local.properties
fi

# ---------- 5. 生成签名密钥 ----------
echo "[5/6] 生成签名密钥…"
bash scripts/generate-keystore.sh

# ---------- 6. 构建 release ----------
echo "[6/6] ./gradlew assembleRelease …"
./gradlew assembleRelease

APK="app/build/outputs/apk/release/app-release.apk"
if [ ! -f "$APK" ]; then
    echo "release 包名不同，列一下产物："
    ls -l app/build/outputs/apk/release/
    APK="$(ls -1 app/build/outputs/apk/release/*.apk | grep -v unsigned | head -n1 || true)"
fi

if [ -z "$APK" ] || [ ! -f "$APK" ]; then
    echo "⚠️ 只产出了 unsigned 包，改用手动补签："
    UNSIGNED="$(ls -1 app/build/outputs/apk/release/*-unsigned.apk | head -n1)"
    bash scripts/sign-apk.sh "$UNSIGNED"
    APK="$ROOT/NewsPulseClassic-signed.apk"
fi

BT="$(ls -1 "$SDK/build-tools" | sort -V | tail -n1)"
"$SDK/build-tools/$BT/apksigner" verify --verbose --min-sdk-version 23 "$APK"

echo ""
echo "✅ 完成，可直接安装："
echo "   $APK"
echo ""
echo "   装到手机：adb install -r \"$APK\""
echo "   或把文件传到手机点一下（开「未知来源」）。"
echo "   ⚠️ 默认密码 newspulse123 记得改，keystore/ 别提交到仓库。"
