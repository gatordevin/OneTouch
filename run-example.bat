@echo off
setlocal

echo.
echo ========================================
echo   OneTouch Robot Examples
echo ========================================
echo.
echo Available examples:
echo   1. minimal   - Simplest possible robot (30 lines)
echo   2. simple    - Basic robot with commands + telemetry
echo   3. safe      - Production robot with safety features
echo.
echo Usage:
echo   run-example minimal robot       - Run minimal robot
echo   run-example minimal controller  - Run minimal controller
echo   run-example simple robot        - Run simple robot
echo   run-example simple controller   - Run simple controller
echo   run-example safe robot          - Run safe robot
echo   run-example safe controller     - Run safe controller
echo.

set EXAMPLE=%1
set ROLE=%2

if "%EXAMPLE%"=="" (
    echo Please specify an example: minimal, simple, or safe
    goto :end
)

if "%EXAMPLE%"=="minimal" (
    set CLASS=com.onetouch.examples.MinimalRobot
) else if "%EXAMPLE%"=="simple" (
    set CLASS=com.onetouch.examples.SimpleRobot
) else if "%EXAMPLE%"=="safe" (
    set CLASS=com.onetouch.examples.SafeRobot
) else (
    echo Unknown example: %EXAMPLE%
    goto :end
)

if "%ROLE%"=="" set ROLE=robot

echo Running %EXAMPLE% as %ROLE%...
echo.

call gradlew.bat run -PmainClass=%CLASS% --args="%ROLE%" --console=plain

:end
pause
