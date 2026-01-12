@echo off
setlocal enabledelayedexpansion

:: ============================================
:: OneTouch Integration Test Runner
:: ============================================

set ROBOT_HOST=10.0.1.79

if "%1"=="" goto usage
if "%1"=="all" goto run_all
if "%1"=="quick" goto run_quick
if "%1"=="connection" goto run_connection
if "%1"=="discovery" goto run_discovery
if "%1"=="latency" goto run_latency
if "%1"=="stress" goto run_stress
if "%1"=="motor" goto run_motor
if "%1"=="help" goto usage
goto custom

:usage
echo.
echo ╔═══════════════════════════════════════════════════════════════╗
echo ║           OneTouch Integration Tests                          ║
echo ╠═══════════════════════════════════════════════════════════════╣
echo ║  Usage: run-tests.bat ^<command^> [robot-ip]                    ║
echo ╠═══════════════════════════════════════════════════════════════╣
echo ║  Commands:                                                    ║
echo ║    all         Run all tests against robot                    ║
echo ║    quick       Run tests without hardware (fast)              ║
echo ║    connection  Test basic connectivity                        ║
echo ║    discovery   Test robot discovery                           ║
echo ║    latency     Test latency and jitter                        ║
echo ║    stress      Run stress tests                               ║
echo ║    motor       Test motor state detection                     ║
echo ║    help        Show this help                                 ║
echo ╠═══════════════════════════════════════════════════════════════╣
echo ║  Examples:                                                    ║
echo ║    run-tests.bat all                                          ║
echo ║    run-tests.bat all 10.0.1.80                                ║
echo ║    run-tests.bat quick                                        ║
echo ╚═══════════════════════════════════════════════════════════════╝
echo.
goto end

:run_all
if not "%2"=="" set ROBOT_HOST=%2
echo Running ALL tests against %ROBOT_HOST%...
call gradlew.bat test --tests "ConnectionIntegrationTest" -DrobotHost=%ROBOT_HOST% --info
goto end

:run_quick
echo Running QUICK tests (no hardware needed)...
call gradlew.bat test --tests "ConnectionIntegrationTest" -Dquick=true --info
goto end

:run_connection
if not "%2"=="" set ROBOT_HOST=%2
echo Running CONNECTION tests against %ROBOT_HOST%...
call gradlew.bat test --tests "ConnectionIntegrationTest.testTelemetry*" -DrobotHost=%ROBOT_HOST% --info
call gradlew.bat test --tests "ConnectionIntegrationTest.testConnection*" -DrobotHost=%ROBOT_HOST% --info
goto end

:run_discovery
if not "%2"=="" set ROBOT_HOST=%2
echo Running DISCOVERY tests against %ROBOT_HOST%...
call gradlew.bat test --tests "ConnectionIntegrationTest.testDiscovery*" -DrobotHost=%ROBOT_HOST% --info
goto end

:run_latency
if not "%2"=="" set ROBOT_HOST=%2
echo Running LATENCY tests against %ROBOT_HOST%...
call gradlew.bat test --tests "ConnectionIntegrationTest.testRoundTripLatency" -DrobotHost=%ROBOT_HOST% --info
call gradlew.bat test --tests "ConnectionIntegrationTest.testMessageJitter" -DrobotHost=%ROBOT_HOST% --info
goto end

:run_stress
if not "%2"=="" set ROBOT_HOST=%2
echo Running STRESS tests against %ROBOT_HOST%...
call gradlew.bat test --tests "ConnectionIntegrationTest.testHighMessageVolume" -DrobotHost=%ROBOT_HOST% --info
call gradlew.bat test --tests "ConnectionIntegrationTest.testMultipleSubscribers" -DrobotHost=%ROBOT_HOST% --info
call gradlew.bat test --tests "ConnectionIntegrationTest.testSequenceIntegrity" -DrobotHost=%ROBOT_HOST% --info
goto end

:run_motor
if not "%2"=="" set ROBOT_HOST=%2
echo Running MOTOR tests against %ROBOT_HOST%...
call gradlew.bat test --tests "ConnectionIntegrationTest.testDriveStates" -DrobotHost=%ROBOT_HOST% --info
call gradlew.bat test --tests "ConnectionIntegrationTest.testErrorFlags" -DrobotHost=%ROBOT_HOST% --info
goto end

:custom
if not "%2"=="" set ROBOT_HOST=%2
echo Running custom test: %1 against %ROBOT_HOST%...
call gradlew.bat test --tests "ConnectionIntegrationTest.%1" -DrobotHost=%ROBOT_HOST% --info
goto end

:end
endlocal
