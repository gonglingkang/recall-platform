@echo off
cd /d "%~dp0..\frontend"
set NPM_CMD=D:\worksystem\node\npm.cmd
if not exist "%NPM_CMD%" set NPM_CMD=npm.cmd
"%NPM_CMD%" run dev -- --host 127.0.0.1 --port 5173 > "%~dp0..\logs\frontend.out.log" 2>&1
