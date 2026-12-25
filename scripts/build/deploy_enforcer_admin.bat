@echo off
setlocal EnableExtensions
REM Installs permanent combined CALT Focus (with embedded enforcer) + opens phone hub firewall port.
REM Right-click -> Run as administrator.
cd /d "%~dp0..\.."
set "REPO=%CD%"
set "FOCUS_EXE=%REPO%\backend\calt_focus\build\calt_focus.exe"
if not exist "%FOCUS_EXE%" (
  echo calt_focus.exe missing - building combined CALT Focus...
  call "%REPO%\scripts\build\build_native_focus.bat"
  if errorlevel 1 (
    pause
    exit /b 1
  )
)
call "%REPO%\scripts\run\open_firewall_phone_hub.bat" <nul
powershell -NoProfile -ExecutionPolicy Bypass -File "%REPO%\scripts\install\install_focus_permanent.ps1"
if errorlevel 1 (
  echo FAILED - right-click this file and choose Run as administrator.
  pause
  exit /b 1
)
echo.
echo Done - combined CALT Focus (embedded enforcer) is permanent and running; phone hub port 8767 allowed.
pause
endlocal
