#!/usr/bin/env bash
# (c) 2026 ALONSO Stéphane [Fanou]
# Met a jour le depot PUBLIC fanou27/gx-studio avec les sources de cette version de GX Studio,
# pose le tag vX.Y.Z et cree (ou met a jour) la Release avec le pack d'installation.
#
#   ./publier-github.sh [PACK.zip]          (a lancer depuis le dossier des sources decompressees)
#   GXSOURCES=~/Telechargements/GXStudio-0.12.0 ./publier-github.sh PACK-0.12.0.zip
#                                           (publier d'abord une version plus ancienne, depuis ses sources)
#
# Le depot de travail est ~/projets/gx-studio (clone au premier lancement ; GXDEPOT=... pour un autre).
# Si ~/projets/gx-studio est deja un autre depot (sans lien avec GitHub), le script prend tout seul
# ~/projets/gx-studio-depot. Il refuse un dossier de travail qui est (ou contient) celui des sources.
# Le pack par defaut : dist/GXStudio-<version>-installateur.zip (pack/fabriquer-pack.sh le fabrique).
# Relancer le script est sans danger : il ne cree que ce qui manque.
set -euo pipefail

PROPRIO=fanou27
DEPOT=gx-studio
SOURCES="$(cd "${GXSOURCES:-$(dirname "$0")}" && pwd)"
stop() { echo; echo "ERREUR : $*" >&2; exit 1; }
if [ -n "${GXDEPOT:-}" ]; then
    TRAVAIL="$GXDEPOT"
else
    TRAVAIL="$HOME/projets/gx-studio"
    if [ -d "$TRAVAIL/.git" ] && ! git -C "$TRAVAIL" remote get-url origin >/dev/null 2>&1; then
        echo "Note : $TRAVAIL est un depot local sans lien avec GitHub : on n'y touche pas."
        TRAVAIL="$HOME/projets/gx-studio-depot"
    fi
