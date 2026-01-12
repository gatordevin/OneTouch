@echo off
echo ========================================
echo   OneTouch Telemetry Viewer
echo ========================================
echo.
echo Opening telemetry viewer in your browser...
echo.
echo Drag and drop your telemetry JSONL files from:
echo   logs\telemetry_*.jsonl
echo.

start "" "%~dp0tools\telemetry-viewer.html"

