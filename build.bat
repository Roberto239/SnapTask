@echo off
rem Build SnapTask with local JDK 17. Gradle 8.14 does not support system Java 25.
set "JAVA_HOME=%LOCALAPPDATA%\gradle-dist\jdk17\jdk-17.0.21.1+2"
if not exist "%JAVA_HOME%\bin\java.exe" (
    echo JDK 17 not found: %JAVA_HOME%
    echo Download Temurin 17 and extract it to %LOCALAPPDATA%\gradle-dist\jdk17
    exit /b 1
)
call "%~dp0gradlew.bat" %*
