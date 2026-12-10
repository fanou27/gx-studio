#!/usr/bin/env bash
# =====================================================================================
#  GX Studio - fabrication du pack d'installation SANS les sources (Linux, macOS)
#  (c) 2026 ALONSO Stéphane [Fanou]
#
#  Produit dist/GXStudio-<version>-installateur.zip :
#    installer.sh, installer.bat     installateurs (Linux, Windows)
#    LISEZMOI.txt, Installation_rapide_GXStudio.pdf, VERSION
#    studio/                         ce qui est copié chez l'utilisateur :
#        out/gxstudio.jar (compilé), libs/, templates/, exemples/, doc/*.pdf,
#        caprice32/ (correctif), construire-outils.*, copier-dll-caprice.bat,
#        reparer-sdcc.bat, gxstudio.sh/.bat, LISEZMOI.txt, INSTALLATION.txt,
#        CHANGEMENTS-*.txt, icônes
#  Pas de src/, tools/, pom.xml, build.*, ni des générateurs de la documentation
#  (doc/*.py, doc/img, doc/en) : le script refuse le pack s'il y trouve un .java ou un .py.
#  Seule exception (0.12.0) : templates/lib/aventure/outils/*.java, les outils des JEUX d'enquête
#  (GenJeu, GenSalles, GenEnigmes) que chaque projet lance avant sa compilation : ce ne sont pas
#  des sources du studio, ils sont recopiés dans lib/aventure/outils de chaque jeu.
#
#  Utilisation :   pack/fabriquer-pack.sh                     (recompile out/gxstudio.jar avec build.sh)
#                  pack/fabriquer-pack.sh --sans-compilation  (garde le out/gxstudio.jar existant)
#  build.sh prend JavaFX dans /usr/share/openjfx/lib (paquet openjfx) ou dans la variable JAVAFX :
#                  JAVAFX=~/javafx-sdk-21.0.5/lib pack/fabriquer-pack.sh
#  Nouvelle version : changer <version> dans pom.xml (et le numéro du studio), relancer ce script.
# =====================================================================================
set -eu

PACK="$(cd "$(dirname "$0")" && pwd)"
RACINE="$(cd "$PACK/.." && pwd)"
COMPILER=1
for a in "$@"; do
    case "$a" in
        --sans-compilation) COMPILER=0 ;;
        -h|--aide) sed -n '2,22p' "$0"; exit 0 ;;
        *) echo "Option inconnue : $a (voir --aide)"; exit 1 ;;
    esac
done
erreur() { echo "ERREUR : $*" >&2; exit 1; }
attention() { echo "   ATTENTION : $*"; }

# version : celle du projet (<version> qui suit <artifactId>gxstudio</artifactId>)
VERSION=$(sed -n '/<artifactId>gxstudio<\/artifactId>/{n;s:.*<version>\(.*\)</version>.*:\1:p;q;}' "$RACINE/pom.xml")
[ -n "$VERSION" ] || erreur "version introuvable dans $RACINE/pom.xml"
NOM="GXStudio-$VERSION"
DIST="$RACINE/dist"
OUT="$DIST/$NOM"
echo "== GX Studio $VERSION : fabrication du pack =="

# ------------------------------------------------------------------ 1. compilation
if [ "$COMPILER" = 1 ]; then
    echo "-- 1. Compilation (build.sh -> out/gxstudio.jar)"
    ( cd "$RACINE" && sh ./build.sh ) || erreur "la compilation a échoué (JavaFX : variable JAVAFX=<SDK>/lib ; ou --sans-compilation pour garder le jar existant)"
else
    echo "-- 1. Compilation sautée : out/gxstudio.jar existant"
    [ -f "$RACINE/out/gxstudio.jar" ] || erreur "out/gxstudio.jar absent : lancer build.sh ou retirer --sans-compilation"
    PLUS_RECENT=$(find "$RACINE/src" -type f -newer "$RACINE/out/gxstudio.jar" | head -n 3)
    [ -z "$PLUS_RECENT" ] || attention "des sources sont plus récentes que le jar (ex. ${PLUS_RECENT%%$'\n'*}) : recompiler ?"
