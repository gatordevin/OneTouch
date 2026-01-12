@echo off
REM run-robot.bat - Run robot controller on Jetson
REM Usage: run-robot.bat [options] [left-ip] [right-ip]
REM
REM Options:
REM   --force    Force re-deploy JAR even if sizes match
REM   --build    Force rebuild JAR before deploying
REM
REM Examples:
REM   run-robot.bat                      # Smart deploy and run
REM   run-robot.bat --force              # Force re-upload JAR
REM   run-robot.bat 10.0.0.94 10.0.0.93  # Specify motor IPs

setlocal enabledelayedexpansion

set JETSON_IP=10.0.0.99
set JETSON_USER=farmspace
set FORCE_COPY=0
set FORCE_BUILD=0
set LEFT_IP=
set RIGHT_IP=

REM Parse arguments
:parse_args
if "%~1"=="" goto done_args
if "%~1"=="--force" set FORCE_COPY=1& shift& goto parse_args
if "%~1"=="--build" set FORCE_BUILD=1& shift& goto parse_args
if "!LEFT_IP!"=="" set LEFT_IP=%~1& shift& goto parse_args
if "!RIGHT_IP!"=="" set RIGHT_IP=%~1& shift& goto parse_args
shift
goto parse_args
:done_args

if "!LEFT_IP!"=="" set LEFT_IP=10.0.0.94
if "!RIGHT_IP!"=="" set RIGHT_IP=10.0.0.93

echo.
echo ========================================
echo   OneTouch Robot Controller on Jetson
echo ========================================
echo.
echo   Jetson:     %JETSON_USER%@%JETSON_IP%
echo   Left Motor: !LEFT_IP!
echo   Right Motor: !RIGHT_IP!
echo.

REM Step 1: Check/build JAR
set LOCAL_JAR=
for %%f in (build\libs\onetouch-robot-*.jar) do set LOCAL_JAR=%%f

if "%FORCE_BUILD%"=="1" goto build_jar
if "!LOCAL_JAR!"=="" goto build_jar
if not exist "!LOCAL_JAR!" goto build_jar
echo [1/3] JAR exists: !LOCAL_JAR!
goto check_deploy

:build_jar
echo [1/3] Building JAR...
call gradlew.bat robotJar -x test -q
if errorlevel 1 echo ERROR: Build failed! & exit /b 1
for %%f in (build\libs\onetouch-robot-*.jar) do set LOCAL_JAR=%%f

:check_deploy
REM Step 2: Smart deploy - compare sizes
echo [2/3] Checking Jetson...

REM Get local file size
for %%A in ("!LOCAL_JAR!") do set LOCAL_SIZE=%%~zA

REM Get remote file size
for /f "usebackq tokens=*" %%i in (`ssh %JETSON_USER%@%JETSON_IP% "cat ~/onetouch/onetouch-robot.jar 2>/dev/null | wc -c"`) do set REMOTE_SIZE=%%i
if "!REMOTE_SIZE!"=="" set REMOTE_SIZE=0

if "%FORCE_COPY%"=="1" echo      Forcing upload... & goto do_copy
if "!REMOTE_SIZE!"=="0" echo      Remote JAR missing, uploading... & goto do_copy
if not "!LOCAL_SIZE!"=="!REMOTE_SIZE!" echo      Size changed, uploading... & goto do_copy

echo      JAR unchanged, skipping upload
goto run_controller

:do_copy
ssh %JETSON_USER%@%JETSON_IP% "mkdir -p ~/onetouch"
scp -C "!LOCAL_JAR!" %JETSON_USER%@%JETSON_IP%:~/onetouch/onetouch-robot.jar
if errorlevel 1 echo ERROR: Upload failed! & exit /b 1
echo      Done!

:run_controller
echo [3/3] Starting robot controller...
echo.
echo   Ports: 5590 (commands), 5591 (telemetry)
echo   Connect: deploy.bat drive-client %JETSON_IP%
echo.
echo ========================================
echo   Press Ctrl+C to stop
echo ========================================
echo.

ssh -t %JETSON_USER%@%JETSON_IP% "export PATH=/opt/java/current/bin:$PATH && cd ~/onetouch && java --enable-preview -cp onetouch-robot.jar com.onetouch.robot.JetsonRobotController --left !LEFT_IP! --right !RIGHT_IP!"

endlocal
