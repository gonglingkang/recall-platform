@echo off
cd /d "%~dp0..\wecom-bot"
set NODE_EXE=D:\worksystem\node\node.exe
if not exist "%NODE_EXE%" set NODE_EXE=node.exe
"%NODE_EXE%" index.js > "%~dp0..\logs\wecom-bot.out.log" 2>&1
