package fr.gxstudio.model;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * GameScene (.scn) : ce que l'editeur de scene place sur une carte.
 * <pre>
 * # GX Studio - scene
 * type shmup_h
 * carte niveau1
 * objet guepe 640 40 vie=1 trajet=sinus
 * zone sortie 100 80 64 32 scene="salle2"
 * </pre>
 * Coordonnees : x en pixels "mode 2" (4 par pixel mode 0, 2 par pixel mode 1),
 * y en lignes, comme les sprites materiels. Les types d'objets et de zones,
 * leurs proprietes et leurs valeurs par defaut sont decrits par le catalogue
 * du projet (assets/scenes/objets.txt, voir {@link SceneCatalog}).
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class GameScene {
    /** types de jeux (le numero est passe au jeu : SCENE_SHMUP_H...) */
    public static final List<String> TYPES = List.of("shmup_h", "shmup_v", "platform", "board", "adventure");
    public static final List<String> TYPE_LABELS = List.of("Shoot'em up horizontal", "Shoot'em up vertical", "Plateforme",
            "Écran fixe (plateau)", "Aventure (point & click)");

    public static class Entry {
        public boolean zone;
        public String kind;
        public int x, y, w, h;
        public final LinkedHashMap<String, String> params = new LinkedHashMap<>();

        public Entry copy() {
            Entry e = new Entry();
            e.zone = zone; e.kind = kind; e.x = x; e.y = y; e.w = w; e.h = h;
            e.params.putAll(params);
            return e;
        }
    }

    public String type = "shmup_h";
    public String map = "";
    public final List<Entry> entries = new ArrayList<>();

    public static GameScene load(Path f) throws IOException {
        GameScene s = new GameScene();
        for (String l : Files.readAllLines(f, StandardCharsets.UTF_8)) {
            List<String> t = tokens(l);
            if (t.isEmpty()) continue;
            switch (t.get(0)) {
                case "type" -> { if (t.size() > 1) s.type = t.get(1); }
                case "carte" -> s.map = t.size() > 1 ? t.get(1) : "";
                case "objet", "zone" -> {
                    Entry e = new Entry();
                    e.zone = t.get(0).equals("zone");
                    int n = e.zone ? 6 : 4;
                    if (t.size() < n) continue;
                    e.kind = t.get(1);
                    e.x = num(t.get(2)); e.y = num(t.get(3));
                    if (e.zone) { e.w = num(t.get(4)); e.h = num(t.get(5)); }
                    for (int i = n; i < t.size(); i++) {
                        String kv = t.get(i);
                        int k = kv.indexOf('=');
                        if (k > 0) e.params.put(kv.substring(0, k), kv.substring(k + 1));
                    }
                    s.entries.add(e);
                }
                default -> { }
            }
        }
        return s;
    }

    public void save(Path f) throws IOException {
        StringBuilder sb = new StringBuilder("# GX Studio - scene (x en pixels mode 2, y en lignes)\n");
        sb.append("type ").append(type).append('\n');
        sb.append("carte ").append(map).append('\n');
        for (Entry e : entries) {
            sb.append(e.zone ? "zone " : "objet ").append(e.kind).append(' ').append(e.x).append(' ').append(e.y);
            if (e.zone) sb.append(' ').append(e.w).append(' ').append(e.h);
            for (var p : e.params.entrySet()) sb.append(' ').append(p.getKey()).append('=').append(p.getValue());
            sb.append('\n');
        }
        Files.createDirectories(f.getParent());
        Files.writeString(f, sb.toString(), StandardCharsets.UTF_8);
    }

    public GameScene copy() {
        GameScene s = new GameScene();
        s.type = type; s.map = map;
        for (Entry e : entries) s.entries.add(e.copy());
        return s;
    }

    static int num(String s) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    /** Decoupe une ligne en mots ; "texte entre guillemets" reste un seul mot (guillemets gardes). ";" ou "#" : commentaire. */
    public static List<String> tokens(String line) {
        List<String> r = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') { q = !q; cur.append(c); continue; }
            if (!q && (c == ';' || (c == '#' && cur.length() == 0 && r.isEmpty()))) break;
            if (!q && Character.isWhitespace(c)) {
                if (cur.length() > 0) { r.add(cur.toString()); cur.setLength(0); }
            } else cur.append(c);
        }
        if (cur.length() > 0) r.add(cur.toString());
        return r;
    }
}
