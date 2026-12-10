@echo off
rem ===========================================================================
rem  GX Studio - gxstudio.bat (Windows) : equivalent de gxstudio.sh
rem  (c) 2026 ALONSO Stephane [Fanou]
rem
rem  gxstudio.bat                       l'interface
rem  gxstudio.bat -c                    l'interface, en gardant la console (erreurs
rem                                     de demarrage ; aussi dans
rem                                     %USERPROFILE%\.gxstudio\erreur.log)
rem  gxstudio.bat new|build|run ...     les commandes (comme gxstudio.sh)
rem  gxstudio.bat emu [fichier]         l'emulateur seul (sans console)
rem
rem  Il faut Java 17 ou plus (JAVA_HOME, sinon java du PATH) et le SDK JavaFX de
rem  Gluon : variable JAVAFX = son dossier lib, sinon il est cherche comme dans
rem  build.bat (javafx-sdk-* a cote de ce fichier, dossier de l'utilisateur,
rem  C:\, Program Files). out\gxstudio.jar est fabrique par build.bat.
rem ===========================================================================
setlocal EnableExtensions
set "ICI=%~dp0"
set "D=%ICI:~0,-1%"
if not defined GXSTUDIO_HOME set "GXSTUDIO_HOME=%D%"

if not exist "%D%\out\gxstudio.jar" (
    echo out\gxstudio.jar n'existe pas : lancer d'abord build.bat
    goto erreur
)
call :trouver_java || goto erreur
call :trouver_javafx || goto erreur
call :verifier_fx || goto erreur

set "CP=%D%\out\gxstudio.jar;%D%\libs\richtextfx-fat.jar"
set "MODS=--module-path "%JAVAFX%" --add-modules javafx.controls,javafx.swing"

if /i "%~1"=="-c" (
    rem interface avec la console : pour voir les erreurs de demarrage
    "%JBIN%\java.exe" %MODS% -cp "%CP%" fr.gxstudio.Main
    pause
    endlocal
    exit /b 0
)
if "%~1"=="" (
    rem interface : javaw, sans garder la fenetre de commandes ouverte
    start "GX Studio" "%JBIN%\javaw.exe" %MODS% -cp "%CP%" fr.gxstudio.Main
    endlocal
    exit /b 0
)
if /i "%~1"=="emu" (
    rem emulateur seul : javaw, sans fenetre de commandes
    start "GX Studio - emulateur" "%JBIN%\javaw.exe" %MODS% -cp "%CP%" fr.gxstudio.Main %*
    endlocal
    exit /b 0
)
"%JBIN%\java.exe" %MODS% -cp "%CP%" fr.gxstudio.Main %*
set "CODE=%ERRORLEVEL%"
endlocal & exit /b %CODE%

:erreur
endlocal
pause
exit /b 1

