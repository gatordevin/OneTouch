@echo off
REM ============================================================================
REM OneTouch Arduino OTA Deployment Script
REM 
REM Usage:
REM   deploy-ota.bat <sketch_folder> <device_ip> [password]
REM
REM Examples:
REM   deploy-ota.bat OneTouchOTA 10.0.1.140
REM   deploy-ota.bat OneTouchDiagnostic 10.0.1.140 onetouch
REM ============================================================================

setlocal enabledelayedexpansion

REM --- Configuration ---
set BOARD=rp2040:rp2040:wiznet_5100s_evb_pico2
set OTA_PORT=65280
set DEFAULT_PASSWORD=onetouch

REM --- Parse Arguments ---
if "%~1"=="" (
    echo Usage: deploy-ota.bat ^<sketch_folder^> ^<device_ip^> [password]
    echo.
    echo Examples:
    echo   deploy-ota.bat OneTouchOTA 10.0.1.140
    echo   deploy-ota.bat OneTouchDiagnostic 10.0.1.140 onetouch
    exit /b 1
)

set SKETCH=%~1
set DEVICE_IP=%~2
set PASSWORD=%~3

if "%DEVICE_IP%"=="" (
    echo ERROR: Device IP required
    exit /b 1
)

if "%PASSWORD%"=="" (
    set PASSWORD=%DEFAULT_PASSWORD%
)

REM --- Check arduino-cli exists ---
where arduino-cli >nul 2>&1
if errorlevel 1 (
    echo ERROR: arduino-cli not found in PATH
    echo.
    echo Install it from: https://arduino.github.io/arduino-cli/
    echo Or run: winget install ArduinoSA.ArduinoCLI
    exit /b 1
)

echo ============================================================
echo  OneTouch OTA Deployment
echo ============================================================
echo  Sketch:   %SKETCH%
echo  Target:   %DEVICE_IP%:%OTA_PORT%
echo  Board:    %BOARD%
echo ============================================================
echo.

REM --- Get script directory ---
set SCRIPT_DIR=%~dp0
set SKETCH_PATH=%SCRIPT_DIR%%SKETCH%

if not exist "%SKETCH_PATH%" (
    echo ERROR: Sketch folder not found: %SKETCH_PATH%
    exit /b 1
)

REM --- Build output directory ---
set BUILD_DIR=%SCRIPT_DIR%build\%SKETCH%
if not exist "%BUILD_DIR%" mkdir "%BUILD_DIR%"

echo [1/3] Compiling sketch...
arduino-cli compile --fqbn %BOARD% --build-path "%BUILD_DIR%" "%SKETCH_PATH%"
if errorlevel 1 (
    echo.
    echo ERROR: Compilation failed
    exit /b 1
)
echo       Compilation successful!
echo.

REM --- Find the binary ---
set BINARY=%BUILD_DIR%\%SKETCH%.ino.bin
if not exist "%BINARY%" (
    REM Try alternate naming
    for %%f in ("%BUILD_DIR%\*.bin") do set BINARY=%%f
)

if not exist "%BINARY%" (
    echo ERROR: Binary not found at %BINARY%
    exit /b 1
)

echo [2/3] Binary: %BINARY%
echo.

echo [3/3] Uploading via OTA to %DEVICE_IP%...
echo.

REM --- Upload using arduino-cli ---
REM Network port format: <ip>:<port>
arduino-cli upload --fqbn %BOARD% --port %DEVICE_IP% --input-file "%BINARY%" --programmer arduinoOTA
if errorlevel 1 (
    echo.
    echo ERROR: OTA upload failed
    echo.
    echo Troubleshooting:
    echo   - Is the device running OTA-enabled firmware?
    echo   - Is the IP correct? Try pinging %DEVICE_IP%
    echo   - Is port %OTA_PORT% accessible?
    exit /b 1
)

echo.
echo ============================================================
echo  OTA Upload Complete!
echo ============================================================
echo.

endlocal

