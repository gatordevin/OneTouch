@echo off
setlocal

:: Find the JAR
for /f "tokens=*" %%i in ('dir /b build\libs\onetouch-controller-*.jar 2^>nul') do set JAR=build\libs\%%i

if "%JAR%"=="" (
    echo Building controller JAR...
    call gradlew.bat controllerJar -x test
    for /f "tokens=*" %%i in ('dir /b build\libs\onetouch-controller-*.jar 2^>nul') do set JAR=build\libs\%%i
)

echo.
echo ========================================
echo   OneTouch GPS Subscriber
echo ========================================
echo.

if "%1"=="" (
    echo Usage: run-gps-sub.bat [HOST] [PORT]
    echo.
    echo   HOST - GPS publisher hostname ^(default localhost^)
    echo   PORT - GPS publisher port ^(default 5590^)
    echo.
    echo Examples:
    echo   run-gps-sub.bat                    # localhost:5590
    echo   run-gps-sub.bat 10.0.1.79          # remote:5590
    echo   run-gps-sub.bat 10.0.1.79 5590     # explicit
    echo.
    echo Connecting to localhost:5590...
    echo.
)

set HOST=%1
set PORT=%2

if "%HOST%"=="" set HOST=localhost
if "%PORT%"=="" set PORT=5590

echo Subscribing to GPS data from %HOST%:%PORT%...
java --enable-preview -cp "%JAR%" com.onetouch.gps.examples.GpsSubscriber %HOST% %PORT%

endlocal


