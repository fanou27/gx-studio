package fr.gxstudio.model;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.Normalizer;
import java.util.*;

/**
 * L'enquete d'un jeu d'aventure isometrique (0.12.0) : le fichier assets/enigmes/enquete.txt,
 * lu et reecrit par l'editeur d'enigmes sans rien perdre (commentaires, ordre, lignes non touchees).
 * <p>
 * Le fichier est une suite de sections « [type nom] » suivies de lignes « cle = valeur ».
 * Types : jeu, fins, drapeaux, objets, indice, regle (ou règle), obstacle, decor (ou décor), encre.
 * Une cle qui revient (intro, long, si, alors...) ajoute un element. Le format complet est decrit
 * dans lib/aventure/outils/GenEnigmes.java, qui le transforme en tables pour le moteur.
 * <p>
 * Une ligne non modifiee est reecrite telle quelle (texte d'origine) ; une ligne modifiee est
 * reecrite « cle = valeur », suivie de son commentaire de fin s'il y en avait un.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class Enquete {

    /** cles dont la valeur est un texte du jeu : un « # » y est un caractere, pas un commentaire */
    public static final Set<String> CLES_TEXTE = Set.of("titre", "intro", "noir", "rien", "code_titre", "code_faux", "code_renonce",
            "etage", "victoire_heure", "victoire", "victoire_fin", "minuit_message", "minuit_titre", "minuit", "court", "long");

    /** une ligne : commentaire / vide (cle == null), ou « cle = valeur  # commentaire » */
    public static class Ligne {
        public String cle, val, commentaire = "";
        public String brut;                       // texte d'origine (null : ligne nouvelle ou modifiee)
        public int numero;                        // numero de ligne dans le fichier (apres ecriture)

        public Ligne(String cle, String val) { this.cle = cle; this.val = val; }

        static Ligne commentaire(String brut) { Ligne l = new Ligne(null, null); l.brut = brut; return l; }

        public boolean estCommentaire() { return cle == null; }

        String texte() {
            if (brut != null) return brut;
            if (cle == null) return "";
            return cle + " = " + val + (commentaire.isEmpty() ? "" : "   " + commentaire);
        }
    }

    /** une section : les lignes de commentaire qui la precedent, son en-tete, ses lignes */
    public static class Section {
        public String type;                       // sans accent : jeu, fins, drapeaux, objets, indice, regle, ...
        public String nom;                        // ce qui suit le type dans l'en-tete (peut etre vide)
        String enteteBrut;                        // « [règle dépliant] » tel qu'ecrit (null : nouveau)
        public final List<String> avant = new ArrayList<>();   // commentaires et lignes vides avant l'en-tete
        public final List<Ligne> lignes = new ArrayList<>();
        public int numero;                        // ligne de l'en-tete (apres ecriture)

        public Section(String type, String nom) { this.type = type; this.nom = nom; }

        public String entete() {
            if (enteteBrut != null) return enteteBrut;
            String t = switch (type) { case "regle" -> "règle"; case "decor" -> "décor"; default -> type; };
            return "[" + t + (nom == null || nom.isEmpty() ? "" : " " + nom) + "]";
        }

        public void renommer(String n) { nom = n; enteteBrut = null; }

        /** premiere valeur de la cle (ou null) */
        public String get(String cle) {
            for (Ligne l : lignes) if (cle.equals(l.cle)) return l.val;
            return null;
        }

        /** toutes les valeurs de la cle, dans l'ordre */
        public List<String> tous(String cle) {
            List<String> r = new ArrayList<>();
            for (Ligne l : lignes) if (cle.equals(l.cle)) r.add(l.val);
            return r;
        }

        /** donne une seule valeur a la cle (la premiere ligne est gardee, les autres retirees) ; null : retire */
        public void set(String cle, String val) {
            Ligne garde = null;
            for (Iterator<Ligne> it = lignes.iterator(); it.hasNext(); ) {
                Ligne l = it.next();
                if (!cle.equals(l.cle)) continue;
                if (garde == null && val != null) {
                    garde = l;
                    if (!val.equals(l.val)) { l.val = val; l.brut = null; }
                } else it.remove();
            }
            if (garde == null && val != null) lignes.add(new Ligne(cle, val));
        }

        /** remplace toutes les valeurs de la cle (lignes inchangees gardees telles quelles) */
        public void setTous(String cle, List<String> vals) {
            List<Ligne> anciennes = new ArrayList<>();
            int pos = -1;
            for (int i = 0; i < lignes.size(); i++)
                if (cle.equals(lignes.get(i).cle)) { if (pos < 0) pos = i; anciennes.add(lignes.get(i)); }
            lignes.removeAll(anciennes);
            if (pos < 0) pos = lignes.size();
            if (pos > lignes.size()) pos = lignes.size();
            List<Ligne> nouv = new ArrayList<>();
            for (int i = 0; i < vals.size(); i++) {
                Ligne a = i < anciennes.size() ? anciennes.get(i) : null;
                if (a != null && a.val.equals(vals.get(i))) nouv.add(a);
                else {
                    Ligne l = new Ligne(cle, vals.get(i));
                    if (a != null) l.commentaire = a.commentaire;
                    nouv.add(l);
                }
            }
            lignes.addAll(pos, nouv);
        }

        public Integer entier(String cle) {
            try { return Integer.parseInt(get(cle).trim()); } catch (Exception e) { return null; }
        }

        /** la salle de la section (cle « salle »), ou -1 */
        public int salle() { Integer s = entier("salle"); return s == null ? -1 : s; }

        @Override public String toString() { return entete(); }
    }

    public final List<String> debut = new ArrayList<>();     // lignes avant la premiere section
    public final List<Section> sections = new ArrayList<>();
    public final List<String> fin = new ArrayList<>();        // (lignes en fin de fichier : rangees dans « avant » d'aucune section)

    public static String sansAccent(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    // ================================================================ lecture
    public static Enquete lire(Path f) throws IOException {
        return lire(Files.readString(f, StandardCharsets.UTF_8));
    }

    public static Enquete lire(String texte) {
        Enquete e = new Enquete();
        Section cur = null;
        List<String> attente = new ArrayList<>();
        String[] ls = texte.replace("\r", "").split("\n", -1);
        int n = ls.length;
        if (n > 0 && ls[n - 1].isEmpty()) n--;                       // dernier saut de ligne
        for (int i = 0; i < n; i++) {
            String brut = ls[i];
            String l = brut.strip();
            if (l.startsWith("[") && l.contains("]")) {
                String t = l.substring(1, l.indexOf(']')).strip();
                String mot = t.split("\\s+")[0];
                cur = new Section(sansAccent(mot.toLowerCase(Locale.ROOT)), t.contains(" ") ? t.substring(t.indexOf(' ') + 1).strip() : "");
                cur.enteteBrut = brut;
                // les commentaires juste avant l'en-tete (et les lignes vides) vont avec la section ;
                // ceux qui sont colles a la fin de la section precedente aussi (separateurs « # ---- »)
                cur.avant.addAll(attente);
                attente.clear();
                if (e.sections.isEmpty()) {
                    // en tete de fichier : tout ce qui precede va dans « debut », sauf le dernier bloc de commentaires
                    e.debut.addAll(cur.avant);
                    cur.avant.clear();
                }
                e.sections.add(cur);
                continue;
            }
            if (cur == null) { attente.add(brut); continue; }
            if (l.isEmpty() || l.startsWith("#")) { attente.add(brut); continue; }
            // une vraie ligne : les commentaires en attente restent dans la section, a leur place
            for (String a : attente) cur.lignes.add(Ligne.commentaire(a));
            attente.clear();
            cur.lignes.add(ligne(cur.type, brut));
        }
        if (cur == null) e.debut.addAll(attente);
        else e.fin.addAll(attente);
        // les commentaires et lignes vides en fin de section : rattaches a la section suivante (avant son en-tete)
        for (int i = 0; i + 1 < e.sections.size(); i++) {
            Section s = e.sections.get(i), suiv = e.sections.get(i + 1);
            List<String> queue = new ArrayList<>();
            while (!s.lignes.isEmpty() && s.lignes.get(s.lignes.size() - 1).estCommentaire())
                queue.add(0, s.lignes.remove(s.lignes.size() - 1).brut);
            suiv.avant.addAll(0, queue);
        }
        return e;
    }

    static Ligne ligne(String type, String brut) {
        String l = brut.strip();
        if (type.equals("drapeaux")) {
            String c = "";
            int k = l.indexOf(" #");
            if (k >= 0) { c = l.substring(k).strip(); l = l.substring(0, k).strip(); }
            String[] p = l.split("=", 2);
            Ligne x = new Ligne(p[0].strip(), p.length > 1 ? p[1].strip() : "");
            x.commentaire = c;
            x.brut = brut;
            return x;
        }
        int eg = l.indexOf('=');
        if (eg < 0) { Ligne x = new Ligne("?", l); x.brut = brut; return x; }
        String cle = l.substring(0, eg).strip();
        String val = l.substring(eg + 1).stripTrailing();
        if (val.startsWith(" ")) val = val.substring(1);
        String c = "";
        String cle1 = cle.split("\\s+")[0].toLowerCase(Locale.ROOT);
        boolean texte = CLES_TEXTE.contains(cle1) || (cle1.equals("alors") && val.strip().startsWith("message"));
        if (!texte) {
            int k = val.indexOf(" #");
            if (k >= 0) { c = val.substring(k).strip(); val = val.substring(0, k); }
            val = val.strip();
        }
        Ligne x = new Ligne(cle, val);
        x.commentaire = c;
        x.brut = brut;
        return x;
    }

    // ================================================================ ecriture
    public String texte() {
        StringBuilder b = new StringBuilder();
        int[] num = { 0 };
        java.util.function.Consumer<String> w = s -> { b.append(s).append('\n'); num[0]++; };
        for (String s : debut) w.accept(s);
        for (Section s : sections) {
            for (String a : s.avant) w.accept(a);
            s.numero = num[0] + 1;
            w.accept(s.entete());
            for (Ligne l : s.lignes) { l.numero = num[0] + 1; w.accept(l.texte()); }
        }
        for (String s : fin) w.accept(s);
        return b.toString();
    }

    public void ecrire(Path f) throws IOException {
        Files.writeString(f, texte(), StandardCharsets.UTF_8);
    }

    /** la section qui contient la ligne n du fichier (apres texte()) */
    public Section sectionALaLigne(int n) {
        Section r = null;
        for (Section s : sections) if (s.numero <= n) r = s;
        return r;
    }

    // ================================================================ acces
    public List<Section> deType(String type) {
        List<Section> r = new ArrayList<>();
        for (Section s : sections) if (s.type.equals(type)) r.add(s);
        return r;
    }

    public Section premiere(String type) {
        for (Section s : sections) if (s.type.equals(type)) return s;
        return null;
    }

    /** identifiants des drapeaux */
    public List<String> drapeaux() {
        List<String> r = new ArrayList<>();
        Section d = premiere("drapeaux");
        if (d != null) for (Ligne l : d.lignes) if (!l.estCommentaire()) r.add(l.cle);
        return r;
    }

    /** identifiants des objets */
    public List<String> objets() {
        List<String> r = new ArrayList<>();
        Section d = premiere("objets");
        if (d != null) for (Ligne l : d.lignes) if (!l.estCommentaire()) r.add(l.cle);
        return r;
    }

    /** identifiants des indices */
    public List<String> indices() {
        List<String> r = new ArrayList<>();
        for (Section s : deType("indice")) r.add(s.nom);
        return r;
    }

    /** ajoute une section a la fin des sections du meme type (ou a la fin du fichier) */
    public void ajouter(Section s, Section apres) {
        int i = apres != null ? sections.indexOf(apres) : -1;
        if (i < 0) for (int k = 0; k < sections.size(); k++) if (sections.get(k).type.equals(s.type)) i = k;
        if (s.avant.isEmpty()) s.avant.add("");
        if (i < 0) sections.add(s);
        else sections.add(i + 1, s);
    }
}
