@echo off
rem =====================================================================================
rem  GX Studio - installation à partir du pack (jar, SANS sources) - Windows 10 et 11
rem  (c) 2026 ALONSO Stéphane [Fanou]
rem
rem  Ce que fait ce script :
rem   1. vérifie Java (17 ou plus) et propose d'installer Eclipse Temurin 21 s'il manque ;
rem   2. copie GX Studio dans %USERPROFILE%\GXStudio (C:\GXStudio si votre nom de compte
rem      contient un espace) ; vos exemples modifiés sont conservés ;
rem   3. installe JavaFX 21 (SDK de Gluon) dans GXStudio\javafx : les versions 24 et plus
rem      sont incompatibles avec l'éditeur de code ;
rem   4. installe rasm (l'assembleur, fourni compilé) dans GXStudio\outils\rasm ;
rem      l'émulateur est intégré au studio depuis la 0.8 : plus de Caprice32 ni de MSYS2 ;
rem   5. crée le lanceur et un raccourci sur le Bureau, puis démarre GX Studio.
rem  Tout est installé pour vous seul, sans droits administrateur.
rem
rem  Utilisation : double-clic sur installer.bat, ou dans une invite de commandes :
rem    installer.bat [--oui] [--dossier CHEMIN] [--sans-outils] [--sans-lancement] [--desinstaller]
rem  Une connexion Internet est nécessaire la première fois.
rem =====================================================================================
setlocal EnableExtensions EnableDelayedExpansion
chcp 65001 >nul

set "JAVA_MIN=17"
set "JAVA_DL=21"
set "FX_VERSION=21.0.5"
set "ICI=%~dp0"
if "%ICI:~-1%"=="\" set "ICI=%ICI:~0,-1%"
set "VERSION="
if exist "%ICI%\VERSION" set /p VERSION=<"%ICI%\VERSION"
set "DEST="
set "OUI=0"
set "LANCER=1"
set "OUTILS=1"
set "DESINSTALLER=0"
set "PS=powershell -NoProfile -ExecutionPolicy Bypass -Command"
rem Java et JavaFX x64 : JavaFX 21 n'existe pas pour Windows ARM, qui exécute le x64
set "ARCH=x64"

:arguments
if "%~1"=="" goto fin_arguments
if /i "%~1"=="--oui" set "OUI=1"
if /i "%~1"=="-y" set "OUI=1"
if /i "%~1"=="--sans-lancement" set "LANCER=0"
if /i "%~1"=="--sans-outils" set "OUTILS=0"
if /i "%~1"=="--desinstaller" set "DESINSTALLER=1"
if /i "%~1"=="--dossier" (
    set "DEST=%~f2"
    shift
)
shift
goto arguments
:fin_arguments

rem dossier par défaut : sans espace (règle des versions qui compilaient Caprice32 avec MSYS2),
rem gardée pour qu'une mise à jour retrouve le même dossier
if defined DEST goto dest_ok
set "DEST=%USERPROFILE%\GXStudio"
if not "%USERPROFILE: =%"=="%USERPROFILE%" set "DEST=C:\GXStudio"
:dest_ok
if "%DEST:~-1%"=="\" set "DEST=%DEST:~0,-1%"

echo.
echo GX Studio %VERSION% - installation (pack sans sources)   [Windows %PROCESSOR_ARCHITECTURE%]
if not defined VERSION goto pack_incomplet
if not exist "%ICI%\studio\out\gxstudio.jar" goto pack_incomplet
goto pack_ok
:pack_incomplet
set "ERREUR=pack incomplet : lancez ce script depuis le dossier du pack (celui qui contient studio et VERSION)"
goto stop
:pack_ok

if "%DESINSTALLER%"=="0" goto installation
echo.
echo == Désinstallation de GX Studio ==
if exist "%DEST%\out\gxstudio.jar" goto desinstaller_ok
set "ERREUR=GX Studio n'est pas installé dans %DEST% (autre dossier : --dossier CHEMIN)"
goto stop
:desinstaller_ok
echo   [INFO]    tout le dossier %DEST% est supprimé : Java, JavaFX, rasm et Caprice32 qu'il contient ;
echo   [INFO]    vos projets rangés AILLEURS et vos réglages (%USERPROFILE%\.gxstudio) sont conservés.
set "QUESTION=Supprimer %DEST% et le raccourci du Bureau ?"
call :demander
if errorlevel 1 exit /b 0
cd /d "%USERPROFILE%"
rd /s /q "%DEST%"
%PS% "Remove-Item -Force -ErrorAction SilentlyContinue ([Environment]::GetFolderPath('Desktop') + '\GX Studio.lnk')" >nul 2>nul
%PS% "Remove-Item -Force -ErrorAction SilentlyContinue ([Environment]::GetFolderPath('Desktop') + '\GX Studio - Emulateur.lnk')" >nul 2>nul
echo   [OK]      GX Studio désinstallé
if "%OUI%"=="0" pause
exit /b 0

:installation
rem ------------------------------------------------------------------ 1. Java
echo.
echo == 1. Java (%JAVA_MIN% ou plus) ==
rem un Java installé précédemment par ce script est réutilisé
if exist "%DEST%\java\bin\javaw.exe" set "PATH=%DEST%\java\bin;%PATH%"
set "JAVA_OK=0"
set "JV="
for /f "tokens=3" %%v in ('java -version 2^>^&1 ^| findstr /i /c:" version "') do if not defined JV set "JV=%%~v"
if not defined JV (
    echo   [MANQUE]  Java ^(%JAVA_MIN% ou plus^) introuvable
    goto java_installer
)
set "JMAJ="
for /f "tokens=1,2 delims=.-+_" %%a in ("!JV!") do (
    set "JMAJ=%%a"
    if "%%a"=="1" set "JMAJ=%%b"
)
where javaw >nul 2>nul
if errorlevel 1 goto java_sans_javaw
if !JMAJ! GEQ %JAVA_MIN% goto java_bon
echo   [MANQUE]  Java !JV! trouvé, mais GX Studio demande Java %JAVA_MIN% ou plus
goto java_installer
:java_sans_javaw
echo   [MANQUE]  Java !JV! trouvé, mais sans javaw.exe
goto java_installer
:java_bon
echo   [OK]      Java !JV!
goto java_fin

:java_installer
echo   [INFO]    vous pouvez aussi annuler, installer Java vous-même (adoptium.net), puis relancer ce script
set "QUESTION=Télécharger et installer Eclipse Temurin %JAVA_DL% (environ 50 Mo) dans %DEST%\java ?"
call :demander
if errorlevel 1 (
    set "ERREUR=GX Studio ne peut pas fonctionner sans Java %JAVA_MIN%."
    goto stop
)
if not exist "%DEST%\" mkdir "%DEST%"
if not exist "%DEST%\" (
    set "ERREUR=impossible de créer %DEST%"
    goto stop
)
set "URL=https://api.adoptium.net/v3/binary/latest/%JAVA_DL%/ga/windows/%ARCH%/jre/hotspot/normal/eclipse"
set "ARCHIVE=%DEST%\java-%JAVA_DL%.zip"
echo   Téléchargement : !URL!
call :telecharger "!URL!" "!ARCHIVE!"
if not errorlevel 1 goto java_telecharge
echo   [INFO]    serveur Adoptium indisponible : essai par GitHub (dépôt officiel adoptium/temurin%JAVA_DL%-binaries)
call :java_github "!ARCHIVE!"
if not errorlevel 1 goto java_telecharge
set "ERREUR=téléchargement de Java impossible. Installez Temurin %JAVA_DL% vous-même (https://adoptium.net/temurin/releases/?version=%JAVA_DL%) puis relancez ce script"
goto stop
:java_telecharge
if exist "%DEST%\java\" rd /s /q "%DEST%\java"
if exist "%DEST%\java.tmp\" rd /s /q "%DEST%\java.tmp"
mkdir "%DEST%\java.tmp"
call :extraire "!ARCHIVE!" "%DEST%\java.tmp"
if errorlevel 1 (
    set "ERREUR=archive de Java illisible"
    goto stop
)
del /q "!ARCHIVE!"
for /d %%d in ("%DEST%\java.tmp\*") do if not exist "%DEST%\java\" move "%%d" "%DEST%\java" >nul
rd /s /q "%DEST%\java.tmp"
if not exist "%DEST%\java\bin\javaw.exe" (
    set "ERREUR=Java installé introuvable dans %DEST%\java"
    goto stop
)
set "PATH=%DEST%\java\bin;%PATH%"
echo   [OK]      Java %JAVA_DL% installé : %DEST%\java
:java_fin
rem JHOME : dossier du Java retenu (pour le lanceur), si javaw.exe y est bien
set "JHOME="
for /f "delims=" %%i in ('where javaw 2^>nul') do if not defined JHOME set "JHOME=%%~dpi.."
if defined JHOME for %%p in ("!JHOME!") do set "JHOME=%%~fp"
if defined JHOME if not exist "!JHOME!\bin\javaw.exe" set "JHOME="

