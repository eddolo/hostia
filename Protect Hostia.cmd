@echo off
cd /d "%~dp0"
title Hostia - Enable storage encryption
echo Stop Hostia first. Keep a safe independent copy of any existing hub.
echo Use only on a trusted PC. You will need your passphrase on every startup.
echo If the passphrase is lost, encrypted data cannot be recovered by Hostia.
echo.
"%~dp0hostia-hub.exe" --protect
pause
