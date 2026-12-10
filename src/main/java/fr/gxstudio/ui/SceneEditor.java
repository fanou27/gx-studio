package fr.gxstudio.ui;

import fr.gxstudio.model.*;
import javafx.collections.FXCollections;
import javafx.geometry.*;
import javafx.scene.canvas.*;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

import java.nio.file.*;
import java.util.*;
import java.util.function.*;

/**
 * Editeur de scene (.scn) : on voit la carte du niveau, on y place les objets
 * (glisser-deposer depuis la palette de gauche) et on trace les zones
 * (rectangles : zones de marche, declencheurs, sorties...). A droite, les
 * proprietes de ce qui est selectionne, avec des listes de choix. Les types
 * d'objets et de zones viennent du catalogue du projet (assets/scenes/objets.txt).
 * Coordonnees enregistrees : x en pixels mode 2, y en lignes (comme le jeu).
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class SceneEditor extends EditorTab {
    private GameScene scene;
    private SceneCatalog cat;
    private final Supplier<Project> project;
    private final Supplier<Palette> screenPal, sprPal;
    private final Function<String, Tileset> tilesets;
    private final Supplier<Map<String, Sprite>> sprites;
    private final Runnable run;

    private final Canvas canvas = new Canvas(400, 300);
    private final ListView<Object> palette = new ListView<>();
    private final ListView<GameScene.Entry> list = new ListView<>();
    private final VBox props = new VBox(6);
    private final ComboBox<String> typeBox = new ComboBox<>(), mapBox = new ComboBox<>();
    private final ComboBox<Integer> zoom = new ComboBox<>(FXCollections.observableArrayList(1, 2, 3));
    private final ComboBox<String> snap = new ComboBox<>(FXCollections.observableArrayList("libre", "4 pixels", "case de la carte"));
    private final CheckBox grid = new CheckBox("Grille"), screens = new CheckBox("Écrans");
    private final Label status = new Label();
    private final Deque<GameScene> undo = new ArrayDeque<>();

    private TileMap map;
    private Tileset ts;
    private Image[] tileCache = new Image[0];
    private final Map<String, Image> sprCache = new HashMap<>();
    private GameScene.Entry sel;
    private boolean updating;
    // glisser : deplacement (dx, dy), redimensionnement d'une zone, ou trace d'une nouvelle zone
    private int dragMode;                    // 0 rien, 1 deplacer, 2 redimensionner, 3 nouvelle zone
    private int pressX, pressY, origX, origY, origW, origH;
    private static final String SELECT = "Sélection";

    public SceneEditor(Path file, Supplier<Project> project, Supplier<Palette> screenPal, Supplier<Palette> sprPal,
                       Function<String, Tileset> tilesets, Supplier<Map<String, Sprite>> sprites, Runnable run) throws Exception {
        super(file);
        this.project = project;
        this.screenPal = screenPal;
        this.sprPal = sprPal;
        this.tilesets = tilesets;
        this.sprites = sprites;
        this.run = run;
        scene = GameScene.load(file);

        typeBox.getItems().setAll(GameScene.TYPE_LABELS);
        typeBox.setOnAction(e -> {
            if (updating) return;
            pushUndo();
            scene.type = GameScene.TYPES.get(Math.max(0, typeBox.getSelectionModel().getSelectedIndex()));
            dirty.set(true);
        });
        mapBox.setOnAction(e -> {
            if (updating || mapBox.getValue() == null) return;
            pushUndo();
            scene.map = mapBox.getValue().equals("(aucune)") ? "" : mapBox.getValue();
            dirty.set(true);
            loadMap();
            redraw();
        });
        zoom.setValue(2);
        zoom.setOnAction(e -> { tileCache = new Image[0]; sprCache.clear(); redraw(); });
        snap.setValue("4 pixels");
        grid.setSelected(true);
        screens.setSelected(true);
        grid.setOnAction(e -> redraw());
        screens.setOnAction(e -> redraw());
        Button del = new Button("Supprimer");
        del.setOnAction(e -> deleteSel());
        Button dup = new Button("Dupliquer");
        dup.setOnAction(e -> duplicateSel());
        Button reload = new Button("Recharger le catalogue");
        reload.setTooltip(new Tooltip("Relit assets/scenes/objets.txt (types d'objets et de zones)"));
        reload.setOnAction(e -> refresh());
        Button play = new Button("▶ Tester (F5)");
        play.setOnAction(e -> run.run());
        ToolBar tb = new ToolBar(new Label("Jeu :"), typeBox, new Label("Carte :"), mapBox, new Separator(),
                new Label("Aimanter"), snap, new Label("Zoom"), zoom, grid, screens, new Separator(), del, dup, reload, new Separator(), play);

        palette.setPrefWidth(190);
        palette.setCellFactory(v -> new ListCell<>() {
            @Override protected void updateItem(Object it, boolean empty) {
                super.updateItem(it, empty);
                if (empty || it == null) { setText(null); setGraphic(null); setTooltip(null); return; }
                if (it instanceof SceneCatalog.Kind k) {
                    setText((k.zone ? "zone " : "") + k.name);
                    if (k.zone) {
                        Region r = new Region();
                        r.setPrefSize(24, 14);
                        r.setStyle("-fx-background-color: " + color(k).toString().replace("0x", "#") + "; -fx-border-color: #222;");
                        setGraphic(r);
                    } else {
                        Image im = sprImage(k.sprite, 1, k.zoom);
                        setGraphic(im == null ? null : new ImageView(im));
                    }
                    setTooltip(k.comment.isEmpty() ? null : new Tooltip(k.comment));
                } else { setText(it.toString()); setGraphic(null); setTooltip(new Tooltip("Choisir, déplacer, redimensionner")); }
            }
        });
        list.setCellFactory(v -> new ListCell<>() {
            @Override protected void updateItem(GameScene.Entry e, boolean empty) {
                super.updateItem(e, empty);
                setText(empty || e == null ? null : (e.zone ? "zone " : "") + e.kind + "  (" + e.x + ", " + e.y + ")");
            }
        });
        list.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (updating || b == null) return;
            select(b);
        });
        list.setPrefHeight(220);

        canvas.setFocusTraversable(true);
        canvas.setOnMousePressed(this::press);
        canvas.setOnMouseDragged(this::drag);
        canvas.setOnMouseReleased(this::release);
        canvas.setOnMouseMoved(e -> {
            int[] w = world(e);
            status.setText("x " + w[0] + "  y " + w[1] + (ts != null ? "   case " + w[0] / tileW2() + ", " + w[1] / ts.h : ""));
        });

        VBox left = new VBox(4, new Label("Palette (glisser sur la carte)"), palette);
        VBox.setVgrow(palette, Priority.ALWAYS);
        left.setPadding(new Insets(4));
        ScrollPane propScroll = new ScrollPane(props);
        propScroll.setFitToWidth(true);
        props.setPadding(new Insets(6));
        VBox right = new VBox(4, new Label("Propriétés"), propScroll, new Label("Dans la scène"), list);
        VBox.setVgrow(propScroll, Priority.ALWAYS);
        right.setPadding(new Insets(4));
        right.setPrefWidth(260);
        Label help = new Label("Palette : un objet → clic sur la carte pour le poser ; une zone → tracer le rectangle.  "
                + "« Sélection » : clic pour choisir, glisser pour déplacer, coin bas-droit pour agrandir.  "
                + "Suppr : effacer  •  Ctrl+D : dupliquer  •  Ctrl+Z : annuler  •  Échap : sélection");
        help.setWrapText(true);
        help.setPadding(new Insets(2, 8, 2, 8));
        HBox bottom = new HBox(status);
        bottom.setPadding(new Insets(4, 8, 4, 8));
        BorderPane root = new BorderPane(new ScrollPane(canvas), new VBox(tb, help), right, bottom, left);
        root.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DELETE || e.getCode() == KeyCode.BACK_SPACE) { if (!(e.getTarget() instanceof TextInputControl)) deleteSel(); }
            else if (e.isControlDown() && e.getCode() == KeyCode.Z) undo();
            else if (e.isControlDown() && e.getCode() == KeyCode.D) duplicateSel();
            else if (e.getCode() == KeyCode.ESCAPE) palette.getSelectionModel().select(0);
        });
        setContent(root);
        refresh();
        dirty.set(false);
    }

    // ------------------------------------------------------------ donnees
    @Override public void refresh() {
        updating = true;
        cat = SceneCatalog.load(project.get());
        List<Object> items = new ArrayList<>();
        items.add(SELECT);
        items.addAll(cat.objects());
        items.addAll(cat.zones());
        Object cur = palette.getSelectionModel().getSelectedItem();
        palette.getItems().setAll(items);
        palette.getSelectionModel().select(cur instanceof SceneCatalog.Kind k ? findKind(k) : SELECT);
        typeBox.getSelectionModel().select(Math.max(0, GameScene.TYPES.indexOf(scene.type)));
        List<String> maps = new ArrayList<>(List.of("(aucune)"));
        try { for (Path f : project.get().list("cartes", "map")) maps.add(Project.baseName(f)); } catch (Exception ignored) { }
        mapBox.getItems().setAll(maps);
        mapBox.setValue(scene.map.isEmpty() ? "(aucune)" : scene.map);
        updating = false;
        tileCache = new Image[0];
        sprCache.clear();
        loadMap();
        refreshList();
        showProps();
        redraw();
    }

    private Object findKind(SceneCatalog.Kind k) {
        SceneCatalog.Kind n = cat.kind(k.zone, k.name);
        return n == null ? SELECT : n;
    }

    private void loadMap() {
        map = null;
        ts = null;
        if (scene.map.isEmpty()) return;
        try {
            Path f = project.get().assets("cartes").resolve(scene.map + ".map");
            if (Files.exists(f)) {
                map = TileMap.load(f);
                ts = map.tileset.isEmpty() ? null : tilesets.apply(map.tileset);
            }
        } catch (Exception ignored) { }
    }

    private void refreshList() {
        updating = true;
        list.getItems().setAll(scene.entries);
        if (sel != null) list.getSelectionModel().select(sel);
        updating = false;
    }

    private void pushUndo() { undo.push(scene.copy()); if (undo.size() > 60) undo.removeLast(); }

    private void undo() {
        if (undo.isEmpty()) return;
        scene = undo.pop();
        sel = null;
        dirty.set(true);
        refresh();
    }

    // ------------------------------------------------------------ geometrie
    /** canvas : pixels de l'ecran du studio par pixel mode 2 (x) et par ligne (y) */
    private double kx() { return zoom.getValue() / 2.0; }
    private double ky() { return zoom.getValue(); }
    private int tileW2() { return ts == null ? 64 : ts.w * (project.get().screenMode == 0 ? 4 : 2); }
    private int worldW() { return map == null || ts == null ? 640 : map.w * tileW2(); }
    private int worldH() { return map == null || ts == null ? 200 : map.h * ts.h; }

    private int[] world(MouseEvent e) {
        return new int[]{(int) Math.floor(e.getX() / kx()), (int) Math.floor(e.getY() / ky())};
    }

    private int snapX(int x) {
        return switch (snap.getValue()) { case "4 pixels" -> Math.round(x / 16f) * 16; case "case de la carte" -> Math.round((float) x / tileW2()) * tileW2(); default -> x; };
    }
    private int snapY(int y) {
        int th = ts == null ? 8 : ts.h;
        return switch (snap.getValue()) { case "4 pixels" -> Math.round(y / 4f) * 4; case "case de la carte" -> Math.round((float) y / th) * th; default -> y; };
    }

    /** taille d'un objet dans le monde : sprite 16 pixels (64 pixels mode 2) x 16 x zoom vertical */
    private int[] objSize(GameScene.Entry e) {
        SceneCatalog.Kind k = cat.kind(false, e.kind);
        Sprite s = k == null ? null : sprites.get().get(k.sprite.toLowerCase(Locale.ROOT));
        int z = k == null ? 2 : k.zoom;
        return new int[]{(s == null ? 16 : s.w) * 4, (s == null ? 16 : s.h) * z};
    }

    private Rectangle2D bounds(GameScene.Entry e) {
        if (e.zone) return new Rectangle2D(e.x, e.y, Math.max(1, e.w), Math.max(1, e.h));
        int[] s = objSize(e);
        return new Rectangle2D(e.x, e.y, s[0], s[1]);
    }

    private GameScene.Entry hit(int x, int y) {
        for (int i = scene.entries.size() - 1; i >= 0; i--) {          // objets d'abord (dessines par dessus)
            GameScene.Entry e = scene.entries.get(i);
            if (!e.zone && bounds(e).contains(x, y)) return e;
        }
        for (int i = scene.entries.size() - 1; i >= 0; i--) {
            GameScene.Entry e = scene.entries.get(i);
            if (e.zone && bounds(e).contains(x, y)) return e;
        }
        return null;
    }

    // ------------------------------------------------------------ souris
    private void press(MouseEvent e) {
        canvas.requestFocus();
        int[] w = world(e);
        Object pick = palette.getSelectionModel().getSelectedItem();
        pressX = w[0]; pressY = w[1];
        dragMode = 0;
        if (e.getButton() == MouseButton.SECONDARY) {         // clic droit : choisir, menu
            GameScene.Entry h = hit(w[0], w[1]);
            if (h != null) {
                select(h);
                ContextMenu cm = new ContextMenu();
                MenuItem d = new MenuItem("Supprimer"); d.setOnAction(a -> deleteSel());
                MenuItem c = new MenuItem("Dupliquer"); c.setOnAction(a -> duplicateSel());
                cm.getItems().addAll(d, c);
                cm.show(canvas, e.getScreenX(), e.getScreenY());
            }
            return;
        }
        if (pick instanceof SceneCatalog.Kind k) {
            pushUndo();
            GameScene.Entry n = new GameScene.Entry();
            n.zone = k.zone;
            n.kind = k.name;
            for (SceneCatalog.Param p : k.params) n.params.put(p.name, p.def);
            if (k.zone) {
                n.x = snapX(w[0]); n.y = snapY(w[1]); n.w = 0; n.h = 0;
                origX = n.x; origY = n.y;
                dragMode = 3;
            } else {
                int[] s = new int[]{64, 32};
                Sprite sp = sprites.get().get(k.sprite.toLowerCase(Locale.ROOT));
                if (sp != null) s = new int[]{sp.w * 4, sp.h * k.zoom};
                n.x = snapX(w[0] - s[0] / 2); n.y = snapY(w[1] - s[1] / 2);
                origX = n.x; origY = n.y;
                dragMode = 1;
            }
            scene.entries.add(n);
            sel = n;
            dirty.set(true);
            refreshList();
            showProps();
            redraw();
            return;
        }
        GameScene.Entry h = hit(w[0], w[1]);
        if (h != sel) select(h);
        if (h == null) return;
        pushUndo();
        Rectangle2D b = bounds(h);
        double hx = 6 / kx(), hy = 6 / ky();                  // poignee : coin bas-droit d'une zone
        if (h.zone && w[0] > b.getMaxX() - hx && w[1] > b.getMaxY() - hy) { dragMode = 2; origW = h.w; origH = h.h; }
        else { dragMode = 1; origX = h.x; origY = h.y; }
    }

    private void drag(MouseEvent e) {
        if (sel == null || dragMode == 0) return;
        int[] w = world(e);
        int dx = w[0] - pressX, dy = w[1] - pressY;
        switch (dragMode) {
            case 1 -> { sel.x = snapX(origX + dx); sel.y = snapY(origY + dy); }
            case 2 -> { sel.w = Math.max(8, snapX(origW + dx)); sel.h = Math.max(4, snapY(origH + dy)); }
            case 3 -> {
                int x0 = snapX(Math.min(pressX, w[0])), y0 = snapY(Math.min(pressY, w[1]));
                sel.x = x0; sel.y = y0;
                sel.w = Math.max(8, snapX(Math.max(pressX, w[0])) - x0);
                sel.h = Math.max(4, snapY(Math.max(pressY, w[1])) - y0);
            }
            default -> { }
        }
        dirty.set(true);
        redraw();
    }

    private void release(MouseEvent e) {
        if (dragMode == 3 && sel != null && (sel.w < 16 || sel.h < 8)) {   // simple clic : taille par defaut
            SceneCatalog.Kind k = cat.kind(true, sel.kind);
            sel.w = k == null ? 64 : k.w;
            sel.h = k == null ? 32 : k.h;
        }
        if (dragMode != 0) { refreshList(); showProps(); redraw(); }
        dragMode = 0;
    }

    private void select(GameScene.Entry e) {
        sel = e;
        refreshList();
        showProps();
        redraw();
    }

    private void deleteSel() {
        if (sel == null) return;
        pushUndo();
        scene.entries.remove(sel);
        sel = null;
        dirty.set(true);
        refreshList();
        showProps();
        redraw();
    }

    private void duplicateSel() {
        if (sel == null) return;
        pushUndo();
        GameScene.Entry c = sel.copy();
        c.x += 64;
        c.y += 8;
        scene.entries.add(c);
        sel = c;
        dirty.set(true);
        refreshList();
        showProps();
        redraw();
    }

    // ------------------------------------------------------------ proprietes
    private void showProps() {
        props.getChildren().clear();
        if (sel == null) {
            Label l = new Label("Rien n'est sélectionné.\n\nType de jeu, carte : en haut.\nLes types d'objets et de zones (avec "
                    + "leurs propriétés) se décrivent dans assets/scenes/objets.txt.");
            l.setWrapText(true);
            props.getChildren().add(l);
            return;
        }
        SceneCatalog.Kind k = cat.kind(sel.zone, sel.kind);
        Label title = new Label((sel.zone ? "Zone " : "Objet ") + sel.kind);
        title.setStyle("-fx-font-weight: bold; -fx-font-size: 14px;");
        props.getChildren().add(title);
        if (k != null && !k.comment.isEmpty()) {
            Label c = new Label(k.comment);
            c.setWrapText(true);
            c.setStyle("-fx-text-fill: #888;");
            props.getChildren().add(c);
        }
        GridPane g = new GridPane();
        g.setHgap(6);
        g.setVgap(4);
        int r = 0;
        r = numRow(g, r, "x (pixels mode 2)", sel.x, v -> sel.x = v);
        r = numRow(g, r, "y (lignes)", sel.y, v -> sel.y = v);
        if (sel.zone) {
            r = numRow(g, r, "largeur", sel.w, v -> sel.w = Math.max(1, v));
            r = numRow(g, r, "hauteur", sel.h, v -> sel.h = Math.max(1, v));
        }
        if (k != null) for (SceneCatalog.Param p : k.params) {
            String cur = sel.params.getOrDefault(p.name, p.def);
            Control c;
            if (!p.choices.isEmpty()) {
                ComboBox<String> cb = new ComboBox<>(FXCollections.observableArrayList(p.choices));
                cb.setValue(p.choices.contains(cur) ? cur : p.choices.get(0));
                cb.setOnAction(e -> setParam(p.name, cb.getValue()));
                c = cb;
            } else if (p.sceneRef) {
                ComboBox<String> cb = new ComboBox<>();
                cb.getItems().add("");
                try { for (Path f : project.get().list("scenes", "scn")) cb.getItems().add(Project.baseName(f)); } catch (Exception ignored) { }
                cb.setValue(cur.replace("\"", ""));
                cb.setOnAction(e -> setParam(p.name, cb.getValue() == null ? "" : cb.getValue()));
                c = cb;
            } else {
                TextField tf = new TextField(p.text ? cur.replaceAll("^\"|\"$", "") : cur);
                tf.setPrefColumnCount(p.text ? 18 : 6);
                Runnable apply = () -> setParam(p.name, p.text ? "\"" + tf.getText().replace("\"", "'") + "\"" : tf.getText().trim());
                tf.setOnAction(e -> apply.run());
                tf.focusedProperty().addListener((o, a, b) -> { if (!b) apply.run(); });
                c = tf;
            }
            g.add(new Label(p.name), 0, r);
            g.add(c, 1, r++);
        }
        props.getChildren().add(g);
        if (k == null) props.getChildren().add(new Label("Type absent du catalogue (objets.txt) !"));
    }

    private int numRow(GridPane g, int r, String label, int val, IntConsumer set) {
        TextField tf = new TextField(Integer.toString(val));
        tf.setPrefColumnCount(6);
        Runnable apply = () -> {
            try {
                int v = Integer.parseInt(tf.getText().trim());
                pushUndo();
                set.accept(v);
                dirty.set(true);
                refreshList();
                redraw();
            } catch (NumberFormatException ignored) { }
        };
        tf.setOnAction(e -> apply.run());
        tf.focusedProperty().addListener((o, a, b) -> { if (!b) apply.run(); });
        g.add(new Label(label), 0, r);
        g.add(tf, 1, r);
        return r + 1;
    }

    private void setParam(String name, String v) {
        if (sel == null || Objects.equals(sel.params.get(name), v)) return;
        pushUndo();
        sel.params.put(name, v);
        dirty.set(true);
    }

    // ------------------------------------------------------------ dessin
    private Color color(SceneCatalog.Kind k) {
        try {
            String c = k.color.replace("#", "");
            if (c.length() == 3) c = "" + c.charAt(0) + c.charAt(0) + c.charAt(1) + c.charAt(1) + c.charAt(2) + c.charAt(2);
            return Color.web("#" + c);
        } catch (Exception e) { return Color.ORANGE; }
    }

    /** image d'un sprite sans fond (transparent), sx / sy : echelle en pixels du studio */
    private Image sprImage(String name, double z, int vzoom) {
        String key = name + "/" + z + "/" + vzoom;
        if (sprCache.containsKey(key)) return sprCache.get(key);
        Sprite s = sprites.get().get(name.toLowerCase(Locale.ROOT));
        Image im = null;
        if (s != null) {
            int sx = (int) Math.max(1, Math.round(2 * z)), sy = (int) Math.max(1, Math.round(vzoom * z));   // 1 pixel = 4 pixels mode 2
            WritableImage w = new WritableImage(s.w * sx, s.h * sy);
            PixelWriter pw = w.getPixelWriter();
            Palette pal = sprPal.get();
            for (int y = 0; y < s.h * sy; y++)
                for (int x = 0; x < s.w * sx; x++) {
                    int v = s.px[y / sy][x / sx];
                    pw.setArgb(x, y, v == 0 ? 0 : Gfx.argb(pal, v, project.get().target));
                }
            im = w;
        }
        sprCache.put(key, im);
        return im;
    }

    private Image tile(int t) {
        if (ts == null || t >= ts.tiles.size()) return null;
        if (tileCache.length != ts.tiles.size()) tileCache = new Image[ts.tiles.size()];
        if (tileCache[t] == null) tileCache[t] = Gfx.tile(ts.tiles.get(t), screenPal.get(), project.get().target, project.get().screenMode, zoom.getValue());
        return tileCache[t];
    }

    private void redraw() {
        double W = worldW() * kx(), H = worldH() * ky();
        canvas.setWidth(Math.max(200, W));
        canvas.setHeight(Math.max(150, H));
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.setFill(Color.gray(0.12));
        g.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
        if (map != null && ts != null) {
            double tw = tileW2() * kx(), th = ts.h * ky();
            for (int y = 0; y < map.h; y++)
                for (int x = 0; x < map.w; x++) {
                    Image im = tile(map.cells[y][x]);
                    if (im != null) g.drawImage(im, x * tw, y * th);
                }
            if (grid.isSelected()) {
                g.setStroke(Color.gray(1, 0.12));
                g.setLineWidth(1);
                for (int x = 0; x <= map.w; x++) g.strokeLine(x * tw + .5, 0, x * tw + .5, H);
                for (int y = 0; y <= map.h; y++) g.strokeLine(0, y * th + .5, W, y * th + .5);
            }
        } else {
            g.setFill(Color.gray(0.5));
            g.fillText("Pas de carte : choisissez-en une en haut (ou dessinez-la dans l'éditeur de cartes).", 10, 20);
        }
        if (screens.isSelected()) {                     // un ecran : 640 x 200
            g.setStroke(Color.web("#ffd166", 0.7));
            g.setLineWidth(1.5);
            g.setLineDashes(6, 4);
            for (int sy = 0; sy * 200 < worldH(); sy++)
                for (int sx = 0; sx * 640 < worldW(); sx++) g.strokeRect(sx * 640 * kx() + 1, sy * 200 * ky() + 1, 640 * kx() - 2, 200 * ky() - 2);
            g.setLineDashes();
        }
        g.setFont(Font.font(11));
        for (GameScene.Entry e : scene.entries) {         // zones d'abord, objets par dessus
            if (!e.zone) continue;
            SceneCatalog.Kind k = cat.kind(true, e.kind);
            Color c = k == null ? Color.RED : color(k);
            double x = e.x * kx(), y = e.y * ky(), w = e.w * kx(), h = e.h * ky();
            g.setFill(Color.color(c.getRed(), c.getGreen(), c.getBlue(), 0.25));
            g.fillRect(x, y, w, h);
            g.setStroke(c);
            g.setLineWidth(e == sel ? 3 : 1.5);
            g.strokeRect(x, y, w, h);
            g.setFill(c);
            g.fillText(e.kind + label(e), x + 4, y + 13);
            if (e == sel) g.fillRect(x + w - 6, y + h - 6, 6, 6);
        }
        for (GameScene.Entry e : scene.entries) {
            if (e.zone) continue;
            SceneCatalog.Kind k = cat.kind(false, e.kind);
            Image im = k == null ? null : sprImage(k.sprite, zoom.getValue(), k.zoom);
            Rectangle2D b = bounds(e);
            double x = e.x * kx(), y = e.y * ky(), w = b.getWidth() * kx(), h = b.getHeight() * ky();
            if (im != null) g.drawImage(im, x, y, w, h);
            else { g.setFill(Color.web("#e76f51", 0.6)); g.fillRect(x, y, w, h); }
            if (e == sel) {
                g.setStroke(Color.web("#ffd166"));
                g.setLineWidth(2);
                g.strokeRect(x - 1, y - 1, w + 2, h + 2);
            }
            g.setFill(Color.WHITE);
            g.fillText(e.kind + label(e), x, y + h + 11);
        }
    }

    /** petit texte sous un objet : sa premiere propriete a choix, ou son nom */
    private String label(GameScene.Entry e) {
        String n = e.params.get("nom");
        if (n != null && !n.isBlank()) return " " + n.replace("\"", "");
        SceneCatalog.Kind k = cat.kind(e.zone, e.kind);
        if (k != null) for (SceneCatalog.Param p : k.params) if (!p.choices.isEmpty() || p.sceneRef) {
            String v = e.params.getOrDefault(p.name, p.def);
            if (!v.isBlank()) return " " + v.replace("\"", "");
        }
        return "";
    }

    @Override public void save() throws Exception {
        scene.save(file);
        dirty.set(false);
    }
}
