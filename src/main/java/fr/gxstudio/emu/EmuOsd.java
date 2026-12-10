/*
 * GX Studio - emulateur integre : menu a l'ecran (F12), utilisable en plein ecran,
 * au clavier (fleches, Entree, Echap) ou a la souris.
 *   Menu principal : reprendre, charger une disquette / une cartouche, lancer un programme
 *   de la disquette, machine, reinitialiser, plein ecran, manette, son, vitesse, capture, quitter.
 *   Fichiers : dossiers et fichiers .dsk / .cpr (Retour arriere = dossier parent,
 *   une lettre = premier nom qui commence par elle).
 *   Lancer : RUN"NOM pour chaque fichier du catalogue de la disquette, |CPM, ou rien.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
package fr.gxstudio.emu;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.VBox;

import java.io.File;
import java.nio.file.*;
import java.util.*;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

final class EmuOsd {

    private record Row(Supplier<String> text, Runnable enter, IntConsumer change, Supplier<Boolean> enabled) { }

    private enum Page { MAIN, FILES, RUN }

    private static final int LINES = 14;                       // lignes visibles de la liste des fichiers

    private final EmuWindow win;
    private final VBox box = new VBox();
    private final Label title = new Label();
    private final VBox list = new VBox();
    private final Label hint = new Label();
    private final List<Row> rows = new ArrayList<>();
    private Page page = Page.MAIN;
    private int sel, top;
    private double font = 18;

    // page Fichiers
    private Path dir;
    private final List<Path> files = new ArrayList<>();
    // page Lancer
    private List<DskCatalog.Entry> catalog = List.of();
    // machine choisie avec les fleches (appliquee par Entree)
    private Cpc.Model machine;

    EmuOsd(EmuWindow win) {
        this.win = win;
        box.getChildren().addAll(title, list, hint);
        box.setAlignment(Pos.TOP_LEFT);
        box.setPadding(new Insets(14, 20, 14, 20));
        box.setSpacing(8);
        box.setMaxSize(javafx.scene.layout.Region.USE_PREF_SIZE, javafx.scene.layout.Region.USE_PREF_SIZE);
        box.setVisible(false);
        box.setOnScroll(e -> { move(e.getDeltaY() > 0 ? -1 : 1); e.consume(); });
    }

    VBox node() { return box; }
    boolean isOpen() { return box.isVisible(); }

    /** Ouvre le menu principal (fileBrowser : directement la liste des fichiers). */
    void open(boolean fileBrowser) {
        box.setVisible(true);
        machine = win.session().model();
        if (fileBrowser) showFiles(win.startDir()); else showMain(1);
    }

    /** Ouvre directement la page « Lancer » (disquette qui vient d'etre inseree). */
    void openRun() {
        box.setVisible(true);
        machine = win.session().model();
        showRun();
    }

    void close() {
        box.setVisible(false);
        win.osdClosed();
    }

    /** Taille du texte selon la hauteur de la fenetre. */
    void resize(double height) {
        font = Math.max(12, Math.min(30, height / 30));
        render();
    }

    // ------------------------------------------------------------------ pages
    private void showMain(int select) {
        page = Page.MAIN;
        rows.clear();
        EmuSession s = win.session();
        rows.add(new Row(() -> "Reprendre", this::close, null, null));
        rows.add(new Row(() -> "Charger une disquette ou une cartouche…", () -> showFiles(win.startDir()), null, null));
        rows.add(new Row(() -> "Lancer un programme de la disquette…", this::showRun, null,
                () -> win.session().disk() != null));
        rows.add(new Row(() -> "Machine : ◀ " + label(machine) + " ▶" + (machine != win.session().model() ? "   (Entrée : redémarrer)" : ""),
                () -> { if (machine != win.session().model()) { win.changeMachine(machine); close(); } },
                d -> { machine = nextMachine(machine, d); render(); }, null));
        rows.add(new Row(() -> "Réinitialiser", () -> { win.session().reset(); close(); }, null, null));
        rows.add(new Row(() -> "Plein écran : " + yes(win.isFullScreen()) + "   (F11)", () -> { win.toggleFullScreen(); render(); },
                d -> { win.toggleFullScreen(); render(); }, null));
        rows.add(new Row(() -> "Flèches = manette : " + yes(win.joystickOnArrows()), () -> { win.setJoystickOnArrows(!win.joystickOnArrows()); render(); },
                d -> { win.setJoystickOnArrows(!win.joystickOnArrows()); render(); }, null));
        rows.add(new Row(() -> "Pavé numérique : " + (win.numpadDigits() ? "chiffres (f1 à f5 : F1 à F5)" : "touches f0 à f9 (comme le CPC)"),
                () -> { win.setNumpadDigits(!win.numpadDigits()); render(); },
                d -> { win.setNumpadDigits(!win.numpadDigits()); render(); }, null));
        rows.add(new Row(() -> "Manettes USB : " + win.gamepads(), null, null, () -> false));
        rows.add(new Row(() -> "Son : " + yes(win.session().sound()), () -> { win.setSound(!win.session().sound()); render(); },
                d -> { win.setSound(!win.session().sound()); render(); }, null));
        rows.add(new Row(() -> "Vitesse max : " + yes(win.session().maxSpeed()), () -> { win.setFast(!win.session().maxSpeed()); render(); },
                d -> { win.setFast(!win.session().maxSpeed()); render(); }, null));
        rows.add(new Row(() -> "Capture d'écran (PNG)", () -> { win.quickShot(); close(); }, null, null));
        rows.add(new Row(() -> "Aide : manuel de l'émulateur (PDF)", () -> { win.openManual(); close(); }, null, null));
        rows.add(new Row(() -> "Quitter l'émulateur", win::quit, null, null));
        sel = select; top = 0;
        title.setText("GX Studio - émulateur" + (s.plus() ? "   (cartouche)" : s.disk() != null ? "   (disquette " + s.disk().getFileName() + ")" : ""));
        hint.setText("↑ ↓ choisir   Entrée valider   ◀ ▶ changer   Échap / F12 reprendre");
        render();
    }

    private void showFiles(Path start) {
        page = Page.FILES;
        dir = start;
        files.clear();
        if (dir == null) {                                        // racines (lecteurs sous Windows)
            for (File r : File.listRoots()) files.add(r.toPath());
        } else {
            files.add(null);                                      // [..]
            List<Path> dirs = new ArrayList<>(), ok = new ArrayList<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path p : ds) {
                    String n = p.getFileName().toString();
                    if (n.startsWith(".")) continue;
                    if (Files.isDirectory(p)) dirs.add(p);
                    else if (loadable(n)) ok.add(p);
                }
            } catch (Exception e) { win.status("Dossier illisible : " + dir); }
            Comparator<Path> byName = Comparator.comparing(p -> p.getFileName().toString().toLowerCase());
            dirs.sort(byName); ok.sort(byName);
            files.addAll(dirs); files.addAll(ok);
        }
        rows.clear();
        for (Path p : files) {
            final Path f = p;
            String text = f == null ? "[..]  dossier parent"
                    : dir == null ? f.toString()
                    : Files.isDirectory(f) ? "[" + f.getFileName() + "]" : f.getFileName().toString();
            rows.add(new Row(() -> text, () -> pick(f), null, null));
        }
        sel = files.size() > 1 && files.get(0) == null ? 1 : 0; top = 0;
        title.setText("Charger : " + (dir == null ? "lecteurs" : dir.toString()));
        hint.setText("Entrée ouvrir   ← retour arrière : dossier parent   une lettre : aller au nom   Échap : menu");
        render();
    }

    private void pick(Path f) {
        if (f == null) { showFiles(dir.getParent()); return; }
        if (dir == null || Files.isDirectory(f)) { showFiles(f); return; }
        win.rememberDir(dir);
        String n = f.getFileName().toString().toLowerCase();
        if (n.endsWith(".cpr")) { if (win.loadCartridge(f)) close(); return; }
        if (win.loadDisk(f)) showRun();
    }

    private void showRun() {
        Path d = win.session().disk();
        if (d == null) { showMain(1); return; }
        page = Page.RUN;
        try { catalog = DskCatalog.read(d); } catch (Exception e) { catalog = List.of(); }
        rows.clear();
        DskCatalog.Entry guess = DskCatalog.guess(catalog);
        int pre = 0;
        for (DskCatalog.Entry e : catalog) {
            if (e == guess) pre = rows.size();
            rows.add(new Row(() -> "RUN\"" + e.full() + (e.hidden() ? "   (caché)" : ""),
                    () -> { win.session().resetAndType("run\"" + e.runName() + "\n"); close(); }, null, null));
        }
        if (catalog.isEmpty()) rows.add(new Row(() -> "(pas de catalogue AMSDOS : disquette CP/M ou protégée)", null, null, () -> false));
        rows.add(new Row(() -> "|CPM", () -> { win.session().resetAndType("|cpm\n"); close(); }, null, null));
        rows.add(new Row(() -> "Ne rien lancer (la disquette reste dans le lecteur)", this::close, null, null));
        sel = catalog.isEmpty() ? rows.size() - 1 : pre; top = 0;
        title.setText("Disquette " + d.getFileName() + " : lancer (la machine redémarre)");
        hint.setText("Entrée lancer   Échap : menu");
        render();
    }

    // ------------------------------------------------------------------ clavier et souris
    /** Touche pendant que le menu est ouvert (toutes les touches lui reviennent). */
    void key(KeyEvent e) {
        e.consume();
        if (e.getEventType() != KeyEvent.KEY_PRESSED) return;
        KeyCode k = e.getCode();
        switch (k) {
            case UP -> move(-1);
            case DOWN -> move(1);
            case PAGE_UP -> move(-LINES);
            case PAGE_DOWN -> move(LINES);
            case HOME -> move(-rows.size());
            case END -> move(rows.size());
            case LEFT -> change(-1);
            case RIGHT -> change(1);
            case ENTER, SPACE -> activate(sel);
            case F11 -> { win.toggleFullScreen(); render(); }
            case ESCAPE, F12 -> { if (page == Page.MAIN) close(); else showMain(page == Page.RUN ? 2 : 1); }
            case BACK_SPACE -> { if (page == Page.FILES && dir != null) showFiles(dir.getParent()); else if (page != Page.MAIN) showMain(1); }
            default -> {
                String t = e.getText();
                if (page == Page.FILES && t != null && t.length() == 1 && Character.isLetterOrDigit(t.charAt(0))) jump(Character.toLowerCase(t.charAt(0)));
            }
        }
    }

    private void move(int d) {
        if (rows.isEmpty()) return;
        int s = Math.max(0, Math.min(rows.size() - 1, sel + d));
        // on saute les lignes inactives (dans le sens du deplacement)
        int step = d < 0 ? -1 : 1;
        while (s >= 0 && s < rows.size() && !enabled(rows.get(s))) s += step;
        if (s < 0 || s >= rows.size()) return;
        sel = s;
        render();
    }

    private void change(int d) {
        Row r = rows.get(sel);
        if (r.change() != null) r.change().accept(d);
        else if (page == Page.FILES && d < 0 && dir != null) showFiles(dir.getParent());
        else if (page == Page.FILES && d > 0) activate(sel);
    }

    private void activate(int i) {
        if (i < 0 || i >= rows.size()) return;
        Row r = rows.get(i);
        if (enabled(r) && r.enter() != null) r.enter().run();
    }

    private void jump(char c) {
        for (int k = 1; k <= files.size(); k++) {
            int i = (sel + k) % files.size();
            Path p = files.get(i);
            if (p != null && p.getFileName() != null && Character.toLowerCase(p.getFileName().toString().charAt(0)) == c) {
                sel = i; render(); return;
            }
        }
    }

    // ------------------------------------------------------------------ dessin
    private void render() {
        if (!box.isVisible()) return;
        String base = "-fx-font-family: 'Monospaced'; -fx-font-weight: bold; -fx-font-size: " + font + "px;";
        box.setStyle("-fx-background-color: rgba(0,0,96,0.90); -fx-border-color: #ffff00; -fx-border-width: 2; -fx-background-radius: 4; -fx-border-radius: 4;");
        title.setStyle(base + "-fx-text-fill: #80ffff;");
        hint.setStyle(base.replace("-fx-font-size: " + font, "-fx-font-size: " + Math.max(10, font * 0.7)) + "-fx-text-fill: #a0a0ff;");
        int n = rows.size();
        int lines = page == Page.FILES ? LINES : n;
        if (sel < top) top = sel;
        if (sel >= top + lines) top = sel - lines + 1;
        top = Math.max(0, Math.min(top, Math.max(0, n - lines)));
        list.getChildren().clear();
        if (top > 0) list.getChildren().add(more("▲ " + top + " de plus"));
        for (int i = top; i < Math.min(n, top + lines); i++) {
            Row r = rows.get(i);
            Label l = new Label((i == sel ? "▶ " : "  ") + r.text().get());
            boolean on = enabled(r);
            l.setStyle(base + (i == sel ? "-fx-background-color: #ffff00; -fx-text-fill: #000060;" : on ? "-fx-text-fill: #ffff80;" : "-fx-text-fill: #8080c0;")
                    + "-fx-padding: 1 8 1 4;");
            l.setMaxWidth(Double.MAX_VALUE);
            final int idx = i;
            l.setOnMouseClicked(ev -> {
                if (ev.getButton() != MouseButton.PRIMARY || !enabled(r)) return;
                sel = idx;
                if (r.change() != null && ev.getClickCount() == 1 && r.enter() == null) r.change().accept(1);
                else activate(idx);
                render();
            });
            list.getChildren().add(l);
        }
        if (top + lines < n) list.getChildren().add(more("▼ " + (n - top - lines) + " de plus"));
    }

    private Label more(String t) {
        Label l = new Label(t);
        l.setStyle("-fx-font-family: 'Monospaced'; -fx-font-size: " + Math.max(10, font * 0.7) + "px; -fx-text-fill: #a0a0ff;");
        return l;
    }

    private static boolean enabled(Row r) { return r.enabled() == null || r.enabled().get(); }
    private static String yes(boolean b) { return b ? "oui" : "non"; }

    static boolean loadable(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".dsk") || n.endsWith(".cpr");
    }

    static String label(Cpc.Model m) {
        return switch (m) { case CPC464 -> "CPC 464"; case CPC664 -> "CPC 664"; case CPC6128 -> "CPC 6128"; case CPC6128PLUS -> "CPC 6128+ / GX4000 (cartouche)"; };
    }

    /** Machine suivante ; le CPC+ seulement si une cartouche a deja ete chargee. */
    private Cpc.Model nextMachine(Cpc.Model m, int d) {
        Cpc.Model[] all = Cpc.Model.values();
        int i = m.ordinal();
        for (int k = 0; k < all.length; k++) {
            i = (i + d + all.length) % all.length;
            if (all[i] != Cpc.Model.CPC6128PLUS || win.lastCartridge() != null) return all[i];
        }
        return m;
    }
}
