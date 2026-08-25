@echo off
setlocal
cd /d "%~dp0"
set SKULL_TARGETTEST=1
echo [SKULL] checking who the horde goes for when it has a choice...
call gradlew.bat build --console=plain
if errorlevel 1 ( pause & exit /b 1 )
call gradlew.bat runServer --console=plain
pause
