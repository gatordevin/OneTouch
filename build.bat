@echo off
setlocal

rem OneTouch Messaging - Build Script
rem Uses Gradle for proper dependency management

echo Building OneTouch Messaging Library...
echo.

rem Check if gradle wrapper jar exists, download if needed
if not exist "gradle\wrapper\gradle-wrapper.jar" (
    echo Downloading Gradle wrapper...
    powershell -Command "Invoke-WebRequest -Uri 'https://raw.githubusercontent.com/gradle/gradle/v8.5.0/gradle/wrapper/gradle-wrapper.jar' -OutFile 'gradle\wrapper\gradle-wrapper.jar'"
)

rem Build using Gradle
call gradlew.bat classes --console=plain

if %ERRORLEVEL% neq 0 (
    echo.
    echo Build FAILED!
    exit /b 1
)

echo.
echo Build successful!
echo.
echo Run examples with: gradlew run -PmainClass=com.onetouch.examples.[ExampleName]
echo Available: PubSubExample, PushPullExample, HybridSystemExample
echo.
echo Run simulator with: run-simulator.bat

endlocal
