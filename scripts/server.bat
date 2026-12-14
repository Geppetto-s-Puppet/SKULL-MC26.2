@echo off
setlocal
cd /d "%~dp0.."

echo ============================================
echo   SKULL dev server  (Minecraft 26.2 / Fabric)
echo ============================================
echo.

rem Optional: opens the ports on the router. The tool is not part of the repository.
if exist upnpc-static.exe (
    .\upnpc-static.exe -r 25565 TCP
    .\upnpc-static.exe -r 24454 UDP
)

if /I "%~1"=="norebuild" goto :run

echo [SKULL] building mod...
call .\gradlew.bat build --console=plain
if errorlevel 1 (
    echo.
    echo [SKULL] BUILD FAILED - see the output above.
    pause
    exit /b 1
)
echo [SKULL] build OK.
echo.

:run
echo [SKULL] starting server on port 25565
echo [SKULL] connect Minecraft 26.2 to:  localhost
echo [SKULL] stop it with /stop in game, or Ctrl+C here
echo.
call .\gradlew.bat runServer --console=plain

echo.
echo [SKULL] server stopped.
pause
