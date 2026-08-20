@echo off
setlocal
cd /d "%~dp0"
set SKULL_PATHTEST=1
echo [SKULL] building and running the path probe...
call gradlew.bat build --console=plain
if errorlevel 1 ( pause & exit /b 1 )
call gradlew.bat runServer --console=plain
pause
