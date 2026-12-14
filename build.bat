@echo off
setlocal
cd /d "%~dp0"

set "GV=9.9.4"
set "TOOLS=%USERPROFILE%\.chimi-tools"
set "GRADLE=%TOOLS%\gradle-%GV%\bin\gradle.bat"

rem --- find Java 25 ---
for /d %%D in ("%ProgramFiles%\Eclipse Adoptium\jdk-25*") do set "JAVA_HOME=%%D"
if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"
javac -version 2>&1 | findstr /b /c:"javac 25" >nul
if errorlevel 1 goto nojava

rem --- download Gradle the first time ---
if exist "%GRADLE%" goto build
echo Downloading Gradle %GV% (one time only)...
if not exist "%TOOLS%" mkdir "%TOOLS%"
curl -L -f -o "%TOOLS%\gradle.zip" "https://services.gradle.org/distributions/gradle-%GV%-bin.zip"
if errorlevel 1 goto failed
tar -xf "%TOOLS%\gradle.zip" -C "%TOOLS%"
if errorlevel 1 goto failed

:build
echo Building your mod (the first time takes a few minutes)...
call "%GRADLE%" build --no-daemon
if errorlevel 1 goto failed
echo.
echo DONE. Your mod is in build\libs (use the jar WITHOUT "sources" in the name).
pause
exit /b 0

:nojava
echo You need Java 25. Run this command, then open a NEW terminal and run build.bat again:
echo.
echo    winget install EclipseAdoptium.Temurin.25.JDK
echo.
pause
exit /b 1

:failed
echo.
echo BUILD FAILED. Take a picture of the lines above this.
pause
exit /b 1
