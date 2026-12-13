@echo off
title Xiaocan Frontend (Port 5173)
cd /d "%~dp0frontend"
echo [Info] Starting Vite frontend on port 5173 ...
call npm run dev
pause
