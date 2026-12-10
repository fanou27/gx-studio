@echo off
rem ===========================================================================
rem  GX Studio - reparer-sdcc.bat (Windows)
rem  (c) 2026 ALONSO Stephane [Fanou]
rem
rem  Corrige l'erreur de SDCC sous Windows :
rem     sdcpp.exe: fatal error: cannot execute 'cc1': CreateProcess: No such file
rem  Le preprocesseur de SDCC (sdcpp) cherche "cc1" (sans .exe) dans
rem  libexec\sdcc\ a cote de bin\, mais l'installateur ne le met que dans bin\
rem  (sous le nom cc1.exe, ou cc1 depuis SDCC 4.5 ; bug SDCC #3571). On le
rem  recopie la ou sdcpp le cherche, sous les deux noms.
rem  A lancer en administrateur si SDCC est dans "C:\Program Files"
rem  (clic droit > Executer en tant qu'administrateur).
rem
rem  Usage : reparer-sdcc.bat [DOSSIER_DE_SDCC]   (defaut : celui de sdcc.exe du PATH)
rem ===========================================================================
setlocal EnableExtensions
set "SD=%~1"
if defined SD goto sd_ok
for /f "delims=" %%i in ('where sdcc 2^>nul') do (
    set "SD=%%~dpi.."
    goto sd_ok
)
if exist "%ProgramFiles%\SDCC\bin\sdcc.exe" set "SD=%ProgramFiles%\SDCC"
if not defined SD (
    echo ERREUR : sdcc.exe introuvable dans le PATH. Indiquer son dossier :
    echo    reparer-sdcc.bat "C:\Program Files\SDCC"
    goto erreur
)
:sd_ok
for %%d in ("%SD%") do set "SD=%%~fd"
echo SDCC : %SD%
rem cc1 : "cc1.exe" ou "cc1" (sans extension, SDCC 4.5 et plus) dans bin\
set "CC1="
if exist "%SD%\bin\cc1.exe" set "CC1=%SD%\bin\cc1.exe"
if not defined CC1 if exist "%SD%\bin\cc1" set "CC1=%SD%\bin\cc1"
if not defined CC1 if exist "%SD%\libexec\sdcc\cc1" set "CC1=%SD%\libexec\sdcc\cc1"
if not defined CC1 (
    echo ERREUR : cc1 introuvable dans %SD%\bin : SDCC est-il installe en entier ?
    goto erreur
)
echo cc1  : %CC1%
if not exist "%SD%\libexec\sdcc" mkdir "%SD%\libexec\sdcc" 2>nul
if /i not "%CC1%"=="%SD%\libexec\sdcc\cc1" (
    copy /y "%CC1%" "%SD%\libexec\sdcc\cc1" >nul 2>nul
    if errorlevel 1 goto droits
)
copy /y "%CC1%" "%SD%\libexec\sdcc\cc1.exe" >nul 2>nul
if errorlevel 1 goto droits
if not exist "%SD%\bin\cc1.exe" (
    copy /y "%CC1%" "%SD%\bin\cc1.exe" >nul 2>nul
    if errorlevel 1 goto droits
)
echo OK : cc1 recopie dans %SD%\libexec\sdcc
echo Verification :
echo int main(void){return 0;} > "%TEMP%\gx_test_sdcc.c"
"%SD%\bin\sdcc.exe" -mz80 -c "%TEMP%\gx_test_sdcc.c" -o "%TEMP%\gx_test_sdcc.rel"
if errorlevel 1 goto erreur
echo SDCC fonctionne.
del "%TEMP%\gx_test_sdcc.*" 2>nul
endlocal
pause
exit /b 0

:droits
echo ERREUR : ecriture impossible dans %SD%\libexec\sdcc.
echo Relancer ce fichier en administrateur (clic droit ^> Executer en tant
echo qu'administrateur).
:erreur
endlocal
pause
exit /b 1
