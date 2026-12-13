@echo off
chcp 65001 >nul
title 小蚕惠生活 - 一键启动
echo ==========================================
echo    小蚕惠生活 - 正在启动后端与前端 ...
echo ==========================================
echo.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-all.ps1"
echo.
echo 启动脚本已执行完毕。服务已在后台常驻，关闭本窗口不影响运行。
echo 如需停止服务，请双击「一键停止系统.bat」。
echo.
pause
