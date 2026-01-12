@echo off
REM run-monitor.bat - Monitor connection to robot
REM Usage: run-monitor.bat [robot-ip]

setlocal

set ROBOT_IP=%1
if "%ROBOT_IP%"=="" set ROBOT_IP=10.0.1.79

echo.
echo Starting Connection Monitor for %ROBOT_IP%...
echo.

REM Find the controller JAR (with version number)
for %%f in (build\libs\onetouch-controller*.jar) do set JAR_FILE=%%f

REM Check if JAR exists
if exist "%JAR_FILE%" (
    java --enable-preview -cp "%JAR_FILE%" com.onetouch.robot.ConnectionMonitor %ROBOT_IP%
) else (
    echo JAR not found. Building...
    call gradlew.bat controllerJar -x test
    if errorlevel 1 (
        echo Build failed!
        exit /b 1
    )
    for %%f in (build\libs\onetouch-controller*.jar) do set JAR_FILE=%%f
    java --enable-preview -cp "%JAR_FILE%" com.onetouch.robot.ConnectionMonitor %ROBOT_IP%
)

endlocal