rem ---------------------------------------------------------------------------
rem trouver_java : JBIN = dossier de java.exe et javaw.exe
:trouver_java
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\javaw.exe" (
    set "JBIN=%JAVA_HOME%\bin"
    exit /b 0
)
for /f "delims=" %%i in ('where java 2^>nul') do (
    set "JBIN=%%~dpi"
    goto java_trouve
)
echo ERREUR : java introuvable. Installer Java 17 ou plus (par exemple Eclipse
echo Temurin, https://adoptium.net) ou definir JAVA_HOME.
exit /b 1
:java_trouve
if "%JBIN:~-1%"=="\" set "JBIN=%JBIN:~0,-1%"
if exist "%JBIN%\javaw.exe" exit /b 0
echo ERREUR : javaw.exe introuvable a cote de %JBIN%\java.exe : definir JAVA_HOME.
exit /b 1

rem verifier_fx : JavaFX 24 et plus rend "final" une methode que redefinit
rem   RichTextFX (l'editeur de code) : GX Studio s'arreterait au demarrage
rem   ("overrides final method ... getUnderlineShape"). JavaFX 21 (LTS) est
rem   la version testee. GX_JAVAFX_OK=1 passe outre.
:verifier_fx
set "FXVER="
for /f "tokens=2 delims==" %%v in ('findstr /b "javafx.version=" "%JAVAFX%\javafx.properties" 2^>nul') do set "FXVER=%%v"
if not defined FXVER exit /b 0
for /f "delims=." %%a in ("%FXVER%") do set "FXM=%%a"
if defined GX_JAVAFX_OK exit /b 0
if %FXM% LEQ 23 exit /b 0
echo ERREUR : JavaFX %FXVER% (%JAVAFX%) est trop recent pour l'editeur de code
echo de GX Studio (RichTextFX) : le studio s'arreterait au demarrage.
echo Telecharger le SDK JavaFX 21 (LTS) sur https://gluonhq.com/products/javafx/
echo (Windows, x64, type "SDK"), le decompresser par exemple dans C:\ puis :
echo    set JAVAFX=C:\javafx-sdk-21.0.5\lib
echo (ou corriger la variable JAVAFX dans les parametres de Windows ;
echo  les deux versions de JavaFX peuvent rester installees).
exit /b 1

rem trouver_javafx : JAVAFX = dossier lib du SDK JavaFX (celui qui contient
rem   javafx.controls.jar). Une variable JAVAFX qui vise a cote (dossier du SDK
rem   au lieu de son lib, SDK decompresse dans un dossier en trop) est corrigee.
:trouver_javafx
set "FXV="
if not defined JAVAFX goto fx_cherche
if exist "%JAVAFX%\javafx.controls.jar" exit /b 0
set "FXV=%JAVAFX%"
if "%FXV:~-1%"=="\" set "FXV=%FXV:~0,-1%"
for %%p in ("%FXV%\..") do set "FXP=%%~fp"
for %%c in ("%FXV%\lib" "%FXP%\lib") do (
    if exist "%%~c\javafx.controls.jar" (
        set "JAVAFX=%%~c"
        goto fx_corrige
    )
)
for %%b in ("%FXV%" "%FXP%") do (
    for /d %%d in ("%%~b\javafx-sdk*" "%%~b\openjfx*") do (
        if exist "%%~d\lib\javafx.controls.jar" (
            set "JAVAFX=%%~d\lib"
            goto fx_corrige
        )
    )
)
if exist "%FXV%\javafx.controls.jmod" goto fx_jmods
if exist "%FXP%\javafx.controls.jmod" goto fx_jmods
echo Remarque : la variable JAVAFX vise %FXV%,
echo    qui ne contient pas JavaFX : recherche du SDK ailleurs.
set "JAVAFX="
goto fx_cherche
:fx_jmods
echo ERREUR : ce dossier contient des fichiers .jmod : c'est le paquet "jmods" de
echo JavaFX, pas le SDK. Telecharger sur https://gluonhq.com/products/javafx/ le
echo type "SDK" (Windows, x64), le decompresser, et viser son dossier lib.
exit /b 1
:fx_corrige
echo Remarque : JAVAFX vise %FXV%, mais javafx.controls.jar est dans
echo    %JAVAFX%
echo (corrigez la variable JAVAFX dans les parametres de Windows).
exit /b 0
:javafx_trouve_msg
echo Remarque : SDK JavaFX trouve dans %JAVAFX%
echo (corrigez la variable JAVAFX dans les parametres de Windows).
exit /b 0
:fx_cherche
if exist "%ICI%javafx\lib\javafx.controls.jar" (
    set "JAVAFX=%ICI%javafx\lib"
    exit /b 0
)
rem JavaFX 21 d'abord (version testee), puis 17, puis les autres
for %%v in ("-21" "-17" "") do (
for %%b in ("%ICI%." "%USERPROFILE%" "%USERPROFILE%\Downloads" "C:" "%ProgramFiles%" "%ProgramFiles%\Java") do (
    for /d %%d in ("%%~b\javafx-sdk%%~v*") do (
        if exist "%%~d\lib\javafx.controls.jar" (
            set "JAVAFX=%%~d\lib"
            goto javafx_trouve
        )
        for /d %%e in ("%%~d\javafx-sdk*") do (
            if exist "%%~e\lib\javafx.controls.jar" (
                set "JAVAFX=%%~e\lib"
                goto javafx_trouve
            )
        )
    )
)
)
echo ERREUR : SDK JavaFX introuvable. Le telecharger (Gluon, "SDK" Windows x64),
echo le decompresser par exemple dans C:\ puis :  set JAVAFX=C:\javafx-sdk-21.0.5\lib
exit /b 1
:javafx_trouve
if defined FXV goto javafx_trouve_msg
exit /b 0