fi
T="$(realpath -m "$TRAVAIL")"
case "$SOURCES/" in "$T"/*) stop "le dossier de travail ($T) contient les sources ($SOURCES) : prenez-en un autre (GXDEPOT=...)." ;; esac
case "$T/" in "$SOURCES"/*) stop "le dossier de travail ($T) est dans les sources ($SOURCES) : prenez-en un autre (GXDEPOT=...)." ;; esac
TRAVAIL="$T"

command -v git >/dev/null   || stop "git n'est pas installe (sudo apt install git)."
command -v gh >/dev/null    || stop "gh n'est pas installe (sudo apt install gh)."
command -v rsync >/dev/null || stop "rsync n'est pas installe (sudo apt install rsync)."
command -v python3 >/dev/null || stop "python3 n'est pas installe (sudo apt install python3)."
gh auth status >/dev/null 2>&1 || stop "gh n'est pas connecte. Tapez :  gh auth login   puis relancez."

VERSION=$(sed -n '/<artifactId>gxstudio<\/artifactId>/{n;s:.*<version>\(.*\)</version>.*:\1:p;q;}' "$SOURCES/pom.xml")
[ -n "$VERSION" ] || stop "version introuvable dans $SOURCES/pom.xml"
TAG="v$VERSION"
PACK="${1:-$SOURCES/dist/GXStudio-$VERSION-installateur.zip}"
echo "GX Studio $VERSION  ->  github.com/$PROPRIO/$DEPOT  (dossier de travail : $TRAVAIL)"

# 1. Le depot de travail : clone neuf la premiere fois, sinon mise a jour depuis GitHub
if [ ! -d "$TRAVAIL/.git" ]; then
    mkdir -p "$(dirname "$TRAVAIL")"
    gh repo clone "$PROPRIO/$DEPOT" "$TRAVAIL"
fi
cd "$TRAVAIL"
gh auth setup-git >/dev/null 2>&1 || true
URL="${URL_DEPOT:-https://github.com/$PROPRIO/$DEPOT.git}"   # URL_DEPOT : seulement pour les essais
if git remote get-url origin >/dev/null 2>&1; then git remote set-url origin "$URL"
else
    # dossier sans remote : ce n'est pas un clone de GitHub, on ne melange pas les historiques
    stop "$TRAVAIL est un depot Git sans remote 'origin' (ce n'est pas un clone de $PROPRIO/$DEPOT).
       Relancez avec un dossier neuf :  GXDEPOT=~/projets/gx-studio-depot $0 ${1:-}"
fi
git config user.name  >/dev/null || git config user.name  "Stéphane ALONSO"
git config user.email >/dev/null || git config user.email "fanou27@users.noreply.github.com"
[ -z "$(git status --porcelain)" ] || stop "des modifications non enregistrees trainent dans $TRAVAIL (git status) : commitez-les ou annulez-les."
BRANCHE=$(git symbolic-ref --short HEAD)
git fetch -q origin --tags
git merge -q --ff-only "origin/$BRANCHE" 2>/dev/null || {
    git merge --no-edit "origin/$BRANCHE" || stop "conflit avec ce qui est sur GitHub : reglez-le dans $TRAVAIL (git status), commitez, relancez."
}

# 1b. README.md (tenu sur GitHub, pas dans les sources) : le texte de presentation de A_PROPOS.md
#     est place sous le titre, ou remplace celui d'avant (entre ses deux balises). Idempotent.
if [ -f "$SOURCES/A_PROPOS.md" ]; then
    python3 - "$SOURCES/A_PROPOS.md" README.md <<'PY'
import os, re, sys
bloc = open(sys.argv[1], encoding="utf-8").read().strip() + "\n"
r = open(sys.argv[2], encoding="utf-8").read() if os.path.exists(sys.argv[2]) else "# GX Studio\n"
m = re.search(r"<!-- gx-studio:a-propos.*?<!-- /gx-studio:a-propos -->\n?", r, re.S)
if m:
    r2 = r[:m.start()] + bloc + r[m.end():]
else:
    l = r.split("\n", 1)
    r2 = (l[0] + "\n\n" + bloc + "\n" + (l[1].lstrip("\n") if len(l) > 1 else "")) if l[0].startswith("# ") else bloc + "\n" + r
if r2 != r:
    open(sys.argv[2], "w", encoding="utf-8").write(r2)
PY
    if [ -n "$(git status --porcelain README.md)" ]; then
        git add README.md
        git commit -q -m "README : présentation de GX Studio, dépôt officiel et exemples"
        echo "README.md : texte de presentation mis a jour"
    fi
fi

# 2. La version : copie des sources, commit et tag (sauf si ce tag existe deja)
if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
    echo "Le tag $TAG existe deja : sources non recopiees, seule la Release est mise a jour."
else
    rsync -a --delete \
        --exclude .git --exclude .gitignore --exclude README.md --exclude '/Capture*' --exclude '/V1.jpeg' \
        --exclude out/ --exclude dist/ --exclude '*.class' --exclude tools/banc-essai/classes/ \
        --exclude templates/lib/aventure/outils/gen-aventure.jar \
        "$SOURCES/" ./
    touch .gitignore
    for l in out/ dist/ '*.class' tools/banc-essai/classes/ templates/lib/aventure/outils/gen-aventure.jar .env; do
        grep -qxF "$l" .gitignore || echo "$l" >> .gitignore
    done
    if grep -rIlE "sk-ant-[A-Za-z0-9]|sk-[A-Za-z0-9]{20}|AIza[0-9A-Za-z_-]{20}|ghp_[A-Za-z0-9]{20}" . --exclude-dir=.git >/dev/null; then
        grep -rIlE "sk-ant-[A-Za-z0-9]|sk-[A-Za-z0-9]{20}|AIza[0-9A-Za-z_-]{20}|ghp_[A-Za-z0-9]{20}" . --exclude-dir=.git
        git checkout -q -- . ; git clean -qfd
        stop "une cle d'API ou un jeton est dans les sources (fichiers ci-dessus) : rien n'a ete envoye."
    fi
    git add -A
    echo "Changements : $(git status --short | cut -c1-2 | sort | uniq -c | tr '\n' ' ')"
    TITRE=$(head -n1 "$SOURCES/CHANGEMENTS-$VERSION.txt" 2>/dev/null || echo "GX Studio $VERSION")
    git commit -q -m "$TITRE"
    git tag -a "$TAG" -m "GX Studio $VERSION"
fi

# 3. Envoi : la branche, puis les tags (avant la Release : gh ne cree jamais le tag lui-meme)
git push -q origin "$BRANCHE"
git push -q origin --tags

# 4. La Release
NOTES="$SOURCES/CHANGEMENTS-$VERSION.txt"
FICHIERS=()
[ -f "$PACK" ] && FICHIERS+=("$PACK") || echo "Attention : pack introuvable ($PACK) : Release sans fichier (pack/fabriquer-pack.sh le fabrique)."
for f in "$SOURCES"/doc/Import_YM_Arkos_GXStudio.pdf "$SOURCES"/doc/Overscan_grands_sprites_GXStudio.pdf; do [ -f "$f" ] && FICHIERS+=("$f"); done
if gh release view "$TAG" -R "$PROPRIO/$DEPOT" >/dev/null 2>&1; then
    echo "Release $TAG : mise a jour des fichiers"
    [ ${#FICHIERS[@]} -gt 0 ] && gh release upload "$TAG" "${FICHIERS[@]}" -R "$PROPRIO/$DEPOT" --clobber
else
    echo "Release $TAG : creation"
    ARGS=(--verify-tag --title "GX Studio $VERSION")
    [ -f "$NOTES" ] && ARGS+=(--notes-file "$NOTES") || ARGS+=(--notes "GX Studio $VERSION")
    gh release create "$TAG" "${FICHIERS[@]}" -R "$PROPRIO/$DEPOT" "${ARGS[@]}" >/dev/null
fi

echo
echo "Termine."
echo "  Depot   : https://github.com/$PROPRIO/$DEPOT"
echo "  Release : https://github.com/$PROPRIO/$DEPOT/releases/tag/$TAG"
