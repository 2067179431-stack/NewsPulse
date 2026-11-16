#!/usr/bin/env sh
# Gradle Wrapper 启动脚本
# 源码包不含二进制 gradle-wrapper.jar：先执行 `gradle wrapper --gradle-version 8.7`
# 或用 Android Studio 打开本目录自动生成。
set -e
APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
CLASSPATH="$APP_HOME/gradle/wrapper/gradle-wrapper.jar"
if [ ! -f "$CLASSPATH" ]; then
    echo "缺少 gradle/wrapper/gradle-wrapper.jar" >&2
    echo "修复：gradle wrapper --gradle-version 8.7  或  Android Studio 打开本目录" >&2
    exit 1
fi
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    JAVACMD="$JAVA_HOME/bin/java"
else
    JAVACMD=java
fi
exec "$JAVACMD" -classpath "$CLASSPATH" org.gradle.wrapper.GradleWrapperMain "$@"
