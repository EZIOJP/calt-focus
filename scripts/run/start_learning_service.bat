@echo off
REM Optional Learning Service (:8000) sidecar for CALT Focus.
REM Note: calt_enforcer (C++) runs independently — SoftLand/Arm/Plan never depend on this service.
setlocal
set "STUDY_DIR=%~dp0..\..\..\Cognitive-Aware Learning Tutor"
if not exist "%STUDY_DIR%\backend\main.py" (
  echo [CALT Learning Service] Study sibling not found at: %STUDY_DIR%
  exit /b 1
)
cd /d "%STUDY_DIR%"
if exist ".venv\Scripts\python.exe" (
  ".venv\Scripts\python.exe" -m uvicorn backend.main:app --host 127.0.0.1 --port 8000
) else (
  python -m uvicorn backend.main:app --host 127.0.0.1 --port 8000
)
