@echo off
cd /d "%~dp0..\backend"
if not defined JAVA_HOME set JAVA_HOME=D:\worksystem\jdk\openjdk-21.0.2_windows-x64_bin\jdk-21.0.2
"%JAVA_HOME%\bin\java.exe" -jar "%~dp0..\backend\recall-system\target\recall-system-1.0.0-SNAPSHOT.jar" > "%~dp0..\logs\backend.out.log" 2>&1
