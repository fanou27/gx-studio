package fr.gxstudio.build;

import fr.gxstudio.model.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/**
 * Creation d'un projet a partir des modeles (templates/).
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class ProjectFactory {

    public static Project create(Path dir, String name, Target target, int ramKb, int mode, Path templates) throws IOException {
        return create(dir, name, target, ramKb, mode, templates, false);
    }

    /** c = true : projet en C (src/main.c + src/main.asm qui assemble le tout). */
    public static Project create(Path dir, String name, Target target, int ramKb, int mode, Path templates, boolean c) throws IOException {
        return create(dir, name, target, ramKb, mode, templates, c, null);
    }

    /** Modeles de jeux (0.6) : nom du dossier templates/games/..., libelle, defilement utilise. */
    public static final List<String[]> GAMES = List.of(
            new String[]{"shmup_h", "Shoot'em up horizontal", "hscroll"},
            new String[]{"shmup_v", "Shoot'em up vertical", "scroll8"},
            new String[]{"platform", "Plateforme", "scroll8"},
            new String[]{"board", "Écran fixe (plateau, labyrinthe)", "noscroll"},
            new String[]{"adventure", "Aventure point & click", "noscroll"},
            new String[]{"enquete", "Enquête / aventure isométrique", "aventure"});

    /** commande lancee avant chaque compilation d'un jeu d'enquete (0.12.0) */
    public static final String ENQUETE_AVANT = "{java} -cp lib/aventure/outils/gen-aventure.jar GenJeu";

    /**
     * game = null : projet de depart habituel ; sinon un modele de jeu (GAMES) : projet en C
     * pour CPC+ / GX4000, mode 0, avec l'API lib/gdk, une scene et ses ressources.
     */
    public static Project create(Path dir, String name, Target target, int ramKb, int mode, Path templates, boolean c, String game) throws IOException {
        if (game != null) return createGame(dir, name, target, ramKb, templates, game);
        if (Files.exists(dir.resolve(Project.FILE))) throw new IOException("Un projet existe deja dans " + dir);
        Files.createDirectories(dir);
        Project p = new Project(dir);
        p.name = name;
        p.target = target;
        p.ramKb = ramKb;
        p.fixRam();
        p.screenMode = mode;
        Map<String, String> vars = Map.of(
                "{{NAME}}", name,
                "{{NAME_UPPER}}", name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 !?:.,'()/+-]", " "),
                "{{TARGET}}", target.label,
                "{{SHORT}}", p.shortName());
        String starter = (target.plus ? "starter-plus" : "starter-cpc") + (c ? "-c" : "");
        copy(templates.resolve(starter), dir, vars);
        copy(templates.resolve("starter-common"), dir, vars);
        updateLib(p, templates);
        Files.createDirectories(p.assets("images"));
        p.save();
        return p;
    }

    private static Project createGame(Path dir, String name, Target target, int ramKb, Path templates, String game) throws IOException {
        String[] g = GAMES.stream().filter(x -> x[0].equals(game)).findFirst()
                .orElseThrow(() -> new IOException("Modele de jeu inconnu : " + game + " (shmup_h, shmup_v, platform, board, adventure)"));
        if (!target.plus) throw new IOException("Les modeles de jeux sont pour le CPC+ et la GX4000 (sprites materiels)");
        if (Files.exists(dir.resolve(Project.FILE))) throw new IOException("Un projet existe deja dans " + dir);
        if (g[2].equals("aventure")) return createEnquete(dir, name, target, ramKb, templates);
        Files.createDirectories(dir);
        Project p = new Project(dir);
        p.name = name;
        p.target = target;
        p.ramKb = ramKb;
        p.fixRam();
        p.screenMode = 0;
        String scroll = switch (g[2]) {
            case "hscroll" -> "        include \"../lib/common/scroll.asm\"  ; defilement horizontal\n        include \"../lib/gdk/gdk_hscroll.asm\"";
            case "scroll8" -> "        include \"../lib/common/scroll8.asm\" ; defilement 8 directions\n        include \"../lib/gdk/gdk_scroll8.asm\"";
            default -> "        include \"../lib/gdk/gdk_noscroll.asm\" ; ecran fixe";
        };
        Map<String, String> vars = Map.of(
                "{{NAME}}", name,
                "{{NAME_UPPER}}", name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 !?:.,'()/+-]", " "),
                "{{TARGET}}", target.label,
                "{{SHORT}}", p.shortName(),
                "{{GAME_LABEL}}", g[1],
                "{{GDK_SCROLL}}", scroll);
        copy(templates.resolve("games/common"), dir, vars);
        copy(templates.resolve("games").resolve(game), dir, vars);
        Files.createDirectories(dir.resolve("lib/gdk"));
        updateLib(p, templates);
        Files.createDirectories(p.assets("images"));
        p.save();
        return p;
    }

    /**
     * Jeu d'enquete / aventure isometrique (0.12.0) : le moteur (lib/aventure : C, assembleur, et les
     * outils GenJeu / GenSalles / GenEnigmes) est fourni par le studio ; le jeu n'est fait que de donnees :
     * assets/salles (images PNG + plan salles.txt), assets/enigmes/enquete.txt (l'enquete), sprites et
     * sons. src/main.asm assemble la cartouche. Un exemple jouable de 3 salles sert de depart.
     */
    private static Project createEnquete(Path dir, String name, Target target, int ramKb, Path templates) throws IOException {
        Files.createDirectories(dir);
        Project p = new Project(dir);
        p.name = name;
        p.target = target;
        p.ramKb = Math.max(64, ramKb);
        p.fixRam();
        p.screenMode = 0;
        p.beforeBuild = ENQUETE_AVANT;
        Path tpl = templates.resolve("games/enquete");
        copyUtf8(tpl, dir);
        // le nom du jeu : en ASCII dans main.asm (ISO-8859-1), en UTF-8 dans les .txt
        for (String f : List.of("src/main.asm", "assets/salles/salles.txt", "assets/enigmes/enquete.txt")) {
            Path x = dir.resolve(f);
            boolean asm = f.endsWith(".asm");
            String t = Files.readString(x, asm ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8);
            String n = asm ? java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replaceAll("[^\\x20-\\x7E]", "") : name;
            Files.writeString(x, t.replace("{{NAME}}", n), asm ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8);
        }
        Files.createDirectories(dir.resolve("lib/aventure"));
        updateLib(p, templates);
        p.save();
        return p;
    }

    /** jeu d'enquete (0.12.0) : le moteur d'aventure et l'enquete en fichier texte */
    public static boolean isEnquete(Project p) {
        return p != null && Files.isRegularFile(p.dir.resolve("assets/enigmes/enquete.txt"));
    }

    /**
     * Projet CPCteleraNext (0.11.0) : cree par cpct_mkproject de CPCteleraNext (-k : cartouche .cpr pour
     * CPC+ / GX4000 ; sinon disquette .dsk pour le CPC), puis complete par GX Studio :
     * src/main.c de depart (templates/cpctelera/cart ou disk), l'ecran de presentation en C
     * (src/gxstudio/), et projet.gxs avec engine=cpctelera. Le Makefile et cfg/ restent ceux de CPCtelera :
     * le projet se compile aussi a la main (make) ou dans un autre editeur.
     * cpct : dossier de CPCteleraNext (Settings.cpctPath()).
     */
    public static Project createCpct(Path dir, String name, Target target, int ramKb, Path templates, Path cpct,
                                     java.util.function.Consumer<String> log) throws IOException, InterruptedException {
        if (cpct == null) throw new IOException("CPCteleraNext introuvable : Outils > Réglages, champ « CPCteleraNext » "
                + "(le dossier cpctelera, qui contient cfg/ et tools/), ou variable CPCT_PATH");
        if (!Settings.isCpctNext(cpct)) throw new IOException(cpct + " est un CPCtelera sans le module des cartouches : "
                + "il faut CPCteleraNext (github.com/Arnaud6128/cpctelera, branche cpctelera_next)");
        if (Files.exists(dir)) throw new IOException("Le dossier existe deja : " + dir + " (cpct_mkproject en cree un nouveau)");
        String folder = dir.getFileName().toString();
        if (!folder.matches("[A-Za-z0-9_-]+")) throw new IOException("Nom de dossier refuse par CPCtelera : " + folder + " (lettres, chiffres, _ et -)");
        Path parent = dir.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        List<String> cmd = new ArrayList<>(List.of("bash", cpct.resolve("tools/scripts/cpct_mkproject").toString()));
        if (target.plus) cmd.add("-k");
        cmd.add("-s");                                    // pas de dossier .vscode
        // PROJNAME (nom du .cpr / .dsk et du binaire AMSDOS) : cpct_mkproject refuse _ ? * @ . % ; : < > , = ( ) [ ] / \
        // (le dossier, lui, peut garder ses _ : le nom de projet est donne a part par -n)
        String pn = folder.replaceAll("[^A-Za-z0-9-]", "");
        if (pn.isEmpty()) pn = "JEU";
        cmd.addAll(List.of("-n", pn));
        cmd.add(folder);
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(parent.toFile()).redirectErrorStream(true);
        pb.environment().put("CPCT_PATH", cpct.toString());
        Process pr = pb.start();
        StringBuilder out = new StringBuilder();
        try (var r = new java.io.BufferedReader(new java.io.InputStreamReader(pr.getInputStream(), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                l = l.replaceAll("\u001B\\[[0-9;]*m", "");
                out.append(l).append('\n');
                if (log != null && !l.isBlank()) log.accept("  " + l);
            }
        }
        if (pr.waitFor() != 0 || !Files.isRegularFile(dir.resolve("cfg/build_config.mk")))
            throw new IOException("cpct_mkproject a echoue :\n" + out);

        Project p = new Project(dir);
        p.name = name;
        p.target = target;
        p.ramKb = ramKb;
        p.fixRam();
        p.screenMode = 1;
        p.engine = Project.CPCT;
        p.mainFile = "src/main.c";
        Map<String, String> vars = Map.of(
                "{{NAME}}", name,
                "{{NAME_UPPER}}", name.toUpperCase(Locale.ROOT),
                "{{TARGET}}", target.label,
                "{{SHORT}}", p.shortName());
        Path tpl = templates.resolve("cpctelera");
        copy(tpl.resolve("common"), dir, vars);
        copy(tpl.resolve(target.plus ? "cart" : "disk"), dir, vars);
        addCpctDebug(dir);
        if (target.plus) addSplashBank(dir);
        p.save();
        return p;
    }

    static final String CPCT_DEBUG_MARK = "# GX Studio : informations de debogage";

    /**
     * Ajoute --debug a la compilation et a l'edition de liens (cfg/build_config.mk) : SDCC ecrit alors
     * obj/PROJNAME.cdb (lignes du C et fonctions -> adresses), que GX Studio lit pour les points d'arret,
     * le pas a pas et le profil. Le code produit ne change pas.
     */
    static void addCpctDebug(Path dir) throws IOException {
        Path cfg = dir.resolve("cfg/build_config.mk");
        String t = Files.readString(cfg, StandardCharsets.ISO_8859_1);
        if (t.contains(CPCT_DEBUG_MARK)) return;
        t += "\n" + CPCT_DEBUG_MARK + " (lignes et fonctions du C -> adresses : obj/$(PROJNAME).cdb).\n"
           + "# Elles ne changent pas le code produit ; les retirer coupe seulement le debogage dans GX Studio.\n"
           + "Z80CCFLAGS    += --debug\n"
           + "Z80CCLINKARGS += --debug\n";
        Files.writeString(cfg, t, StandardCharsets.ISO_8859_1);
    }

    static final String SPLASH_BANK_MARK = "assets/gx_splash.bin";

    /**
     * Cartouche (0.11.1) : l'ecran de presentation compacte (assets/gx_splash.bin, 4,9 Ko) va dans une
     * banque au lieu du programme ; src/banks.h le dit a gx_splash.c (CART_GX_SPLASH_BANK). Le programme
     * est recopie en RAM au demarrage et ne doit pas depasser 16 Ko par banque de programme : 5 Ko gagnes.
     * La banque choisie est la premiere apres celles du programme (PROGRAM_BANKS).
     */
    static void addSplashBank(Path dir) throws IOException {
        Path mk = dir.resolve("cfg/cartridge.mk");
        if (!Files.isRegularFile(mk)) return;
        String t = Files.readString(mk, StandardCharsets.ISO_8859_1);
        if (t.contains(SPLASH_BANK_MARK)) return;
        int bank = 1;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("PROGRAM_BANKS\\s*,\\s*(\\d+)").matcher(t);
        if (m.find()) bank = Integer.parseInt(m.group(1));
        t = t.stripTrailing() + "\n\n# GX Studio : l'ecran de presentation (src/gxstudio/gx_splash.c le lit dans cette banque)\n"
                + "$(eval $(call CARTRIDGE, ADD_BANK_FILE , " + SPLASH_BANK_MARK + " , " + bank + " ))\n";
        Files.writeString(mk, t, StandardCharsets.ISO_8859_1);
    }

    /** Met a jour l'ecran de presentation (src/gxstudio/, et assets/gx_splash.bin en cartouche) d'un projet CPCteleraNext. */
    public static void updateCpctLib(Project p, Path templates) throws IOException {
        copy(templates.resolve("cpctelera/common/src/gxstudio"), p.dir.resolve("src/gxstudio"), Map.of());
        if (p.target.plus) {
            Files.createDirectories(p.dir.resolve("assets"));
            Files.copy(templates.resolve("cpctelera/cart/assets/gx_splash.bin"), p.dir.resolve("assets/gx_splash.bin"), StandardCopyOption.REPLACE_EXISTING);
            addSplashBank(p.dir);
        }
    }

    /**
     * lib/plus/dma.asm d'avant la 0.8.6 : dma_play / dma_stop reecrivaient le DCSR depuis la copie
     * dma_en, ce qui relancait un son termine et pouvait figer le jeu (interruption DMA sans fin).
     * Reconnu a la sequence « ld hl,dma_en / or (hl) » de l'ancien dma_play.
     */
    public static boolean oldDmaLib(Project p) {
        Path f = p.dir.resolve("lib/plus/dma.asm");
        if (!p.target.plus || !Files.isRegularFile(f)) return false;
        try {
            String t = Files.readString(f, StandardCharsets.ISO_8859_1).replaceAll("[ \\t]+", " ").replace("\r", "");
            return t.contains("ld hl,dma_en\n or (hl)");
        } catch (IOException e) { return false; }
    }
    public static final String OLD_DMA_MSG = "ATTENTION : lib/plus/dma.asm date d'avant la 0.8.6 : un son termine peut etre relance "
            + "et figer le jeu (interruption DMA sans fin). Projet > Mettre a jour la bibliotheque (lib/), puis recompiler.";

    /** remplace seulement lib/plus/dma.asm par celui du studio (le reste de lib/ n'est pas touche) */
    public static void fixDmaLib(Project p, Path templates) throws IOException {
        Files.copy(templates.resolve("lib/plus/dma.asm"), p.dir.resolve("lib/plus/dma.asm"), StandardCopyOption.REPLACE_EXISTING);
    }

    /** (Re)copie la bibliotheque adaptee a la cible dans lib/ (common + plus ou cpc). */
    public static void updateLib(Project p, Path templates) throws IOException {
        Path lib = p.dir.resolve("lib");
        copy(templates.resolve("lib/common"), lib.resolve("common"), Map.of());
        String sub = p.target.plus ? "plus" : "cpc";
        copy(templates.resolve("lib").resolve(sub), lib.resolve(sub), Map.of());
        if (Files.isDirectory(templates.resolve("lib/c"))) copy(templates.resolve("lib/c"), lib.resolve("c"), Map.of());
        // API des modeles de jeux (0.6) : seulement pour les projets qui l'utilisent deja
        if (Files.isDirectory(lib.resolve("gdk")) && Files.isDirectory(templates.resolve("lib/gdk")))
            copy(templates.resolve("lib/gdk"), lib.resolve("gdk"), Map.of());
        // moteur d'aventure isometrique (0.12.0) : seulement pour les jeux d'enquete (lib/aventure)
        if (Files.isDirectory(lib.resolve("aventure")) && Files.isDirectory(templates.resolve("lib/aventure")))
            copyUtf8(templates.resolve("lib/aventure"), lib.resolve("aventure"));
        // overscan et grands sprites (0.14.0) : seulement pour les projets qui en ont une copie (lib/combat)
        if (Files.isDirectory(lib.resolve("combat")) && Files.isDirectory(templates.resolve("lib/combat")))
            copyUtf8(templates.resolve("lib/combat"), lib.resolve("combat"));
    }

    /** copie telle quelle (octet pour octet : les sources du moteur d'aventure sont en UTF-8) */
    static void copyUtf8(Path from, Path to) throws IOException {
        try (Stream<Path> s = Files.walk(from)) {
            for (Path f : (Iterable<Path>) s::iterator) {
                Path dst = to.resolve(from.relativize(f).toString());
                if (Files.isDirectory(f)) Files.createDirectories(dst);
                else Files.copy(f, dst, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    static void copy(Path from, Path to, Map<String, String> vars) throws IOException {
        if (!Files.isDirectory(from)) throw new IOException("Modele introuvable : " + from);
        try (Stream<Path> s = Files.walk(from)) {
            for (Path f : (Iterable<Path>) s::iterator) {
                Path dst = to.resolve(from.relativize(f).toString());
                if (Files.isDirectory(f)) { Files.createDirectories(dst); continue; }
                String n = f.getFileName().toString();
                if (n.endsWith(".asm") || n.endsWith(".inc") || n.endsWith(".txt") || n.endsWith(".c") || n.endsWith(".h") || n.endsWith(".scn")) {
                    String t = Files.readString(f, StandardCharsets.ISO_8859_1);
                    for (var e : vars.entrySet()) t = t.replace(e.getKey(), e.getValue());
                    Files.writeString(dst, t, StandardCharsets.ISO_8859_1);
                } else Files.copy(f, dst, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
}
