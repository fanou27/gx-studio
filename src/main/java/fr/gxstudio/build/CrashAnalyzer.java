package fr.gxstudio.build;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Analyse d'un plantage (ou d'un programme fige) a partir de l'etat du Caprice32 corrige :
 * registres, historique des dernieres instructions executees ("hist"), derniers sauts
 * ("jumps"), pile, desassemblage ("dis") et ROM/page visibles ("rom").
 *
 * Le rapport dit ce qui s'est passe (cause probable), ou (lignes de source cliquables),
 * comment on y est arrive (pile d'appels, dernieres lignes executees) et quoi verifier.
 * Toutes les commandes sont bloquantes : appeler run() hors du fil JavaFX.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class CrashAnalyzer {
    /** Une ligne du rapport ; src != null : double-clic = ouvrir la ligne de source. */
    public record Item(String text, Builder.SourceLine src, String style) {
        public Item(String text) { this(text, null, null); }
    }

    /** Rapport : titre (cause probable) et lignes. */
    public static final class Report {
        public String title = "";
        public Builder.SourceLine where;          // ligne a montrer dans l'editeur
        public final List<Item> items = new ArrayList<>();
        void h(String t) { items.add(new Item(t, null, "h")); }
        void t(String t) { items.add(new Item(t)); }
        void s(String t, Builder.SourceLine l) { items.add(new Item(t, l, "src")); }
        void tip(String t) { items.add(new Item("  • " + t, null, "tip")); }
        public String text() {
            StringBuilder sb = new StringBuilder();
            for (Item i : items) sb.append(i.text()).append('\n');
            return sb.toString();
        }
    }

    private final DebugClient c;
    private final Builder map;
    private final boolean cartridge;
    private final Map<String, List<String>> sources = new HashMap<>();
    private List<int[]> ranges = List.of();

    public CrashAnalyzer(DebugClient c, Builder map, boolean cartridge) {
        this.c = c;
        this.map = map;
        this.cartridge = cartridge;
        if (map != null) ranges = map.codeRanges(cartridge);
    }

    // ------------------------------------------------------------------ analyse
    public Report run(String reason, DebugClient.Regs regs) { return run(reason, regs, null); }

    /**
     * cov : profil ("prof save" : 65536 compteurs de 32 bits, cycles executes par adresse) pris
     * pendant l'observation du programme avant la pause (analyse d'un jeu fige), ou null.
     */
    public Report run(String reason, DebugClient.Regs regs, Path cov) {
        Report r = new Report();
        String rl = c.ask("regs");
        if (rl != null && rl.startsWith("REGS ")) regs = DebugClient.Regs.parse(rl);
        int pc = regs.get("PC"), sp = regs.get("SP");
        boolean iff = regs.get("IFF1") != 0;

        int[] hist = words(c.ask("hist 4096"), "HIST");
        List<int[]> jumps = new ArrayList<>();
        String jl = c.ask("jumps 64");
        if (jl != null && jl.startsWith("JUMPS"))
            for (String t : jl.substring(5).trim().split("\\s+"))
                if (t.contains(">")) jumps.add(new int[] { hex(t.substring(0, 4)), hex(t.substring(5)) });
        boolean partial = hist == null;
        if (hist == null) hist = new int[0];
        // CPC : adresses executees dans une ROM ouverte (firmware, BASIC, AMSDOS). Elles chevauchent
        // les adresses du programme (&0000-&3FFF, &C000-&FFFF) mais ce n'est pas son code (Caprice32 >= 0.6.2)
        boolean[] inRom = new boolean[hist.length];
        String hr = cartridge ? null : c.ask("histrom 4096");
        if (hr != null && hr.startsWith("HISTROM ")) {
            String f = hr.substring(8).trim();
            int off = hist.length - f.length();                     // les deux listes finissent au meme instant
            for (int i = 0; i < f.length(); i++) if (i + off >= 0 && i + off < hist.length) inRom[i + off] = f.charAt(i) == '1';
        }
        int romPage = -1;
        boolean romHi = false, romLo = false;
        String ro = c.ask("rom");
        if (ro != null && ro.startsWith("ROM ")) {
            for (String t : ro.split("\\s+")) {
                if (t.startsWith("hi=")) romHi = t.endsWith("1");
                if (t.startsWith("lo=")) romLo = t.endsWith("1");
                if (t.startsWith("page=")) romPage = Integer.parseInt(t.substring(5));
            }
        }

        // derniere instruction executee dans le programme (avant la sortie du code)
        int lastGood = -1, lastGoodIdx = -1;
        boolean crash = reason.startsWith("crash:");
        for (int i = hist.length - 1; i >= 0; i--) {
            if (hist[i] == pc && i == hist.length - 1 && (crash || !inProgram(pc))) continue;
            if (inRom[i]) continue;
            if (inProgram(hist[i])) { lastGood = hist[i]; lastGoodIdx = i; break; }
        }
        String[] lastIns = lastGood >= 0 ? dis(lastGood) : null;      // {octets, texte}
        Builder.SourceLine pcLine = map == null ? null : map.lineAt(pc);
        Builder.SourceLine goodLine = lastGood >= 0 ? map.lineAt(lastGood) : null;

        // ------------------------------------------------------------ diagnostic
        String kind = reason.startsWith("crash:") ? reason.substring(6) : "";
        List<String> tips = new ArrayList<>();
        StringBuilder why = new StringBuilder();
        String insText = lastIns == null ? "" : lastIns[1].toLowerCase(Locale.ROOT).trim();
        boolean inC = goodLine != null && goodLine.file().endsWith(".c");

        switch (kind) {
            case "pc" -> {
                r.title = String.format("Le processeur est sorti du programme : il exécute &%04X", pc);
                why.append(String.format("L'adresse &%04X n'appartient à aucune zone de code du programme%s. ", pc, describeArea(pc, romHi, romPage)));
                Integer otherPage = pageOf(pc);
                if (cartridge && pc >= 0xC000 && otherPage != null && otherPage != romPage) {
                    r.title = String.format("Mauvaise page de cartouche : le code en &%04X est en page %d, mais la page %d est visible", pc, otherPage, romPage);
                    why.setLength(0);
                    why.append(String.format("Cette adresse contient du code de la page %d, or c'est la page %d qui est branchée en &C000-&FFFF au moment du saut : "
                            + "le processeur exécute les octets de la mauvaise page. ", otherPage, romPage));
                    tips.add("Brancher la bonne page avant d'appeler la routine (select_page en assembleur, A = page) ou ranger la routine en page 0 (bank 0) : en C, tout le code va en page 0.");
                    tips.add("Le code appelé par l'interruption doit être en page 0 (ou en RAM) : l'interruption peut tomber pendant qu'une autre page est branchée.");
                } else if (insText.startsWith("ret") && lastGoodIdx > 0 && dis(hist[lastGoodIdx - 1])[1].toLowerCase(Locale.ROOT).trim().startsWith("push")) {
                    // PUSH adresse puis RET : appel par pointeur (c'est ainsi que SDCC appelle un pointeur de fonction)
                    r.title = String.format("Appel par un pointeur de fonction vers une adresse invalide : &%04X", pc);
                    why.append(String.format("Le programme a empilé l'adresse &%04X puis fait RET pour y sauter : c'est un appel par "
                            + "pointeur (tableau de fonctions, pointeur de fonction en C). Le pointeur lu ne contenait pas l'adresse d'une routine : "
                            + "case du tableau qui n'existe pas (index trop grand), pointeur non initialisé ou écrasé.", pc));
                    tips.add("Vérifier que le tableau de fonctions a une case pour chaque valeur possible de l'index (ex. un choix ajouté au catalogue objets.txt sans sa fonction).");
                    tips.add("Ajouter un test de borne avant l'appel, ou une fonction par défaut.");
                } else if (insText.startsWith("ret")) {
                    r.title = String.format("Retour (RET) vers une adresse invalide : &%04X", pc);
                    why.append(String.format("La dernière instruction du programme est un %s : il a repris sur la pile une adresse de retour qui n'en était pas une. "
                            + "La pile était déséquilibrée au moment du RET.", insText.toUpperCase(Locale.ROOT)));
                    tips.add("Vérifier dans la routine que chaque PUSH a son POP (même dans les sorties anticipées : RET Z, RET C...).");
                    tips.add("Un POP de trop, ou un JP vers une routine qui se termine par RET au lieu d'un CALL, produit le même effet.");
                    tips.add("Un tableau écrit hors de ses bornes juste sous la pile (ou une variable locale C trop grande) peut écraser l'adresse de retour.");
                    if (inC) tips.add("En C : chercher un tableau local écrit au-delà de sa taille, ou un pointeur qui écrit au hasard.");
                } else if (insText.matches("jp\\s*\\((hl|ix|iy)\\).*")) {
                    String reg = insText.replaceAll(".*\\((hl|ix|iy)\\).*", "$1").toUpperCase(Locale.ROOT);
                    r.title = String.format("Saut par un pointeur (JP (%s)) vers une adresse invalide : &%04X", reg, pc);
                    why.append(String.format("Le programme a sauté à l'adresse contenue dans %s, qui valait &%04X. Le pointeur (table de routines, "
                            + "pointeur de fonction en C) n'était pas initialisé, ou l'index dans la table dépassait sa taille.", reg, pc));
                    tips.add("Vérifier l'index utilisé pour lire la table de sauts (borne maximale, multiplication par 2).");
                    if (inC) tips.add("En C : un pointeur de fonction nul ou non initialisé, ou un état de machine à états hors de la table.");
                } else if (insText.startsWith("call") || insText.startsWith("jp") || insText.startsWith("jr") || insText.startsWith("rst") || insText.startsWith("djnz")) {
                    r.title = String.format("%s vers une adresse hors du programme : &%04X", insText.split("\\s+")[0].toUpperCase(Locale.ROOT), pc);
                    why.append("La destination n'est pas du code : étiquette mal placée (dans les données), ORG/BANK incorrect, "
                            + "ou routine d'une autre page de cartouche. ");
                    tips.add("Vérifier que l'étiquette appelée est bien dans une section de code et dans la page visible.");
                    if (pc >= 0x4000 && pc < 0xC000) tips.add("Si le programme écrit ou recopie VOLONTAIREMENT du code à cette adresse (saut « jp nnnn » en RAM, "
                            + "routine générée ou copiée), le studio ne peut pas le deviner : déclarez la zone dans le source par un commentaire "
                            + "« ; gx: code-ram début taille » (étiquette ou nombre), par exemple « ; gx: code-ram tr_jp 3 », puis recompilez.");
                    if (pc >= 0x4000 && pc < 0xC000) {
                        StringBuilder z = new StringBuilder();
                        for (int[] cr : map.codeRam) z.append(String.format(" &%04X-&%04X", cr[0], cr[1]));
                        tips.add(map.codeRam.isEmpty()
                                ? "Zones « gx: code-ram » prises en compte à la dernière compilation : AUCUNE (aucun commentaire « ; gx: code-ram » trouvé dans src/ ni lib/ de "
                                    + map.projectDir() + ")."
                                : "Zones « gx: code-ram » prises en compte à la dernière compilation :" + z + " (&" + String.format("%04X", pc) + " n'y est pas).");
                    }
                } else if (lastGood >= 0 && ((pc - lastGood) & 0xFFFF) <= 4 && ((pc - lastGood) & 0xFFFF) > 0) {
                    r.title = String.format("Le code a continué après la fin d'une routine : &%04X", pc);
                    why.append("Aucun saut : le processeur a simplement continué après la dernière instruction de la routine, "
                            + "dans ce qui suit (données, vide). Un RET ou un JP de fin de boucle manque.");
                    tips.add("Ajouter le RET (ou le JP de boucle) qui manque à la fin de la routine montrée ci-dessous.");
                } else if (isInterruptEntry(jumps, pc)) {
                    r.title = String.format("Interruption vers une adresse invalide : &%04X", pc);
                    why.append("Le saut vient d'une interruption : le vecteur (&0038 en IM 1, table I*256 en IM 2) ne pointe pas sur le gestionnaire.");
                    tips.add("En IM 1, &0038 doit contenir un JP vers le gestionnaire (en page 0 ou en RAM, jamais dans une page haute).");
                } else {
                    why.append(lastIns != null ? "Dernière instruction du programme : " + insText.toUpperCase(Locale.ROOT) + ". " : "");
                    tips.add("Regarder la dernière ligne exécutée et les derniers sauts ci-dessous.");
                }
                int lo = pc & 255, hi = pc >> 8;
                if (lo >= 0x20 && lo < 0x7F && hi >= 0x20 && hi < 0x7F && Character.isLetterOrDigit(lo) && Character.isLetterOrDigit(hi))
                    why.append(String.format(" Indice : les deux octets de l'adresse sont du texte (\"%c%c\") — l'adresse a été lue dans une chaîne "
                            + "de caractères, donc au-delà de la fin d'un tableau rangé juste avant.", (char) lo, (char) hi));
                int b = byteAt(pc);
                if (b == 0xFF || b == 0x00) why.append(String.format(" À cette adresse il n'y a que des &%02X (mémoire vide).", b));
            }
            case "sp" -> {
                int lo = sym("VPTR", 0), hi = sym("STACK_TOP", 0xFFFF);
                if (sp > hi) {
                    r.title = String.format("Pile vidée : SP = &%04X, au-dessus du sommet de la pile (&%04X)", sp, hi);
                    why.append("Le programme a dépilé plus qu'il n'avait empilé : un POP ou un RET de trop.");
                    tips.add("Chercher un POP sans PUSH, ou un RET dans le programme principal (qui n'a pas été appelé par CALL).");
                } else {
                    r.title = String.format("Débordement de pile : SP = &%04X, sous la zone de pile (variables jusqu'à &%04X)", sp, lo);
                    why.append("La pile a grandi jusqu'à écraser les variables : appels imbriqués sans fin (récursion), "
                            + "PUSH sans POP dans une boucle, ou grosses variables locales en C.");
                    tips.add("Regarder la pile d'appels ci-dessous : une même routine qui revient plusieurs fois = récursion.");
                    tips.add("Dans une boucle, chaque PUSH doit avoir son POP à chaque tour.");
                    if (inC) tips.add("En C : rendre static les gros tableaux locaux, éviter la récursion.");
                }
            }
            case "halt" -> {
                r.title = "HALT avec les interruptions coupées : le processeur est arrêté pour toujours";
                why.append("HALT attend une interruption ; après un DI, aucune n'arrive et la machine est figée.");
                tips.add("Remettre EI avant le HALT (ou avant gx_wait_frame) : un DI de la routine précédente n'a pas été suivi de son EI.");
            }
            case "reset" -> {
                r.title = "Retour en &0000 : le jeu redémarre";
                why.append("Le programme a sauté en &0000 (redémarrage). En C, c'est souvent l'appel d'un pointeur de fonction nul ; "
                        + "en assembleur, un RST 0, un JP 0 ou un RET qui retrouve 0000 sur la pile.");
                tips.add("Si le redémarrage est voulu (retour au titre), utiliser plutôt un JP vers l'étiquette de départ.");
                if (insText.startsWith("ret")) tips.add("La dernière instruction est un RET : la pile contenait 0000 (pile déséquilibrée).");
            }
            default -> analyzeFreeze(r, why, tips, hist, pc, iff, cov, !cartridge && (pc < 0x4000 && romLo || pc >= 0xC000 && romHi));
        }
        if (partial) why.append(" (Caprice32 sans le correctif GX Studio 0.6.2 : pas d'historique, analyse partielle.)");

        // ------------------------------------------------------------ rapport
        r.h("== " + r.title);
        r.t(why.toString().trim());
        r.t("");
        boolean crashed = !kind.isEmpty();
        if (kind.equals("reset")) r.t("Arrêt en &0000 : adresse de démarrage de la machine");
        else if (pcLine != null && kind.equals("pc") && pageOf(pc) != null && pageOf(pc) != romPage)
            r.s(String.format("Arrêt en &%04X : %s   (ligne de la page %d, qui n'est pas branchée)", pc, srcText(pcLine), pageOf(pc)), pcLine);
        else if (pcLine != null && kind.equals("pc"))
            r.t(String.format("Arrêt en &%04X : %s", pc, describeArea(pc, romHi, romPage).replaceFirst("^ \\(", "").replaceFirst("\\)$", "")));
        else if (pcLine != null) r.s(String.format("Arrêt en &%04X : %s", pc, srcText(pcLine)), pcLine);
        else r.t(String.format("Arrêt en &%04X : %s", pc, describeArea(pc, romHi, romPage).replaceFirst("^ \\(", "").replaceFirst("\\)$", "")));
        if (goodLine != null && (pcLine == null || !goodLine.equals(pcLine)))
            r.s(String.format("Dernière instruction du programme : &%04X %s  →  %s", lastGood, insText.toUpperCase(Locale.ROOT), srcText(goodLine)), goodLine);
        if (lastGood >= 0) {
            String rt = routine(lastGood);
            if (rt != null) r.t("  dans la routine " + rt);
        }

        // pile d'appels
        List<int[]> calls = callChain(sp, sym("STACK_TOP", -1));
        r.t("");
        r.h("Pile d'appels (la plus récente d'abord) :");
        if (calls.isEmpty()) r.t("  (aucune adresse de retour reconnue sur la pile)");
        Map<String, Integer> seen = new LinkedHashMap<>();
        Builder.SourceLine firstUser = null;
        for (int k = 0; k < calls.size(); k++) {
            int[] cl = calls.get(k);
            int same = 1;
            while (k + 1 < calls.size() && calls.get(k + 1)[1] == cl[1]) { k++; same++; }
            Builder.SourceLine l = map.lineAt(cl[1]);
            String rt = routine(cl[1]);
            r.s(String.format("  &%04X  appel depuis %s  %s%s", cl[1], rt == null ? "?" : rt, srcText(l),
                    same > 1 ? "   (×" + same + (k + 1 >= calls.size() ? " au moins : la suite de la pile n'est pas lue" : "") + ")" : ""), l);
            if (rt != null) seen.merge(rt.replaceAll("\\+.*", ""), same, Integer::sum);
            if (firstUser == null && l != null && isUser(l)) firstUser = l;
        }
        // ligne a montrer : celle du programme de l'utilisateur (pas une routine de la bibliotheque)
        Builder.SourceLine at = crashed && !kind.equals("halt") ? goodLine : (pcLine != null ? pcLine : goodLine);
        if (at == null || !isUser(at)) at = firstUser != null ? firstUser : at;
        r.where = at;
        if (at != null && (at != goodLine || crashed)) {
            int pos = r.items.indexOf(r.items.stream().filter(i -> "h".equals(i.style()) && i.text().startsWith("Pile")).findFirst().orElse(null));
            r.items.add(pos < 0 ? r.items.size() : pos - 1, new Item((crashed ? "Ligne du programme en cause : " : "Ligne du programme en cours : ")
                    + srcText(at), at, "src"));
        }
        seen.forEach((n, k) -> { if (k >= 3) tips.add(0, n + " apparaît " + k + " fois dans la pile d'appels : appel récursif ou boucle d'appels sans retour."); });

        // dernieres lignes executees
        r.t("");
        r.h("Dernières lignes exécutées (la plus récente en bas) :");
        List<Builder.SourceLine> trail = new ArrayList<>();
        for (int i = (lastGoodIdx >= 0 ? lastGoodIdx : hist.length - 1); i >= 0 && trail.size() < 14; i--) {
            if (inRom[i]) continue;                                  // firmware : pas une ligne du programme
            Builder.SourceLine l = map.lineAt(hist[i]);
            if (l == null) continue;
            if (!trail.isEmpty() && trail.get(trail.size() - 1).equals(l)) continue;
            if (trail.contains(l) && trail.size() > 2) continue;
            trail.add(l);
        }
        Collections.reverse(trail);
        if (trail.isEmpty()) r.t("  (historique indisponible)");
        for (Builder.SourceLine l : trail) r.s("  " + srcText(l), l);

        // derniers sauts
        if (!jumps.isEmpty()) {
            r.t("");
            r.h("Derniers sauts (de → vers) :");
            StringBuilder sb = new StringBuilder("  ");
            int n = 0;
            for (int i = Math.max(0, jumps.size() - 10); i < jumps.size(); i++) {
                int[] j = jumps.get(i);
                sb.append(String.format("&%04X→&%04X%s  ", j[0], j[1], inProgram(j[1]) ? "" : "(!)"));
                if (++n % 5 == 0) sb.append("\n  ");
            }
            r.t(sb.toString().stripTrailing());
        }

        // registres et pile
        r.t("");
        r.h("Registres :");
        r.t(String.format("  PC=%04X SP=%04X AF=%04X BC=%04X DE=%04X HL=%04X IX=%04X IY=%04X  interruptions %s, IM %d",
                pc, sp, regs.get("AF"), regs.get("BC"), regs.get("DE"), regs.get("HL"), regs.get("IX"), regs.get("IY"),
                iff ? "permises" : "COUPÉES (DI)", regs.get("IM")));
        byte[] st = c.askMemory(sp - 4, 20);
        if (st.length >= 20) {
            StringBuilder sb = new StringBuilder("  pile : ");
            for (int i = 0; i < 20; i += 2) {
                int w = (st[i] & 255) | (st[i + 1] & 255) << 8;
                sb.append(i == 4 ? "[" : "").append(String.format("%04X", w)).append(i == 4 ? "]" : "").append(' ');
            }
            r.t(sb + " ([..] = mot en SP ; les 2 mots avant : dernières valeurs dépilées)");
        }
        if (cartridge && romPage >= 0) r.t(String.format("  page de cartouche visible en &C000 : %d%s", romPage, romHi ? "" : " (ROM haute fermée : RAM visible)"));

        if (!tips.isEmpty()) {
            r.t("");
            r.h("À vérifier :");
            for (String t : tips) r.tip(t);
        }
        return r;
    }

    /** Programme fige (pause manuelle) : boucle sans fin, attente d'une interruption... */
    private void analyzeFreeze(Report r, StringBuilder why, List<String> tips, int[] hist, int pc, boolean iff, Path cov, boolean inRom) {
        int n = hist.length;
        Set<Integer> distinct = new HashSet<>();
        for (int a : hist) distinct.add(a);
        // couverture : lignes executees pendant l'observation (1 s)
        Set<Builder.SourceLine> covLines = new LinkedHashSet<>();
        int covAddrs = -1;
        if (cov != null) {
            try {
                java.nio.ByteBuffer cv = java.nio.ByteBuffer.wrap(Files.readAllBytes(cov)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                covAddrs = 0;
                for (int a = 0; a < 65536 && cv.remaining() >= 4; a++)
                    if (cv.getInt() != 0 && inProgram(a)) {
                        covAddrs++;
                        Builder.SourceLine l = map.lineAt(a);
                        if (l != null) covLines.add(l);
                    }
            } catch (Exception ignored) { }
        }
        List<Builder.SourceLine> user = covLines.stream().filter(CrashAnalyzer::isUser).toList();
        int b = byteAt(pc);
        String gs = c.ask("guard state");
        if ("GUARD 1".equals(gs)) {
            r.title = "Le programme n'a pas encore démarré";
            why.append(cartridge ? "Le processeur n'est encore jamais entré dans le code de la cartouche."
                    : "La machine est encore dans le BASIC ou le firmware : le RUN\"" + " n'a pas été tapé, la disquette n'a pas été lue, "
                    + "ou le programme a été chargé à une autre adresse (regarder l'écran de l'émulateur : message d'erreur du BASIC ?).");
            return;
        }
        boolean busy = cov != null && covAddrs >= 0 && user.size() > 12;
        if (n > 200 && distinct.size() <= 64 && !iff && !busy) {
            r.title = String.format("Boucle sans fin, interruptions coupées : les %d dernières instructions tournent sur %d adresses", n, distinct.size());
            why.append("Le programme tourne en rond dans quelques lignes avec les interruptions coupées (DI) : "
                    + "si la boucle attend une variable changée par l'interruption (frame_count, drapeau d'image), elle ne finira jamais.");
            tips.add("Remettre EI avant la boucle d'attente (un DI précédent n'a pas eu son EI).");
            tips.add("Lignes de la boucle : " + loopLines(distinct));
            return;
        }
        if (b == 0x76 && iff && cov == null) {
            r.title = "Le programme attend la prochaine interruption (HALT) : il n'est pas planté";
            why.append("HALT avec interruptions permises : c'est l'attente normale de l'image suivante.");
            return;
        }
        if (cov != null && covAddrs >= 0 && user.isEmpty() && iff) {
            r.title = "Le programme attend dans la bibliothèque depuis au moins 1 seconde";
            why.append("Pendant l'observation de 1 s, aucune ligne de src/ ne s'est exécutée : le jeu est dans une routine "
                    + "de lib/ (attente d'images, d'une touche, son...), appelée depuis la ligne en cours ci-dessous. "
                    + "Interruptions permises : ce n'est pas un plantage si l'attente est voulue (pause, fin de partie) ; "
                    + "s'il n'en sort jamais, vérifier le nombre d'images ou la touche attendue à cet appel.");
            return;
        }
        if (cov != null && covAddrs >= 0 && user.size() <= 12) {
            r.title = String.format("Pendant 1 seconde, le programme n'a exécuté que %d ligne(s) de src/ : il tourne en boucle", user.size());
            why.append("Observation de 1 s avant la pause : toujours les mêmes lignes. Si le jeu attend une touche ou la manette, "
                    + "c'est normal ; sinon la condition de sortie de cette boucle n'est jamais remplie.");
            if (user.isEmpty()) why.append(" Aucune ligne de src/ et interruptions coupées : le programme est bloqué dans la bibliothèque (lib/), "
                    + "appelée depuis la ligne en cours ci-dessous.");
            for (Builder.SourceLine l : user) tips.add("ligne exécutée : " + srcText(l));
            if (!iff) tips.add("Les interruptions sont coupées (DI) : une attente d'image ou de variable changée par l'interruption ne finira jamais.");
            tips.add("Vérifier la condition de sortie (compteur, drapeau, touche attendue) ; mettre un point d'arrêt sur la ligne et regarder les variables.");
            return;
        }
        if (inRom) {
            r.title = String.format("Arrêté dans la ROM (firmware/BASIC) en &%04X", pc);
            why.append("Le programme était dans un appel au firmware (ou est revenu au BASIC). Les lignes ci-dessous disent d'où il venait.");
            return;
        }
        if (!inProgram(pc)) {
            r.title = String.format("Le processeur exécute &%04X, hors du programme", pc);
            why.append("Arrêté en dehors du code du programme (données, mémoire vide). S'il ne revient jamais au programme, "
                    + "c'est un plantage : les derniers sauts montrent d'où il est sorti.");
            return;
        }
        r.title = "Pas de plantage détecté";
        why.append(cov != null ? String.format("Pendant 1 s, le programme a exécuté %d lignes de src/ différentes : il tourne normalement. ", user.size())
                : "Le programme exécute normalement des lignes variées. ");
        why.append("S'il se comporte mal, l'erreur est dans la logique du jeu : regarder les dernières lignes exécutées et les variables, "
                + "ou poser un point d'arrêt.");
    }

    private String loopLines(Set<Integer> addrs) {
        Set<String> s = new LinkedHashSet<>();
        for (int a : new TreeSet<>(addrs)) { Builder.SourceLine l = map.lineAt(a); if (l != null) s.add(short_(l)); }
        return s.isEmpty() ? "?" : String.join(", ", s.stream().limit(8).toList());
    }

    // ------------------------------------------------------------------ outils
    private boolean inProgram(int a) {
        for (int[] r : ranges) if (a >= r[0] && a <= r[1]) return true;
        return map != null && map.lineAt(a) != null;
    }

    /** Ligne ecrite par l'utilisateur (src/), pas une routine de lib/ ni un fichier genere. */
    private static boolean isUser(Builder.SourceLine l) {
        return !l.file().startsWith("lib/") && !l.file().startsWith("build/") && !l.file().contains("/lib/");
    }

    private Integer pageOf(int a) {
        for (int[] r : ranges) if (a >= r[0] && a <= r[1] && r[2] >= 0) return r[2];
        return null;
    }

    private boolean isInterruptEntry(List<int[]> jumps, int pc) {
        if (jumps.isEmpty()) return false;
        int[] j = jumps.get(jumps.size() - 1);
        return j[1] == pc && (pc == 0x38 || jumps.size() > 1 && jumps.get(jumps.size() - 2)[1] == 0x38);
    }

    private String describeArea(int a, boolean romHi, int page) {
        String var = dataLabel(a);
        if (var != null) return " (c'est la variable ou la donnée " + var + ")";
        if (a >= 0xC000 && (!cartridge || !romHi)) return " (mémoire écran)";
        if (a >= 0xC000) return " (page de cartouche " + page + ")";
        if (a >= 0x4000 && cartridge && a < 0x5000) return " (RAM des sprites / registres ASIC)";
        if (a >= 0x4000) return " (RAM : variables ou zone libre)";
        return " (zone basse)";
    }

    /** Etiquette de donnees (EQU, VAR, ou etiquette hors code) a l'adresse ou juste avant. */
    private String dataLabel(int a) {
        if (map == null || a < (cartridge ? 0x4000 : 0x100)) return null;     // pas les constantes (EQU 0, 1...)
        String best = null;
        int bestA = -1;
        for (Map.Entry<String, Integer> e : map.symbols.entrySet()) {
            int v = e.getValue();
            if (v <= a && v > bestA && a - v < 64 && !map.labels.contains(e.getKey()) && !e.getKey().equals("VPTR")) { best = e.getKey(); bestA = v; }
        }
        return best == null ? null : cName(best).toLowerCase(Locale.ROOT) + (a > bestA ? "+" + (a - bestA) : "");
    }

    /** "routine+n (fichier:ligne)" pour une adresse du programme. */
    private String routine(int a) {
        if (map == null) return null;
        String best = null;
        int bestA = -1;
        for (Map.Entry<String, Integer> e : map.symbols.entrySet()) {
            int v = e.getValue();
            String k = e.getKey();
            if (v <= a && v > bestA && a - v < 4096 && map.labels.contains(k) && !k.startsWith(".") && !map.shadowed.contains(k)
                    && !k.matches(".*\\.(L\\d+|__L.*|D_.*)") && !k.matches("(?i).*\\.@?\\w*\\d+\\$?$") ) { bestA = v; best = k; }
        }
        if (best == null) return null;
        return cName(best).toLowerCase(Locale.ROOT) + (a > bestA ? "+" + (a - bestA) : "");
    }

    private static String cName(String s) {
        String r = s.replaceFirst("^(?i)m_.*?__", "");
        if (r.length() != s.length()) return r;
        return s.startsWith("_") && s.length() > 1 && !s.startsWith("__") ? s.substring(1) : s;
    }

    /** Adresses de retour sur la pile : {position dans la pile, adresse de l'appel}. */
    private List<int[]> callChain(int sp, int top) {
        List<int[]> out = new ArrayList<>();
        int len = top > sp ? Math.min(160, top - sp) : 96;
        byte[] st = c.askMemory(sp, len);
        for (int i = 0; i + 1 < st.length && out.size() < 12; i += 2) {
            int w = (st[i] & 255) | (st[i + 1] & 255) << 8;
            if (!inProgram(w) || w < 3) continue;
            byte[] b = c.askMemory(w - 3, 3);
            if (b.length < 3) continue;
            int op = b[0] & 255, last = b[2] & 255;
            boolean call = op == 0xCD || (op & 0xC7) == 0xC4;          // CALL nn, CALL cc,nn
            boolean rst = (last & 0xC7) == 0xC7;                        // RST n (1 octet)
            if (call) out.add(new int[] { sp + i, w - 3 });
            else if (rst) out.add(new int[] { sp + i, w - 1 });
        }
        return out;
    }

    private String[] dis(int a) {
        String l = c.ask(String.format("dis %04X 1", a));
        if (l == null || !l.startsWith("DIS ")) {
            // Caprice32 sans "dis" : reconnaitre au moins les instructions de saut
            int b = byteAt(a);
            String t = b == 0xC9 ? "ret" : (b & 0xC7) == 0xC0 ? "ret cc" : b == 0xE9 ? "jp (hl)" : b == 0xCD ? "call" : b == 0xC3 ? "jp" : "?";
            return new String[] { String.format("%02X", b), t };
        }
        String[] p = l.substring(4).split(":", 3);
        return new String[] { p.length > 1 ? p[1] : "", p.length > 2 ? p[2] : "" };
    }

    private int byteAt(int a) {
        byte[] b = c.askMemory(a, 1);
        return b.length > 0 ? b[0] & 255 : -1;
    }

    private int sym(String n, int def) {
        if (map == null) return def;
        Integer v = map.symbols.get(n);
        return v == null ? def : v;
    }

    private String srcText(Builder.SourceLine l) {
        if (l == null) return "";
        String t = "";
        try {
            List<String> src = sources.computeIfAbsent(l.file(), f -> {
                try { return Files.readAllLines(map.projectDir().resolve(f), StandardCharsets.UTF_8); }
                catch (Exception e) {
                    try { return Files.readAllLines(map.projectDir().resolve(f), StandardCharsets.ISO_8859_1); } catch (Exception e2) { return List.of(); }
                }
            });
            if (l.line() >= 1 && l.line() <= src.size()) t = src.get(l.line() - 1).strip();
        } catch (Exception ignored) { }
        t = t.replaceAll("\\s{2,}", "  ");
        if (t.length() > 80) t = t.substring(0, 77) + "...";
        return short_(l) + "   " + t;
    }

    private String short_(Builder.SourceLine l) {
        return l.file().substring(l.file().lastIndexOf('/') + 1) + ":" + l.line();
    }

    private static int[] words(String l, String head) {
        if (l == null || !l.startsWith(head)) return null;
        String b = l.substring(head.length()).trim();
        if (b.isEmpty()) return new int[0];
        String[] t = b.split("\\s+");
        int[] r = new int[t.length];
        for (int i = 0; i < t.length; i++) r[i] = hex(t[i]);
        return r;
    }

    private static int hex(String s) { return Integer.parseInt(s.trim(), 16); }

    // ------------------------------------------------------------------ gardes
    /** Commandes "guard" a envoyer au debut d'une session (detection automatique des plantages). */
    public static List<String> guardCommands(Builder b, boolean cartridge) {
        List<String> cmds = new ArrayList<>();
        List<int[]> rs = b.codeRanges(cartridge);
        if (rs.isEmpty()) return cmds;
        StringBuilder sb = new StringBuilder("guard code");
        for (int[] r : rs) sb.append(String.format(" %04X-%04X", r[0], r[1])).append(r[2] >= 0 ? ":" + r[2] : "");
        if (!cartridge) sb.append(" 0000-003F B900-BFFF");      // CPC : vecteurs RST et sauts du firmware en RAM
        cmds.add(sb.toString());
        cmds.add("guard rom " + (cartridge ? 0 : 1));
        Integer top = b.symbols.get("STACK_TOP"), vp = b.symbols.get("VPTR");
        if (top != null && vp != null && vp < top) cmds.add(String.format("guard sp %04X %04X", vp, top));
        else cmds.add("guard sp 0000 FFFF");
        cmds.add("guard halt 1");
        cmds.add("guard reset 1");
        // CPC (disquette) : gardes armees au lancement du programme (RUN"), pas pendant le BASIC
        Integer entry = cartridge ? null : b.symbols.get("CPC_START");
        cmds.add(entry != null ? String.format("guard arm %04X", entry) : "guard arm");
        return cmds;
    }
}
