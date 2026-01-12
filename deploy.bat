@echo off
REM deploy.bat - Deploy OneTouch to Jetson(s) from Windows
REM Usage: deploy.bat [command] [jetson-name]
REM
REM Examples:
REM   deploy.bat build              - Build JARs
REM   deploy.bat push farm1         - Push to farm1 jetson
REM   deploy.bat all farm1          - Full deploy to farm1
REM   deploy.bat logs farm1         - View logs from farm1
REM   deploy.bat list               - List configured Jetsons

setlocal enabledelayedexpansion

REM ========== JETSON CONFIGURATIONS ==========
REM Add your Jetsons here. Format: set JETSON_<name>_HOST=<ip>
REM                                 set JETSON_<name>_USER=<user>

set JETSON_farm1_HOST=10.0.0.99
set JETSON_farm1_USER=farmspace

set JETSON_farm2_HOST=10.0.1.80
set JETSON_farm2_USER=farmspace

set JETSON_dev_HOST=192.168.1.100
set JETSON_dev_USER=jetson

REM Default Jetson if none specified
set DEFAULT_JETSON=farm1

REM Deployment directory on Jetsons
set DEPLOY_DIR=/opt/onetouch

REM ============================================

set CMD=%1
set JETSON_NAME=%2

if "%CMD%"=="" goto usage
if "%CMD%"=="build" goto build
if "%CMD%"=="list" goto list

