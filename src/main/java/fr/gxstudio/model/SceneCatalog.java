package fr.gxstudio.model;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Catalogue des objets et des zones d'un projet (assets/scenes/objets.txt).
 * Il est fourni par le modele de jeu et se modifie a la main :
 * <pre>
 * objet joueur sprite=faucon0                              ; depart du joueur
 * objet guepe  sprite=guepe0 vie=1 points=10 trajet=sinus:droit:vise ; vole en vague
 * zone  sortie couleur=#4F4 scene="" x=0 y=0                ; mene a une autre scene
 * </pre>
 * Au plus 4 proprietes par type, en plus de sprite / couleur / largeur / hauteur /
 * zoom (objet : zoom vertical du sprite dans le jeu, 2 par defaut : ZOOM_X4Y2). Une valeur
 * a:b:c est une liste de choix (le premier est la valeur par defaut) ; "texte" est
 * une chaine ; @scene designe une autre scene (le jeu recoit SCN_NOM) ; un nombre
 * est un nombre (0-65535, ou negatif).
 * Le numero d'un type est sa place dans le fichier (objets et zones a part, a partir de 1).
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class SceneCatalog {
    public static final int MAX_PARAMS = 4;

    public static class Param {
        public String name, def;
        public List<String> choices = List.of();     // vide : nombre ou texte
        public boolean text;
        public boolean sceneRef;                      // "@scene" : nom d'une autre scene
    }

    public static class Kind {
        public boolean zone;
        public String name, sprite = "", color = "#F80", comment = "";
        public int w = 64, h = 32;                   // taille par defaut d'une zone
        public int zoom = 2;                         // objet : lignes par pixel du sprite (zoom vertical 1, 2, 4)
        public final List<Param> params = new ArrayList<>();
        public int id;

        public Param param(String n) {
            for (Param p : params) if (p.name.equals(n)) return p;
            return null;
        }
    }

    public final List<Kind> kinds = new ArrayList<>();

    public static Path file(Project p) { return p.assets("scenes").resolve("objets.txt"); }

    public static SceneCatalog load(Project p) {
        SceneCatalog c = new SceneCatalog();
        Path f = file(p);
        if (!Files.exists(f)) return c;
        try {
            int no = 0, nz = 0;
            for (String l : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                List<String> t = GameScene.tokens(l);
                if (t.size() < 2 || !(t.get(0).equals("objet") || t.get(0).equals("zone"))) continue;
                Kind k = new Kind();
                k.zone = t.get(0).equals("zone");
                k.name = t.get(1);
                k.id = k.zone ? ++nz : ++no;
                int sc = l.indexOf(';');
                if (sc >= 0 && l.lastIndexOf('"') < sc) k.comment = l.substring(sc + 1).trim();
                for (int i = 2; i < t.size(); i++) {
                    String kv = t.get(i);
                    int e = kv.indexOf('=');
                    if (e <= 0) continue;
                    String n = kv.substring(0, e), v = kv.substring(e + 1);
                    switch (n) {
                        case "sprite" -> k.sprite = v;
                        case "couleur" -> k.color = v;
                        case "largeur" -> k.w = GameScene.num(v);
                        case "hauteur" -> k.h = GameScene.num(v);
                        case "zoom" -> k.zoom = Math.max(1, GameScene.num(v));
                        default -> {
                            if (k.params.size() >= MAX_PARAMS) continue;
                            Param pa = new Param();
                            pa.name = n;
                            if (v.startsWith("\"")) { pa.text = true; pa.def = v; }
                            else if (v.equals("@scene")) { pa.sceneRef = true; pa.def = ""; }
                            else if (v.contains(":")) { pa.choices = List.of(v.split(":")); pa.def = pa.choices.get(0); }
                            else pa.def = v;
                            k.params.add(pa);
                        }
                    }
                }
                c.kinds.add(k);
            }
        } catch (IOException ignored) { }
        return c;
    }

    public Kind kind(boolean zone, String name) {
        for (Kind k : kinds) if (k.zone == zone && k.name.equals(name)) return k;
        return null;
    }

    public List<Kind> objects() { return kinds.stream().filter(k -> !k.zone).toList(); }
    public List<Kind> zones() { return kinds.stream().filter(k -> k.zone).toList(); }
}
