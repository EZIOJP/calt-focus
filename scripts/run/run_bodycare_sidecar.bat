@echo off
setlocal
cd /d "%~dp0bodycare_sidecar"
if not exist ".venv\Scripts\python.exe" (
  echo Creating the Python 3.11 camera environment...
  py -3.11 -m venv .venv || exit /b 1
)
".venv\Scripts\python.exe" -c "import cv2, mediapipe as mp; assert mp.__version__ == '0.10.21' and hasattr(mp, 'solutions')" 2>nul
if errorlevel 1 (
  ".venv\Scripts\python.exe" -m pip install -r requirements.txt || exit /b 1
)
if /i "%~1"=="--setup-only" exit /b 0
echo Starting CALT body-care sidecar ^(Ctrl+C to stop^)...
".venv\Scripts\python.exe" main.py %*
exit /b %errorlevel%
endlocal
