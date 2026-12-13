@echo off
chcp 65001 >nul
title 小蚕惠生活 - 后端服务 (端口 10234)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-backend.ps1"
pause
