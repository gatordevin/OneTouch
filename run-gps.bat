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
echo   OneTouch GPS
echo ========================================
echo.

if "%1"=="" (
    echo Usage: run-gps.bat ^<PORT^> [RATE_HZ] [RTK_HOST] [RTK_PORT]
    echo.
    echo   PORT     - Serial port ^(e.g. COM3, COM6^)
    echo   RATE_HZ  - Update rate in Hz ^(1-25, default 10^)
    echo   RTK_HOST - NTRIP caster hostname for RTK corrections
    echo   RTK_PORT - NTRIP caster port ^(default 2101^)
    echo.
    echo Examples:
    echo   run-gps.bat COM6              # 10 Hz default
    echo   run-gps.bat COM6 25           # 25 Hz max rate
    echo   run-gps.bat COM6 10 rtk.example.com 2101
    echo.
    echo Scanning for available ports...
    echo.
    java --enable-preview -cp "%JAR%" com.onetouch.gps.GpsScanner
    goto :end
)

set PORT=%1
set RATE=%2
set RTK_HOST=%3
set RTK_PORT=%4

:: Default rate if not specified
if "%RATE%"=="" set RATE=10

if "%RTK_HOST%"=="" (
    echo Starting GPS on %PORT% at %RATE% Hz...
    java --enable-preview -cp "%JAR%" com.onetouch.gps.examples.GpsExample %PORT% "" 2101 %RATE%
) else (
    if "%RTK_PORT%"=="" set RTK_PORT=2101
    echo Starting GPS on %PORT% at %RATE% Hz with RTK %RTK_HOST%:%RTK_PORT%...
    java --enable-preview -cp "%JAR%" com.onetouch.gps.examples.GpsExample %PORT% %RTK_HOST% %RTK_PORT% %RATE%
)

:end
endlocal

