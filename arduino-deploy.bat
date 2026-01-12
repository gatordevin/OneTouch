@echo off
REM arduino-deploy.bat - Deploy Arduino sketches via OTA from Windows
REM Usage: arduino-deploy.bat [command] [device-name|ip] [sketch-name]
REM
REM Examples:
REM   arduino-deploy.bat list               - List configured devices
REM   arduino-deploy.bat push pico1         - Push default sketch to pico1
REM   arduino-deploy.bat push pico1 diag    - Push diagnostic sketch to pico1
REM   arduino-deploy.bat push 192.168.8.228 bridge  - Push directly to IP address
REM   arduino-deploy.bat compile diag       - Just compile diagnostic sketch
REM   arduino-deploy.bat monitor pico1      - Open serial monitor
REM   arduino-deploy.bat scan               - Scan for OTA devices on network
REM   arduino-deploy.bat usb pico1          - Upload via USB (first time)

setlocal enabledelayedexpansion

REM ========== DEVICE CONFIGURATIONS ==========
REM Add your Arduino devices here. Format: set ARDUINO_<name>_IP=<ip>
REM                                         set ARDUINO_<name>_PORT=<com-port>

REM Note: IPs are assigned by DHCP based on unique MAC from hardware ID
REM Each Pico generates its own MAC, so IPs may vary. Check router or serial output.
set ARDUINO_pico1_IP=10.0.1.167
set ARDUINO_pico1_PORT=COM9

set ARDUINO_pico2_IP=10.0.1.128
set ARDUINO_pico2_PORT=COM10

set ARDUINO_dev_IP=10.0.1.140
set ARDUINO_dev_PORT=COM5

REM Default device if none specified
set DEFAULT_DEVICE=pico1

REM ========== SKETCH CONFIGURATIONS ==========
REM Add your sketches here. Format: set SKETCH_<name>=<folder-name>

set SKETCH_ota=OneTouchOTA
set SKETCH_diag=OneTouchDiagnostic
set SKETCH_bridge=OneTouchBridge

REM Default sketch if none specified  
set DEFAULT_SKETCH=ota

REM ========== BOARD CONFIGURATION ==========
REM Flash layout: 2MB total, 1MB sketch + 1MB filesystem
REM Options: flash size, FS size, CPU speed, optimize, USB stack, etc.
set BOARD_FQBN=rp2040:rp2040:wiznet_5100s_evb_pico2:flash=2097152_1048576
set ARDUINO_DIR=%~dp0arduino

REM Persistent build cache (speeds up recompilation significantly!)
set BUILD_CACHE=%~dp0arduino\.build-cache
if not exist "%BUILD_CACHE%" mkdir "%BUILD_CACHE%"

REM ============================================

set CMD=%1
set DEVICE_NAME=%2
set SKETCH_NAME=%3

if "%CMD%"=="" goto usage
if "%CMD%"=="list" goto list
if "%CMD%"=="scan" goto scan
if "%CMD%"=="compile" goto compile
if "%CMD%"=="clean" goto clean
if "%CMD%"=="help" goto usage

REM Commands that need a device
if "%DEVICE_NAME%"=="" set DEVICE_NAME=%DEFAULT_DEVICE%

REM Check if device name looks like an IP address (contains dots)
set "_TEST=%DEVICE_NAME:.=%"
if not "%_TEST%"=="%DEVICE_NAME%" (
    REM Contains dots - assume it's an IP address
    set DEVICE_IP=%DEVICE_NAME%
    set DEVICE_PORT=
    goto :got_device
)

REM Look up device config by name
call set DEVICE_IP=%%ARDUINO_%DEVICE_NAME%_IP%%
call set DEVICE_PORT=%%ARDUINO_%DEVICE_NAME%_PORT%%

if "%DEVICE_IP%"=="" (
    echo ERROR: Unknown device '%DEVICE_NAME%'
    echo Run 'arduino-deploy.bat list' to see configured devices
    echo Or use IP address directly: arduino-deploy.bat push 192.168.1.100 bridge
    exit /b 1
)

:got_device

REM Look up sketch
if "%SKETCH_NAME%"=="" set SKETCH_NAME=%DEFAULT_SKETCH%
call set SKETCH_FOLDER=%%SKETCH_%SKETCH_NAME%%%

if "%SKETCH_FOLDER%"=="" (
    REM Assume sketch name IS the folder name
    set SKETCH_FOLDER=%SKETCH_NAME%
)

