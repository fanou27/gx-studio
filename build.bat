@echo off
rem ===========================================================================
rem  GX Studio - build.bat (Windows) : compilation sans Maven
rem  (c) 2026 ALONSO Stephane [Fanou]
rem
rem  Equivalent Windows de build.sh : compile les sources Java et fabrique
rem  out\gxstudio.jar.
rem  Il faut :
rem    - un JDK 17 ou plus (pas seulement un JRE) : JAVA_HOME, sinon javac du PATH
rem    - le SDK JavaFX de Gluon (https://gluonhq.com/products/javafx/, version
rem      "SDK" pour Windows x64) : variable JAVAFX = son dossier lib, sinon il est
rem      cherche dans javafx-sdk-* a cote de ce fichier, dans le dossier de
rem      l'utilisateur, a la racine de C: et dans Program Files.
rem  Exemple : set JAVAFX=C:\javafx-sdk-21.0.5\lib
rem            build.bat
rem ===========================================================================
setlocal EnableExtensions
set "ICI=%~dp0"
cd /d "%ICI%"

call :trouver_jdk || goto erreur
call :trouver_javafx || goto erreur
call :verifier_fx || goto erreur
echo JDK    : %JBIN%
echo JavaFX : %JAVAFX%
call :versions

if exist out\classes rmdir /s /q out\classes
if not exist out mkdir out
mkdir out\classes
if exist out\sources.txt del out\sources.txt
rem liste des sources (chemins entre guillemets, avec des / : sans risque pour javac)
for /r "src\main\java" %%f in (*.java) do (
    set "F=%%f"
    setlocal EnableDelayedExpansion
    >>out\sources.txt echo "!F:\=/!"
    endlocal
)
echo Compilation...
"%JBIN%\javac.exe" -encoding UTF-8 --release 17 -d out\classes ^
  --module-path "%JAVAFX%" --add-modules javafx.controls,javafx.swing ^
  -cp "libs\richtextfx-fat.jar" @out\sources.txt
if errorlevel 1 goto erreur
xcopy "src\main\resources" "out\classes" /E /I /Y /Q >nul
if errorlevel 1 goto erreur
"%JBIN%\jar.exe" --create --file out\gxstudio.jar --main-class fr.gxstudio.Main -C out\classes .
if errorlevel 1 goto erreur
rmdir /s /q out\classes
del out\sources.txt
rem outils des jeux d'enquete (0.12.0) : GenJeu, GenSalles, GenEnigmes dans un jar (un JRE suffit pour les lancer)
set "A=templates\lib\aventure\outils"
if exist out\aventure rmdir /s /q out\aventure
mkdir out\aventure
"%JBIN%\javac.exe" -encoding UTF-8 --release 17 -d out\aventure "%A%\GenJeu.java" "%A%\GenSalles.java" "%A%\GenEnigmes.java"
if errorlevel 1 goto erreur
"%JBIN%\jar.exe" --create --file "%A%\gen-aventure.jar" -C out\aventure .
if errorlevel 1 goto erreur
rmdir /s /q out\aventure
echo OK : out\gxstudio.jar, %A%\gen-aventure.jar
endlocal
exit /b 0

:erreur
echo.
echo La compilation n'a pas abouti (voir les messages ci-dessus).
endlocal
pause
exit /b 1

rem ---------------------------------------------------------------------------
rem versions : avertit si JavaFX est plus recent que le JDK (ses classes ne
rem   seraient pas lisibles : "class file has wrong version")
:versions
set "JDKV="
set "FXVER="
for /f "tokens=2" %%v in ('""%JBIN%\javac.exe" -version 2^>^&1"') do set "JDKV=%%v"
for /f "tokens=2 delims==" %%v in ('findstr /b "javafx.version=" "%JAVAFX%\javafx.properties" 2^>nul') do set "FXVER=%%v"
echo Versions : JDK %JDKV%, JavaFX %FXVER%
for /f "delims=." %%a in ("%JDKV%") do set "JDKM=%%a"
for /f "delims=." %%a in ("%FXVER%") do set "FXM=%%a"
if not defined JDKM exit /b 0
if not defined FXM exit /b 0
if %FXM% GTR %JDKM% (
    echo ATTENTION : JavaFX %FXM% est plus recent que le JDK %JDKM%. Si la compilation
    echo echoue avec "class file has wrong version", prendre le SDK JavaFX 21
    echo ^(LTS, marche avec tout JDK 17 ou plus^) ou un JDK aussi recent que JavaFX.
)
exit /b 0

rem trouver_jdk : JBIN = dossier bin d'un JDK (javac.exe et jar.exe)
:trouver_jdk
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\javac.exe" (
    set "JBIN=%JAVA_HOME%\bin"
    exit /b 0
)
for /f "delims=" %%i in ('where javac 2^>nul') do (
    set "JBIN=%%~dpi"
    goto jdk_trouve
)
echo ERREUR : javac introuvable. Installer un JDK 17 ou plus (par exemple
echo Eclipse Temurin, https://adoptium.net), puis definir JAVA_HOME :
echo    set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21...
exit /b 1
:jdk_trouve
if "%JBIN:~-1%"=="\" set "JBIN=%JBIN:~0,-1%"
if exist "%JBIN%\jar.exe" exit /b 0
echo ERREUR : jar.exe introuvable a cote de %JBIN%\javac.exe : definir JAVA_HOME
echo (dossier du JDK, sans \bin).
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
