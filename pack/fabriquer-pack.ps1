# =====================================================================================
#  GX Studio - fabrication du pack d'installation SANS les sources (Windows)
#  (c) 2026 ALONSO Stéphane [Fanou]
#
#  Lancer : double-clic sur pack\fabriquer-pack.bat (ou fabriquer-pack.bat --sans-compilation)
#  Même travail que fabriquer-pack.sh : compile out\gxstudio.jar (build.bat), vérifie l'absence de
#  sources, rassemble studio\ (jar, libs, templates, exemples, doc PDF, correctif de Caprice32,
#  scripts), ajoute installateurs et notice, puis fait dist\GXStudio-<version>-installateur.zip.
# =====================================================================================
param([switch]$SansCompilation)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
function Erreur($m) { Write-Host "ERREUR : $m" -ForegroundColor Red; exit 1 }
function Attention($m) { Write-Host "   ATTENTION : $m" -ForegroundColor Yellow }

$pack = $PSScriptRoot
$racine = Split-Path $pack -Parent
if (-not (Test-Path "$racine\pom.xml") -or -not (Test-Path "$racine\src\main\java")) {
    Erreur "pack\ doit être dans le dossier des sources de GX Studio (avec pom.xml et src)"
}
[xml]$pom = Get-Content -Raw -Encoding UTF8 "$racine\pom.xml"
$version = $pom.project.version
if (-not $version) { Erreur "version introuvable dans pom.xml" }
$nom = "GXStudio-$version"
$dist = "$racine\dist"
$out = "$dist\$nom"
$zip = "$dist\$nom-installateur.zip"
$jar = "$racine\out\gxstudio.jar"
Write-Host "== GX Studio $version : fabrication du pack =="

if (-not $SansCompilation) {
    Write-Host "-- 1. Compilation (build.bat -> out\gxstudio.jar)"
    Push-Location $racine
    # < nul : la pause de build.bat en cas d'erreur ne bloque pas
    cmd.exe /c "build.bat < nul"
    $code = $LASTEXITCODE
    Pop-Location
    if ($code -ne 0) { Erreur "la compilation a échoué (JavaFX 21 : variable JAVAFX ; ou --sans-compilation pour garder le jar existant)" }
} else {
    Write-Host "-- 1. Compilation sautée : out\gxstudio.jar existant"
    if (-not (Test-Path $jar)) { Erreur "out\gxstudio.jar absent : lancer build.bat ou retirer --sans-compilation" }
    $date = (Get-Item $jar).LastWriteTime
    $recent = @(Get-ChildItem -Recurse -File "$racine\src" | Where-Object { $_.LastWriteTime -gt $date } | Select-Object -First 1)
    if ($recent.Count -gt 0) { Attention "des sources sont plus récentes que le jar (ex. $($recent[0].Name)) : recompiler ?" }
}

Write-Host "-- 2. Vérification : pas de sources dans les jars"
$aPropos = $false
foreach ($j in @(Get-ChildItem -Recurse -Filter *.jar "$racine\out", "$racine\libs")) {
    $z = [IO.Compression.ZipFile]::OpenRead($j.FullName)
    try {
        if (@($z.Entries | Where-Object { $_.FullName -like '*.java' }).Count -gt 0) { Erreur "$($j.FullName) contient des fichiers .java : pack refusé" }
        foreach ($e in @($z.Entries | Where-Object { $_.FullName -like 'fr/gxstudio/ui/StudioApp*.class' })) {
            $r = New-Object IO.StreamReader($e.Open(), [Text.Encoding]::GetEncoding(28591))
            if ($r.ReadToEnd().Contains("GX Studio $version")) { $aPropos = $true }
            $r.Close()
        }
    } finally { $z.Dispose() }
}
if (-not $aPropos) { Attention "out\gxstudio.jar n'affiche pas « GX Studio $version » (numéro du studio différent de pom.xml ?)" }

Write-Host "-- 3. Assemblage de studio\"
if (Test-Path $out) { Remove-Item -Recurse -Force $out }
if (Test-Path $zip) { Remove-Item -Force $zip }
$s = "$out\studio"
New-Item -ItemType Directory -Force "$s\out", "$s\doc" | Out-Null
Copy-Item $jar "$s\out"
foreach ($d in 'libs', 'templates', 'exemples', 'caprice32') { Copy-Item -Recurse "$racine\$d" "$s\$d" }
foreach ($f in 'construire-outils.sh', 'construire-outils.bat', 'copier-dll-caprice.bat', 'reparer-sdcc.bat',
               'gxstudio.sh', 'gxstudio.bat', 'LISEZMOI.txt', 'INSTALLATION.txt') { Copy-Item "$racine\$f" $s }
Copy-Item "$racine\CHANGEMENTS-*.txt" $s
Copy-Item "$racine\doc\*.pdf" "$s\doc"
Copy-Item "$pack\modele\Installation_rapide_GXStudio.pdf" "$s\doc"
Copy-Item "$pack\modele\gxstudio.png", "$pack\modele\gxstudio.ico" $s
# rasm compile (pack\rasm) : Linux x86_64 et Windows
New-Item -ItemType Directory -Force "$s\outils\rasm" | Out-Null
Copy-Item "$pack\rasm\rasm-linux-x86_64" "$s\outils\rasm\rasm"
Copy-Item "$pack\rasm\rasm.exe", "$pack\rasm\LICENSE-rasm.txt" "$s\outils\rasm"
# manette.exe (pack\manette) : manettes USB sous Windows
New-Item -ItemType Directory -Force "$s\outils\manette" | Out-Null
Copy-Item "$pack\manette\manette.exe" "$s\outils\manette"
Get-ChildItem -Recurse -Directory -Filter build "$s\exemples" | Remove-Item -Recurse -Force
# exception (0.12.0) : templates\lib\aventure\outils\*.java, les outils des jeux d'enquete (GenJeu, GenSalles, GenEnigmes)
$interdits = @(Get-ChildItem -Recurse -File $s | Where-Object { ($_.Extension -in '.java', '.py', '.class' -or $_.Name -in 'pom.xml', 'build.sh', 'build.bat') -and
                                                                 -not ($_.Extension -eq '.java' -and $_.FullName -like '*\templates\lib\aventure\outils\*') })
if ($interdits.Count -gt 0) { Erreur ("fichiers interdits dans le pack : " + (($interdits | ForEach-Object { $_.FullName }) -join ', ')) }
Write-Host "   $(@(Get-ChildItem -Recurse -File $s).Count) fichiers, aucun .java ni .py"

Write-Host "-- 4. Installateurs et archive"
Copy-Item "$pack\modele\installer.sh", "$pack\modele\installer.bat", "$pack\modele\Installation_rapide_GXStudio.pdf" $out
(Get-Content -Raw -Encoding UTF8 "$pack\modele\LISEZMOI.txt").Replace('@VERSION@', $version) | Set-Content -Encoding ASCII "$out\LISEZMOI.txt"
Set-Content -Encoding ASCII "$out\VERSION" $version
# ZipFile (et non Compress-Archive) : chemins avec « / », lisibles sous Linux
[IO.Compression.ZipFile]::CreateFromDirectory($out, $zip, [IO.Compression.CompressionLevel]::Optimal, $true)
Write-Host ""
Write-Host ("Pack prêt : $zip ({0:N1} Mo)" -f ((Get-Item $zip).Length / 1MB)) -ForegroundColor Green
Write-Host "Sur la machine cible : décompresser, puis installer.bat (Windows) ou sh ./installer.sh (Linux)."
