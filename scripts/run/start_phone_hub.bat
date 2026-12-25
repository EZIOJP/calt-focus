@echo off
setlocal EnableExtensions
REM Phone hub for the Calt Focus Android app: plans, focus mode, Bible, notes, NutriNode, todos.
REM Runs wearables_hub.py on :8767 (HTTPS :8768) for the Calt Focus Android app.
REM Phone hub URL: http://<PC Tailscale IP or Wi-Fi IP>:8767
cd /d "%~dp0"
set "TRACKER_HUB_PORT=8767"
set "TRACKER_HUB_TLS_PORT=8768"
set "LOGDIR=%~dp0..\..\data\productivity\behavior"
if not exist "%LOGDIR%" mkdir "%LOGDIR%"
python "%~dp0wearables_hub.py" >> "%LOGDIR%\phone_hub.log" 2>&1
endlocal
