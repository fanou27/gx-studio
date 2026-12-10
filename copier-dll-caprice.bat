@echo off
rem ===========================================================================
rem  GX Studio - copier-dll-caprice.bat (Windows)
rem  (c) 2026 ALONSO Stephane [Fanou]
rem
rem  Recopie a cote de cap32.exe les DLL de MSYS2 dont il a besoin (SDL2,
rem  libpng, freetype...). Sans elles, Windows refuse de le lancer
rem  ("libpng16-16.dll est introuvable") et GX Studio voit Caprice32 se fermer.
rem
rem  Usage : copier-dll-caprice.bat [DOSSIER_DE_CAP32]
rem    (defaut : outils\caprice32 a cote de ce fichier ; MSYS2 dans C:\msys64
rem     ou dans la variable MSYS2_ROOT)
rem ===========================================================================
setlocal EnableExtensions
set "ICI=%~dp0"
set "CAPDIR=%~1"
if not defined CAPDIR set "CAPDIR=%ICI%outils\caprice32"
if not defined MSYS2_ROOT set "MSYS2_ROOT=C:\msys64"
set "MBIN=%MSYS2_ROOT%\mingw64\bin"

if not exist "%CAPDIR%\cap32.exe" (
    echo ERREUR : cap32.exe introuvable dans %CAPDIR%
    echo Indiquer son dossier : copier-dll-caprice.bat C:\chemin\vers\caprice32
    goto erreur
)
if not exist "%MBIN%\SDL2.dll" (
    echo ERREUR : %MBIN%\SDL2.dll introuvable : MSYS2 est-il dans %MSYS2_ROOT% ?
    echo Sinon :  set MSYS2_ROOT=D:\msys64  puis relancer ce fichier.
    goto erreur
)

echo Copie des DLL de %MBIN%
echo           vers %CAPDIR%
set "MANQUE="
for %%d in (SDL2.dll libbz2-1.dll libfreetype-6.dll libpng16-16.dll libstdc++-6.dll libwinpthread-1.dll zlib1.dll libglib-2.0-0.dll libgraphite2.dll libharfbuzz-0.dll libiconv-2.dll libintl-8.dll libpcre2-8-0.dll libbrotlidec.dll libbrotlicommon.dll libgcc_s_seh-1.dll) do (
    if exist "%MBIN%\%%d" (
        copy /y "%MBIN%\%%d" "%CAPDIR%\" >nul
        echo    %%d
    ) else (
        echo    %%d : absente de MSYS2
        set "MANQUE=1"
    )
)

echo.
echo Termine. Verification : double-cliquer sur
echo    %CAPDIR%\cap32.exe
echo Caprice32 doit s'ouvrir sans message "DLL introuvable".
if defined MANQUE echo Attention : certaines DLL manquent dans MSYS2 : relancer construire-outils.bat.
endlocal
pause
exit /b 0

:erreur
endlocal
pause
exit /b 1