echo.
echo ========================================
echo   OneTouch Arduino Deploy
echo ========================================
echo   Device:  %DEVICE_NAME% ^(%DEVICE_IP%^)
echo   Sketch:  %SKETCH_FOLDER%
echo   Board:   %BOARD_FQBN%
echo ========================================
echo.

if "%CMD%"=="push" goto push
if "%CMD%"=="usb" goto usb
if "%CMD%"=="monitor" goto monitor
if "%CMD%"=="info" goto info
goto usage

REM ============================================
:clean
echo.
echo ========================================
echo   Cleaning Build Cache
echo ========================================
echo.
if exist "%BUILD_CACHE%" (
    rmdir /s /q "%BUILD_CACHE%"
    echo Build cache cleared: %BUILD_CACHE%
) else (
    echo No build cache found.
)
mkdir "%BUILD_CACHE%"
echo.
echo Next compile will do a full rebuild.
goto end

REM ============================================
:list
echo.
echo ========================================
echo   Configured Arduino Devices
echo ========================================
echo.
echo   Name       IP              USB Port
echo   ---------  --------------  ----------
for %%D in (pico1 pico2 dev) do (
    call set I=%%ARDUINO_%%D_IP%%
    call set P=%%ARDUINO_%%D_PORT%%
    if not "!I!"=="" (
        echo   %%D         !I!        !P!
    )
)
echo.
echo   Default device: %DEFAULT_DEVICE%
echo.
echo ========================================
echo   Configured Sketches
echo ========================================
echo.
echo   Name       Folder
echo   ---------  ----------------------
for %%S in (ota diag bridge) do (
    call set F=%%SKETCH_%%S%%
    if not "!F!"=="" (
        echo   %%S          !F!
    )
)
echo.
echo   Default sketch: %DEFAULT_SKETCH%
echo.
goto end

REM ============================================
:scan
echo.
echo ========================================
echo   Scanning for Arduino Devices
echo ========================================
echo.
arduino-cli board list
echo.
goto end

REM ============================================
:compile
if "%DEVICE_NAME%"=="" set DEVICE_NAME=%DEFAULT_SKETCH%
call set SKETCH_FOLDER=%%SKETCH_%DEVICE_NAME%%%
if "%SKETCH_FOLDER%"=="" set SKETCH_FOLDER=%DEVICE_NAME%

echo.
echo ========================================
echo   Compiling: %SKETCH_FOLDER%
echo ========================================
echo.

set SKETCH_PATH=%ARDUINO_DIR%\%SKETCH_FOLDER%
set BUILD_PATH=%BUILD_CACHE%\%SKETCH_FOLDER%

if not exist "%SKETCH_PATH%" (
    echo ERROR: Sketch not found: %SKETCH_PATH%
    exit /b 1
)

if not exist "%BUILD_PATH%" mkdir "%BUILD_PATH%"

arduino-cli compile --fqbn %BOARD_FQBN% --build-path "%BUILD_PATH%" "%SKETCH_PATH%"
if errorlevel 1 (
    echo.
    echo COMPILE FAILED!
    exit /b 1
)

echo.
echo Compile successful!
goto end

REM ============================================
:push
echo [1/2] Compiling sketch...
echo.

set SKETCH_PATH=%ARDUINO_DIR%\%SKETCH_FOLDER%
set BUILD_PATH=%BUILD_CACHE%\%SKETCH_FOLDER%

if not exist "%SKETCH_PATH%" (
    echo ERROR: Sketch not found: %SKETCH_PATH%
    exit /b 1
)

if not exist "%BUILD_PATH%" mkdir "%BUILD_PATH%"

arduino-cli compile --fqbn %BOARD_FQBN% --build-path "%BUILD_PATH%" "%SKETCH_PATH%"
if errorlevel 1 (
    echo.
    echo COMPILE FAILED!
    exit /b 1
)

echo.
echo [2/2] Uploading via OTA to %DEVICE_IP%...
echo.

REM Wait for device to be reachable (handles reboot timing)
echo      Checking device connectivity...
set RETRY_COUNT=0
:ping_retry
ping -n 1 -w 1000 %DEVICE_IP% >nul 2>&1
if errorlevel 1 (
    set /a RETRY_COUNT+=1
    if !RETRY_COUNT! lss 10 (
        echo      Waiting for device... ^(!RETRY_COUNT!/10^)
        timeout /t 2 /nobreak >nul
        goto ping_retry
    ) else (
        echo      Device not reachable after 20 seconds
        echo.
        echo OTA UPLOAD FAILED - Device not responding!
        echo Try: ping %DEVICE_IP%
        exit /b 1
    )
)
echo      Device is reachable, starting upload...
echo.