REM Local commands (don't need Jetson target)
if "%CMD%"=="motor-dash" goto motor_dash
if "%CMD%"=="web-drive" goto web_drive
if "%CMD%"=="jetson-robot" goto jetson_robot
if "%CMD%"=="robot-ctrl" goto robot_ctrl
if "%CMD%"=="robot-ctrl-jetson" goto robot_ctrl_jetson
if "%CMD%"=="drive-client" goto drive_client
if "%CMD%"=="safety-test" goto safety_test
if "%CMD%"=="binary-test" goto binary_test
if "%CMD%"=="pico-sub" goto pico_sub
if "%CMD%"=="bridge" goto bridge
if "%CMD%"=="dashboard" goto dashboard

REM All other commands need a Jetson target
if "%JETSON_NAME%"=="" set JETSON_NAME=%DEFAULT_JETSON%

REM Look up Jetson config
call set JETSON_HOST=%%JETSON_%JETSON_NAME%_HOST%%
call set JETSON_USER=%%JETSON_%JETSON_NAME%_USER%%

if "%JETSON_HOST%"=="" (
    echo ERROR: Unknown Jetson '%JETSON_NAME%'
    echo Run 'deploy.bat list' to see configured Jetsons
    exit /b 1
)

echo Using Jetson: %JETSON_NAME% (%JETSON_USER%@%JETSON_HOST%)
echo.

if "%CMD%"=="push" goto push
if "%CMD%"=="setup" goto setup
if "%CMD%"=="restart" goto restart
if "%CMD%"=="stop" goto stop
if "%CMD%"=="logs" goto logs
if "%CMD%"=="status" goto status
if "%CMD%"=="ssh" goto dossh
if "%CMD%"=="all" goto all
if "%CMD%"=="run" goto run
if "%CMD%"=="mock" goto mock
if "%CMD%"=="slam" goto slam
if "%CMD%"=="slam-mock" goto slam_mock
if "%CMD%"=="deploy-run" goto deploy_run
if "%CMD%"=="robot-run" goto robot_run
goto usage

:build
echo.
echo ========================================
echo   Building Deployment JARs
echo ========================================
echo.
call gradlew.bat deployJars -x test
if errorlevel 1 (
    echo BUILD FAILED!
    exit /b 1
)
echo.
echo Build complete! JARs in build/libs/
dir build\libs\onetouch-*.jar 2>nul
goto end

:list
echo.
echo ========================================
echo   Configured Jetsons
echo ========================================
echo.
echo   Name       Host            User
echo   ---------  --------------  ----------
for %%J in (farm1 farm2 dev) do (
    call set H=%%JETSON_%%J_HOST%%
    call set U=%%JETSON_%%J_USER%%
    if not "!H!"=="" (
        echo   %%J          !H!       !U!
    )
)
echo.
echo Default: %DEFAULT_JETSON%
echo.
echo To add more Jetsons, edit deploy.bat and add:
echo   set JETSON_name_HOST=ip.address
echo   set JETSON_name_USER=username
echo.
goto end

:push
echo.
echo ========================================
echo   Pushing to %JETSON_NAME% (%JETSON_HOST%)
echo ========================================
echo.

echo Creating directories on Jetson (in home folder first)...
ssh %JETSON_USER%@%JETSON_HOST% "mkdir -p ~/onetouch/scripts ~/onetouch/deploy ~/onetouch/config ~/onetouch/python"

echo.
echo Copying robot JAR...
scp build\libs\onetouch-robot-*.jar %JETSON_USER%@%JETSON_HOST%:~/onetouch/onetouch-robot.jar

echo.
echo Copying AI server scripts...
scp scripts\ai_server.py scripts\requirements.txt %JETSON_USER%@%JETSON_HOST%:~/onetouch/scripts/

echo.
echo Copying Python SLAM publisher...
scp deploy\python\*.py deploy\python\requirements.txt %JETSON_USER%@%JETSON_HOST%:~/onetouch/python/

echo.
echo Copying deployment files...
scp deploy\*.service deploy\jetson-setup.sh %JETSON_USER%@%JETSON_HOST%:~/onetouch/deploy/

echo.
echo Copying config...
scp deploy\onetouch.conf %JETSON_USER%@%JETSON_HOST%:~/onetouch/config/

echo.
echo ========================================
echo   Files copied to ~/onetouch
echo ========================================
echo.
echo Contents pushed:
echo   - Java robot JAR
echo   - Python SLAM publisher
echo   - AI server scripts  
echo   - Service files and config
echo.
echo Now run 'deploy.bat setup %JETSON_NAME%' to install to /opt/onetouch
echo (This will prompt for sudo password on the Jetson)
echo.
goto end

:setup
echo.
echo ========================================
echo   Running First-Time Setup on %JETSON_NAME%
echo ========================================
echo.
echo This will prompt for your sudo password on the Jetson.
echo.
ssh -t %JETSON_USER%@%JETSON_HOST% "chmod +x ~/onetouch/deploy/jetson-setup.sh && ~/onetouch/deploy/jetson-setup.sh"
goto end

:restart
echo.
echo ========================================
echo   Restarting Services on %JETSON_NAME%
echo ========================================
echo.
ssh -t %JETSON_USER%@%JETSON_HOST% "sudo systemctl restart onetouch-robot"
echo Services restarted!
goto end

:stop
echo.
echo ========================================
echo   Stopping Services on %JETSON_NAME%
echo ========================================
echo.
ssh -t %JETSON_USER%@%JETSON_HOST% "sudo systemctl stop onetouch-robot onetouch-ai"
echo Services stopped!
goto end

:logs
echo.
echo ========================================
echo   Tailing Logs from %JETSON_NAME% (Ctrl+C to stop)
echo ========================================
echo.
ssh %JETSON_USER%@%JETSON_HOST% "journalctl -u onetouch-robot -u onetouch-ai -f --no-hostname -n 50"
goto end

:status
echo.
echo ========================================
echo   Service Status on %JETSON_NAME%
echo ========================================
echo.
ssh %JETSON_USER%@%JETSON_HOST% "systemctl status onetouch-robot onetouch-ai --no-pager -l"
goto end

:dossh
echo.
echo Connecting to %JETSON_NAME%...
ssh %JETSON_USER%@%JETSON_HOST%
goto end

:all
echo.
echo ========================================
echo   Full Deployment to %JETSON_NAME%
echo ========================================
echo.
call :build
if errorlevel 1 exit /b 1
call :push
call :restart
echo.
echo ========================================
echo   Deployment to %JETSON_NAME% Complete!
echo ========================================
goto end

:run
echo.
echo ========================================
echo   Run Program on %JETSON_NAME%
echo ========================================
echo.
echo Available programs:
echo   1. robot      - JetsonService (default)
echo   2. mock       - JetsonService in mock mode (no hardware)
echo   3. controller - LaptopController example
echo   4. simulator  - Robot simulator
echo.
set /p PROG="Select program (1-4 or name): "
if "%PROG%"=="1" set PROG=robot
if "%PROG%"=="2" set PROG=mock
if "%PROG%"=="3" set PROG=controller
if "%PROG%"=="4" set PROG=simulator
if "%PROG%"=="" set PROG=mock

REM Use full Java path since SSH doesn't load bashrc
set JAVA_CMD=export PATH=/opt/java/current/bin:$PATH ^&^&

if "%PROG%"=="robot" (
    echo Running JetsonService...
    ssh -t %JETSON_USER%@%JETSON_HOST% "%JAVA_CMD% cd /opt/onetouch && java --enable-preview -jar onetouch-robot.jar"
) else if "%PROG%"=="mock" (
    echo Running JetsonService in MOCK mode...
    ssh -t %JETSON_USER%@%JETSON_HOST% "%JAVA_CMD% cd /opt/onetouch && java --enable-preview -jar onetouch-robot.jar --mock"
) else if "%PROG%"=="controller" (
    echo Running LaptopController...
    ssh -t %JETSON_USER%@%JETSON_HOST% "%JAVA_CMD% cd /opt/onetouch && java --enable-preview -cp onetouch-robot.jar com.onetouch.robot.examples.LaptopController localhost"
) else if "%PROG%"=="simulator" (
    echo Running Simulator...
    ssh -t %JETSON_USER%@%JETSON_HOST% "%JAVA_CMD% cd /opt/onetouch && java --enable-preview -cp onetouch-robot.jar com.onetouch.sim.RobotSimulator"
) else (
    echo Unknown program: %PROG%
)
goto end

:mock
echo.
echo ========================================
echo   Running Mock Mode on %JETSON_NAME%
echo ========================================
echo.
echo Starting JetsonService in MOCK mode (no hardware)...
echo Press Ctrl+C to stop.
echo.
REM Run from ~/onetouch for quick testing (no sudo needed)
ssh -t %JETSON_USER%@%JETSON_HOST% "export PATH=/opt/java/current/bin:$PATH && cd ~/onetouch && java --enable-preview -jar onetouch-robot.jar --mock"
goto end

:slam
echo.
echo ========================================
echo   Starting SLAM on %JETSON_NAME%
echo ========================================
echo.
echo Starting SLAM publisher with cuVSLAM + RealSense...
echo Press Ctrl+C to stop.
echo.
REM Activate the SLAM venv and run the publisher
ssh -t %JETSON_USER%@%JETSON_HOST% "source /home/farmspace/slam/.venv/bin/activate && python3 /opt/onetouch/python/slam_publisher.py --robot-id farmbot-1"
goto end

:slam_mock
echo.
echo ========================================
echo   Starting SLAM (Mock) on %JETSON_NAME%
echo ========================================
echo.
echo Starting SLAM publisher in MOCK mode (synthetic poses)...
echo Press Ctrl+C to stop.
echo.
REM Run SLAM mock without needing hardware
ssh -t %JETSON_USER%@%JETSON_HOST% "python3 /opt/onetouch/python/slam_publisher.py --robot-id farmbot-1 --mock"
goto end

:bridge
echo.
echo ========================================
echo   Starting Pico Bridge (ZMQ Republisher)
echo ========================================
echo.
echo Auto-discovers Pico nodes and republishes to ZeroMQ.
echo This makes Pico telemetry visible to the Dashboard.
echo.
echo ZMQ Publish Port: 5591
echo.
echo Press Ctrl+C to stop.
echo.
call gradlew.bat -q run -PmainClass=com.onetouch.pico.PicoBridge --args="%~2 %~3 %~4 %~5"
goto end

:pico_sub
echo.
echo ========================================
echo   Pico Telemetry Subscriber
echo ========================================
echo.
echo Auto-discovering Pico nodes on the network...
echo No configuration needed - just run and watch!
echo Press Ctrl+C to stop.
echo.
call gradlew.bat -q run -PmainClass=com.onetouch.pico.PicoSubscriber --args="%~2 %~3 %~4 %~5"
goto end

:dashboard
echo.
echo ========================================
echo   Starting OneTouch Dashboard
echo ========================================
echo.
echo Open http://localhost:8080 in your browser
echo Press Ctrl+C to stop.
echo.
call gradlew.bat -q run -PmainClass=com.onetouch.dashboard.Dashboard --args="%~2 %~3 %~4 %~5"
goto end

:motor_dash
echo.
echo ========================================
echo   Starting Motor Control Dashboard
echo ========================================
echo.
echo Open http://localhost:8081 in your browser
echo Auto-discovers Pico motor controllers
echo Press Ctrl+C to stop.
echo.
call gradlew.bat -q run -PmainClass=com.onetouch.pico.MotorDashboard --args="%~2 %~3 %~4 %~5"
goto end

:jetson_robot
echo.
echo ========================================
echo   Starting Jetson Drive Robot
echo ========================================
echo.
echo Usage: deploy.bat jetson-robot [left-ip] [right-ip]
echo Example: deploy.bat jetson-robot 10.0.1.127 10.0.1.128
echo.
echo Safety features:
echo   - Heartbeat watchdog: Motor stops if connection lost
echo   - ODrive watchdog: Motor stops if Pico fails
echo   - Command timeout: Motor stops if no commands received
echo.
echo Press Ctrl+C to stop (motor will coast to stop)
echo.
call gradlew.bat -q run -PmainClass=com.onetouch.robot.examples.JetsonDriveRobot --args="%~2 %~3 %~4 %~5"
goto end

:web_drive
echo.
echo ========================================
echo   Web Drive Dashboard (Direct to Pico)
echo ========================================
echo.
echo Usage: deploy.bat web-drive [pico-ip] [pico2-ip]
echo Example: deploy.bat web-drive 10.0.1.167
echo          deploy.bat web-drive 10.0.1.167 10.0.1.168
echo.
echo Opens http://localhost:8080 with smooth arcade drive control
echo Uses binary protocol directly to Pico motor controllers
echo.
call gradlew.bat -q run -PmainClass=com.onetouch.pico.WebDashboard --args="%~2 %~3"
goto end

:robot_ctrl
echo.
echo ========================================
echo   Jetson Robot Controller (Run Locally)
echo ========================================
echo.
echo Usage: deploy.bat robot-ctrl [--left ip] [--right ip]
echo Example: deploy.bat robot-ctrl --left 10.0.1.167
echo          deploy.bat robot-ctrl --left 10.0.1.167 --right 10.0.1.168
echo.
echo This is the main robot orchestrator that runs on the Jetson.
echo It handles motor mixing, acceleration, and safety.
echo Running locally for testing - use 'robot-ctrl-jetson' for production.
echo.
echo Exposes:
echo   Port 5590: Command input (DRIVE throttle steering)
echo   Port 5591: Telemetry output (JSON stream)
echo.
call gradlew.bat -q run -PmainClass=com.onetouch.robot.JetsonRobotController --args="%~2 %~3 %~4 %~5 %~6 %~7"
goto end

:robot_ctrl_jetson
echo.
echo ========================================
echo   Jetson Robot Controller (Run on Jetson)
echo ========================================
echo.
if "%~2"=="" (
    echo Usage: deploy.bat robot-ctrl-jetson [jetson-name] [--left ip] [--right ip]
    echo Example: deploy.bat robot-ctrl-jetson dev --left 10.0.1.167
    echo.
    echo This runs the robot controller ON the Jetson via SSH.
    echo Make sure you've run 'deploy.bat push [jetson]' first!
    goto end
)
set JETSON_NAME=%~2
call :resolve_jetson
if "%JETSON_HOST%"=="" goto end

echo Running robot controller on %JETSON_NAME% (%JETSON_HOST%)...
echo Press Ctrl+C to stop.
echo.
ssh -t %JETSON_USER%@%JETSON_HOST% "cd ~/onetouch && java -cp build/libs/onetouch.jar com.onetouch.robot.JetsonRobotController %~3 %~4 %~5 %~6 %~7 %~8"
goto end

:deploy_run
echo.
echo ========================================
echo   Deploy and Run Robot Controller
echo ========================================
echo.
echo Building, pushing to %JETSON_NAME%, and running...
echo.
call :build
if errorlevel 1 exit /b 1

echo.
echo Pushing JAR to Jetson...
scp build\libs\onetouch-robot-*.jar %JETSON_USER%@%JETSON_HOST%:~/onetouch/onetouch-robot.jar
if errorlevel 1 (
    echo Push failed!
    exit /b 1
)

echo.
echo ========================================
echo   Running Robot Controller on %JETSON_NAME%
echo ========================================
echo.
echo Motor IPs: Left=%~3 Right=%~4
echo Press Ctrl+C to stop
echo.
ssh -t %JETSON_USER%@%JETSON_HOST% "cd ~/onetouch && java --enable-preview -jar onetouch-robot.jar %~3 %~4 %~5 %~6"
goto end

:robot_run
echo.
echo ========================================
echo   Run Robot Controller on %JETSON_NAME%
echo ========================================
echo.
echo Running JetsonRobotController on %JETSON_HOST%...
echo Motor args: %~3 %~4 %~5 %~6
echo Press Ctrl+C to stop
echo.
ssh -t %JETSON_USER%@%JETSON_HOST% "cd ~/onetouch && java --enable-preview -jar onetouch-robot.jar %~3 %~4 %~5 %~6"
goto end

:drive_client
echo.
echo ========================================
echo   Laptop Drive Client (Connect to Jetson)
echo ========================================
echo.
echo Usage: deploy.bat drive-client [jetson-ip]
echo Example: deploy.bat drive-client 10.0.1.79
echo.
echo Opens http://localhost:8080 with drive controls.
echo Connects to JetsonRobotController running on the Jetson.
echo.
if "%~2"=="" (
    echo ERROR: Please specify Jetson IP address
    echo Example: deploy.bat drive-client 10.0.1.79
    goto end
)
call gradlew.bat -q run -PmainClass=com.onetouch.robot.LaptopDriveClient --args="%~2"
goto end

:binary_test
echo.
echo ========================================
echo   Binary Protocol Test
echo ========================================
echo.
echo Usage: deploy.bat binary-test [pico-ip]
echo Example: deploy.bat binary-test 10.0.1.167
echo.
echo Tests the binary protocol with dual-port architecture:
echo   Port 5580: Telemetry (PUB)
echo   Port 5581: Commands (REQ/REP)
echo.
if "%~2"=="" (
    echo ERROR: Please specify Pico IP address
    goto end
)
call gradlew.bat -q run -PmainClass=com.onetouch.pico.BinaryProtocolTest --args="%~2"
goto end

:safety_test
echo.
echo ========================================
echo   Safety Chain Test (Single Motor)
echo ========================================
echo.
echo Usage: deploy.bat safety-test [ip] [port]
echo Example: deploy.bat safety-test 10.0.1.127 5580
echo.
echo This tests the multi-level safety system:
echo   1. Jetson sends heartbeat every 100ms
echo   2. If heartbeat stops, Pico stops motor in 500ms
echo   3. If Pico fails, ODrive stops motor in 200ms
echo.
echo TEST: Press Ctrl+C while motor running - it should stop!
echo.
call gradlew.bat -q run -PmainClass=com.onetouch.pico.SafetyChainTest --args="%~2 %~3"
goto end

:usage
echo.
echo OneTouch Deployment Script
echo ==========================
echo.
echo Usage: deploy.bat [command] [jetson-name]
echo.
echo Build Commands:
echo   build              - Build deployment JARs
echo   list               - List configured Jetsons
echo.
echo Deployment Commands:
echo   push [jetson]      - Copy files to Jetson
echo   setup [jetson]     - First-time setup (installs Java, services)
echo   all [jetson]       - Build, push, and restart
echo.
echo Service Commands:
echo   restart [jetson]   - Restart systemd service
echo   stop [jetson]      - Stop systemd service
echo   status [jetson]    - Show service status
echo   logs [jetson]      - Tail service logs
echo.
echo Run Commands:
echo   run [jetson]       - Interactive menu to run programs
echo   mock [jetson]      - Run JetsonService in mock mode (no hardware)
echo   slam [jetson]      - Start SLAM publisher (uses cuVSLAM + RealSense)
echo   slam-mock [jetson] - Start SLAM in mock mode (synthetic data)
echo   ssh [jetson]       - SSH into Jetson shell
echo.
echo Local Commands (run on this PC):
echo   web-drive [ip]     - Web dashboard for driving (direct to Pico)
echo   robot-ctrl [opts]  - Run JetsonRobotController locally
echo   drive-client [ip]  - Laptop client to connect to Jetson
echo   binary-test [ip]   - Test binary protocol with Pico
echo   pico-sub           - Subscribe to Pico telemetry (auto-discovers!)
echo   motor-dash         - Motor control dashboard (web UI)
echo   bridge             - Republish Pico data to ZMQ (for Dashboard)
echo   dashboard          - Start web dashboard
echo.
echo Configured Jetsons:
for %%J in (farm1 farm2 dev) do (
    call set H=%%JETSON_%%J_HOST%%
    if not "!H!"=="" echo   %%J - !H!
)
echo.
echo Default: %DEFAULT_JETSON%
echo.
echo Examples:
echo   deploy.bat build           # Build JARs
echo   deploy.bat all farm1       # Full deploy to farm1
echo   deploy.bat mock farm1      # Run robot in mock mode (no hardware)
echo   deploy.bat slam farm1      # Start SLAM with RealSense
echo   deploy.bat slam-mock farm1 # Start SLAM with synthetic data
echo   deploy.bat logs farm1      # Watch logs
echo   deploy.bat run farm1       # Choose what to run
echo.
echo Pico Integration (auto-discovery, no IPs needed!):
echo   deploy.bat pico-sub        # Subscribe to Pico telemetry
echo   deploy.bat motor-dash      # Motor control dashboard (Web UI)
echo   deploy.bat bridge          # Republish to ZMQ (for Dashboard)
echo.
echo Robot Drive (NEW - binary protocol):
echo   deploy.bat web-drive 10.0.1.167           # Direct control via web UI
echo   deploy.bat robot-ctrl --left 10.0.1.167   # Run orchestrator locally
echo   deploy.bat drive-client 10.0.1.79         # Connect laptop to Jetson
echo   deploy.bat binary-test 10.0.1.167         # Test binary protocol
echo.
goto end

:end
endlocal

