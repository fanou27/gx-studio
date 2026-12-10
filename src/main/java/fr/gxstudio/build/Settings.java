package fr.gxstudio.build;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * Reglages de l'atelier (~/.gxstudio/settings.properties) : outils externes.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class Settings {
    public static final Path DIR = Paths.get(System.getProperty("user.home"), ".gxstudio");
    public static final Path FILE = DIR.resolve("settings.properties");
    public String rasm = "rasm";
    /** Compilateur C pour Z80 (SDCC), pour les fichiers src/*.c */
    public String sdcc = "sdcc";
    /**
     * Dossier « cpctelera » de CPCteleraNext (0.11.0), celui qui contient cfg/, src/ et tools/
     * (la valeur de CPCT_PATH). Vide : variable CPCT_PATH, sinon les dossiers habituels (voir cpctPath()).
     */
    public String cpctelera = "";
    public String caprice = "cap32";
    public String capriceOptions = "";
    /** Dossier des modeles (lib + projets de depart). Vide = a cote du programme. */
    public String templates = "";
    /** logiciel de dessin pour « Ouvrir avec... » de l'editeur d'images (0.11.4) ; vide : celui du systeme */
    public String imageEditor = "";
    public String lastProject = "";
    /** Emulateur integre (Java) pour les projets CPC ; false : Caprice32 */
    public boolean integratedEmu = true;

    // ---- assistant IA (0.10.0)
    /** Fichier a part pour les cles d'API, lisible par l'utilisateur seul. */
    public static final Path KEYS = DIR.resolve("cles-ia.properties");
    /** Fournisseur : "ollama" (modele local), "claude" (API d'Anthropic) ou "openai" (API compatible OpenAI). */
    public String aiProvider = "ollama";
    public String ollamaUrl = "http://localhost:11434", ollamaModel = "";
    /** Taille du contexte demandee a Ollama (num_ctx), en tokens. */
    public int ollamaContext = 8192;
    public String claudeModel = "";
    public String openaiUrl = "https://api.openai.com/v1", openaiModel = "";
    /** Cles d'API ; vides : variables d'environnement ANTHROPIC_API_KEY et OPENAI_API_KEY. */
    public String claudeKey = "", openaiKey = "";

    /** Cle Claude a utiliser : celle des reglages, sinon la variable d'environnement. */
    public String claudeKeyOrEnv() { return orEnv(claudeKey, "ANTHROPIC_API_KEY"); }
    public String openaiKeyOrEnv() { return orEnv(openaiKey, "OPENAI_API_KEY"); }
    private static String orEnv(String v, String env) {
        if (!v.isBlank()) return v.trim();
        String e = System.getenv(env);
        return e == null ? "" : e.trim();
    }

    /** Modele retenu pour le fournisseur courant. */
    public String aiModel() { return switch (aiProvider) { case "claude" -> claudeModel; case "openai" -> openaiModel; default -> ollamaModel; }; }
    public void aiModel(String m) {
        switch (aiProvider) { case "claude" -> claudeModel = m; case "openai" -> openaiModel = m; default -> ollamaModel = m; }
    }

    public static Settings load() {
        Settings s = new Settings();
        Properties p = new Properties();
        if (Files.exists(FILE)) try (Reader r = Files.newBufferedReader(FILE)) { p.load(r); } catch (IOException ignored) { }
        s.rasm = p.getProperty("rasm", s.rasm);
        s.sdcc = p.getProperty("sdcc", s.sdcc);
        s.cpctelera = p.getProperty("cpctelera", "");
        s.caprice = p.getProperty("caprice", s.caprice);
        s.capriceOptions = p.getProperty("capriceOptions", s.capriceOptions);
        s.templates = p.getProperty("templates", s.templates);
        s.imageEditor = p.getProperty("editeur_images", s.imageEditor);
        s.lastProject = p.getProperty("lastProject", "");
        s.integratedEmu = !"caprice32".equals(p.getProperty("emulator", "integre"));
        String prov = p.getProperty("aiProvider", s.aiProvider);
        s.aiProvider = prov.equals("claude") || prov.equals("openai") ? prov : "ollama";
        s.ollamaUrl = p.getProperty("ollamaUrl", s.ollamaUrl);
        s.ollamaModel = p.getProperty("ollamaModel", "");
        try { s.ollamaContext = Math.max(1024, Integer.parseInt(p.getProperty("ollamaContext", "8192").trim())); }
        catch (NumberFormatException e) { s.ollamaContext = 8192; }
        s.claudeModel = p.getProperty("claudeModel", "");
        s.openaiUrl = p.getProperty("openaiUrl", s.openaiUrl);
        s.openaiModel = p.getProperty("openaiModel", "");
        Properties k = new Properties();
        if (Files.exists(KEYS)) try (Reader r = Files.newBufferedReader(KEYS)) { k.load(r); } catch (IOException ignored) { }
        s.claudeKey = k.getProperty("claude", "");
        s.openaiKey = k.getProperty("openai", "");
        s.detecterOutils();
        return s;
    }

    /**
     * Valeurs par defaut ("rasm", "cap32", "sdcc" : chercher dans le PATH) :
     * si l'outil n'est pas dans le PATH, on prend celui que construire-outils
     * a range dans outils/ a cote du studio, et sous Windows le SDCC installe
     * dans Program Files. Un chemin choisi dans les Reglages n'est pas touche.
     */
    void detecterOutils() {
        try { detecter(); } catch (RuntimeException e) { /* PATH ou dossier bizarre : on garde les valeurs */ }
    }

    private void detecter() {
        boolean win = System.getProperty("os.name", "").toLowerCase().startsWith("windows");
        String exe = win ? ".exe" : "";
        Path home = templatesDir().toAbsolutePath().getParent();
        if (rasm.equals("rasm") && !dansPath("rasm" + exe) && home != null)
            for (String n : new String[] {"rasm" + exe, "rasm.exe"}) {
                Path c = home.resolve("outils").resolve("rasm").resolve(n);
                if (Files.isRegularFile(c)) { rasm = c.toString(); break; }
            }
        if (rasm.equals("rasm") && !dansPath("rasm" + exe) && home != null) {   // sources : rasm fourni pour le pack
            String arch = System.getProperty("os.arch", "");
            Path c = home.resolve("pack").resolve("rasm").resolve(win ? "rasm.exe" : "rasm-linux-x86_64");
            if (Files.isRegularFile(c) && (win || arch.equals("amd64") || arch.equals("x86_64"))) {
                if (!win) c.toFile().setExecutable(true);
                rasm = c.toString();
            }
        }
        if (caprice.equals("cap32") && !dansPath("cap32" + exe) && home != null) {
            Path c = home.resolve("outils").resolve("caprice32").resolve("cap32" + exe);
            if (Files.isRegularFile(c)) caprice = c.toString();
        }
        if (sdcc.equals("sdcc") && win && !dansPath("sdcc.exe")) {
            String pf = System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files");
            Path c = Paths.get(pf, "SDCC", "bin", "sdcc.exe");
            if (Files.isRegularFile(c)) sdcc = c.toString();
        }
    }

    private static boolean dansPath(String nom) {
        for (String d : System.getenv().getOrDefault("PATH", "").split(File.pathSeparator)) {
            d = d.trim().replace("\"", "");               // (Windows : entrees entre guillemets)
            if (d.isEmpty()) continue;
            try { if (Files.isRegularFile(Paths.get(d, nom))) return true; }
            catch (RuntimeException e) { /* entree invalide du PATH */ }
        }
        return false;
    }

    public void save() {
        Properties p = new Properties();
        p.setProperty("rasm", rasm);
        p.setProperty("sdcc", sdcc);
        p.setProperty("cpctelera", cpctelera);
        p.setProperty("caprice", caprice);
        p.setProperty("capriceOptions", capriceOptions);
        p.setProperty("templates", templates);
        p.setProperty("editeur_images", imageEditor);
        p.setProperty("lastProject", lastProject);
        p.setProperty("emulator", integratedEmu ? "integre" : "caprice32");
        p.setProperty("aiProvider", aiProvider);
        p.setProperty("ollamaUrl", ollamaUrl);
        p.setProperty("ollamaModel", ollamaModel);
        p.setProperty("ollamaContext", String.valueOf(ollamaContext));
        p.setProperty("claudeModel", claudeModel);
        p.setProperty("openaiUrl", openaiUrl);
        p.setProperty("openaiModel", openaiModel);
        try {
            Files.createDirectories(DIR);
            try (Writer w = Files.newBufferedWriter(FILE)) { p.store(w, "GX Studio"); }
            saveKeys();
        } catch (IOException ignored) { }
    }

    /**
     * Cles d'API : dans un fichier separe des reglages (qu'on montre ou qu'on copie plus
     * volontiers), avec les droits rw------- la ou le systeme de fichiers les connait.
     * Sans cle, le fichier est supprime.
     */
    private void saveKeys() throws IOException {
        if (claudeKey.isBlank() && openaiKey.isBlank()) { Files.deleteIfExists(KEYS); return; }
        Properties k = new Properties();
        if (!claudeKey.isBlank()) k.setProperty("claude", claudeKey.trim());
        if (!openaiKey.isBlank()) k.setProperty("openai", openaiKey.trim());
        if (!Files.exists(KEYS)) {
            try { Files.createFile(KEYS, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                    java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"))); }
            catch (UnsupportedOperationException e) { Files.createFile(KEYS); }      // Windows : droits du profil
        } else {
            try { Files.setPosixFilePermissions(KEYS, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")); }
            catch (UnsupportedOperationException ignored) { }
        }
        try (Writer w = Files.newBufferedWriter(KEYS)) { k.store(w, "GX Studio - cles d'API de l'assistant IA (ne pas partager)"); }
    }

    /**
     * Dossier de CPCteleraNext (CPCT_PATH) : le reglage, sinon la variable d'environnement CPCT_PATH,
     * sinon le premier dossier habituel ou il est installe (~/cpcteleranext/cpctelera, ~/cpctelera/cpctelera,
     * outils/cpctelera/cpctelera a cote du studio...). null si introuvable. Un dossier convient s'il a
     * tools/scripts/cpct_mkproject et cfg/global_paths.mk.
     */
    public Path cpctPath() {
        List<Path> c = new ArrayList<>();
        if (!cpctelera.isBlank()) c.add(Paths.get(cpctelera.trim()));
        String env = System.getenv("CPCT_PATH");
        if (env != null && !env.isBlank()) c.add(Paths.get(env.trim()));
        Path home = Paths.get(System.getProperty("user.home"));
        for (String d : new String[] {"cpcteleranext", "CPCteleraNext", "cpctelera-next", "cpctelera", "CPCtelera"}) {
            c.add(home.resolve(d).resolve("cpctelera"));
            c.add(home.resolve(d));
        }
        Path gx = templatesDir().toAbsolutePath().getParent();
        if (gx != null) c.add(gx.resolve("outils").resolve("cpctelera").resolve("cpctelera"));
        for (Path d : c) {
            if (Files.isRegularFile(d.resolve("tools/scripts/cpct_mkproject")) && Files.isRegularFile(d.resolve("cfg/global_paths.mk"))) return d;
            Path sub = d.resolve("cpctelera");               // dossier du depot (celui de setup.sh) : son sous-dossier cpctelera
            if (Files.isRegularFile(sub.resolve("tools/scripts/cpct_mkproject")) && Files.isRegularFile(sub.resolve("cfg/global_paths.mk"))) return sub;
        }
        return null;
    }

    /** CPCteleraNext (et pas l'ancien CPCtelera) : le module des cartouches existe. */
    public static boolean isCpctNext(Path cpct) {
        return cpct != null && Files.isRegularFile(cpct.resolve("cfg/modules/cartridge.mk"));
    }

    /** CPCteleraNext compile (setup.sh ou make dans tools/ et dans le dossier) : SDCC et la bibliotheque sont la. */
    public static boolean isCpctBuilt(Path cpct) {
        return cpct != null && Files.isRegularFile(cpct.resolve("cpctelera.lib"))
                && Files.isDirectory(cpct.resolve("tools/sdcc-4.6.0/bin"));
    }

    /**
     * Dossier propose pour les nouveaux projets : Documents/GXStudio-projets (sinon
     * ~/GXStudio-projets). Hors du dossier d'installation (~/gxstudio, %USERPROFILE%\GXStudio),
     * que la desinstallation supprime et que la mise a jour recopie.
     */
    public static Path defaultProjectsDir() {
        Path home = Paths.get(System.getProperty("user.home"));
        Path docs = home.resolve("Documents");
        return (Files.isDirectory(docs) ? docs : home).resolve("GXStudio-projets");
    }

    /** Dossier des modeles : reglage, sinon variable GXSTUDIO_HOME, sinon ./templates. */
    public Path templatesDir() {
        if (!templates.isBlank()) return Paths.get(templates);
        String home = System.getenv("GXSTUDIO_HOME");
        if (home != null) return Paths.get(home, "templates");
        try {
            Path jar = Paths.get(Settings.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            for (Path d = jar.getParent(); d != null; d = d.getParent())
                if (Files.isDirectory(d.resolve("templates"))) return d.resolve("templates");
        } catch (Exception ignored) { }
        return Paths.get("templates");
    }
}
