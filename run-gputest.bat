@echo off
setlocal
cd /d "%~dp0"
set SKULL_GPUTEST=1
echo [SKULL] building and running the GPU flow-field probe...
echo [SKULL] no player needed -- it builds its own arena and halts the server when done.
call gradlew.bat build --console=plain
if errorlevel 1 ( pause & exit /b 1 )
call gradlew.bat runServer --console=plain
pause
