@echo off
cd /d "%~dp0"
title Hostia Hardened Hub
set TOKIO_WORKER_THREADS=2
echo Keep this window open while Hostia is running.
echo If protected, unlock the hub here. The dashboard reconnects automatically.
start "" "%~dp0hostia-desktop.exe"
"%~dp0hostia-hub.exe" --hardened
if errorlevel 1 pause
