@echo off
title DroidPad v2.0 Same-Wi-Fi XInput Bridge
cd /d "%~dp0"
if exist "DroidPad-XInput-Bridge-win64.exe" (
    DroidPad-XInput-Bridge-win64.exe
    pause
    exit /b %errorlevel%
)
python receiver.py
pause
