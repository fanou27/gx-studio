package fr.gxstudio.model;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

/**
 * Un projet : un dossier contenant projet.gxs, src/, lib/, assets/ et build/.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class Project {
    public static final String FILE = "projet.gxs";
    public final Path dir;
    public String name = "MonJeu";
    public Target target = Target.GX4000;
    public int ramKb = 64;
    public int screenMode = 1;
    public String mainFile = "src/main.asm";
    /**
     * Commande lancee avant chaque compilation, depuis le dossier du projet (0.11.4) : un outil
     * du projet qui fabrique des sources a partir de ressources (ex. java outils/GenSalles.java).
     * {java} est remplace par le java qui fait tourner le studio. Vide : rien.
     */
    public String beforeBuild = "";
    /** definitions -D passees a rasm (mise au point), ex. "GOD_MODE=1". */
    public String defines = "";
    /** C optimise pour la vitesse (0.14.1) : « c_vitesse=1 » dans projet.gxs -> sdcc --opt-code-speed
     *  au lieu de --opt-code-size (code plus gros mais plus rapide : jeux d'action en C). */
    public boolean cVitesse = false;
    /** Listes de son dans build/sons.asm au lieu de gen.asm (0.14.5) : « sons_separes=1 » dans
     *  projet.gxs. Le programme inclut sons.asm dans une page de la cartouche et definit SONS_PAGE :
     *  dma_init les recopie en RAM depuis cette page (la page 0 garde la place). */
    public boolean sonsSepares = false;
    /**
     * Moteur du projet (0.11.0) : "" = bibliotheque de GX Studio (rasm, SDCC traduit pour rasm) ;
     * "cpctelera" = projet CPCteleraNext (Makefile de CPCtelera : SDCC 4.6, sdasz80, cartouche
     * .cpr par cpct_mkcart ou disquette .dsk), construit par make.
     */
    public String engine = "";
    public static final String CPCT = "cpctelera";

    public Project(Path dir) { this.dir = dir; }

    public static Project load(Path dir) throws IOException {
        Project p = new Project(dir);
        Properties pr = new Properties();
        try (Reader r = Files.newBufferedReader(dir.resolve(FILE), StandardCharsets.UTF_8)) { pr.load(r); }
        p.name = pr.getProperty("name", p.name);
        p.target = Target.valueOf(pr.getProperty("target", p.target.name()));
        p.ramKb = Integer.parseInt(pr.getProperty("ram", "64"));
        p.screenMode = Integer.parseInt(pr.getProperty("mode", p.target.plus ? "1" : "0"));
        p.mainFile = pr.getProperty("main", p.mainFile);
        p.defines = pr.getProperty("defines", "");
        p.cVitesse = pr.getProperty("c_vitesse", "0").trim().equals("1");
        p.sonsSepares = pr.getProperty("sons_separes", "0").trim().equals("1");
        p.engine = pr.getProperty("engine", "").trim();
        p.beforeBuild = pr.getProperty("avant_compilation", "").trim();
        p.fixRam();
        return p;
    }

    public void save() throws IOException {
        String t = "# GX Studio - projet\n"
                + "name=" + esc(name) + "\n"
                + "target=" + target.name() + "\n"
                + "ram=" + ramKb + "\n"
                + "mode=" + screenMode + "\n"
                + "main=" + esc(mainFile) + "\n"
                + "defines=" + esc(defines) + "\n"
                + (cVitesse ? "c_vitesse=1\n" : "")
                + (sonsSepares ? "sons_separes=1\n" : "")
                + (engine.isEmpty() ? "" : "engine=" + esc(engine) + "\n")
                + (beforeBuild.isEmpty() ? "" : "avant_compilation=" + esc(beforeBuild) + "\n");
        Files.writeString(dir.resolve(FILE), t, StandardCharsets.UTF_8);
    }

    private static String esc(String s) { return s.replace("\\", "\\\\").replace("\n", " "); }

    /** La RAM doit etre une des valeurs permises pour la cible. */
    public void fixRam() {
        int[] ch = target.ramChoices();
        for (int c : ch) if (c == ramKb) return;
        ramKb = ch[0];
    }

    /** Nom court pour les fichiers CPC (8 caracteres, majuscules). */
    public String shortName() {
        String s = name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (s.isEmpty()) s = "JEU";
        return s.length() > 8 ? s.substring(0, 8) : s;
    }

    public Path assets(String kind) { return dir.resolve("assets").resolve(kind); }
    public Path build() { return dir.resolve("build"); }
    public Path output() {
        if (isCpct()) return dir.resolve(cpctName() + "." + target.outputExt());   // ecrit par le Makefile de CPCtelera
        return build().resolve(shortName().toLowerCase(Locale.ROOT) + "." + target.outputExt());
    }

    /** Projet CPCteleraNext (0.11.0) ? */
    public boolean isCpct() { return CPCT.equals(engine); }

    /** PROJNAME de cfg/build_config.mk (CPCtelera) : nom du .cpr / .dsk ; a defaut, le nom du dossier. */
    public String cpctName() {
        try {
            for (String l : Files.readAllLines(dir.resolve("cfg/build_config.mk"), StandardCharsets.ISO_8859_1)) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*PROJNAME\\s*:?=\\s*(\\S+)").matcher(l);
                if (m.find()) return m.group(1);
            }
        } catch (IOException ignored) { }
        return dir.getFileName().toString();
    }

    /**
     * Nom a donner a RUN" pour lancer le jeu. Projet GX Studio : shortName(). Projet CPCtelera :
     * le binaire de la disquette s'appelle PROJNAME.BIN, coupe a 8 caracteres en majuscules.
     */
    public String runName() {
        if (!isCpct()) return shortName();
        String s = cpctName().toUpperCase(Locale.ROOT);
        return s.length() > 8 ? s.substring(0, 8) : s;
    }

    /** Fichiers d'un type d'asset, tries par nom (l'ordre donne les numeros). */
    public List<Path> list(String kind, String ext) throws IOException {
        Path d = assets(kind);
        if (!Files.isDirectory(d)) return List.of();
        try (Stream<Path> s = Files.list(d)) {
            return s.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith("." + ext))
                    .sorted().collect(Collectors.toList());
        }
    }

    public static String baseName(Path f) {
        String n = f.getFileName().toString();
        int i = n.lastIndexOf('.');
        return i > 0 ? n.substring(0, i) : n;
    }

    /** Identifiant assembleur a partir d'un nom de fichier. */
    public static String ident(Path f) {
        return baseName(f).toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "_");
    }
}
