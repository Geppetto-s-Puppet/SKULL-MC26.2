@echo off
setlocal
cd /d "%~dp0.."

if /I "%~1"=="breach"  goto :breach
if /I "%~1"=="dragger" goto :dragger
if /I "%~1"=="gpu"     goto :gpu
if /I "%~1"=="load"    goto :load
if /I "%~1"=="path"    goto :path
if /I "%~1"=="pop"     goto :pop
if /I "%~1"=="self"    goto :self
if /I "%~1"=="stalker" goto :stalker
if /I "%~1"=="target"  goto :target
if /I "%~1"=="arena"   goto :arena
goto :usage

:breach
set SKULL_BREACHTEST=1
echo [SKULL] checking what zombies will and will not break through...
goto :run

:dragger
set SKULL_DRAGGERTEST=1
echo [SKULL] building and running the Dragger probe...
echo [SKULL] no player needed -- it builds its own arena and halts the server when done.
goto :run

:gpu
set SKULL_GPUTEST=1
echo [SKULL] building and running the GPU flow-field probe...
echo [SKULL] no player needed -- it builds its own arena and halts the server when done.
goto :run

:load
set SKULL_LOADTEST=1
if not "%~2"=="" set SKULL_LOADTEST_MOBS=%~2
if not "%~3"=="" set SKULL_LOADTEST_SITES=%~3
echo [SKULL] load test: %SKULL_LOADTEST_SITES% sites, %SKULL_LOADTEST_MOBS% mobs each
echo [SKULL] no player needed -- it halts the server when done.
goto :run

:path
set SKULL_PATHTEST=1
echo [SKULL] building and running the path probe...
goto :run

:pop
set SKULL_POPTEST=1
echo [SKULL] checking that added creatures can despawn and drop no experience...
goto :run

:self
set SKULL_SELFTEST=1
echo [SKULL] running the variant self test (server exits on its own after reporting).
goto :run

:stalker
set SKULL_STALKERTEST=1
echo [SKULL] checking the Stalker: climbs like a Climber, seen only when it means to be...
goto :run

:target
set SKULL_TARGETTEST=1
echo [SKULL] checking who the horde goes for when it has a choice...
goto :run

:arena
set SKULL_ARENA=1
echo [SKULL] building the parkour test arena, then starting the server.
goto :run

:run
call .\gradlew.bat build --console=plain
if errorlevel 1 ( pause & exit /b 1 )
call .\gradlew.bat runServer --console=plain
pause
exit /b

:usage
if not "%~1"=="" echo [SKULL] unknown test: "%~1"
echo usage: test.bat ^<name^> [args...]
echo.
echo   breach    what zombies will and will not break through
echo   dragger   the Dragger's hook
echo   gpu       GPU flow-field pathfinding
echo   load      tick cost under a horde:  test.bat load [mobs] [sites]
echo   path      jumping and climbing routes
echo   pop       despawning, and no experience dropped
echo   self      variant stats
echo   stalker   the Stalker's climbing and cloaking
echo   target    who the horde goes for when it has a choice
echo   arena     starts a server with the parkour test arena
exit /b 1
