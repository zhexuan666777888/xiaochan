@echo off
chcp 65001 >nul
title 小蚕惠生活 - 一键停止
echo ==========================================
echo    小蚕惠生活 - 正在停止后端与前端 ...
echo ==========================================
echo.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0stop-all.ps1"
echo.
pause
