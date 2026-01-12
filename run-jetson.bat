@echo off
setlocal enabledelayedexpansion

set JETSON_IP=10.0.0.99
set JETSON_USER=farmspace
set FORCE_COPY=0
set FORCE_BUILD=0

REM Parse arguments
:parse_args
if "%~1"=="" goto done_args
if "%~1"=="--force" (
    set FORCE_COPY=1
    shift
    goto parse_args
)
if "%~1"=="--build" (
    set FORCE_BUILD=1
    shift
    goto parse_args
)
if "%~1"=="--help" goto show_help
if not defined LEFT_IP (
    set LEFT_IP=%~1
    shift
    goto parse_args
)
if not defined RIGHT_IP (
    set RIGHT_IP=%~1
    shift
    goto parse_args
)
shift
goto parse_args
:done_args

if not defined LEFT_IP set LEFT_IP=10.0.0.94
if not defined RIGHT_IP set RIGHT_IP=10.0.0.93

echo.
echo ============================================================
echo   OneTouch Jetson Launcher
echo   Robot Controller + RealSense Server
echo ============================================================
echo.
echo   Jetson:      %JETSON_USER%@%JETSON_IP%
echo   Left Motor:  %LEFT_IP%
echo   Right Motor: %RIGHT_IP%
echo.

REM Step 1: Build Java JAR if needed
echo [1/4] Checking Java build...
set LOCAL_JAR=
for %%f in (build\libs\onetouch-robot-*.jar) do set LOCAL_JAR=%%f

if "%FORCE_BUILD%"=="1" (
    echo      Building JAR ^(--build flag^)...
    call gradlew.bat robotJar -x test -q
    if errorlevel 1 (
        echo ERROR: Build failed!
        exit /b 1
    )
    for %%f in (build\libs\onetouch-robot-*.jar) do set LOCAL_JAR=%%f
) else if not defined LOCAL_JAR (
    echo      Building JAR ^(not found^)...
    call gradlew.bat robotJar -x test -q
    if errorlevel 1 (
        echo ERROR: Build failed!
        exit /b 1
    )
    for %%f in (build\libs\onetouch-robot-*.jar) do set LOCAL_JAR=%%f
) else (
    echo      JAR exists: %LOCAL_JAR%
)

REM Step 2: Smart sync - check what needs uploading
echo [2/4] Syncing to Jetson...

REM Get local JAR size
for %%A in ("%LOCAL_JAR%") do set LOCAL_JAR_SIZE=%%~zA
echo      Local JAR: %LOCAL_JAR_SIZE% bytes

REM Get local Python size
for %%A in ("deploy\python\realsense_server.py") do set LOCAL_PY_SIZE=%%~zA
echo      Local Python: %LOCAL_PY_SIZE% bytes

REM Create remote directory
echo      Creating remote directory...
ssh %JETSON_USER%@%JETSON_IP% "mkdir -p ~/onetouch" 2>nul
if errorlevel 1 (
    echo ERROR: Cannot connect to Jetson at %JETSON_IP%
    exit /b 1
)

REM Get remote sizes
echo      Checking remote files...
for /f "tokens=*" %%i in ('ssh %JETSON_USER%@%JETSON_IP% "wc -c < ~/onetouch/onetouch-robot.jar 2>/dev/null || echo 0"') do set REMOTE_JAR_SIZE=%%i
for /f "tokens=*" %%i in ('ssh %JETSON_USER%@%JETSON_IP% "wc -c < ~/onetouch/realsense_server.py 2>/dev/null || echo 0"') do set REMOTE_PY_SIZE=%%i
echo      Remote JAR: %REMOTE_JAR_SIZE% bytes, Remote Python: %REMOTE_PY_SIZE% bytes

set UPLOAD_JAR=0
set UPLOAD_PY=0

if "%FORCE_COPY%"=="1" (
    set UPLOAD_JAR=1
    set UPLOAD_PY=1
    echo      Force upload enabled
) else (
    if "%REMOTE_JAR_SIZE%"=="0" (
        set UPLOAD_JAR=1
        echo      JAR missing on Jetson
    ) else if not "%LOCAL_JAR_SIZE%"=="%REMOTE_JAR_SIZE%" (
        set UPLOAD_JAR=1
        echo      JAR changed ^(%LOCAL_JAR_SIZE% vs %REMOTE_JAR_SIZE%^)
    ) else (
        echo      JAR unchanged
    )
    
    if "%REMOTE_PY_SIZE%"=="0" (
        set UPLOAD_PY=1
        echo      Python missing on Jetson
    ) else if not "%LOCAL_PY_SIZE%"=="%REMOTE_PY_SIZE%" (
        set UPLOAD_PY=1
        echo      Python changed ^(%LOCAL_PY_SIZE% vs %REMOTE_PY_SIZE%^)
    ) else (
        echo      Python unchanged
    )
)

if "%UPLOAD_JAR%"=="1" (
    echo      Uploading JAR...
    scp -C "%LOCAL_JAR%" %JETSON_USER%@%JETSON_IP%:~/onetouch/onetouch-robot.jar
    if errorlevel 1 (
        echo ERROR: JAR upload failed!
        exit /b 1
    )
)

if "%UPLOAD_PY%"=="1" (
    echo      Uploading Python...
    scp -C "deploy\python\realsense_server.py" %JETSON_USER%@%JETSON_IP%:~/onetouch/realsense_server.py
    if errorlevel 1 (
        echo ERROR: Python upload failed!
        exit /b 1
    )
)

REM Always upload the launcher script (it's small)
echo      Uploading launcher script...
scp "deploy\scripts\run_jetson_services.sh" %JETSON_USER%@%JETSON_IP%:~/onetouch/run_services.sh
ssh %JETSON_USER%@%JETSON_IP% "chmod +x ~/onetouch/run_services.sh" 2>nul

echo      Sync complete!

REM Step 3: Kill any existing processes
echo [3/4] Stopping existing processes...
ssh %JETSON_USER%@%JETSON_IP% "pkill -f 'JetsonRobotController' 2>/dev/null; pkill -f 'realsense_server' 2>/dev/null; sleep 1" 2>nul
echo      Done

REM Step 4: Start both processes
echo [4/4] Starting services on Jetson...
echo.
echo ============================================================
echo   Services Starting:
echo     - Robot Controller: ports 5590 ^(cmd^), 5591 ^(telemetry^)
echo     - RealSense Server: port 8585
echo.
echo   Dashboard: deploy.bat drive-client %JETSON_IP%
echo   Camera UI: http://%JETSON_IP%:8585/
echo.
echo   Press Ctrl+C to stop both services
echo ============================================================
echo.

REM Run both processes using the launcher script
ssh -t %JETSON_USER%@%JETSON_IP% "~/onetouch/run_services.sh %LEFT_IP% %RIGHT_IP%"

echo.
echo Services stopped.
endlocal
exit /b 0

:show_help
echo.
echo Usage: run-jetson.bat [options] [left-motor-ip] [right-motor-ip]
echo.
echo Options:
echo   --build    Force rebuild of Java JAR
echo   --force    Force re-upload of all files
echo   --help     Show this help
echo.
echo Examples:
echo   run-jetson.bat                         Use default motor IPs
echo   run-jetson.bat 10.0.0.94 10.0.0.93     Specify motor IPs
echo   run-jetson.bat --build                 Rebuild and run
echo   run-jetson.bat --force                 Force re-upload everything
echo.
exit /b 0

