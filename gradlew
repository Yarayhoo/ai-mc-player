#!/bin/sh
# AutoPilot mod - Gradle wrapper (POSIX / Git Bash / macOS / Linux)
set -e

APP_HOME=$(cd "$(dirname "$0")" && pwd)
WRAPPER_JAR="$APP_HOME/gradle/wrapper/gradle-wrapper.jar"

if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVACMD="$JAVA_HOME/bin/java"
else
  JAVACMD=java
fi

if [ ! -f "$WRAPPER_JAR" ]; then
  echo "错误：缺少 gradle/wrapper/gradle-wrapper.jar。" >&2
  echo "请先安装 Gradle 9.8.2，然后在项目根目录执行 'gradle wrapper --gradle-version 9.8.2' 生成 wrapper。" >&2
  exit 1
fi

exec "$JAVACMD" -classpath "$WRAPPER_JAR" org.gradle.wrapper.GradleWrapperMain "$@"
