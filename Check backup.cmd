@echo off
cd /d "%~dp0"
title Hostia - Check a saved backup
echo Verify a trusted SQLite backup without restoring it.
"%~dp0hostia-hub.exe" --check-backup
pause