REM Give OTA service a moment to initialize after boot
timeout /t 2 /nobreak >nul

REM For OTA upload, use --input-dir to specify our build output location
arduino-cli upload --fqbn %BOARD_FQBN% --port %DEVICE_IP% --input-dir "%BUILD_PATH%" "%SKETCH_PATH%"
if errorlevel 1 (
    echo.
    echo OTA UPLOAD FAILED!
    echo.
    echo Troubleshooting:
    echo   - Is the device running OTA-enabled firmware?
    echo   - Is %DEVICE_IP% reachable? Try: ping %DEVICE_IP%
    echo   - Try USB upload first: arduino-deploy.bat usb %DEVICE_NAME%
    exit /b 1
)

echo.
echo ========================================
echo   OTA Deploy Complete!
echo ========================================
echo.
goto end

REM ============================================
:usb
echo [1/2] Compiling sketch...
echo.

set SKETCH_PATH=%ARDUINO_DIR%\%SKETCH_FOLDER%
set BUILD_PATH=%BUILD_CACHE%\%SKETCH_FOLDER%

if not exist "%SKETCH_PATH%" (
    echo ERROR: Sketch not found: %SKETCH_PATH%
    exit /b 1
)

if not exist "%BUILD_PATH%" mkdir "%BUILD_PATH%"

arduino-cli compile --fqbn %BOARD_FQBN% --build-path "%BUILD_PATH%" "%SKETCH_PATH%"
if errorlevel 1 (
    echo.
    echo COMPILE FAILED!
    exit /b 1
)

echo.
echo [2/2] Uploading via USB to %DEVICE_PORT%...
echo      (Hold BOOTSEL if this is the first upload)
echo.

REM For USB upload, use --input-dir to specify our build output location
arduino-cli upload --fqbn %BOARD_FQBN% --port %DEVICE_PORT% --input-dir "%BUILD_PATH%" "%SKETCH_PATH%"
if errorlevel 1 (
    echo.
    echo USB UPLOAD FAILED!
    echo.
    echo Troubleshooting:
    echo   - Is the device connected via USB?
    echo   - Is %DEVICE_PORT% correct? Run: arduino-deploy.bat scan
    echo   - Try holding BOOTSEL while plugging in
    exit /b 1
)

echo.
echo ========================================
echo   USB Deploy Complete!
echo ========================================
echo.
goto end

REM ============================================
:monitor
echo Opening serial monitor on %DEVICE_PORT%...
echo (Press Ctrl+C to exit)
echo.
arduino-cli monitor --port %DEVICE_PORT% --config baudrate=115200
goto end

REM ============================================
:info
echo Querying device info...
echo.
ping -n 1 %DEVICE_IP% >nul 2>&1
if errorlevel 1 (
    echo Device at %DEVICE_IP% is NOT reachable
) else (
    echo Device at %DEVICE_IP% is reachable
)
echo.
arduino-cli board list | findstr /i "%DEVICE_IP% %DEVICE_PORT%"
goto end

REM ============================================
:usage
echo.
echo ========================================
echo   OneTouch Arduino Deploy Tool
echo ========================================
echo.
echo Usage: arduino-deploy.bat [command] [device] [sketch]
echo.
echo Commands:
echo   list              - List configured devices and sketches
echo   scan              - Scan for connected Arduino boards
echo   compile [sketch]  - Compile a sketch (uses cache)
echo   push [dev] [sk]   - Compile and upload via OTA
echo   usb [dev] [sk]    - Compile and upload via USB
echo   monitor [dev]     - Open serial monitor
echo   info [dev]        - Show device info
echo   clean             - Clear build cache (force full rebuild)
echo.
echo Build Cache: %BUILD_CACHE%
echo.
echo Examples:
echo   arduino-deploy.bat list
echo   arduino-deploy.bat push pico1
echo   arduino-deploy.bat push pico1 diag
echo   arduino-deploy.bat usb pico1 ota
echo   arduino-deploy.bat compile diag
echo   arduino-deploy.bat monitor pico1
echo.
echo Default device: %DEFAULT_DEVICE%
echo Default sketch: %DEFAULT_SKETCH%
echo.
goto end

:end
endlocal

