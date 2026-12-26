@echo off
cd /d "%~dp0" || exit /b 1
title Hostia - Restore a saved backup
echo Stop Hostia first. Restore only into an empty profile from your own trusted backup.
powershell.exe -NoProfile -STA -Command "Add-Type -AssemblyName System.Windows.Forms; $picker = New-Object System.Windows.Forms.OpenFileDialog; $picker.Title = 'Restore a Hostia backup'; $picker.Filter = 'Hostia backup (*.sqlite3)|*.sqlite3'; if ($picker.ShowDialog() -eq 'OK') { & '.\hostia-hub.exe' --restore-backup $picker.FileName; exit $LASTEXITCODE }"
pause
