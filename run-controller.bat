@echo off
REM run-controller.bat - Run laptop controller to connect to robot
REM Usage: run-controller.bat [robot-ip]

setlocal

set ROBOT_IP=%1
if "%ROBOT_IP%"=="" set ROBOT_IP=10.0.1.79

echo.
echo ========================================
echo   OneTouch Laptop Controller
echo   Connecting to: %ROBOT_IP%
echo ========================================
echo.

REM Find the controller JAR (with version number)
for %%f in (build\libs\onetouch-controller*.jar) do set JAR_FILE=%%f

REM Check if controller JAR exists
if exist "%JAR_FILE%" (
    java --enable-preview -jar "%JAR_FILE%" %ROBOT_IP%
) else (
    echo Controller JAR not found. Building...
    call gradlew.bat controllerJar -x test
    if errorlevel 1 (
        echo Build failed!
        exit /b 1
    )
    for %%f in (build\libs\onetouch-controller*.jar) do set JAR_FILE=%%f
    java --enable-preview -jar "%JAR_FILE%" %ROBOT_IP%
)

endlocal

