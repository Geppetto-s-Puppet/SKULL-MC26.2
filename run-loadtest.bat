@echo off
setlocal
cd /d "%~dp0"
set SKULL_LOADTEST=1
if not "%~1"=="" set SKULL_LOADTEST_MOBS=%~1
if not "%~2"=="" set SKULL_LOADTEST_SITES=%~2
echo [SKULL] load test: %SKULL_LOADTEST_SITES% sites, %SKULL_LOADTEST_MOBS% mobs each
echo [SKULL] no player needed -- it halts the server when done.
call gradlew.bat build --console=plain
if errorlevel 1 ( pause & exit /b 1 )
call gradlew.bat runServer --console=plain
pause
