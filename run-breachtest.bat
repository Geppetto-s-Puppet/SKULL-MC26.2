@echo off
setlocal
cd /d "%~dp0"
set SKULL_BREACHTEST=1
echo [SKULL] checking what zombies will and will not break through...
call gradlew.bat build --console=plain
if errorlevel 1 ( pause & exit /b 1 )
call gradlew.bat runServer --console=plain
pause
