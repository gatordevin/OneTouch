@echo off
REM run-dashboard.bat - Run the web dashboard
REM Usage: run-dashboard.bat [port]

setlocal

set PORT=%1
if "%PORT%"=="" set PORT=8080

echo.
echo Starting OneTouch Dashboard on port %PORT%...
echo.

REM Find the controller JAR (with version number)
for %%f in (build\libs\onetouch-controller*.jar) do set JAR_FILE=%%f

REM Check if JAR exists
if exist "%JAR_FILE%" (
    start "" http://localhost:%PORT%
    java --enable-preview -cp "%JAR_FILE%" com.onetouch.dashboard.Dashboard --port %PORT%
) else (
    echo JAR not found. Building...
    call gradlew.bat controllerJar -x test
    if errorlevel 1 (
        echo Build failed!
        exit /b 1
    )
    for %%f in (build\libs\onetouch-controller*.jar) do set JAR_FILE=%%f
    start "" http://localhost:%PORT%
    java --enable-preview -cp "%JAR_FILE%" com.onetouch.dashboard.Dashboard --port %PORT%
)

endlocal