fi
# le jar annonce-t-il la bonne version (fenêtre À propos) ?
if ! unzip -p "$RACINE/out/gxstudio.jar" 'fr/gxstudio/ui/StudioApp*.class' 2>/dev/null | grep -aq "GX Studio $VERSION"; then
    attention "out/gxstudio.jar n'affiche pas « GX Studio $VERSION » (numéro du studio différent de pom.xml ?)"
fi

# ------------------------------------------------------------------ 2. jars sans sources
echo "-- 2. Vérification : pas de sources dans les jars"
while IFS= read -r -d '' jar; do
    liste=$(unzip -Z1 "$jar" 2>/dev/null) || erreur "jar illisible : $jar"
    if printf '%s\n' "$liste" | grep -qE '\.java$'; then erreur "$jar contient des fichiers .java : pack refusé"; fi
done < <(find "$RACINE/out" "$RACINE/libs" -name '*.jar' -print0)

# ------------------------------------------------------------------ 3. dossier studio/
echo "-- 3. Assemblage de studio/"
rm -rf "$OUT" "$DIST/$NOM-installateur.zip"
S="$OUT/studio"
mkdir -p "$S/out" "$S/doc"
cp "$RACINE/out/gxstudio.jar" "$S/out/"
for d in libs templates exemples caprice32; do cp -R "$RACINE/$d" "$S/$d"; done
for f in construire-outils.sh construire-outils.bat copier-dll-caprice.bat reparer-sdcc.bat \
         gxstudio.sh gxstudio.bat LISEZMOI.txt INSTALLATION.txt; do
    cp "$RACINE/$f" "$S/$f"
done
cp "$RACINE"/CHANGEMENTS-*.txt "$S/"
cp "$RACINE"/doc/*.pdf "$S/doc/"
cp "$PACK/modele/Installation_rapide_GXStudio.pdf" "$S/doc/"
cp "$PACK/modele/gxstudio.png" "$PACK/modele/gxstudio.ico" "$S/"
# rasm compile (pack/rasm, refait par pack/rasm/compiler-rasm.sh) : Linux x86_64 et Windows
mkdir -p "$S/outils/rasm"
cp "$PACK/rasm/rasm-linux-x86_64" "$S/outils/rasm/rasm"
cp "$PACK/rasm/rasm.exe" "$PACK/rasm/LICENSE-rasm.txt" "$S/outils/rasm/"
chmod +x "$S/outils/rasm/rasm"
# manette.exe (pack/manette, refait par pack/manette/compiler-manette.sh) : manettes USB sous Windows
mkdir -p "$S/outils/manette"
cp "$PACK/manette/manette.exe" "$S/outils/manette/"
chmod +x "$S"/*.sh
# restes de compilation des exemples (build/ de chaque projet) : régénérés par F5
find "$S/exemples" -type d -name build -prune -exec rm -rf {} +
# aucune source du studio ni générateur ne doit partir
INTERDITS=$(find "$S" \( -name '*.java' -o -name '*.py' -o -name '*.class' -o -name pom.xml -o -name 'build.sh' -o -name 'build.bat' \) \
             ! -path "$S/templates/lib/aventure/outils/*.java" -print)
[ -z "$INTERDITS" ] || erreur "fichiers interdits dans le pack : $INTERDITS"
echo "   $(find "$S" -type f | wc -l | tr -d ' ') fichiers, aucun .java ni .py (sauf les 3 outils des jeux d'enquête, lib/aventure/outils)"

# ------------------------------------------------------------------ 4. installateurs et archive
echo "-- 4. Installateurs et archive"
cp "$PACK/modele/installer.sh" "$PACK/modele/installer.bat" "$PACK/modele/Installation_rapide_GXStudio.pdf" "$OUT/"
chmod +x "$OUT/installer.sh"
sed "s/@VERSION@/$VERSION/g" "$PACK/modele/LISEZMOI.txt" > "$OUT/LISEZMOI.txt"
echo "$VERSION" > "$OUT/VERSION"
( cd "$DIST" && rm -f "$NOM-installateur.zip" && zip -qr "$NOM-installateur.zip" "$NOM" )
echo
echo "Pack prêt : $DIST/$NOM-installateur.zip ($(du -h "$DIST/$NOM-installateur.zip" | cut -f1))"
echo "Sur la machine cible : décompresser, puis installer.bat (Windows) ou sh ./installer.sh (Linux)."
