@echo off
setlocal
cd /d "%~dp0"
set SKULL_STALKERTEST=1
echo [SKULL] checking the Stalker: climbs like a Climber, seen only when it means to be...
call gradlew.bat build --console=plain
if errorlevel 1 ( pause & exit /b 1 )
call gradlew.bat runServer --console=plain
pause
