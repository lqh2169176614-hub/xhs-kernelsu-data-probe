@echo off
chcp 65001 >nul
cd /d "%~dp0desktop-console"
set PYTHONUTF8=1
python server.py
if errorlevel 1 pause
