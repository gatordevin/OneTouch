@echo off
setlocal enabledelayedexpansion

:: ODrive Setup Script
:: ====================
:: Wrapper for odrive_setup.py with convenient shortcuts

set SCRIPT_DIR=%~dp0
set PYTHON=python
set CONFIG_FILE=%SCRIPT_DIR%odrive_config_hub_8inch.json

:: Check if config exists in tools folder, if not try NetBeansProjects
if not exist "%CONFIG_FILE%" (
    set CONFIG_FILE=C:\Users\gator\Documents\NetBeansProjects\RobotMiddleDev\odrive_config_hub_8inch.json
)

echo ========================================
echo   ODrive Setup Tool
echo ========================================
echo.

:: Check for Python
where python >nul 2>&1
if %ERRORLEVEL% neq 0 (
    echo ERROR: Python not found in PATH!
    exit /b 1
)

:: Check for odrive library
python -c "import odrive" 2>nul
if %ERRORLEVEL% neq 0 (
    echo ODrive library not found. Installing...
    pip install odrive
    if %ERRORLEVEL% neq 0 (
        echo ERROR: Failed to install ODrive library
        exit /b 1
    )
)

:: Handle command line arguments
if "%1"=="" goto :interactive
if "%1"=="help" goto :help
if "%1"=="--help" goto :help
if "%1"=="-h" goto :help
if "%1"=="auto" goto :auto
if "%1"=="calibrate" goto :calibrate
if "%1"=="test" goto :test
if "%1"=="show" goto :show
if "%1"=="status" goto :show

:: Default: pass all args to Python script
%PYTHON% "%SCRIPT_DIR%odrive_setup.py" %*
goto :end

:help
echo Usage: odrive_setup.bat [command]
echo.
echo Commands:
echo   (none)      Interactive menu mode
echo   auto        Automatic: configure + calibrate + save
echo   calibrate   Only run calibration (no config)
echo   test        Run motor test
echo   show        Show current ODrive configuration
echo   help        Show this help message
echo.
echo Advanced:
echo   odrive_setup.bat path\to\config.json    Use specific config file
echo   odrive_setup.bat auto --test            Auto mode + motor test
echo.
goto :end

:interactive
echo Starting interactive mode...
echo.
%PYTHON% "%SCRIPT_DIR%odrive_setup.py" "%CONFIG_FILE%"
goto :end

:auto
echo Running automatic setup...
echo   Config: %CONFIG_FILE%
echo.
%PYTHON% "%SCRIPT_DIR%odrive_setup.py" "%CONFIG_FILE%" --auto
goto :end

:calibrate
echo Running calibration only...
echo.
%PYTHON% "%SCRIPT_DIR%odrive_setup.py" --calibrate-only
goto :end

:test
echo Running motor test...
echo.
%PYTHON% "%SCRIPT_DIR%odrive_setup.py" "%CONFIG_FILE%" --auto --test
goto :end

:show
echo Showing current configuration...
echo.
%PYTHON% "%SCRIPT_DIR%odrive_setup.py" --show
goto :end

:end
endlocal

