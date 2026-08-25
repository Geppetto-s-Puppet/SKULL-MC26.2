@echo off
setlocal
cd /d "%~dp0"
set SKULL_POPTEST=1
echo [SKULL] checking that added creatures can despawn and drop no experience...
call gradlew.bat build --console=plain
if errorlevel 1 ( pause & exit /b 1 )
call gradlew.bat runServer --console=plain
pause
