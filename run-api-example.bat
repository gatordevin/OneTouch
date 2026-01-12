@echo off
setlocal

if "%1"=="" (
    echo Usage: run-api-example.bat ^<example^>
    echo.
    echo Examples:
    echo   run-api-example.bat basic-robot         - Start the basic robot
    echo   run-api-example.bat basic-controller    - Start the basic controller
    echo   run-api-example.bat production-robot    - Start production robot
    echo   run-api-example.bat production-controller - Start production controller
    echo   run-api-example.bat test                - Run unit tests
    echo.
    echo Typical workflow:
    echo   1. In terminal 1: run-api-example.bat basic-robot
    echo   2. In terminal 2: run-api-example.bat basic-controller
    exit /b 1
)

set EXAMPLE=%1

if "%EXAMPLE%"=="basic-robot" (
    call gradlew run -PmainClass=com.onetouch.api.examples.BasicRobot --console=plain -q
) else if "%EXAMPLE%"=="basic-controller" (
    call gradlew run -PmainClass=com.onetouch.api.examples.BasicController --console=plain -q
) else if "%EXAMPLE%"=="production-robot" (
    call gradlew run -PmainClass=com.onetouch.api.examples.ProductionRobot --console=plain -q
) else if "%EXAMPLE%"=="production-controller" (
    call gradlew run -PmainClass=com.onetouch.api.examples.ProductionController --console=plain -q
) else if "%EXAMPLE%"=="test" (
    call gradlew run -PmainClass=com.onetouch.api.examples.TestExample --console=plain -q
) else (
    echo Unknown example: %EXAMPLE%
    exit /b 1
)

