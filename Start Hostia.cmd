@echo off
cd /d "%~dp0"
title Hostia Hub
echo Keep this window open while Hostia is running.
echo If protected, unlock the hub here. The dashboard reconnects automatically.
start "" "%~dp0hostia-desktop.exe"
"%~dp0hostia-hub.exe"
if errorlevel 1 pause
