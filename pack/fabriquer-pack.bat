@echo off
rem GX Studio - fabrication du pack d'installation SANS les sources (Windows) - (c) 2026 ALONSO Stéphane [Fanou]
rem Option : --sans-compilation (garde out\gxstudio.jar)
chcp 65001 >nul
set "ARGS="
:args
if "%~1"=="" goto go
if /i "%~1"=="--sans-compilation" set "ARGS=%ARGS% -SansCompilation"
shift
goto args
:go
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0fabriquer-pack.ps1" %ARGS%
echo.
pause
