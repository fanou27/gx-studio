#!/usr/bin/env bash
# =====================================================================================
#  GX Studio - installation à partir du pack (jar, SANS sources) - Linux
#  (c) 2026 ALONSO Stéphane [Fanou]
#
#  Ce que fait ce script :
#   1. vérifie Java (17 ou plus) et propose d'installer Eclipse Temurin 21 s'il manque ;
#   2. copie GX Studio dans ~/gxstudio (vos exemples modifiés sont conservés) ;
#   3. installe JavaFX 21 (SDK de Gluon) dans ~/gxstudio/javafx : les versions 24 et plus
#      sont incompatibles avec l'éditeur de code ;
#   4. vérifie rasm (l'assembleur, fourni compilé pour Linux x86_64 dans ~/gxstudio/outils/rasm) ;
#      sur une autre machine (ARM...), le compile (construire-outils.sh -d : git et gcc,
#      mot de passe administrateur). L'émulateur est intégré au studio depuis la 0.8 :
#      plus de Caprice32 à compiler ;
#   5. crée le lanceur et le raccourci du menu, puis démarre GX Studio.
#  Tout est installé pour vous seul, sans droits administrateur.
#
#  Utilisation :   sh ./installer.sh                   (questions posées à chaque étape)
#                  sh ./installer.sh --oui             (répond « oui » à tout)
#                  sh ./installer.sh --dossier=CHEMIN  (ailleurs que ~/gxstudio)
#                  sh ./installer.sh --sans-outils     (sans compiler rasm s'il ne tourne pas tel quel)
#                  sh ./installer.sh --sans-lancement
#                  sh ./installer.sh --desinstaller
#  Une connexion Internet est nécessaire la première fois.
# =====================================================================================

# lancé par « sh ./installer.sh » (dash sous Ubuntu/Debian) : on repasse sous bash
if [ -z "${BASH_VERSION:-}" ]; then exec bash "$0" "$@"; fi

set -u

JAVA_MIN=17                 # GX Studio est compilé pour Java 17
JAVA_DL=21                  # version de Temurin installée si Java manque
FX_VERSION=21.0.5           # JavaFX testé avec l'éditeur de code (RichTextFX)
ICI="$(cd "$(dirname "$0")" && pwd)"
VERSION="$(cat "$ICI/VERSION" 2>/dev/null | tr -d '[:space:]')"
DEST="$HOME/gxstudio"
OUI=0
LANCER=1
OUTILS=1
DESINSTALLER=0

for a in "$@"; do
    case "$a" in
        -y|--oui|--yes) OUI=1 ;;
        --sans-lancement) LANCER=0 ;;
        --sans-outils) OUTILS=0 ;;
        --desinstaller) DESINSTALLER=1 ;;
        --dossier=*) DEST="${a#--dossier=}" ;;
        -h|--aide|--help) sed -n '2,24p' "$0"; exit 0 ;;
        *) echo "Option inconnue : $a (voir --aide)"; exit 1 ;;
    esac
