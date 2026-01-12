@echo off
echo.
echo ══════════════════════════════════════════════════════════════
echo               OneTouch Robot Testing Tools
echo ══════════════════════════════════════════════════════════════
echo.

set WHAT=%1

if "%WHAT%"=="" (
    echo Usage: run-simulator.bat [command]
    echo.
    echo Simulators:
    echo   console     - Interactive simulator console (all-in-one)
    echo   arduino     - Start mock Arduinos only
    echo.
    echo Testing:
    echo   tests       - Run kinematics unit tests (legacy)
    echo   unit        - Run comprehensive unit tests (kinematics, protobuf, joystick)
    echo   control     - Run control utilities tests (PID, Kalman, filters, etc)
    echo   trajectory  - Run trajectory generation tests (patterns, curves, planning)
    echo   integration - Run integration tests (full robot + mock arduinos)
    echo   benchmark   - Run performance benchmarks
    echo   validate    - Validate robot configuration
    echo   network     - Network diagnostic tool
    echo.
    echo Monitoring:
    echo   dashboard   - Real-time telemetry dashboard
    echo   perfmon     - Performance monitor (CPU, RAM, network, latency)
    echo   visualizer  - Trajectory pattern visualizer (GUI)
    echo   controls    - Control systems visualizer (PID, Kalman, Filters)
    echo   pursuit     - Pure Pursuit path following visualizer
    echo.
    echo Examples:
    echo   run-simulator.bat console      ^<-- Best for testing
    echo   run-simulator.bat unit         ^<-- Run all unit tests
    echo   run-simulator.bat integration  ^<-- Run end-to-end tests
    echo   run-simulator.bat benchmark    ^<-- Check performance
    echo   run-simulator.bat dashboard    ^<-- Monitor running robot
    echo.
    goto :eof
)

if "%WHAT%"=="console" (
    echo Starting interactive simulator...
    .\gradlew.bat run "-PmainClass=com.onetouch.robot.testing.SimulatorConsole" --console=plain -q
    goto :eof
)

if "%WHAT%"=="arduino" (
    echo Starting mock Arduinos...
    .\gradlew.bat run "-PmainClass=com.onetouch.robot.testing.MockArduino" --console=plain -q
    goto :eof
)

if "%WHAT%"=="tests" (
    echo Running kinematics tests...
    .\gradlew.bat run "-PmainClass=com.onetouch.robot.testing.KinematicsTest" --console=plain -q
    goto :eof
)

if "%WHAT%"=="unit" (
    echo Running comprehensive unit tests...
    .\gradlew.bat run "-PmainClass=com.onetouch.robot.testing.RobotTestSuite" --console=plain -q
    goto :eof
)

if "%WHAT%"=="control" (
    echo Running control utilities tests...
    .\gradlew.bat run "-PmainClass=com.onetouch.control.ControlTests" --console=plain -q
    goto :eof
)

if "%WHAT%"=="trajectory" (
    echo Running trajectory generation tests...
    .\gradlew.bat run "-PmainClass=com.onetouch.control.trajectory.TrajectoryTests" --console=plain -q
    goto :eof
)

if "%WHAT%"=="integration" (
    echo Running integration tests...
    .\gradlew.bat run "-PmainClass=com.onetouch.robot.testing.IntegrationTests" --console=plain -q
    goto :eof
)

if "%WHAT%"=="benchmark" (
    echo Running performance benchmarks...
    .\gradlew.bat run "-PmainClass=com.onetouch.robot.testing.PerformanceBenchmark" --console=plain -q
    goto :eof
)

if "%WHAT%"=="validate" (
    echo Running config validator...
    .\gradlew.bat run "-PmainClass=com.onetouch.robot.testing.ConfigValidator" --console=plain -q
    goto :eof
)

if "%WHAT%"=="network" (
    echo Running network diagnostic...
    set HOST=%2
    if "%HOST%"=="" set HOST=localhost
    .\gradlew.bat run "-PmainClass=com.onetouch.robot.testing.NetworkDiagnostic" "-Pargs=%HOST%" --console=plain -q
    goto :eof
)

if "%WHAT%"=="dashboard" (
    echo Starting telemetry dashboard...
    set HOST=%2
    if "%HOST%"=="" set HOST=localhost
    .\gradlew.bat run "-PmainClass=com.onetouch.robot.testing.TelemetryDashboard" "-Pargs=%HOST%" --console=plain -q
    goto :eof
)

if "%WHAT%"=="visualizer" (
    echo Starting trajectory visualizer...
    .\gradlew.bat run "-PmainClass=com.onetouch.control.trajectory.TrajectoryVisualizer" --console=plain -q
    goto :eof
)

if "%WHAT%"=="controls" (
    echo Starting control systems visualizer...
    .\gradlew.bat run "-PmainClass=com.onetouch.control.ControlVisualizer" --console=plain -q
    goto :eof
)

if "%WHAT%"=="pursuit" (
    echo Starting Pure Pursuit visualizer...
    .\gradlew.bat run "-PmainClass=com.onetouch.control.PurePursuitVisualizer" --console=plain -q
    goto :eof
)

if "%WHAT%"=="perfmon" (
    echo Starting performance monitor...
    .\gradlew.bat run "-PmainClass=com.onetouch.monitor.PerformanceVisualizer" --console=plain -q
    goto :eof
)

echo Unknown command: %WHAT%
echo Run without arguments to see available commands.
