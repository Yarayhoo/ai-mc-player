@echo off
setlocal

set APP_HOME=%~dp0
set WRAPPER_JAR=%APP_HOME%gradle\wrapper\gradle-wrapper.jar

if not exist "%WRAPPER_JAR%" (
  echo 错误：缺少 gradle\wrapper\gradle-wrapper.jar。
  echo 请先安装 Gradle 9.8.2，然后在项目根目录执行 "gradle wrapper --gradle-version 9.8.2" 生成 wrapper。
  exit /b 1
)

set JAVACMD=java
if exist "%JAVA_HOME%\bin\java.exe" set JAVACMD=%JAVA_HOME%\bin\java.exe

"%JAVACMD%" -classpath "%WRAPPER_JAR%" org.gradle.wrapper.GradleWrapperMain %*

endlocal
