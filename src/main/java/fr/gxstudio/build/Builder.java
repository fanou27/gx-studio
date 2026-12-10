package fr.gxstudio.build;

import fr.gxstudio.gen.AssetCompiler;
import fr.gxstudio.model.Project;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.*;
import java.util.stream.Stream;

/**
 * Construction d'un projet :
 * 1. ressources -> build/ (AssetCompiler) ;
 * 2. copie des sources dans build/stage/ en y ajoutant une etiquette locale
 *    ".__lF_L" devant chaque ligne de code (meme ligne : les numeros de ligne
 *    des erreurs restent justes) : rasm donne ainsi l'adresse de chaque ligne,
 *    pour les points d'arret et le pas a pas ;
 * 2 bis. code C (CCompiler : SDCC puis traduction pour rasm) ;
 * 3. rasm -> .cpr ou .dsk + symboles ;
 * 4. fichier de symboles pour Caprice32 (etiquettes + points d'arret) et
 *    carte lignes <-> adresses (debogage depuis le studio).
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class Builder {
    public record Message(Path file, int line, String text, boolean error) {
        @Override public String toString() {
            return (file != null ? file.getFileName() + ":" + line + " : " : "") + text;
        }
    }

    public final List<Message> messages = new ArrayList<>();
    public final Map<String, Integer> symbols = new LinkedHashMap<>();
    /** Noms des etiquettes (adresses de code ou de donnees), sans les EQU. */
    public final Set<String> labels = new HashSet<>();
    /** Etiquettes d'une page recouverte par une autre aux memes adresses (voir readSymbols). */
    public final Set<String> shadowed = new HashSet<>();
    public final List<Integer> breakpointAddrs = new ArrayList<>();
    /** Carte des lignes : "fichier:ligne" -> adresse, et adresse -> lignes. */
    public final Map<String, Integer> addrOfLine = new HashMap<>();
    public final TreeMap<Integer, List<SourceLine>> linesAtAddr = new TreeMap<>();
    /** Adresses des lignes de source, par page (bank rasm) : zones de code pour la detection des plantages. */
    public final Map<Integer, TreeSet<Integer>> lineAddrsByBank = new TreeMap<>();
    private final List<String> lineFiles = new ArrayList<>();
    private final Set<String> emitting = new HashSet<>();
    public boolean ok;
    private final Project p;
    private final Settings settings;
    private final Consumer<String> log;

    public Builder(Project p, Settings s, Consumer<String> log) { this.p = p; this.settings = s; this.log = log; }

    /**
     * Commande « avant_compilation » du projet (0.11.4). Ses lignes « fichier:ligne: message »
     * deviennent des messages du studio (double-clic : on va a la ligne) ; « erreur » dans le
     * message en fait une erreur. Code de retour different de 0 : la compilation s'arrete.
     */
    private boolean beforeBuild() throws IOException, InterruptedException {
        if (p.beforeBuild.isBlank()) return true;
        String java = Paths.get(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java").toString();
        List<String> cmd = new ArrayList<>();
        String avant = p.beforeBuild;
        // jeux d'enquete (0.12.0) : les outils compiles (gen-aventure.jar) se lancent avec un JRE ; la forme
        // « java lib/aventure/outils/GenJeu.java » demande un JDK : on prend le jar s'il est la
        if (avant.contains("lib/aventure/outils/GenJeu.java") && Files.isRegularFile(p.dir.resolve("lib/aventure/outils/gen-aventure.jar")))
            avant = avant.replace("lib/aventure/outils/GenJeu.java", "-cp lib/aventure/outils/gen-aventure.jar GenJeu");
        Matcher m = Pattern.compile("\"([^\"]*)\"|(\\S+)").matcher(avant);
        while (m.find()) cmd.add((m.group(1) != null ? m.group(1) : m.group(2)).replace("{java}", java));
        log.accept("== Avant la compilation : " + p.beforeBuild);
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(p.dir.toFile()).redirectErrorStream(true);
        pb.environment().remove("JAVA_TOOL_OPTIONS");
        pb.environment().remove("_JAVA_OPTIONS");
        Process pr;
        try { pr = pb.start(); }
        catch (IOException e) {
            messages.add(new Message(p.dir.resolve(Project.FILE), 1, "avant_compilation : impossible de lancer « " + cmd.get(0) + " » (" + e.getMessage() + ")", true));
            log.accept("  impossible de lancer : " + e.getMessage());
            return false;
        }
        Pattern msg = Pattern.compile("^([^:\\s][^:]*?):(\\d+):\\s*(.*)$");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream(), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith("Picked up ")) continue;          // bavardage de la JVM
                log.accept("  " + l);
                Matcher mm = msg.matcher(l);
                if (mm.matches() && !mm.group(1).contains(" "))
                    messages.add(new Message(p.dir.resolve(mm.group(1)), Integer.parseInt(mm.group(2)), mm.group(3),
                            mm.group(3).toLowerCase(Locale.ROOT).contains("erreur")));
            }
        }
        int code = pr.waitFor();
        if (code != 0) {
            log.accept("== ÉCHEC avant la compilation (code " + code + ")");
            if (messages.stream().noneMatch(Message::error))
                messages.add(new Message(p.dir.resolve(Project.FILE), 1, "avant_compilation : la commande a échoué (code " + code + ")", true));
            return false;
        }
        return true;
    }

    private static final Pattern ERR = Pattern.compile("\\[(.+?):(\\d+)\\]\\s*(.*)");
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;]*m");

    /** breakpoints : fichier (relatif au projet, ex. src/main.asm) -> lignes (1 = premiere). */
    public boolean build(Map<String, Set<Integer>> breakpoints) throws IOException, InterruptedException {
        ok = false;
        messages.clear();
        if (!beforeBuild()) return false;
        if (p.isCpct()) return buildCpct(breakpoints);
        log.accept("== Ressources (sprites, palettes, sons, images)");
        AssetCompiler ac = new AssetCompiler(p);
        ac.compile();
        for (String m : ac.messages) { messages.add(new Message(null, 0, m, false)); log.accept("  " + m); }
        if (ProjectFactory.oldDmaLib(p)) {
            messages.add(new Message(p.dir.resolve("lib/plus/dma.asm"), 1, ProjectFactory.OLD_DMA_MSG, false));
            log.accept("  " + ProjectFactory.OLD_DMA_MSG);
        }

        Path stage = p.build().resolve("stage");
        deleteTree(stage);
        lineFiles.clear();
        Map<String, int[]> lineLabels = new HashMap<>();          // etiquette de ligne -> {fichier, ligne}
        for (String dir : List.of("src", "lib")) {
            Path from = p.dir.resolve(dir);
            if (!Files.isDirectory(from)) continue;
            try (Stream<Path> s = Files.walk(from)) {
                for (Path f : (Iterable<Path>) s.sorted()::iterator) {
                    Path rel = p.dir.relativize(f), to = stage.resolve(rel.toString());
                    if (Files.isDirectory(f)) { Files.createDirectories(to); continue; }
                    if (!f.toString().endsWith(".asm")) { Files.copy(f, to); continue; }
                    int fi = lineFiles.size();
                    lineFiles.add(rel.toString().replace('\\', '/'));
                    List<String> lines = Files.readAllLines(f, StandardCharsets.ISO_8859_1);
                    // une etiquette locale (".__lF_L") devant chaque ligne de code, sur la meme ligne :
                    // les numeros de ligne des erreurs restent justes, et rasm donne l'adresse de chaque ligne
                    int depth = 0;
                    for (int i = 0; i < lines.size(); i++) {
                        String t = lines.get(i).replaceAll(";.*", "").trim().toLowerCase(Locale.ROOT);
                        if (t.matches("(.*\\s)?(macro|repeat|rept|while|struct|function)(\\s.*)?")) { depth++; continue; }
                        if (t.matches("(.*\\s)?(mend|endm|endmacro|rend|endrepeat|endr|wend|endwhile|endstruct|endfunction)(\\s.*)?")) { depth = Math.max(0, depth - 1); continue; }
                        if (depth > 0 || !isCode(lines.get(i))) continue;
                        String lab = "__l" + fi + "_" + (i + 1);
                        lines.set(i, "." + lab + " : " + lines.get(i));
                        lineLabels.put(lab.toUpperCase(Locale.ROOT), new int[]{fi, i + 1});
                    }
                    Files.write(to, lines, StandardCharsets.ISO_8859_1);
                }
            }
        }
        // code C (src/*.c, lib/c/*.c) : SDCC -> build/c_code.asm
        if (CCompiler.hasC(p)) {
            log.accept("== C (SDCC)");
            CCompiler cc = new CCompiler(p, settings, log);
            boolean cok = cc.compile(lineFiles.size());
            messages.addAll(cc.messages);
            if (!cok) { log.accept("== ECHEC (C)"); return false; }
            lineFiles.addAll(cc.files);
            lineLabels.putAll(cc.lineLabels);
        }
        // build/ vu depuis stage/ : lien vers le dossier build (gen.asm, *.bin)
        Path link = stage.resolve("build");
        try { Files.createSymbolicLink(link, p.build().toAbsolutePath()); }
        catch (Exception e) { copyFlat(p.build(), link); }

        Path main = stage.resolve(p.mainFile);
        String radix = p.build().resolve(p.shortName().toLowerCase(Locale.ROOT)).toAbsolutePath().toString();
        List<String> cmd = new ArrayList<>(List.of(settings.rasm, main.getFileName().toString(),
                "-o", radix, "-s", "-sa", "-eo"));     // -sa : etiquettes, locales, EQU et variables
        for (String d : p.defines.split("[,\\s]+")) if (!d.isBlank()) cmd.add("-D" + d.trim());
        log.accept("== " + String.join(" ", cmd));
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(main.getParent().toFile()).redirectErrorStream(true);
        if (!p.target.plus) Files.deleteIfExists(p.output());     // la disquette est recreee
        Process proc;
        try { proc = pb.start(); }
        catch (IOException e) {
            messages.add(new Message(null, 0, "rasm introuvable (" + settings.rasm + ") : voir Reglages", true));
            log.accept("ERREUR : rasm introuvable (" + settings.rasm + ")");
            return false;
        }
        int errors = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.ISO_8859_1))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = ANSI.matcher(line).replaceAll("");
                if (line.isBlank()) continue;
                log.accept(line);
                Matcher m = ERR.matcher(line.trim());
                if (m.matches()) {
                    Path src = main.getParent().resolve(m.group(1)).normalize();
                    Path real = src.startsWith(stage) ? p.dir.resolve(stage.relativize(src).toString()) : src;
                    boolean warn = m.group(3).toLowerCase(Locale.ROOT).startsWith("warning");
                    messages.add(new Message(real, Integer.parseInt(m.group(2)), m.group(3), !warn));
                    if (!warn) errors++;
                }
            }
        }
        int code = proc.waitFor();
        ok = code == 0 && errors == 0;
        if (ok) readSymbols(Paths.get(radix + ".sym"), lineLabels, breakpoints);
        if (ok) readCodeRam();
        log.accept(ok ? "== OK : " + p.output() : "== ECHEC (" + Math.max(errors, 1) + " erreur(s))");
        return ok;
    }

    // ================================================================ projets CPCteleraNext (0.11.0)
    /** fichier:ligne: [colonne:] message (SDCC, sdcpp, sdasz80 recents) */
    private static final Pattern CPCT_MSG = Pattern.compile("^([^:\\s][^:]*?\\.(?:c|h|s|asm|inc)):(\\d+):(?:\\d+:)?\\s*(.*)$");
    /** ?ASxxxx-Error-<x> in line N of fichier (anciens sdasz80) */
    private static final Pattern CPCT_AS = Pattern.compile("\\?ASxxxx-(Error|Warning)-<(.*?)>\\s*in line (\\d+) of (\\S+)(.*)");

    /**
     * Projet CPCteleraNext : « make » dans le dossier du projet, avec CPCT_PATH sur la ligne de commande
     * (il l'emporte sur celui ecrit par cpct_mkproject dans cfg/build_config.mk : le projet suit le
     * CPCteleraNext des Reglages, meme s'il a ete deplace). Les messages de SDCC, de sdasz80, de
     * l'editeur de liens et du Makefile vont dans l'onglet Problemes. Puis obj/PROJNAME.cdb (--debug)
     * donne les adresses des lignes du C et des fonctions, comme la table des symboles de rasm.
     */
    private boolean buildCpct(Map<String, Set<Integer>> breakpoints) throws IOException, InterruptedException {
        Path cpct = settings.cpctPath();
        if (cpct == null) {
            messages.add(new Message(null, 0, "CPCteleraNext introuvable : Outils > Réglages, champ « CPCteleraNext » (dossier cpctelera), ou variable CPCT_PATH", true));
            log.accept("ERREUR : CPCteleraNext introuvable (Outils > Reglages)");
            return false;
        }
        if (!Settings.isCpctBuilt(cpct)) {
            messages.add(new Message(null, 0, "CPCteleraNext n'est pas compilé dans " + cpct + " : lancer setup.sh dans le dossier du dépôt (voir la documentation, chapitre CPCteleraNext)", true));
            log.accept("ERREUR : CPCteleraNext pas encore compile (" + cpct + ") : lancer son setup.sh");
            return false;
        }
        Path out = p.output();
        long before = Files.exists(out) ? Files.getLastModifiedTime(out).toMillis() : 0;
        String path = cpct.toString().replace('\\', '/');
        List<String> cmd = List.of("make", "CPCT_PATH=" + (path.endsWith("/") ? path : path + "/"));
        log.accept("== CPCteleraNext : " + String.join(" ", cmd) + "   (" + cpct + ")");
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(p.dir.toFile()).redirectErrorStream(true);
        pb.environment().put("CPCT_PATH", path);
        Process proc;
        try { proc = pb.start(); }
        catch (IOException e) {
            messages.add(new Message(null, 0, "make introuvable : sudo apt install make (Linux) ; sous Windows, CPCteleraNext demande Cygwin", true));
            log.accept("ERREUR : make introuvable");
            return false;
        }
        int errors = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.ISO_8859_1))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = ANSI.matcher(line).replaceAll("");
                if (line.isBlank()) continue;
                log.accept(line);
                String t = line.trim();
                Matcher m = CPCT_MSG.matcher(t), a = CPCT_AS.matcher(t);
                if (m.matches()) {
                    String text = m.group(3);
                    String low = text.toLowerCase(Locale.ROOT);
                    boolean warn = low.startsWith("warning") || low.startsWith("note") || low.startsWith("info");
                    if (!warn && !low.contains("error")) continue;                  // ligne de contexte (« in expansion of ... »)
                    messages.add(new Message(p.dir.resolve(m.group(1)).normalize(), Integer.parseInt(m.group(2)), text, !warn));
                    if (!warn) errors++;
                } else if (a.matches()) {
                    boolean warn = a.group(1).equals("Warning");
                    messages.add(new Message(p.dir.resolve(a.group(4)).normalize(), Integer.parseInt(a.group(3)),
                            a.group(1).toLowerCase(Locale.ROOT) + " <" + a.group(2) + ">" + a.group(5), !warn));
                    if (!warn) errors++;
                } else if (t.contains("<<ERROR>>") || t.startsWith("?ASlink-Error") || t.matches("(?i).*undefined global.*")
                        || t.matches("make(\\[\\d+\\])?: \\*\\*\\*.*")) {
                    messages.add(new Message(null, 0, t, true));
                    errors++;
                } else if (t.startsWith("?ASlink-Warning") || t.contains("<<WARNING>>")) {
                    messages.add(new Message(null, 0, t, false));
                }
            }
        }
        int code = proc.waitFor();
        ok = code == 0 && errors == 0 && Files.exists(out);
        if (ok && Files.getLastModifiedTime(out).toMillis() < before) ok = false;
        if (code == 0 && errors == 0 && !Files.exists(out)) {
            messages.add(new Message(null, 0, "make n'a pas produit " + out.getFileName() + " : vérifier PROJNAME et TARGET dans cfg/build_config.mk", true));
            log.accept("== ECHEC : " + out.getFileName() + " absent");
        }
        if (ok) readCdb(breakpoints);
        log.accept(ok ? "== OK : " + out : "== ECHEC (" + Math.max(errors, 1) + " erreur(s))");
        return ok;
    }

    /**
     * obj/PROJNAME.cdb (SDCC --debug, edition de liens) : « L:C$fichier.c$ligne$niveau$bloc:ADRESSE » donne
     * l'adresse d'une ligne du C, « L:G$fonction$0_0$0:ADRESSE » celle d'une fonction ou d'une variable
     * globale (F$ : statique de fichier). Les adresses sont en hexadecimal. Le nom du fichier n'a pas de
     * dossier : il est retrouve dans src/ (le premier de ce nom).
     */
    private void readCdb(Map<String, Set<Integer>> breakpoints) throws IOException {
        symbols.clear(); labels.clear(); breakpointAddrs.clear(); addrOfLine.clear(); linesAtAddr.clear();
        lineAddrsByBank.clear(); shadowed.clear(); lineFiles.clear(); emitting.clear(); codeRam.clear();
        Path cdb = p.dir.resolve("obj").resolve(p.cpctName() + ".cdb");
        if (!Files.exists(cdb))
            log.accept("  (pas de " + p.dir.relativize(cdb) + " : ajouter --debug a Z80CCFLAGS et Z80CCLINKARGS dans cfg/build_config.mk "
                    + "pour les points d'arret et le pas a pas dans le C)");
        Map<String, String> rel = new HashMap<>();            // main.c -> src/main.c
        try (Stream<Path> st = Files.walk(p.dir.resolve("src"))) {
            for (Path f : (Iterable<Path>) st::iterator)
                if (Files.isRegularFile(f)) rel.putIfAbsent(f.getFileName().toString(), p.dir.relativize(f).toString().replace('\\', '/'));
        }
        StringBuilder cap = new StringBuilder("; symboles pour Caprice32 (GX Studio, projet CPCteleraNext)\n");
        Pattern line = Pattern.compile("^L:C\\$([^$]+)\\$(\\d+)\\$[^:]*:([0-9A-Fa-f]+)$");
        Pattern glob = Pattern.compile("^L:G\\$([^$]+)\\$[^:]*:([0-9A-Fa-f]+)$");     // fonctions et variables globales
        Pattern stat = Pattern.compile("^L:F[^$]*\\$([^$]+)\\$[^:]*:([0-9A-Fa-f]+)$"); // variables static d'un fichier
        Map<String, TreeMap<Integer, Integer>> byFile = new HashMap<>();
        for (String l : Files.exists(cdb) ? Files.readAllLines(cdb, StandardCharsets.ISO_8859_1) : List.<String>of()) {
            Matcher m = line.matcher(l.trim());
            if (m.matches()) {
                String f = rel.getOrDefault(m.group(1), "src/" + m.group(1));
                int ln = Integer.parseInt(m.group(2)), addr = Integer.parseInt(m.group(3), 16) & 0xFFFF;
                Integer old = addrOfLine.get(f + ":" + ln);
                if (old == null || addr < old) addrOfLine.put(f + ":" + ln, addr);   // premiere instruction de la ligne
                linesAtAddr.computeIfAbsent(addr, k -> new ArrayList<>()).add(new SourceLine(f, ln));
                lineAddrsByBank.computeIfAbsent(0, k -> new TreeSet<>()).add(addr);
                byFile.computeIfAbsent(f, k -> new TreeMap<>()).merge(ln, addr, Math::min);
                continue;
            }
            Matcher g = glob.matcher(l.trim());
            if (!g.matches()) g = stat.matcher(l.trim());
            if (g.matches() && !g.group(1).startsWith("__")) {
                String name = g.group(1).toUpperCase(Locale.ROOT);   // (le debogueur cherche en majuscules, comme rasm)
                int addr = Integer.parseInt(g.group(2), 16) & 0xFFFF;
                symbols.putIfAbsent(name, addr);
                labels.add(name);
                cap.append(String.format("al  $%04x .%s%n", addr, name.toLowerCase(Locale.ROOT)));
            }
        }
        // obj/PROJNAME.noi (editeur de liens) : tous les symboles, bibliotheque CPCtelera comprise
        // (DEF _cpct_memcpy 0x9BD3), et les zones (s__CODE, l__CODE) : le code de la bibliotheque n'a pas
        // de ligne de C, mais le programme a le droit d'y aller (sinon la detection des plantages s'arrete
        // au premier appel de cpct_...).
        Path noi = p.dir.resolve("obj").resolve(p.cpctName() + ".noi");
        Map<String, Integer> area = new HashMap<>();
        if (Files.exists(noi)) {
            for (String l : Files.readAllLines(noi, StandardCharsets.ISO_8859_1)) {
                String[] w = l.trim().split("\\s+");
                if (w.length < 3 || !w[0].equals("DEF")) continue;
                int v;
                try { v = Integer.decode(w[2]); } catch (NumberFormatException e) { continue; }
                if (w[1].startsWith("s__") || w[1].startsWith("l__")) { area.put(w[1], v); continue; }
                if (w[1].startsWith(".") || w[1].contains("$")) continue;
                String name = (w[1].startsWith("_") ? w[1].substring(1) : w[1]).toUpperCase(Locale.ROOT);
                if (name.isEmpty() || symbols.containsKey(name)) continue;
                symbols.put(name, v & 0xFFFF);
                labels.add(name);
                cap.append(String.format("al  $%04x .%s%n", v & 0xFFFF, name.toLowerCase(Locale.ROOT)));
            }
            // vecteur d'interruption en RAM (&0038) : EI : RET ecrit par cart/cpct_cart_crt0.s ou par
            // cpct_disableFirmware, ou le gestionnaire de cpct_setInterruptHandler (un saut vers le programme)
            codeRam.add(new int[] { 0x0038, 0x003F, -1 });
            for (String a : List.of("CODE", "HOME", "GSINIT", "GSFINAL")) {
                Integer st = area.get("s__" + a), len = area.get("l__" + a);
                if (st != null && len != null && len > 0) codeRam.add(new int[] { st & 0xFFFF, Math.min(0xFFFF, st + len - 1), -1 });
            }
        }
        // chaque ligne du C produit des octets (SDCC n'ecrit dans le .cdb que les lignes qui en produisent)
        byFile.forEach((f, m) -> m.keySet().forEach(ln -> emitting.add(f + ":" + ln)));
        breakpoints.forEach((file, set) -> set.forEach(ln -> {
            Integer a = addressOf(file, ln);
            if (a != null && !breakpointAddrs.contains(a)) breakpointAddrs.add(a);
        }));
        for (int a : breakpointAddrs) cap.append(String.format("b  $%04x%n", a));
        Files.createDirectories(p.build());
        Files.writeString(p.build().resolve("caprice.sym"), cap.toString());
        log.accept("  debogage : " + addrOfLine.size() + " lignes de C, " + symbols.size() + " symboles (" + p.dir.relativize(cdb)
                + (Files.exists(noi) ? ", " + p.dir.relativize(noi) : "") + ")");
        for (int[] r : codeRam) log.accept(String.format("  code : &%04X-&%04X", r[0], r[1]));
        if (!breakpointAddrs.isEmpty()) log.accept("  points d'arret : " + breakpointAddrs.stream().map(a -> String.format("&%04X", a)).toList());
    }

    private static boolean isCode(String l) {
        String t = l.replaceAll(";.*", "").trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return false;
        if (t.matches("^[a-z_.@][\\w.@]*:?\\s*$")) return false;            // etiquette seule
        if (t.matches("^var\\s.*")) return false;                         // VAR nom,taille : reserve de la RAM, pas de code
        if (t.matches(".*\\b(equ|macro|mend|endm|include|incbin|org|if|ifdef|ifndef|else|endif|repeat|rend|bank|buildcpr|save|assert|print|struct|endstruct)\\b.*")) return false;
        return !t.startsWith("=") && !t.contains("=");
    }

    private void readSymbols(Path sym, Map<String, int[]> lineLabels, Map<String, Set<Integer>> breakpoints) throws IOException {
        symbols.clear();
        labels.clear();
        breakpointAddrs.clear();
        addrOfLine.clear();
        linesAtAddr.clear();
        lineAddrsByBank.clear();
        if (!Files.exists(sym)) return;
        shadowed.clear();
        StringBuilder cap = new StringBuilder("; symboles pour Caprice32 (GX Studio)\n");
        List<String> all = Files.readAllLines(sym, StandardCharsets.ISO_8859_1);
        // Pages de cartouche aux memes adresses (ex. : page 0 = demarrage en ROM, page 1 =
        // programme recopie en RAM en &0000) : pour retrouver une ligne ou une routine a partir
        // d'une adresse (profil, pile, debogueur), la page de numero le plus grand l'emporte ;
        // celle qu'elle recouvre ne sert qu'au demarrage.
        Map<Integer, int[]> range = new HashMap<>();
        for (String l : all) {
            String[] s = l.trim().split("\\s+");
            if (s.length < 4 || !s[1].startsWith("#") || !s[3].equals("L") || !s[2].matches("B\\d+")) continue;
            int addr = Integer.parseInt(s[1].substring(1), 16) & 0xFFFF;
            int[] r = range.computeIfAbsent(Integer.parseInt(s[2].substring(1)), k -> new int[] { addr, addr });
            r[0] = Math.min(r[0], addr);
            r[1] = Math.max(r[1], addr);
        }
        for (String l : all) {
            String[] s = l.trim().split("\\s+");
            if (s.length < 2 || !s[1].startsWith("#")) continue;
            int addr = Integer.parseInt(s[1].substring(1), 16) & 0xFFFF;
            String name = s[0];
            int bank = s.length >= 3 && s[2].matches("B\\d+") ? Integer.parseInt(s[2].substring(1)) : 0;
            boolean hidden = false;
            for (Map.Entry<Integer, int[]> r : range.entrySet())
                if (r.getKey() > bank && addr >= r.getValue()[0] && addr <= r.getValue()[1]) hidden = true;
            int dot = name.lastIndexOf('.');
            String leaf = dot >= 0 ? name.substring(dot + 1) : name;
            int[] fl = lineLabels.get(leaf);
            if (fl != null) {
                lineAddrsByBank.computeIfAbsent(bank, k -> new TreeSet<>()).add(addr);
                addrOfLine.put(lineFiles.get(fl[0]) + ":" + fl[1], addr);
                if (!hidden) linesAtAddr.computeIfAbsent(addr, k -> new ArrayList<>()).add(new SourceLine(lineFiles.get(fl[0]), fl[1]));
                continue;
            }
            if (leaf.startsWith("__BP_")) continue;
            symbols.put(name, addr);
            if (hidden) shadowed.add(name);
            boolean label = s.length < 4 || s[3].equals("L");      // A = EQU, V = variable rasm : pas pour Caprice32
            if (label) labels.add(name);
            if (label) cap.append(String.format("al  $%04x .%s%n", addr, name.toLowerCase(Locale.ROOT)));
        }
        // lignes qui produisent des octets : l'adresse de la ligne de code suivante (meme fichier) est plus grande
        Map<String, TreeMap<Integer, Integer>> byFile = new HashMap<>();
        addrOfLine.forEach((k, a) -> {
            int c = k.lastIndexOf(':');
            byFile.computeIfAbsent(k.substring(0, c), x -> new TreeMap<>()).put(Integer.parseInt(k.substring(c + 1)), a);
        });
        emitting.clear();
        byFile.forEach((f, m) -> {
            Map.Entry<Integer, Integer> prevE = null;
            for (Map.Entry<Integer, Integer> e : m.entrySet()) {
                if (prevE != null && !prevE.getValue().equals(e.getValue())) emitting.add(f + ":" + prevE.getKey());
                prevE = e;
            }
            if (prevE != null) emitting.add(f + ":" + prevE.getKey());
        });
        breakpoints.forEach((file, set) -> set.forEach(ln -> {
            Integer a = addressOf(file, ln);
            if (a != null && !breakpointAddrs.contains(a)) breakpointAddrs.add(a);
        }));
        for (int a : breakpointAddrs) cap.append(String.format("b  $%04x%n", a));
        Files.writeString(p.build().resolve("caprice.sym"), cap.toString());
        if (!breakpointAddrs.isEmpty()) log.accept("  points d'arret : " + breakpointAddrs.stream().map(a -> String.format("&%04X", a)).toList());
    }

    /**
     * Zones ou le programme a le droit de s'executer : {debut, fin, page}. Une zone par page :
     * de la premiere a la derniere ligne de la page (le code sans ligne connue, bibliotheque
     * du C, REPEAT deroules, reste dedans), plus 256 octets apres la derniere ligne ; page = -1
     * si aucune page de cartouche n'est exigee (code sous &C000, ou disquette).
     */
    /** zones de code en RAM declarees dans le source : « ; gx: code-ram debut taille » (0.8.8) */
    public final List<int[]> codeRam = new ArrayList<>();
    private static final Pattern CODE_RAM = Pattern.compile(";\\s*gx:\\s*code-ram\\s+([\\w.#&$]+)\\s*[, ]\\s*([\\w.#&$]+)", Pattern.CASE_INSENSITIVE);

    /**
     * Code ecrit ou recopie en RAM par le programme pendant qu'il tourne (saut « jp nnnn » en RAM,
     * routine generee ou copiee) : rasm ne le voit pas, la garde « hors du programme » l'arreterait.
     * Le source le declare par un commentaire « ; gx: code-ram debut taille » (etiquette ou nombre,
     * #hex, &hex ou decimal), lu dans src/ et lib/.
     */
    private void readCodeRam() {
        codeRam.clear();
        for (String dir : List.of("src", "lib")) {
            Path d = p.dir.resolve(dir);
            if (!Files.isDirectory(d)) continue;
            try (var st = Files.walk(d)) {
                for (Path f : (Iterable<Path>) st::iterator) {
                    String n = f.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (!Files.isRegularFile(f) || !(n.endsWith(".asm") || n.endsWith(".inc"))) continue;
                    List<String> lines = Files.readAllLines(f, StandardCharsets.ISO_8859_1);
                    for (int i = 0; i < lines.size(); i++) {
                        Matcher m = CODE_RAM.matcher(lines.get(i));
                        if (!m.find()) continue;
                        Integer a = value(m.group(1)), len = value(m.group(2));
                        String where = p.dir.relativize(f) + ":" + (i + 1);
                        if (a == null || len == null || len <= 0) {
                            log.accept("  " + where + " : gx: code-ram ignore (etiquette inconnue ou taille nulle) : " + m.group(1) + " " + m.group(2));
                            messages.add(new Message(f, i + 1, "gx: code-ram : étiquette inconnue ou taille nulle (" + m.group(1) + " " + m.group(2) + ")", false));
                            continue;
                        }
                        codeRam.add(new int[] { a & 0xFFFF, Math.min(0xFFFF, a + len - 1), -1 });
                    }
                }
            } catch (IOException ignored) { }
        }
        if (!codeRam.isEmpty()) {
            StringBuilder sb = new StringBuilder("  code en RAM (gx: code-ram) :");
            for (int[] r : codeRam) sb.append(String.format(" &%04X-&%04X", r[0], r[1]));
            log.accept(sb.toString());
        }
    }

    private Integer value(String t) {
        try {
            if (t.startsWith("#") || t.startsWith("&") || t.startsWith("$")) return Integer.parseInt(t.substring(1), 16);
            if (t.matches("0[xX][0-9a-fA-F]+")) return Integer.parseInt(t.substring(2), 16);
            if (t.matches("\\d+")) return Integer.parseInt(t);
        } catch (NumberFormatException e) { return null; }
        Integer v = symbols.get(t.toUpperCase(Locale.ROOT));
        return v != null ? v : symbols.get(t);
    }

    public List<int[]> codeRanges(boolean cartridge) {
        List<int[]> r = new ArrayList<>(codeRam);
        lineAddrsByBank.forEach((bank, set) -> {
            int lo = -1, hi = -1;
            for (int a : set) {
                if (lo >= 0 && cartridge && lo < 0xC000 && a >= 0xC000) { r.add(range(lo, hi, bank, cartridge)); lo = -1; }
                if (lo < 0) lo = a;
                hi = a;
            }
            if (lo >= 0) r.add(range(lo, hi, bank, cartridge));
        });
        return r;
    }

    private static int[] range(int lo, int hi, int bank, boolean cartridge) {
        int end = Math.min(0xFFFF, hi + 256);
        if (lo < 0xC000 && end >= 0xC000 && cartridge) end = 0xBFFF;   // la page haute est verifiee a part
        return new int[] { lo, end, cartridge && lo >= 0xC000 ? bank : -1 };
    }

    /** Dossier du projet (le profil y relit les lignes de source). */
    public Path projectDir() { return p.dir; }

    /** Une ligne de source (fichier relatif au projet, ligne a partir de 1). */
    public record SourceLine(String file, int line) { }

    /** Adresse d'une ligne, ou de la premiere ligne de code qui la suit (null si aucune). */
    public Integer addressOf(String file, int line) {
        for (int l = line; l < line + 200; l++) {
            Integer a = addrOfLine.get(file + ":" + l);
            if (a != null) return a;
        }
        return null;
    }

    /**
     * Ligne de source correspondant a une adresse : la ligne qui commence exactement a cette
     * adresse (la derniere si plusieurs : les lignes sans octets, comme un appel de VAR, partagent
     * l'adresse de la suivante), sinon la ligne precedente la plus proche (instruction au milieu
     * d'une macro). null si l'adresse est hors du programme (ROM, firmware...).
     */
    public SourceLine lineAt(int addr) {
        Map.Entry<Integer, List<SourceLine>> e = linesAtAddr.floorEntry(addr);
        if (e == null || addr - e.getKey() > 64) return null;
        SourceLine best = null;
        boolean bestEmits = false;
        for (SourceLine s : e.getValue()) {
            boolean emits = emitting.contains(s.file() + ":" + s.line());
            if (best == null || emits && !bestEmits || emits == bestEmits && s.file().equals(best.file()) && s.line() > best.line()) {
                best = s;
                bestEmits = emits;
            }
        }
        return best;
    }
    static void deleteTree(Path d) throws IOException {
        if (!Files.exists(d, LinkOption.NOFOLLOW_LINKS)) return;
        try (Stream<Path> s = Files.walk(d)) {
            for (Path f : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
        }
    }

    private static void copyFlat(Path from, Path to) throws IOException {
        Files.createDirectories(to);
        try (Stream<Path> s = Files.list(from)) {
            for (Path f : s.toList()) if (Files.isRegularFile(f)) Files.copy(f, to.resolve(f.getFileName()), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
