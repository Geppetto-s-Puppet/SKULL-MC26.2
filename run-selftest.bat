@echo off
setlocal
cd /d "%~dp0"
set SKULL_SELFTEST=1
echo [SKULL] running the variant self test (server exits on its own after reporting).
call gradlew.bat build --console=plain
if errorlevel 1 ( pause & exit /b 1 )
call gradlew.bat runServer --console=plain
pause
