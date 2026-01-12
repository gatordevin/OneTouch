@echo off
setlocal

set JETSON_IP=10.0.0.99

REM Allow override from command line
if not "%~1"=="" set JETSON_IP=%~1

echo.
echo ========================================
echo   RealSense Viewer
echo ========================================
echo   Server: %JETSON_IP%:8585
echo ========================================
echo.

REM Check if JAR exists
set JAR_FILE=
for %%f in (build\libs\onetouch-robot-*.jar) do set JAR_FILE=%%f

if not defined JAR_FILE (
    echo Building JAR...
    call gradlew.bat robotJar -x test -q
    if errorlevel 1 (
        echo ERROR: Build failed!
        exit /b 1
    )
    for %%f in (build\libs\onetouch-robot-*.jar) do set JAR_FILE=%%f
)

echo Using: %JAR_FILE%
echo.

java -cp "%JAR_FILE%" com.onetouch.robot.RealSenseViewer %JETSON_IP%

endlocal

