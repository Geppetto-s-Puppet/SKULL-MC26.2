@echo off
setlocal
cd /d "%~dp0"
set SKULL_ARENA=1
echo [SKULL] building the parkour test arena, then starting the server.
call gradlew.bat build --console=plain
if errorlevel 1 ( pause & exit /b 1 )
call gradlew.bat runServer --console=plain
pause
