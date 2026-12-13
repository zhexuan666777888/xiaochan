@echo off
chcp 65001 >nul
title 小蚕惠生活 - 前端服务 (端口 5173)
cd /d "%~dp0frontend"
echo ==========================================
echo      小蚕惠生活 - 前端服务启动中 ...
echo ==========================================
echo.
echo [提示] 正在启动 Vite 前端服务（端口 5173）...
echo        如需同时启动后端，请改用「一键启动系统.bat」
echo.
call npm run dev
pause
