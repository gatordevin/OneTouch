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
echo Scanning for GPS devices...
echo.
java --enable-preview -cp "%JAR%" com.onetouch.gps.GpsScanner

endlocal

