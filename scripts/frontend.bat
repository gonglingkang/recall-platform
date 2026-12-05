@echo off
cd /d "%~dp0..\frontend"
set NPM_CMD=D:\worksystem\node\npm.cmd
if not exist "%NPM_CMD%" set NPM_CMD=npm.cmd
"%NPM_CMD%" run dev > "%~dp0..\logs\frontend.out.log" 2>&1
