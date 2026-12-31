@echo off
rem ============================================================
rem  Crea CNCBridge.exe con GraalVM Native Image (Windows x64).
rem  Risultato: target\windows\CNCBridge\  e  target\CNCBridge-windows.zip
rem  Servono: GraalVM 21 e Visual Studio 2022 con "Sviluppo di applicazioni desktop con C++".
rem  GraalVM viene cercato in GRAALVM_HOME, poi in C:\Program Files\Java\graalvm*, poi in JAVA_HOME.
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

rem --- Maven: nel PATH, oppure quello scaricato dal wrapper ---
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
if exist "target\raccolta.log" del "target\raccolta.log"
if exist "target\native-config" rmdir /s /q "target\native-config"
"%GRAAL%\bin\java.exe" -agentlib:native-image-agent=config-output-dir=target\native-config -jar "target\CNCBridge.jar" --profile "%CD%\target\raccolta.log"
if errorlevel 1 goto :bad_profile
rem Senza questa riga il giro si e' interrotto e l'eseguibile risulterebbe incompleto
findstr /c:"PROFILE: OK" "target\raccolta.log" >nul
if errorlevel 1 goto :bad_profile

echo.
echo [3/5] Building the executable: a few minutes
set "OUT=target\windows\CNCBridge"
if exist "target\windows" rmdir /s /q "target\windows"
mkdir "%OUT%\lib"
rem -march=compatibility: funziona anche su processori senza AVX2, comuni nei mini PC
rem CNCBridge.res: icona del file .exe, creata da src\main\icons\CNCBridge.rc
call "%GRAAL%\bin\native-image.cmd" --no-fallback -H:IncludeLocales=en,it,es -march=compatibility -Djava.awt.headless=false -H:ConfigurationFileDirectories=target\native-config -H:NativeLinkerOption=/SUBSYSTEM:WINDOWS -H:NativeLinkerOption=/ENTRY:mainCRTStartup "-H:NativeLinkerOption=%CD%\src\main\icons\CNCBridge.res" -jar "target\CNCBridge.jar" -o "%OUT%\CNCBridge"
if errorlevel 1 goto :failed
if not exist "%OUT%\CNCBridge.exe" goto :failed
powershell -NoProfile -Command "$b=[IO.File]::ReadAllBytes('%OUT%\CNCBridge.exe'); if ([Text.Encoding]::GetEncoding(28591).GetString($b).Contains('PerMonitorV2')) { exit 0 } else { exit 1 }"
if errorlevel 1 goto :no_icon
echo Icon: OK

echo.
echo [4/5] Support files and check
rem Font di Swing: AWT li cerca in lib accanto all'eseguibile
copy /y "%GRAAL%\lib\fontconfig.bfc" "%OUT%\lib\" >nul
if errorlevel 1 goto :failed
if exist "%GRAAL%\lib\psfontj2d.properties" copy /y "%GRAAL%\lib\psfontj2d.properties" "%OUT%\lib\" >nul
copy /y LICENSE "%OUT%\" >nul
copy /y NOTICE "%OUT%\" >nul
rem Licenze di GraalVM e delle librerie che finiscono nell'eseguibile e nelle DLL
xcopy "%GRAAL%\legal" "%OUT%\legal" /e /i /q /y >nul
if errorlevel 1 goto :failed
for %%F in ("%GRAAL%\LICENSE*.txt") do copy /y "%%~F" "%OUT%\legal\" >nul
rem Runtime di Visual C++: sul computer remoto potrebbe non esserci
for %%F in (vcruntime140.dll vcruntime140_1.dll msvcp140.dll) do if exist "%GRAAL%\bin\%%F" copy /y "%GRAAL%\bin\%%F" "%OUT%\" >nul
if exist "target\verifica.log" del "target\verifica.log"
start "" /wait "%OUT%\CNCBridge.exe" --profile "%CD%\target\verifica.log"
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
echo Details in target\raccolta.log:
echo.
if exist "target\raccolta.log" type "target\raccolta.log"
pause
exit /b 1

:bad_exe
echo ERROR: the executable was built but the automatic check failed (code %RESULT%).
echo Details in target\verifica.log:
echo.
if exist "target\verifica.log" type "target\verifica.log"
pause
exit /b 1

:failed
echo.
echo ERROR: operation stopped, see the messages above.
pause
exit /b 1