rem ------------------------------------------------------------------ 2. GX Studio
echo.
echo == 2. GX Studio %VERSION% dans %DEST% ==
set "ANCIEN=0"
if exist "%DEST%\out\gxstudio.jar" set "ANCIEN=1"
if "%ANCIEN%"=="1" echo   [INFO]    GX Studio déjà installé : mise à jour ^(java, javafx et vos exemples sont gardés ; rasm est remplacé^)
if not exist "%DEST%\" mkdir "%DEST%"
copy /y "%ICI%\studio\*.*" "%DEST%\" >nul
if errorlevel 1 (
    set "ERREUR=copie dans %DEST% impossible"
    goto stop
)
set "ECHEC="
rem dossiers du studio : remplacés à l'identique (/MIR) ; exemples : seuls les fichiers absents sont copiés
for /d %%d in ("%ICI%\studio\*") do if /i not "%%~nxd"=="exemples" if /i not "%%~nxd"=="outils" (
    robocopy "%%d" "%DEST%\%%~nxd" /MIR /NFL /NDL /NJH /NJS /NP >nul
    if errorlevel 8 set "ECHEC=%%~nxd"
)
robocopy "%ICI%\studio\exemples" "%DEST%\exemples" /E /XC /XN /XO /NFL /NDL /NJH /NJS /NP >nul
if errorlevel 8 set "ECHEC=exemples"
rem outils : seulement rasm (un ancien Caprice32 dans outils\caprice32 n'est pas touché)
robocopy "%ICI%\studio\outils\rasm" "%DEST%\outils\rasm" /MIR /NFL /NDL /NJH /NJS /NP >nul
if errorlevel 8 set "ECHEC=outils\rasm"
rem manette.exe : lit les manettes USB pour l'émulateur intégré
if exist "%ICI%\studio\outils\manette" robocopy "%ICI%\studio\outils\manette" "%DEST%\outils\manette" /MIR /NFL /NDL /NJH /NJS /NP >nul
if errorlevel 8 set "ECHEC=outils\manette"
if defined ECHEC (
    set "ERREUR=copie de !ECHEC! dans %DEST% impossible"
    goto stop
)
echo   [OK]      studio copié ^(documentation dans %DEST%\doc^)

rem ------------------------------------------------------------------ 3. JavaFX
echo.
echo == 3. JavaFX %FX_VERSION% (interface graphique) ==
set "FXLIB=%DEST%\javafx\lib"
if not exist "%FXLIB%\javafx.controls.jar" goto fx_installer
findstr /b /c:"javafx.version=%FX_VERSION%" "%FXLIB%\javafx.properties" >nul 2>nul
if errorlevel 1 goto fx_installer
echo   [OK]      JavaFX %FX_VERSION% déjà installé ^(%FXLIB%^)
goto fx_fin
:fx_installer
set "QUESTION=Télécharger JavaFX %FX_VERSION% (environ 50 Mo) dans %DEST%\javafx ?"
call :demander
if errorlevel 1 (
    set "ERREUR=GX Studio ne peut pas fonctionner sans JavaFX (les versions 24 et plus sont incompatibles avec son éditeur de code)."
    goto stop
)
if exist "%DEST%\javafx\" rd /s /q "%DEST%\javafx"
if exist "%DEST%\javafx.tmp\" rd /s /q "%DEST%\javafx.tmp"
mkdir "%DEST%\javafx.tmp"
set "URL=https://download2.gluonhq.com/openjfx/%FX_VERSION%/openjfx-%FX_VERSION%_windows-x64_bin-sdk.zip"
set "ARCHIVE=%DEST%\javafx.tmp\javafx.zip"
echo   Téléchargement : !URL!
call :telecharger "!URL!" "!ARCHIVE!"
if errorlevel 1 goto fx_maven
rem empreinte SHA-256 publiée par Gluon, si elle est disponible
call :telecharger "!URL!.sha256" "!ARCHIVE!.sha256"
if errorlevel 1 goto fx_extraire
%PS% "$a=(Get-Content -Raw '!ARCHIVE!.sha256').Trim().Split(' ')[0].ToLower(); $c=(Get-FileHash -Algorithm SHA256 '!ARCHIVE!').Hash.ToLower(); if ($a -eq $c) { exit 0 } else { exit 1 }"
if errorlevel 1 (
    set "ERREUR=l'archive de JavaFX est abîmée (empreinte SHA-256 différente)"
    goto stop
)
echo   [OK]      empreinte SHA-256 de JavaFX vérifiée
:fx_extraire
call :extraire "!ARCHIVE!" "%DEST%\javafx.tmp"
if errorlevel 1 goto fx_maven
if not exist "%DEST%\javafx.tmp\javafx-sdk-%FX_VERSION%\lib\javafx.controls.jar" goto fx_maven
move "%DEST%\javafx.tmp\javafx-sdk-%FX_VERSION%" "%DEST%\javafx" >nul
goto fx_verifier
:fx_maven
rem secours : les modules JavaFX publiés sur Maven Central, natives comprises
echo   [INFO]    Gluon indisponible : JavaFX pris sur Maven Central ^(repo1.maven.org^)
if not exist "%FXLIB%\" mkdir "%FXLIB%"
for %%m in (base graphics controls swing) do (
    call :telecharger "https://repo1.maven.org/maven2/org/openjfx/javafx-%%m/%FX_VERSION%/javafx-%%m-%FX_VERSION%-win.jar" "%FXLIB%\javafx.%%m.jar"
    if errorlevel 1 set "ECHEC=%%m"
)
if defined ECHEC (
    set "ERREUR=téléchargement de JavaFX impossible (connexion Internet ? proxy ?)"
    goto stop
)
> "%FXLIB%\javafx.properties" echo javafx.version=%FX_VERSION%
:fx_verifier
if exist "%DEST%\javafx.tmp\" rd /s /q "%DEST%\javafx.tmp"
if not exist "%FXLIB%\javafx.controls.jar" (
    set "ERREUR=JavaFX installé introuvable dans %FXLIB%"
    goto stop
)
echo   [OK]      JavaFX %FX_VERSION% installé : %FXLIB%
:fx_fin

rem ------------------------------------------------------------------ 4. rasm
echo.
echo == 4. rasm (assembleur) ==
if not exist "%DEST%\outils\rasm\rasm.exe" goto rasm_absent
rem rasm -v rend le code 7 : on cherche sa banniere "RASM v..." au lieu du code de retour
"%DEST%\outils\rasm\rasm.exe" -v 2>&1 | find "RASM" >nul
if errorlevel 1 goto rasm_absent
echo   [OK]      rasm fourni par le pack : %DEST%\outils\rasm\rasm.exe
goto rasm_fin
:rasm_absent
echo   [INFO]    rasm.exe absent ou ne démarre pas : GX Studio s'ouvre quand même, sans pouvoir assembler
echo   [INFO]    les jeux. Solution : %DEST%\construire-outils.bat ^(compile rasm avec MSYS2^)
:rasm_fin
if exist "%DEST%\outils\caprice32\cap32.exe" echo   [INFO]    Caprice32 d'une version précédente gardé dans %DEST%\outils\caprice32 : il ne sert plus ^(émulateur intégré^), sauf pour comparer ; vous pouvez supprimer ce dossier.

rem ------------------------------------------------------------------ 5. lanceur et raccourci
echo.
echo == 5. Lanceur et raccourci ==
set "LANCEUR=%DEST%\lancer-gxstudio.bat"
> "!LANCEUR!" (
    echo @echo off
    echo rem GX Studio %VERSION% - lanceur créé par installer.bat ^(pack^) - ^(c^) 2026 ALONSO Stéphane [Fanou]
    echo rem Java, puis le JavaFX %FX_VERSION% de ce dossier ; gxstudio.bat fait le reste ^(interface, -c, new^|build^|run ...^)
    echo setlocal
    if /i "!JHOME!"=="%DEST%\java" echo set "JAVA_HOME=%%~dp0java"
    if /i not "!JHOME!"=="%DEST%\java" if defined JHOME echo set "JAVA_HOME=!JHOME!"
    echo set "JAVAFX=%%~dp0javafx\lib"
    echo call "%%~dp0gxstudio.bat" %%*
)
echo   [OK]      lanceur : !LANCEUR!   ^(lancer-gxstudio.bat -c garde la console : erreurs de démarrage^)
%PS% "$s=(New-Object -ComObject WScript.Shell).CreateShortcut([Environment]::GetFolderPath('Desktop') + '\GX Studio.lnk'); $s.TargetPath='!LANCEUR!'; $s.WorkingDirectory='%DEST%'; $s.WindowStyle=7; if (Test-Path '%DEST%\gxstudio.ico') { $s.IconLocation='%DEST%\gxstudio.ico' }; $s.Description='GX Studio %VERSION%'; $s.Save()" >nul 2>nul
if not errorlevel 1 echo   [OK]      raccourci « GX Studio » créé sur le Bureau
%PS% "$s=(New-Object -ComObject WScript.Shell).CreateShortcut([Environment]::GetFolderPath('Desktop') + '\GX Studio - Emulateur.lnk'); $s.TargetPath='!LANCEUR!'; $s.Arguments='emu'; $s.WorkingDirectory='%DEST%'; $s.WindowStyle=7; if (Test-Path '%DEST%\gxstudio.ico') { $s.IconLocation='%DEST%\gxstudio.ico' }; $s.Description='Emulateur CPC / CPC+ / GX4000 de GX Studio'; $s.Save()" >nul 2>nul
if not errorlevel 1 echo   [OK]      raccourci « GX Studio - Emulateur » créé sur le Bureau ^(on peut y déposer un .dsk ou un .cpr^)

rem ------------------------------------------------------------------ fin
echo.
echo == Installation terminée ==
echo   Dossier         : %DEST%
echo   Pour commencer  : doc\Installation_rapide_GXStudio.pdf, puis Fichier ^> Ouvrir un projet ^> exemples\CasseBrique, F5
echo   Premier jeu     : doc\Tutoriel_casse_brique_GX.pdf
echo   Facultatif      : SDCC ^(projets en C^) puis reparer-sdcc.bat en administrateur ; ffmpeg ^(import MP3^)
echo   Relancer        : raccourci GX Studio du Bureau
if "%LANCER%"=="0" goto fin
echo   Lancement de GX Studio...
call "!LANCEUR!"
:fin
echo.
if "%OUI%%LANCER%"=="00" pause
endlocal
exit /b 0

rem ================================================================== sous-programmes

:demander
rem Pose %QUESTION% ; errorlevel 0 = oui (Entrée = oui), 1 = non.
if "%OUI%"=="1" (
    echo   !QUESTION! [O/n] o ^(--oui^)
    exit /b 0
)
set "REPONSE="
set /p "REPONSE=  !QUESTION! [O/n] "
if not defined REPONSE exit /b 0
if /i "!REPONSE!"=="o" exit /b 0
if /i "!REPONSE!"=="oui" exit /b 0
if /i "!REPONSE!"=="y" exit /b 0
if /i "!REPONSE!"=="yes" exit /b 0
exit /b 1

:telecharger
rem %1 = adresse, %2 = fichier ; 4 essais (les serveurs répondent parfois 502/503/504) ; PowerShell suit les redirections
%PS% "$ProgressPreference='SilentlyContinue'; [Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; for ($i=1; $i -le 4; $i++) { try { Invoke-WebRequest -UseBasicParsing -Uri '%~1' -OutFile '%~2'; exit 0 } catch { Write-Host ('  essai ' + $i + '/4 : ' + $_.Exception.Message); if ($i -lt 4) { Start-Sleep -Seconds (5*$i) } } }; exit 1"
exit /b %ERRORLEVEL%

:java_github
rem secours si api.adoptium.net ne répond pas : Java du dépôt GitHub officiel d'Adoptium ; %1 = fichier
rem l'adresse GitHub contient %%2B : elle reste dans PowerShell, sans repasser par cmd
%PS% "$ProgressPreference='SilentlyContinue'; [Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; try { $r=Invoke-RestMethod -UseBasicParsing -Uri 'https://api.github.com/repos/adoptium/temurin%JAVA_DL%-binaries/releases/latest' } catch { Write-Host ('  ' + $_.Exception.Message); exit 1 }; $a=$r.assets | Where-Object { $_.name -match '^OpenJDK%JAVA_DL%U-jre_%ARCH%_windows_hotspot_.*\.zip$' } | Select-Object -First 1; if ($null -eq $a) { Write-Host '  Java absent du depot GitHub'; exit 1 }; Write-Host ('  GitHub : ' + $a.browser_download_url); for ($i=1; $i -le 4; $i++) { try { Invoke-WebRequest -UseBasicParsing -Uri $a.browser_download_url -OutFile '%~1'; exit 0 } catch { Write-Host ('  essai ' + $i + '/4 : ' + $_.Exception.Message); if ($i -lt 4) { Start-Sleep -Seconds (5*$i) } } }; exit 1"
exit /b %ERRORLEVEL%

:extraire
rem %1 = archive zip, %2 = dossier ; tar (Windows 10 1803 et plus) est bien plus rapide qu'Expand-Archive
where tar >nul 2>nul
if not errorlevel 1 (
    tar -xf "%~1" -C "%~2"
    if not errorlevel 1 exit /b 0
)
%PS% "try { Expand-Archive -Force -Path '%~1' -DestinationPath '%~2'; exit 0 } catch { exit 1 }"
exit /b %ERRORLEVEL%

:stop
echo.
echo ERREUR : !ERREUR!
echo Installation interrompue.
echo.
if "%OUI%"=="0" pause
endlocal
exit /b 1
