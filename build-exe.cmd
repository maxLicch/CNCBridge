@echo off
rem ============================================================
rem  Builds CNCBridge.exe with GraalVM Native Image (Windows x64).
rem  Result: target\windows\CNCBridge\  and  target\CNCBridge-windows.zip
rem  Requires: GraalVM 21 and Visual Studio 2022 with "Desktop development with C++".
rem  GraalVM is searched in GRAALVM_HOME, then in C:\Program Files\Java\graalvm*, then in JAVA_HOME.
rem ============================================================
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0"
set "JAVA_TOOL_OPTIONS="

rem --- GraalVM ---
set "GRAAL="
if defined GRAALVM_HOME if exist "%GRAALVM_HOME%\bin\native-image.cmd" set "GRAAL=%GRAALVM_HOME%"
if not defined GRAAL for /d %%D in ("%ProgramFiles%\Java\graalvm*") do if exist "%%~D\bin\native-image.cmd" set "GRAAL=%%~D"
if not defined GRAAL if defined JAVA_HOME if exist "%JAVA_HOME%\bin\native-image.cmd" set "GRAAL=%JAVA_HOME%"
if not defined GRAAL goto :no_graal
echo GraalVM: "%GRAAL%"
set "JAVA_HOME=%GRAAL%"

rem --- Maven: from PATH, or the one downloaded by the wrapper ---
set "MVN="
for /f "delims=" %%M in ('where mvn.cmd 2^>nul') do if not defined MVN set "MVN=%%M"
if not defined MVN for /f "delims=" %%M in ('dir /s /b "%USERPROFILE%\.m2\wrapper\dists\mvn.cmd" 2^>nul') do set "MVN=%%M"
if not defined MVN goto :no_mvn
if not exist "src\main\icons\CNCBridge.res" goto :no_icon

echo.
echo [1/5] Building the jar
call "%MVN%" -q -DskipTests package
if errorlevel 1 goto :failed
if not exist "target\CNCBridge.jar" goto :failed

echo.
echo [2/5] Collecting data for GraalVM: CNCBridge opens and closes by itself, do not touch it
if exist "target\collect.log" del "target\collect.log"
if exist "target\native-config" rmdir /s /q "target\native-config"
"%GRAAL%\bin\java.exe" -agentlib:native-image-agent=config-output-dir=target\native-config -jar "target\CNCBridge.jar" --profile "%CD%\target\collect.log"
if errorlevel 1 goto :bad_profile
rem Without this line the run was interrupted and the executable would be incomplete
findstr /c:"PROFILE: OK" "target\collect.log" >nul
if errorlevel 1 goto :bad_profile

echo.
echo [3/5] Building the executable: a few minutes
set "OUT=target\windows\CNCBridge"
if exist "target\windows" rmdir /s /q "target\windows"
mkdir "%OUT%\lib"
rem -march=compatibility: also works on processors without AVX2, common in mini PCs
rem CNCBridge.res: icon of the .exe file, made from src\main\icons\CNCBridge.rc
call "%GRAAL%\bin\native-image.cmd" --no-fallback -H:IncludeLocales=en,it,es -march=compatibility -Djava.awt.headless=false -H:ConfigurationFileDirectories=target\native-config -H:NativeLinkerOption=/SUBSYSTEM:WINDOWS -H:NativeLinkerOption=/ENTRY:mainCRTStartup "-H:NativeLinkerOption=%CD%\src\main\icons\CNCBridge.res" -jar "target\CNCBridge.jar" -o "%OUT%\CNCBridge"
if errorlevel 1 goto :failed
if not exist "%OUT%\CNCBridge.exe" goto :failed
powershell -NoProfile -Command "$b=[IO.File]::ReadAllBytes('%OUT%\CNCBridge.exe'); if ([Text.Encoding]::GetEncoding(28591).GetString($b).Contains('PerMonitorV2')) { exit 0 } else { exit 1 }"
if errorlevel 1 goto :no_icon
echo Icon: OK

echo.
echo [4/5] Support files and check
rem Swing fonts: AWT looks for them in lib, next to the executable
copy /y "%GRAAL%\lib\fontconfig.bfc" "%OUT%\lib\" >nul
if errorlevel 1 goto :failed
if exist "%GRAAL%\lib\psfontj2d.properties" copy /y "%GRAAL%\lib\psfontj2d.properties" "%OUT%\lib\" >nul
copy /y LICENSE "%OUT%\" >nul
copy /y NOTICE "%OUT%\" >nul
rem Licenses of GraalVM and of the libraries that end up in the executable and in the DLLs
xcopy "%GRAAL%\legal" "%OUT%\legal" /e /i /q /y >nul
if errorlevel 1 goto :failed
for %%F in ("%GRAAL%\LICENSE*.txt") do copy /y "%%~F" "%OUT%\legal\" >nul
rem Visual C++ runtime: the remote computer may not have it
for %%F in (vcruntime140.dll vcruntime140_1.dll msvcp140.dll) do if exist "%GRAAL%\bin\%%F" copy /y "%GRAAL%\bin\%%F" "%OUT%\" >nul
if exist "target\check.log" del "target\check.log"
start "" /wait "%OUT%\CNCBridge.exe" --profile "%CD%\target\check.log"
set "RESULT=%ERRORLEVEL%"
if not "%RESULT%"=="0" goto :bad_exe

echo.
echo [5/5] Zip archive
if exist "target\CNCBridge-windows.zip" del "target\CNCBridge-windows.zip"
powershell -NoProfile -Command "Compress-Archive -Path 'target\windows\CNCBridge' -DestinationPath 'target\CNCBridge-windows.zip'"
if errorlevel 1 goto :failed

echo.
echo DONE. Copy to the CNC computer: target\CNCBridge-windows.zip
echo Extract the whole folder and run CNCBridge.exe.
pause
exit /b 0

:no_graal
echo ERROR: GraalVM with native-image not found. Set GRAALVM_HOME.
pause
exit /b 1

:no_mvn
echo ERROR: Maven not found. Add it to PATH.
pause
exit /b 1

:no_icon
echo ERROR: icon not available or not included in the executable: src\main\icons\CNCBridge.res
pause
exit /b 1

:bad_profile
echo ERROR: data collection incomplete. Run the script again without touching the CNCBridge window.
echo Details in target\collect.log:
echo.
if exist "target\collect.log" type "target\collect.log"
pause
exit /b 1

:bad_exe
echo ERROR: the executable was built but the automatic check failed (code %RESULT%).
echo Details in target\check.log:
echo.
if exist "target\check.log" type "target\check.log"
pause
exit /b 1

:failed
echo.
echo ERROR: operation stopped, see the messages above.
pause
exit /b 1
