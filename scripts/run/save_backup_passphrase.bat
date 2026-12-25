@echo off
REM Save the phone backup passphrase on this PC (Windows DPAPI). Use the SAME passphrase
REM you type in the phone app under Settings > Encrypted PC Backup.
cd /d "%~dp0"
python "%~dp0gdrive_sync.py" --save-passphrase
echo.
pause