done
case "$DEST" in "~"/*) DEST="$HOME/${DEST#\~/}" ;; /*) ;; *) DEST="$PWD/$DEST" ;; esac

# ------------------------------------------------------------------ affichage
if [ -t 1 ]; then V=$'\e[32m'; R=$'\e[31m'; J=$'\e[33m'; B=$'\e[1m'; N=$'\e[0m'; else V=; R=; J=; B=; N=; fi
ok()    { echo "  ${V}[OK]${N}      $*"; }
manque(){ echo "  ${R}[MANQUE]${N}  $*"; }
info()  { echo "  ${J}[INFO]${N}    $*"; }
titre() { echo; echo "${B}== $* ==${N}"; }
stop()  { echo; echo "${R}ERREUR :${N} $*"; echo "Installation interrompue."; exit 1; }

# demander "question" : renvoie 0 pour oui (Entrée = oui)
demander() {
    if [ "$OUI" = 1 ]; then echo "  $1 [O/n] o (--oui)"; return 0; fi
    local r
    read -r -p "  $1 [O/n] " r || return 1
    case "$r" in ""|o|O|oui|Oui|OUI|y|Y|yes) return 0 ;; *) return 1 ;; esac
}

telecharger() {   # telecharger URL FICHIER : 4 essais (les serveurs répondent parfois 502/503/504)
    local i
    for i in 1 2 3 4; do
        if command -v curl >/dev/null 2>&1; then curl -fL --progress-bar -o "$2" "$1" && return 0
        elif command -v wget >/dev/null 2>&1; then wget -q --show-progress -O "$2" "$1" && return 0
        else stop "ni curl ni wget n'est installé : impossible de télécharger $1"; fi
        if [ "$i" -lt 4 ]; then info "échec du téléchargement (essai $i/4), nouvel essai dans $((5 * i)) s"; sleep $((5 * i)); fi
    done
    rm -f "$2"
    return 1
}

# url_java_github : adresse de Temurin dans le dépôt GitHub officiel d'Adoptium (secours si api.adoptium.net ne répond pas)
url_java_github() {
    local api="https://api.github.com/repos/adoptium/temurin${JAVA_DL}-binaries/releases/latest" json
    if command -v curl >/dev/null 2>&1; then json=$(curl -fsSL "$api") || return 1
    else json=$(wget -qO- "$api") || return 1; fi
    printf '%s\n' "$json" | grep -o '"browser_download_url": *"[^"]*"' | sed 's/.*"\(https[^"]*\)"$/\1/' \
        | grep -E "/OpenJDK${JAVA_DL}U-jre_${ARCH}_linux_hotspot_[^/]*\.tar\.gz$" | head -n 1
}

# dezipper ARCHIVE DOSSIER : unzip, sinon python3, sinon bsdtar
dezipper() {
    if command -v unzip >/dev/null 2>&1; then unzip -q -o "$1" -d "$2"
    elif command -v python3 >/dev/null 2>&1; then python3 -m zipfile -e "$1" "$2"
    elif command -v bsdtar >/dev/null 2>&1; then bsdtar -xf "$1" -C "$2"
    else return 1; fi
}

sha256() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }

# ------------------------------------------------------------------ système
case "$(uname -s)" in
    Linux) ;;
    Darwin) stop "le pack de GX Studio est prévu pour Linux et Windows (sous macOS : installation à partir des sources, voir INSTALLATION.txt)" ;;
    *) stop "système non reconnu ($(uname -s)) : sous Windows, utilisez installer.bat" ;;
esac
case "$(uname -m)" in
    x86_64|amd64) ARCH=x64; FXARCH=linux-x64; FXCLASSE=linux ;;
    aarch64|arm64) ARCH=aarch64; FXARCH=linux-aarch64; FXCLASSE=linux-aarch64 ;;
    *) stop "processeur non pris en charge ($(uname -m))" ;;
esac

echo "${B}GX Studio $VERSION — installation (pack sans sources)${N}   (linux $ARCH)"
[ -n "$VERSION" ] && [ -f "$ICI/studio/out/gxstudio.jar" ] || stop "pack incomplet : lancez ce script depuis le dossier du pack (celui qui contient studio/ et VERSION)."

# ------------------------------------------------------------------ désinstallation
if [ "$DESINSTALLER" = 1 ]; then
    titre "Désinstallation de GX Studio"
    [ -f "$DEST/out/gxstudio.jar" ] || stop "GX Studio n'est pas installé dans $DEST (autre dossier : --dossier=CHEMIN)"
    info "tout le dossier $DEST est supprimé (Java, JavaFX et rasm qu'il contient) ;"
    info "vos projets rangés AILLEURS et vos réglages (~/.gxstudio) sont conservés."
    demander "Supprimer $DEST et le raccourci du menu ?" || exit 0
    rm -rf "$DEST" "$HOME/.local/share/applications/gxstudio.desktop" "$HOME/.local/share/applications/gxstudio-emulateur.desktop"
    ok "GX Studio désinstallé"
    exit 0
fi

# ------------------------------------------------------------------ 1. Java
titre "1. Java ($JAVA_MIN ou plus)"
# un Java installé précédemment par ce script est réutilisé
[ -x "$DEST/java/bin/java" ] && export PATH="$DEST/java/bin:$PATH"
JAVA_OK=0
if command -v java >/dev/null 2>&1; then
    JV=$(java -version 2>&1 | grep -m1 ' version "' | sed -E 's/.*version "([^"]+)".*/\1/')
    JMAJ=${JV%%.*}
    [ "$JMAJ" = "1" ] && JMAJ=$(echo "$JV" | cut -d. -f2)
    if [ "$JMAJ" -ge "$JAVA_MIN" ] 2>/dev/null; then ok "Java $JV ($(command -v java))"; JAVA_OK=1
    else manque "Java $JV trouvé, mais GX Studio demande Java $JAVA_MIN ou plus"; fi
