@echo off
setlocal

echo.
echo ========================================
echo   OneTouch AI Vision Server
echo ========================================
echo.

rem Check if Python is available
python --version >nul 2>&1
if errorlevel 1 (
    echo ERROR: Python not found in PATH
    echo Please install Python 3.10+ from python.org
    pause
    exit /b 1
)

rem Check if dependencies are installed
python -c "import zmq, PIL, numpy" >nul 2>&1
if errorlevel 1 (
    echo Installing dependencies...
    pip install -r scripts\requirements.txt
)

echo.
echo Starting AI Server on tcp://*:5570
echo Press Ctrl+C to stop
echo.

python scripts\ai_server.py %*

pause

