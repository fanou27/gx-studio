package fr.gxstudio.ui;

import fr.gxstudio.ui.SymbolIndex.Kind;
import fr.gxstudio.ui.SymbolIndex.Sym;

import java.nio.file.Paths;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/**
 * Ce que l'assistant IA sait de la bibliotheque du projet. Un modele de langage ne connait
 * ni gx.h ni les routines de lib/ : laisse a lui-meme, il invente des fonctions plausibles.
 * Deux garde-fous, a partir des symboles de la completion (SymbolIndex) :
 *   1. relevantApi : joint a la question la vraie documentation des entrees qui la
 *      concernent, puis la liste des autres signatures tant qu'il reste de la place ;
 *   2. check : relit le code de la reponse et signale ce qui n'existe pas (fonction
 *      gx_... inconnue en C, cible de CALL inconnue en assembleur).
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public final class AiContext {
    private AiContext() { }

    /** Nombre d'entrees detaillees au plus (les suivantes n'ont que leur signature). */
    static final int MAX_DETAILED = 10;

    /** Mots de la question (sans accent) -> morceaux de noms de la bibliotheque. */
    private static final Map<String, List<String>> SYNONYMS = new HashMap<>();
    static {
        syn("spr sprite", "sprite", "sprites", "lutin", "lutins", "personnage", "joueur", "ennemi", "ennemis", "vaisseau");
        syn("sound psg dma", "son", "sons", "bruit", "bruitage", "musique", "melodie", "audio", "note");
        syn("fire", "tir", "tirer", "feu", "bouton", "boutons");
        syn("hud", "panneau", "score", "vies", "vie", "compteur");
        syn("joy key", "manette", "manettes", "joystick", "bouton", "boutons", "touche", "touches", "clavier", "tir", "fleche", "fleches", "direction");
        syn("text print", "texte", "ecrire", "afficher", "affiche", "score", "message", "lettre", "lettres", "chiffre", "nombre");
        syn("palette ink pal", "couleur", "couleurs", "palette", "encre", "encres", "teinte");
        syn("map tile", "carte", "niveau", "decor", "tuile", "tuiles", "fond", "scrolling", "defilement", "plateforme");
        syn("solid", "collision", "collisions", "solide", "mur", "murs", "obstacle");
        syn("anim", "animation", "animations", "animer", "image");
        syn("raster", "raster", "rasters", "degrade", "ciel", "bande", "bandes");
        syn("wait frame", "attendre", "attente", "pause", "vitesse", "temps", "synchro", "boucle");
        syn("rand", "hasard", "aleatoire", "aleatoires");
        syn("screen", "ecran");
        syn("clear", "effacer", "efface", "vider", "nettoyer");
        syn("blit", "copier", "bloc", "dessiner", "dessin");
        syn("init boot", "initialiser", "initialisation", "demarrage", "demarrer", "main");
    }
    private static void syn(String frags, String... words) {
        List<String> f = List.of(frags.split(" "));
        for (String w : words) SYNONYMS.computeIfAbsent(w, k -> new ArrayList<>()).addAll(f);
    }

    /** Vrai pour ce qui vient de la bibliotheque ou des ressources generees (pas le code du projet ni les mots du langage). */
    static boolean fromLibrary(Sym s) {
        if (s.kind() == Kind.INSTRUCTION || s.kind() == Kind.DIRECTIVE || s.kind() == Kind.KEYWORD) return false;
        String o = s.origin() == null ? "" : s.origin();
        return o.startsWith("bibliothèque") || o.startsWith("ressources") || o.startsWith("configuration");
    }

    // ================================================================ 1. extrait a joindre

    /**
     * Extrait de la bibliotheque a joindre a une question : d'abord, en detail, les entrees
     * que la question nomme ou evoque ; ensuite les signatures des autres, puis seulement
     * leurs noms, jusqu'a maxChars. Chaine vide si le projet n'a pas de bibliotheque connue.
     */
    public static String relevantApi(List<Sym> symbols, String text, int maxChars) {
        return relevantApi(symbols, text, "", maxChars);
    }

    /**
     * @param text     la question : ce qu'elle nomme ou evoque passe en premier
     * @param attached le code joint (selection, fichier) : ce qu'il utilise deja vient ensuite
     */
    public static String relevantApi(List<Sym> symbols, String text, String attached, int maxChars) {
        return relevantApi(symbols, Map.of(), text, attached, maxChars);
    }

    /** @param structs structures de la bibliotheque, nom -> texte (SymbolIndex.structs) : celles qui servent sont jointes en entier */
    public static String relevantApi(List<Sym> symbols, Map<String, String> structs, String text, String attached, int maxChars) {
        List<Sym> lib = symbols.stream().filter(AiContext::fromLibrary).toList();
        if (lib.isEmpty()) return "";
        Set<String> words = words(text);
        Set<String> frags = new HashSet<>();
        for (String w : words) frags.addAll(SYNONYMS.getOrDefault(w, List.of()));
        Set<String> used = new HashSet<>();
        Matcher im = IDENT.matcher(attached);
        while (im.find()) used.add(im.group());
        record Scored(Sym s, int score) { }
        List<Scored> scored = new ArrayList<>();
        for (Sym s : lib) {
            int sc = score(s, text, words, frags) + (used.contains(s.name()) ? 15 : 0);
            // une ressource generee (son, image, numero d'objet) n'a rien a detailler : seulement si la question la nomme
            if (generated(s) && sc < 100) sc = 0;
            scored.add(new Scored(s, sc));
        }
        scored.sort(Comparator.comparingInt((Scored x) -> -x.score));   // tri stable : ordre de la bibliotheque a egalite

        // 1. en detail : ce que la question nomme ou evoque (la moitie de la place au plus)
        StringBuilder out = new StringBuilder();
        Set<String> done = new HashSet<>();
        int n = 0;
        for (Scored x : scored) {
            if (x.score <= 0 || n >= MAX_DETAILED) break;
            String d = detailed(x.s);
            if (out.length() + d.length() > maxChars / 2 && n > 0) break;
            out.append(d).append('\n');
            done.add(x.s.name());
            n++;
        }

        // 1 bis. les structures que nomment la question, le code joint ou les entrees detaillees : avec leurs champs
        if (!structs.isEmpty()) {
            String seen = text + "\n" + attached + "\n" + out;
            StringBuilder st = new StringBuilder();
            List<String> otherTypes = new ArrayList<>();
            for (Map.Entry<String, String> e : structs.entrySet()) {
                boolean named = Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(e.getKey()) + "(?![A-Za-z0-9_])").matcher(seen).find();
                if (named && st.length() + e.getValue().length() <= maxChars / 3) st.append(e.getValue()).append("\n\n");
                else otherTypes.add(e.getKey());
            }
            if (st.length() > 0) out.append("Structures de la bibliothèque (champs exacts) :\n").append(st);
            if (!otherTypes.isEmpty()) out.append("Autres structures : ").append(String.join(", ", otherTypes)).append("\n\n");
        }

        // 2. les autres fonctions : signature et resume, sinon signature seule, sinon le nom
        List<Sym> calls = new ArrayList<>(), names = new ArrayList<>(), gen = new ArrayList<>();
        for (Sym s : lib) {
            if (done.contains(s.name())) continue;
            if (generated(s)) gen.add(s);
            else if (s.callable()) calls.add(s);
            else names.add(s);
        }
        if (!calls.isEmpty()) {
            int room = maxChars - out.length();
            int full = 0, bare = 0;
            for (Sym s : calls) { full += shortSig(s, true).length() + 3; bare += shortSig(s, false).length() + 3; }
            boolean withSummary = full <= room;
            out.append(n > 0 ? "Les autres fonctions de la bibliothèque :\n" : "Fonctions de la bibliothèque :\n");
            List<String> left = new ArrayList<>();
            for (Sym s : calls) {
                String line = "  " + shortSig(s, withSummary) + "\n";
                if (withSummary || bare <= room || out.length() + line.length() <= maxChars) out.append(line);
                else left.add(s.name());
            }
            if (!left.isEmpty()) out.append("Existent aussi : ").append(String.join(", ", left)).append('\n');
        }
        // 3. variables, constantes et types : leurs noms
        if (!names.isEmpty()) out.append("Variables, constantes et types : ").append(cutList(names.stream().map(Sym::name).toList(), 1500)).append('\n');
        // 4. ressources du projet : les sons par leur nom (GX_SOUND), le reste tel quel
        if (!gen.isEmpty()) {
            Set<String> all = new LinkedHashSet<>();
            for (Sym s : gen) all.add(s.name());
            List<String> sounds = new ArrayList<>(), other = new ArrayList<>();
            for (String name : all) {
                if (name.endsWith("_OFS") && all.contains(base(name) + "_CH") && all.contains(base(name) + "_SPEED")) sounds.add(base(name));
                else if ((name.endsWith("_CH") || name.endsWith("_SPEED")) && all.contains(base(name) + "_OFS")) continue;
                else other.add(name);
            }
            if (!sounds.isEmpty()) out.append("Sons du projet, à jouer avec GX_SOUND(NOM) : ").append(String.join(", ", sounds)).append('\n');
            if (!other.isEmpty()) out.append("Ressources et réglages du projet : ").append(cutList(other, 1500)).append('\n');
        }
        return out.toString();
    }

    /** Symbole ecrit par le studio a la compilation (build/gen.h, gen.asm, config.h). */
    private static boolean generated(Sym s) {
        String o = s.origin() == null ? "" : s.origin();
        return o.startsWith("ressources") || o.startsWith("configuration");
    }

    private static String base(String name) { return name.substring(0, name.lastIndexOf('_')); }

    private static String cutList(List<String> names, int max) {
        StringBuilder b = new StringBuilder();
        int i = 0;
        for (; i < names.size(); i++) {
            if (b.length() + names.get(i).length() > max) break;
            b.append(i > 0 ? ", " : "").append(names.get(i));
        }
        if (i < names.size()) b.append("… (").append(names.size() - i).append(" autres)");
        return b.toString();
    }

    /**
     * Mots a chercher dans la bibliotheque pour corriger une liste de problemes : les noms
     * inventes, decoupes ("gx_draw_frame() : ..." donne "gx draw frame"). Ils n'existent pas,
     * mais ce qui leur ressemble est sans doute ce que le modele cherchait.
     */
    public static String topic(List<String> problems) {
        StringBuilder q = new StringBuilder();
        for (String p : problems) {
            Matcher m = IDENT.matcher(p.startsWith("call ") ? p.substring(5) : p);
            if (m.find()) q.append(m.group().replace('_', ' ')).append(' ');
        }
        return q.toString();
    }

    private static int score(Sym s, String text, Set<String> words, Set<String> frags) {
        int sc = 0;
        String name = s.name(), ln = name.toLowerCase(Locale.ROOT);
        if (Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(name) + "(?![A-Za-z0-9_])").matcher(text).find()) sc += 100;
        List<String> parts = new ArrayList<>(List.of(ln.split("[_.]+")));
        parts.remove("gx");
        for (String p : parts) {
            if (p.length() < 3) continue;
            if (words.contains(p)) sc += 30;                 // "sprite" dans la question, gx_sprite dans la bibliotheque
            if (frags.contains(p)) sc += 20;                 // "lutin" -> spr, sprite
            else for (String f : frags) if (f.length() >= 3 && p.startsWith(f)) { sc += 10; break; }
        }
        if (sc == 0 && !s.summary().isEmpty()) {             // sinon : mots de la question dans le resume
            Set<String> sum = words(s.summary());
            int hits = 0;
            for (String w : words) if (w.length() >= 5 && sum.contains(w)) hits++;
            sc += Math.min(hits, 3) * 4;
        }
        if (sc > 0 && s.kind() == Kind.FUNCTION || sc > 0 && s.kind() == Kind.ROUTINE) sc += 2;   // a egalite, une fonction avant une constante
        return sc;
    }

    /** Mots trop generaux pour designer une entree de la bibliotheque ("ligne par ligne" n'appelle pas gx_clear_lines). */
    private static final Set<String> STOP = Set.of("ligne", "lignes", "fonction", "fonctions", "code", "programme", "explique", "expliquer",
            "fait", "faire", "fais", "cette", "comment", "pourquoi", "ecris", "ecrire", "ajoute", "ajouter", "modifie", "modifier", "corrige",
            "avec", "sans", "dans", "pour", "quand", "puis", "plus", "moins", "tout", "tous", "toute", "toutes", "les", "des", "une", "est",
            "que", "qui", "sur", "par", "pas", "veux", "peux", "doit", "jeu", "valeur", "valeurs", "numero", "nombre", "premiere", "position",
            "debut", "fin", "partir", "entre", "chaque", "autre", "autres", "aussi", "utilise", "utiliser", "donne", "met", "mettre");

    /** Mots en minuscules, sans accent, de 3 lettres au moins, hors mots trop generaux. */
    static Set<String> words(String text) {
        String t = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        Set<String> out = new HashSet<>();
        for (String w : t.split("[^a-z0-9]+")) if (w.length() >= 3 && !STOP.contains(w)) out.add(w);
        return out;
    }

    private static String shortSig(Sym s, boolean withSummary) {
        String sig = s.sig() == null ? s.name() : s.sig().replaceAll("\\s+", " ").trim();
        String sum = withSummary ? firstSentence(s.summary()) : "";
        String line = sum.isEmpty() ? sig : sig + "   -- " + sum;
        return line.length() > 150 ? line.substring(0, 147) + "..." : line;
    }

    private static String detailed(Sym s) {
        StringBuilder b = new StringBuilder();
        b.append(s.sig() == null ? s.name() : s.sig().replaceAll("\\s+", " ").trim()).append('\n');
        if (!s.summary().isEmpty()) b.append("    ").append(s.summary()).append('\n');
        if (s.params() != null) for (SymbolIndex.Param p : s.params()) if (!p.doc().isEmpty() && !p.doc().endsWith(p.name())) b.append("    ").append(p.name()).append(" : ").append(p.doc()).append('\n');
        if (s.ret() != null && !s.ret().isEmpty()) b.append("    résultat : ").append(s.ret()).append('\n');
        if (s.target() != null && s.target().equals("plus")) b.append("    (CPC+ / GX4000 seulement)\n");
        if (s.target() != null && s.target().equals("cpc")) b.append("    (CPC classique seulement)\n");
        if (s.examples() != null && !s.examples().isEmpty()) b.append("    exemple : ").append(s.examples().get(0)).append('\n');
        return b.toString();
    }

    private static String firstSentence(String s) {
        if (s == null || s.isEmpty()) return "";
        int p = s.indexOf(". ");
        return p > 0 ? s.substring(0, p + 1) : s;
    }

    // ================================================================ 2. controle de la reponse

    private static final Pattern CODE_BLOCK = Pattern.compile("```[A-Za-z0-9_+-]*\\n(.*?)(```|\\z)", Pattern.DOTALL);
    private static final Pattern IDENT = Pattern.compile("[A-Za-z_]\\w*");
    private static final Pattern ASM_CALL = Pattern.compile(
            "(?im)^(?:\\s*[A-Za-z_.@][\\w.@]*\\s*:)?\\s*call\\s+(?:(?:n?z|n?c|p[oe]?|m)\\s*,\\s*)?([A-Za-z_][\\w.]*)\\s*$");

    /**
     * Ce que le code de la reponse utilise et qui n'existe pas.
     * En C : tout identificateur au prefixe de la bibliotheque (gx_, GX_, JOY_...) absent des
     * symboles connus. En assembleur : toute cible de CALL qui n'est ni dans la bibliotheque,
     * ni dans le projet, ni definie dans la reponse. Le texte hors des blocs de code n'est pas lu.
     *
     * @param symbols symboles connus (SymbolIndex.forFile)
     * @param cMode   vrai pour un projet en C, faux pour l'assembleur
     * @return une ligne par probleme, vide si tout existe
     */
    public static List<String> check(List<Sym> symbols, String answer, boolean cMode) {
        return check(symbols, Set.of(), answer, cMode);
    }

    /** @param labels etiquettes assembleur connues en plus des symboles, en minuscules (SymbolIndex.asmLabels) */
    public static List<String> check(List<Sym> symbols, Set<String> labels, String answer, boolean cMode) {
        return check(symbols, labels, Set.of(), answer, cMode);
    }

    /** @param headerWords identificateurs des en-tetes C du projet (SymbolIndex.headerWords) : tous connus */
    public static List<String> check(List<Sym> symbols, Set<String> labels, Set<String> headerWords, String answer, boolean cMode) {
        StringBuilder code = new StringBuilder();
        Matcher b = CODE_BLOCK.matcher(answer);
        while (b.find()) code.append(b.group(1)).append('\n');
        if (code.length() == 0) return List.of();
        return cMode ? checkC(symbols, headerWords, code.toString()) : checkAsm(symbols, labels, code.toString());
    }

    private static List<String> checkC(List<Sym> symbols, Set<String> headerWords, String code) {
        Set<String> known = new HashSet<>(headerWords);
        for (Sym s : symbols) known.add(s.name());
        List<String> lines = Arrays.asList(code.split("\n", -1));
        for (Sym s : SymbolIndex.parseC(Paths.get("reponse.c"), lines, true, 2, "réponse")) known.add(s.name());   // ce que la reponse definit
        // noms de sons : GX_SOUND(SON_SAUT) colle SON_SAUT a _CH, _OFS et _SPEED ; SON_SAUT seul n'est pas un symbole
        for (Sym s : symbols) {
            String n = s.name();
            if (n.endsWith("_OFS") && known.contains(base(n) + "_CH") && known.contains(base(n) + "_SPEED")) known.add(base(n));
        }
        Set<String> prefixes = prefixes(symbols);
        String clean = stripC(code);
        Set<String> out = new LinkedHashSet<>();
        Matcher m = IDENT.matcher(clean);
        while (m.find()) {
            String id = m.group();
            if (known.contains(id) || !hasPrefix(id, prefixes)) continue;
            if (m.start() > 0 && (clean.charAt(m.start() - 1) == '.' || clean.startsWith("->", Math.max(0, m.start() - 2)))) continue;   // champ de structure
            int e = m.end();
            while (e < clean.length() && clean.charAt(e) == ' ') e++;
            boolean call = e < clean.length() && clean.charAt(e) == '(';
            Sym other = SymbolIndex.find(SymbolIndex.API, id, false);     // existe, mais pour l'autre famille de machines
            if (other != null) {
                out.add(id + (call ? "()" : "") + " : n'existe que sur " + (other.target().equals("plus") ? "CPC+ / GX4000" : "CPC classique")
                        + ", pas sur la cible de ce projet");
                continue;
            }
            String near = nearest(id, symbols);
            out.add(id + (call ? "() : cette fonction" : " : ce nom") + " n'existe pas dans la bibliothèque"
                    + (near == null ? "" : " (la plus proche : " + near + ")"));
        }
        return new ArrayList<>(out);
    }

    private static List<String> checkAsm(List<Sym> symbols, Set<String> labels, String code) {
        Set<String> known = new HashSet<>(labels);
        for (Sym s : symbols) known.add(s.name().toLowerCase(Locale.ROOT));
        List<String> lines = Arrays.asList(code.split("\n", -1));
        for (Sym s : SymbolIndex.parseAsm(Paths.get("reponse.asm"), lines, 2, "réponse", false)) known.add(s.name().toLowerCase(Locale.ROOT));
        StringBuilder clean = new StringBuilder();
        for (String l : lines) { int c = l.indexOf(';'); clean.append(c < 0 ? l : l.substring(0, c)).append('\n'); }
        Set<String> out = new LinkedHashSet<>();
        Matcher m = ASM_CALL.matcher(clean);
        while (m.find()) {
            String id = m.group(1);
            if (known.contains(id.toLowerCase(Locale.ROOT))) continue;
            String near = nearest(id, symbols);
            out.add("call " + id + " : cette routine n'existe ni dans la bibliothèque ni dans le projet"
                    + (near == null ? "" : " (la plus proche : " + near + ")"));
        }
        return new ArrayList<>(out);
    }

    /** Prefixes "xx_" portes par au moins trois symboles de la bibliotheque : gx_, GX_, JOY_... */
    static Set<String> prefixes(List<Sym> symbols) {
        Map<String, Integer> count = new HashMap<>();
        for (Sym s : symbols) {
            if (!fromLibrary(s)) continue;
            int u = s.name().indexOf('_');
            if (u >= 2) count.merge(s.name().substring(0, u + 1), 1, Integer::sum);
        }
        Set<String> out = new HashSet<>();
        count.forEach((p, n) -> { if (n >= 3) out.add(p); });
        return out;
    }

    private static boolean hasPrefix(String id, Set<String> prefixes) {
        for (String p : prefixes) if (id.startsWith(p) && id.length() > p.length()) return true;
        return false;
    }

    /** Symbole de la bibliotheque au nom le plus proche (distance d'edition), s'il y en a un de vraiment voisin. */
    private static String nearest(String id, List<Sym> symbols) {
        String best = null;
        int bestD = Math.max(1, id.length() / 5) + 1;          // une faute de frappe, pas une vague ressemblance
        String lid = id.toLowerCase(Locale.ROOT);
        for (Sym s : symbols) {
            if (!fromLibrary(s)) continue;
            int d = distance(lid, s.name().toLowerCase(Locale.ROOT), bestD);
            if (d < bestD) { bestD = d; best = s.name(); }
        }
        return best;
    }

    private static int distance(String a, String b, int max) {
        if (Math.abs(a.length() - b.length()) >= max) return max;
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++)
                cur[j] = Math.min(Math.min(cur[j - 1], prev[j]) + 1, prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    /** Remplace commentaires, chaines et caracteres par des espaces. */
    static String stripC(String code) {
        StringBuilder out = new StringBuilder(code.length());
        int i = 0, n = code.length();
        while (i < n) {
            char c = code.charAt(i);
            if (c == '/' && i + 1 < n && code.charAt(i + 1) == '/') { while (i < n && code.charAt(i) != '\n') { out.append(' '); i++; } }
            else if (c == '/' && i + 1 < n && code.charAt(i + 1) == '*') {
                int e = code.indexOf("*/", i + 2);
                e = e < 0 ? n : e + 2;
                for (; i < e; i++) out.append(code.charAt(i) == '\n' ? '\n' : ' ');
            } else if (c == '"' || c == '\'') {
                out.append(' '); i++;
                while (i < n && code.charAt(i) != c && code.charAt(i) != '\n') { if (code.charAt(i) == '\\') { out.append(' '); i++; } out.append(' '); i++; }
                if (i < n) { out.append(code.charAt(i) == '\n' ? '\n' : ' '); i++; }
            } else { out.append(c); i++; }
        }
        return out.toString();
    }
}