else
    manque "Java ($JAVA_MIN ou plus) introuvable"
fi

if [ "$JAVA_OK" = 0 ]; then
    info "vous pouvez aussi annuler, installer Java vous-même (ex. sudo apt install openjdk-21-jre), puis relancer ce script"
    demander "Télécharger et installer Eclipse Temurin $JAVA_DL (environ 50 Mo) dans $DEST/java ?" \
        || stop "GX Studio ne peut pas fonctionner sans Java $JAVA_MIN."
    mkdir -p "$DEST" || stop "impossible de créer $DEST"
    URL="https://api.adoptium.net/v3/binary/latest/$JAVA_DL/ga/linux/$ARCH/jre/hotspot/normal/eclipse"
    ARCHIVE="$DEST/java-$JAVA_DL.tar.gz"
    echo "  Téléchargement : $URL"
    if ! telecharger "$URL" "$ARCHIVE"; then
        info "serveur Adoptium indisponible : essai par GitHub (dépôt officiel adoptium/temurin${JAVA_DL}-binaries)"
        URL=$(url_java_github || true)
        [ -n "$URL" ] && echo "  Téléchargement : $URL" && telecharger "$URL" "$ARCHIVE" \
            || stop "téléchargement de Java impossible. Installez Temurin $JAVA_DL vous-même (https://adoptium.net/temurin/releases/?version=$JAVA_DL) puis relancez ce script"
    fi
    rm -rf "$DEST/java" "$DEST/java.tmp"; mkdir -p "$DEST/java.tmp"
    tar -xzf "$ARCHIVE" -C "$DEST/java.tmp" || stop "archive de Java illisible"
    rm -f "$ARCHIVE"
    mv "$DEST/java.tmp"/*/ "$DEST/java" && rm -rf "$DEST/java.tmp"
    [ -x "$DEST/java/bin/java" ] || stop "Java installé introuvable dans $DEST/java"
    export PATH="$DEST/java/bin:$PATH"
    ok "Java installé : $DEST/java ($(java -version 2>&1 | grep -m1 ' version '))"
fi
JAVA_BIN="$(dirname "$(command -v java)")"

# ------------------------------------------------------------------ 2. GX Studio
titre "2. GX Studio $VERSION dans $DEST"
ANCIEN=""
[ -f "$DEST/out/gxstudio.jar" ] && ANCIEN=1 && info "GX Studio déjà installé : mise à jour (java/, javafx/ et vos exemples sont gardés ; rasm est remplacé)"
mkdir -p "$DEST" || stop "impossible de créer $DEST"
for f in "$ICI/studio"/* "$ICI/studio"/.[!.]*; do
    [ -e "$f" ] || continue
    n=$(basename "$f")
    if [ "$n" = outils ]; then
        # rasm fourni par le pack ; le reste de outils/ (un ancien Caprice32...) n'est pas touché
        mkdir -p "$DEST/outils"
        rm -rf "$DEST/outils/rasm"
        cp -R "$f/rasm" "$DEST/outils/rasm" || stop "copie de rasm impossible"
        chmod +x "$DEST/outils/rasm/rasm" 2>/dev/null
        if [ -d "$f/manette" ]; then             # manette.exe : manettes USB sous Windows (inutile sous Linux)
            rm -rf "$DEST/outils/manette"; cp -R "$f/manette" "$DEST/outils/manette"
        fi
    elif [ "$n" = exemples ]; then
        # seuls les fichiers absents sont copiés : un exemple que vous avez modifié reste tel quel
        # (pas de cp -n : depuis coreutils 9.2 il échoue quand il saute un fichier)
        mkdir -p "$DEST/exemples"
        ( cd "$f" && find . -type f -print0 ) | while IFS= read -r -d '' x; do
            [ -e "$DEST/exemples/$x" ] && continue
            mkdir -p "$(dirname "$DEST/exemples/$x")" && cp -p "$f/$x" "$DEST/exemples/$x" || exit 1
        done || stop "copie des exemples impossible"
    else
        rm -rf "${DEST:?}/$n"
        cp -R "$f" "$DEST/$n" || stop "copie de $n impossible"
    fi
done
chmod +x "$DEST"/*.sh 2>/dev/null
ok "studio copié ($(find "$DEST/exemples" -mindepth 1 -maxdepth 1 -type d | wc -l | tr -d ' ') exemples, documentation dans $DEST/doc)"

# ------------------------------------------------------------------ 3. JavaFX
titre "3. JavaFX $FX_VERSION (interface graphique)"
FXLIB="$DEST/javafx/lib"
if grep -qx "javafx.version=$FX_VERSION" "$FXLIB/javafx.properties" 2>/dev/null && [ -f "$FXLIB/javafx.controls.jar" ]; then
    ok "JavaFX $FX_VERSION déjà installé ($FXLIB)"
else
    demander "Télécharger JavaFX $FX_VERSION (environ 50 Mo) dans $DEST/javafx ?" \
        || stop "GX Studio ne peut pas fonctionner sans JavaFX (et les versions 24 et plus sont incompatibles avec son éditeur de code)."
    rm -rf "$DEST/javafx" "$DEST/javafx.tmp"; mkdir -p "$DEST/javafx.tmp"
    URL="https://download2.gluonhq.com/openjfx/$FX_VERSION/openjfx-${FX_VERSION}_${FXARCH}_bin-sdk.zip"
    ARCHIVE="$DEST/javafx.tmp/javafx.zip"
    echo "  Téléchargement : $URL"
    FX_OK=0
    if telecharger "$URL" "$ARCHIVE"; then
        # empreinte SHA-256 publiée par Gluon (si elle est disponible)
        if telecharger "$URL.sha256" "$ARCHIVE.sha256" 2>/dev/null; then
            [ "$(cut -d' ' -f1 < "$ARCHIVE.sha256" | tr 'A-F' 'a-f')" = "$(sha256 "$ARCHIVE")" ] || stop "l'archive de JavaFX est abîmée (empreinte SHA-256 différente)"
            ok "empreinte SHA-256 de JavaFX vérifiée"
        fi
        if dezipper "$ARCHIVE" "$DEST/javafx.tmp" && [ -f "$DEST/javafx.tmp/javafx-sdk-$FX_VERSION/lib/javafx.controls.jar" ]; then
            mv "$DEST/javafx.tmp/javafx-sdk-$FX_VERSION" "$DEST/javafx" && FX_OK=1
        else
            info "archive de JavaFX illisible (unzip ou python3 manquant ?)"
        fi
    fi
    if [ "$FX_OK" = 0 ]; then
        # secours : les modules JavaFX publiés sur Maven Central (natives incluses dans les jars)
        info "Gluon indisponible : JavaFX pris sur Maven Central (repo1.maven.org)"
        mkdir -p "$FXLIB"
        for m in base graphics controls swing; do
            telecharger "https://repo1.maven.org/maven2/org/openjfx/javafx-$m/$FX_VERSION/javafx-$m-$FX_VERSION-$FXCLASSE.jar" "$FXLIB/javafx.$m.jar" \
                || stop "téléchargement de JavaFX impossible (connexion Internet ? proxy ?)"
        done
        echo "javafx.version=$FX_VERSION" > "$FXLIB/javafx.properties"
    fi
    rm -rf "$DEST/javafx.tmp"
    [ -f "$FXLIB/javafx.controls.jar" ] || stop "JavaFX installé introuvable dans $FXLIB"
    ok "JavaFX $FX_VERSION installé : $FXLIB"
fi

# ------------------------------------------------------------------ 4. rasm
titre "4. rasm (assembleur)"
RASM="$DEST/outils/rasm/rasm"
# rasm -v rend le code 7 : on cherche sa bannière « RASM v... » au lieu du code de retour
if [ -x "$RASM" ] && "$RASM" -v 2>&1 | grep -q RASM; then
    ok "rasm fourni par le pack : $RASM ($("$RASM" -v 2>&1 | head -1 | sed 's/\x1b\[[0-9;]*m//g'))"
elif [ "$OUTILS" = 0 ]; then
    info "rasm fourni ne tourne pas sur cette machine ($(uname -m)) ; compilation sautée (--sans-outils) :"
    info "plus tard, cd \"$DEST\" && ./construire-outils.sh -d"
else
    info "le rasm fourni est compilé pour Linux x86_64 ; cette machine est $(uname -m) : il faut le compiler."
    info "construire-outils.sh récupère rasm (GitHub) et le compile ; il installe git et gcc (mot de passe : sudo)."
    if demander "Compiler rasm maintenant (une minute) ?"; then
        if ( cd "$DEST" && bash ./construire-outils.sh -d ); then
            ok "rasm compilé dans $DEST/outils/rasm"
        else
            info "la compilation n'a pas abouti (messages ci-dessus) : GX Studio s'ouvre quand même, sans pouvoir"
            info "assembler les jeux. Relancer plus tard : cd \"$DEST\" && ./construire-outils.sh -d"
        fi
    else
        info "plus tard : cd \"$DEST\" && ./construire-outils.sh -d"
    fi
fi
[ -x "$DEST/outils/caprice32/cap32" ] && info "Caprice32 d'une version précédente gardé dans $DEST/outils/caprice32 : il ne sert plus
             (émulateur intégré), sauf pour comparer (Outils > Réglages) ; vous pouvez supprimer ce dossier."

# ------------------------------------------------------------------ 5. lanceur et raccourci
titre "5. Lanceur et raccourci"
LANCEUR="$DEST/lancer-gxstudio.sh"
{
    echo '#!/bin/sh'
    echo "# GX Studio $VERSION - lanceur créé par installer.sh (pack) - (c) 2026 ALONSO Stéphane [Fanou]"
    echo "# Java, puis le JavaFX $FX_VERSION de ce dossier ; gxstudio.sh fait le reste (interface ou new|build|run ...)"
    echo 'D="$(cd "$(dirname "$0")" && pwd)"'
    case "$JAVA_BIN" in
        "$DEST"/java/*) echo 'PATH="$D/java/bin:$PATH"' ;;
        *) echo "PATH=\"$JAVA_BIN:\$PATH\"" ;;
    esac
    echo 'export PATH'
    echo 'export JAVAFX="$D/javafx/lib"'
    echo '# natives de JavaFX : celles de ce dossier, pas celles du paquet openjfx (autre version)'
    echo 'export JNI="$D/javafx/lib"'
    echo 'exec "$D/gxstudio.sh" "$@"'
} > "$LANCEUR"
chmod +x "$LANCEUR"
ok "lanceur : $LANCEUR   (commandes aussi : lancer-gxstudio.sh new|build|run|emu ...)"
mkdir -p "$HOME/.local/share/applications"
cat > "$HOME/.local/share/applications/gxstudio.desktop" <<DESK
[Desktop Entry]
Type=Application
Name=GX Studio
Comment=Atelier de création de jeux Amstrad CPC, CPC+ et GX4000
Exec="$LANCEUR"
Path=$DEST
Icon=$DEST/gxstudio.png
Terminal=false
Categories=Development;Game;
DESK
cat > "$HOME/.local/share/applications/gxstudio-emulateur.desktop" <<DESK
[Desktop Entry]
Type=Application
Name=GX Studio - Émulateur
Comment=Émulateur Amstrad CPC, CPC+ et GX4000 (disquettes .dsk, cartouches .cpr)
Exec="$LANCEUR" emu %f
Path=$DEST
Icon=$DEST/gxstudio.png
Terminal=false
MimeType=application/x-amstrad-dsk;application/x-amstrad-cpr;
Categories=Game;Emulator;
DESK
ok "raccourcis « GX Studio » et « GX Studio - Émulateur » ajoutés au menu des applications"

# ------------------------------------------------------------------ fin
titre "Installation terminée"
echo "  Dossier          : $DEST"
echo "  Pour commencer   : $DEST/doc/Installation_rapide_GXStudio.pdf, puis Fichier > Ouvrir un projet > exemples/CasseBrique, F5"
echo "  Premier jeu      : $DEST/doc/Tutoriel_casse_brique_GX.pdf"
echo "  Facultatif       : sudo apt install sdcc ffmpeg   (projets en C, import MP3 / OGG / FLAC)"
echo "  Relancer         : menu des applications > GX Studio, ou $LANCEUR"
if [ "$LANCER" = 1 ]; then
    echo "  Lancement de GX Studio…"
    exec "$LANCEUR"
fi
