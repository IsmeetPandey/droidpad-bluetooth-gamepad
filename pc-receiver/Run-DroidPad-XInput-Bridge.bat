@echo off
setlocal EnableExtensions
title DroidPad v2.7.0 Universal Bluetooth + Wi-Fi XInput Bridge
cd /d "%~dp0"

echo ==============================================================
echo   DroidPad Universal Bluetooth + Wi-Fi Xbox 360 XInput Bridge
echo   - Bluetooth HID -> Xbox 360 XInput (zero Wi-Fi required)
echo   - Select + Start -> Toggle YouTube / Desktop Navigation
echo ==============================================================
echo.

:: Check ViGEmBus driver registration
reg query "HKLM\SYSTEM\CurrentControlSet\Services\ViGEmBus" >nul 2>&1
if errorlevel 1 (
    echo [WARN] ViGEmBus driver was not detected in the registry.
    echo        Install via: winget install Nefarius.ViGEmBus
    echo.
) else (
    echo [OK] ViGEmBus driver detected.
)

:: Check Windows Defender Firewall inbound rule for UDP 41891, 41892
netsh advfirewall firewall show rule name="DroidPad XInput Bridge" >nul 2>&1
if errorlevel 1 (
    net session >nul 2>&1
    if errorlevel 1 (
        echo [WARN] Windows Firewall rule "DroidPad XInput Bridge" ^(UDP 41891, 41892^) not found.
        echo        If your phone cannot connect, run this 1-line elevated PowerShell command:
        echo        powershell -Command "Start-Process netsh -Verb RunAs -ArgumentList 'advfirewall firewall add rule name=\"DroidPad XInput Bridge\" dir=in action=allow protocol=UDP localport=41891,41892'"
        echo.
    ) else (
        netsh advfirewall firewall add rule name="DroidPad XInput Bridge" dir=in action=allow protocol=UDP localport=41891,41892 >nul 2>&1
        if errorlevel 1 (
            echo [WARN] Could not add Windows Firewall rule automatically.
        ) else (
            echo [OK] Added Windows Firewall inbound rule for UDP 41891, 41892.
        )
    )
) else (
    echo [OK] Windows Firewall rule "DroidPad XInput Bridge" is present.
)

echo.
if exist "DroidPad-XInput-Bridge-win64.exe" (
    echo [INFO] Launching DroidPad-XInput-Bridge-win64.exe ...
    DroidPad-XInput-Bridge-win64.exe %*
    pause
    exit /b %errorlevel%
)

where python >nul 2>&1
if errorlevel 1 (
    echo [ERROR] Python was not found on PATH and DroidPad-XInput-Bridge-win64.exe is missing.
    pause
    exit /b 1
)

python -c "import vgamepad" >nul 2>&1
if errorlevel 1 (
    echo [INFO] Installing vgamepad for virtual Xbox 360 XInput support...
    python -m pip install -r requirements.txt
)

echo [INFO] Launching python receiver.py ...
python receiver.py %*
pause
