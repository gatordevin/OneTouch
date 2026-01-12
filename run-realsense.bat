@echo off
setlocal enabledelayedexpansion

set JETSON_IP=10.0.0.99
set JETSON_USER=farmspace
set RS_PORT=8585

echo.
echo ========================================
echo   RealSense Sensor Server
echo ========================================
echo.

REM Check for arguments
if "%~1"=="--local" goto run_local
if "%~1"=="--help" goto show_help
if "%~1"=="-h" goto show_help

REM Default: Deploy and run on Jetson
echo Deploying to Jetson at %JETSON_USER%@%JETSON_IP%...
echo.

REM Copy the Python script
scp -C deploy\python\realsense_server.py %JETSON_USER%@%JETSON_IP%:~/onetouch/
if errorlevel 1 (
    echo ERROR: Failed to copy script!
    exit /b 1
)

REM Install PIL if needed and run
echo.
echo Starting RealSense server on Jetson...
echo.
echo   Web UI:    http://%JETSON_IP%:%RS_PORT%/
echo   Color:     http://%JETSON_IP%:%RS_PORT%/image/color
echo   Depth:     http://%JETSON_IP%:%RS_PORT%/image/depth
echo   IMU:       http://%JETSON_IP%:%RS_PORT%/imu
echo   IMU Stream: http://%JETSON_IP%:%RS_PORT%/imu/stream
echo.
echo   Press Ctrl+C to stop
echo ========================================
echo.

REM Activate the SLAM venv which has pyrealsense2 installed
ssh -t %JETSON_USER%@%JETSON_IP% "source /home/farmspace/slam/.venv/bin/activate && cd ~/onetouch && pip install Pillow -q 2>/dev/null; python3 realsense_server.py --port %RS_PORT%"
goto end

:run_local
echo Running locally (requires pyrealsense2 installed)...
python deploy\python\realsense_server.py --port %RS_PORT%
goto end

:show_help
echo.
echo Usage: run-realsense.bat [options]
echo.
echo Options:
echo   (none)      Deploy and run on Jetson (default)
echo   --local     Run locally on this PC
echo   --help      Show this help
echo.
echo Endpoints (when running):
echo   /              Web UI with live camera view
echo   /image/color   Latest color frame (JPEG)
echo   /image/depth   Latest depth frame (colorized PNG)
echo   /image/ir      Latest IR frame (PNG)
echo   /imu           Latest IMU reading (JSON)
echo   /imu/stream    Server-Sent Events stream of IMU
echo   /info          Camera info and statistics
echo.
goto end

:end
endlocal

