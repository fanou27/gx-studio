package fr.gxstudio.model;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Le plan d'un jeu d'aventure isometrique (0.12.0), lu dans assets/salles/salles.txt :
 * les salles (numero, nom, image, obstacles, portes) pour l'editeur d'enigmes.
 * Le fichier lui-meme est transforme en donnees par lib/aventure/outils/GenSalles.java.
 * <p>
 * Geometrie (la meme que le moteur, lib/aventure/clara.c) : le sol est une grille de 8 x 8 cases ;
 * une position se compte en 1/8 de case (0 a 63 sur chaque axe, x vers l'est, y vers le sud) ;
 * a l'ecran (points du mode 0, image de 160 x 144) : sx = 80 + (x - y) * 3 / 4, sy = 64 + (x + y) / 2.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class PlanSalles {

    public static class Porte {
        public char cote;            // N S E O
        public int cas;              // 0 a 7
        public String vers;          // texte apres = ou -> (ex. « 3 E5 », « monte-charge »)
        public String code() { return "" + cote + cas; }
    }

    public static class Salle {
        public int numero;
        public String nom = "", image;
        public boolean noir;
        public final boolean[][] obstacle = new boolean[8][8];   // [y][x]
        public final List<Porte> portes = new ArrayList<>();
        @Override public String toString() { return numero + " - " + nom; }
    }

    public final TreeMap<Integer, Salle> salles = new TreeMap<>();
    public int departSalle = 1, departX = 32, departY = 32;
    public final Path dossier;

    public PlanSalles(Path dossier) { this.dossier = dossier; }

    public static PlanSalles lire(Path projet) {
        Path dir = projet.resolve("assets/salles");
        PlanSalles p = new PlanSalles(dir);
        Path f = dir.resolve("salles.txt");
        if (!Files.isRegularFile(f)) return p;
        List<String> ls;
        try { ls = Files.readAllLines(f, StandardCharsets.UTF_8); } catch (IOException e) { return p; }
        Salle cur = null;
        int obst = -1;
        for (String brut : ls) {
            String l = brut.strip();
            if (obst >= 0 && cur != null) {
                if (l.matches("[.Xx]{8}")) {
                    for (int x = 0; x < 8; x++) cur.obstacle[obst][x] = l.charAt(x) != '.';
                    if (++obst == 8) obst = -1;
                    continue;
                }
                obst = -1;
            }
            if (l.isEmpty() || l.startsWith("#")) continue;
            if (l.startsWith("[")) {
                cur = null;
                String t = l.substring(1, Math.max(1, l.indexOf(']'))).strip();
                if (t.startsWith("salle ")) {
                    String[] q = t.substring(6).strip().split("\\s+", 1);
                    try {
                        cur = new Salle();
                        cur.numero = Integer.parseInt(q[0]);
                        cur.nom = l.substring(l.indexOf(']') + 1).strip();
                        p.salles.put(cur.numero, cur);
                    } catch (NumberFormatException e) { cur = null; }
                }
                continue;
            }
            String v = l.contains(" #") ? l.substring(0, l.indexOf(" #")).strip() : l;
            if (cur == null) {
                if (v.startsWith("depart")) {
                    String[] q = v.substring(v.indexOf('=') + 1).strip().split("\\s+");
                    try { p.departSalle = Integer.parseInt(q[0]); p.departX = Integer.parseInt(q[1]); p.departY = Integer.parseInt(q[2]); }
                    catch (Exception ignored) { }
                }
                continue;
            }
            if (v.equals("obstacles")) { obst = 0; continue; }
            if (v.startsWith("image")) cur.image = v.substring(v.indexOf('=') + 1).strip();
            else if (v.startsWith("noir")) cur.noir = v.substring(v.indexOf('=') + 1).strip().startsWith("o");
            else if (v.startsWith("porte ")) {
                String r = v.substring(6).strip();
                if (r.length() >= 2 && "NSEO".indexOf(Character.toUpperCase(r.charAt(0))) >= 0 && Character.isDigit(r.charAt(1))) {
                    Porte po = new Porte();
                    po.cote = Character.toUpperCase(r.charAt(0));
                    po.cas = r.charAt(1) - '0';
                    String reste = r.substring(2).strip();
                    po.vers = reste.replaceFirst("^(=|->)\\s*", "");
                    cur.portes.add(po);
                }
            }
        }
        // portes ajoutees dans l'autre sens : « porte O5 = 3 E5 » cree E5 dans la salle 3
        for (Salle s : new ArrayList<>(p.salles.values()))
            for (Porte po : new ArrayList<>(s.portes)) {
                String[] q = po.vers.split("\\s+");
                if (q.length != 2 || !q[1].matches("[NSEOnseo][0-7]")) continue;
                try {
                    Salle d = p.salles.get(Integer.parseInt(q[0]));
                    if (d == null) continue;
                    String code = q[1].toUpperCase(Locale.ROOT);
                    if (d.portes.stream().noneMatch(x -> x.code().equals(code))) {
                        Porte r = new Porte();
                        r.cote = code.charAt(0);
                        r.cas = code.charAt(1) - '0';
                        r.vers = s.numero + " " + po.code();
                        d.portes.add(r);
                    }
                } catch (NumberFormatException ignored) { }
            }
        return p;
    }

    /** l'image de la salle (ou null) */
    public Path image(int salle) {
        Salle s = salles.get(salle);
        return s == null || s.image == null ? null : dossier.resolve(s.image);
    }

    /** le repere de la salle (grille, obstacles, portes), refait par GenSalles a chaque compilation */
    public Path repere(int salle) {
        Path im = image(salle);
        if (im == null) return null;
        String n = im.getFileName().toString();
        return dossier.resolve("repere").resolve(n);
    }

    // ---------------------------------------------------------------- geometrie
    /** position au sol (1/8 de case) -> point du mode 0 (x 0-159, y 0-143), en double */
    public static double[] ecran(double x, double y) {
        return new double[] { 80 + (x - y) * 3 / 4, 64 + (x + y) / 2 };
    }

    /** point du mode 0 -> position au sol (1/8 de case), non bornee */
    public static double[] sol(double sx, double sy) {
        double u = (sx - 80) * 4 / 3, v = (sy - 64) * 2;
        return new double[] { (u + v) / 2, (v - u) / 2 };
    }

    /** position au sol du milieu d'une porte, juste dans la salle */
    public static int[] porteSol(Porte p) {
        int m = p.cas * 8 + 4;
        return switch (p.cote) {
            case 'N' -> new int[] { m, 0 };
            case 'S' -> new int[] { m, 63 };
            case 'O' -> new int[] { 0, m };
            default -> new int[] { 63, m };
        };
    }
}
