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
echo   OneTouch SLAM Subscriber
echo ========================================
echo.

if "%1"=="" (
    echo Usage: run-slam-sub.bat [HOST] [PORT]
    echo.
    echo   HOST - SLAM publisher hostname ^(default localhost^)
    echo   PORT - SLAM publisher port ^(default 5591^)
    echo.
    echo Examples:
    echo   run-slam-sub.bat                    # localhost:5591
    echo   run-slam-sub.bat 10.0.1.79          # remote:5591  
    echo   run-slam-sub.bat 10.0.1.79 5591     # explicit
    echo.
    set HOST=localhost
) else (
    set HOST=%1
)

set PORT=%2
if "%PORT%"=="" set PORT=5591

echo Subscribing to SLAM data from %HOST%:%PORT%...
echo.
java --enable-preview -cp "%JAR%" com.onetouch.slam.examples.SlamViewer %HOST% %PORT%

endlocal

