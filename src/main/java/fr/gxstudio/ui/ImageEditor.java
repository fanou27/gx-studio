package fr.gxstudio.ui;

import fr.gxstudio.build.Settings;
import fr.gxstudio.model.*;
import javafx.animation.*;
import javafx.geometry.*;
import javafx.scene.Node;
import javafx.scene.canvas.*;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import javafx.util.Duration;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;

/**
 * Editeur d'images PNG (0.11.4) : dessin au point, 16 encres au plus, palette propre a l'image
 * (couleurs du CPC+, 4096). L'image est enregistree en PNG a couleurs indexees : le numero de
 * couleur est le numero d'encre, que le jeu retrouve tel quel (ex. les salles de Meurtre au Louvre,
 * assets/salles, converties par l'outil du jeu avant la compilation).
 * <ul>
 * <li>outils : crayon, ligne, rectangle, rectangle plein, remplissage, pipette ;
 *     clic gauche = encre de gauche, clic droit = encre de droite ;</li>
 * <li>palette : clic = encre de gauche, clic droit = encre de droite, double-clic = changer la
 *     couleur (tous les points de cette encre changent) ;</li>
 * <li>repere : image transparente posee par-dessus, sans etre enregistree
 *     (dossier/repere/nom.png, sinon dossier/repere.png) ;</li>
 * <li>« Ouvrir avec... » : le logiciel de dessin choisi (TITAN Paint, GIMP...) ; l'image est
 *     relue quand elle change sur le disque.</li>
 * </ul>
 * Les points du mode 0 sont deux fois plus larges que hauts : ils sont affiches ainsi.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class ImageEditor extends EditorTab {
    private final Supplier<Project> project;
    private final Supplier<Palette> screenPal;
    private final Settings settings;

    private int w, h;
    private int[][] px;                 // encres (y, x)
    private int[] pal = new int[16];    // &0GRB
    private boolean lectureSeule;
    private String note = "";

    private int penG = 1, penD = 0, zoom = 3;
    private final Canvas canvas = new Canvas();
    private final Canvas paletteCv = new Canvas(16 * 34, 40);
    private final ToggleGroup tools = new ToggleGroup();
    private final CheckBox grille = new CheckBox("Grille"), repere = new CheckBox("Repère");
    private final Label info = new Label(), pos = new Label(" "), aide = new Label();
    private final Deque<Object[]> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private Image imRepere;
    private int ax0 = -1, ay0 = -1, axC, ayC;           // debut et point courant d'une ligne / d'un rectangle
    private int boutonEnCours;
    private long diskTime;

    public ImageEditor(Path file, Supplier<Project> project, Supplier<Palette> screenPal, Settings settings) throws Exception {
        super(file);
        this.project = project;
        this.screenPal = screenPal;
        this.settings = settings;
        charger();

        String[][] t = { { "Crayon", "crayon" }, { "Ligne", "ligne" }, { "Rectangle", "rect" }, { "Rect. plein", "plein" },
                         { "Remplir", "remplir" }, { "Pipette", "pipette" } };
        List<Node> barre = new ArrayList<>();
        for (String[] o : t) {
            ToggleButton b = new ToggleButton(o[0]);
            b.setUserData(o[1]);
            b.setToggleGroup(tools);
            barre.add(b);
        }
        ((ToggleButton) barre.get(0)).setSelected(true);
        Button zm = new Button("−"), zp = new Button("+"), annuler = new Button("Annuler"), refaire = new Button("Refaire"),
               ouvrir = new Button("Ouvrir avec…"), choisir = new Button("Logiciel…");
        zm.setOnAction(e -> { zoom = Math.max(1, zoom - 1); redessiner(); });
        zp.setOnAction(e -> { zoom = Math.min(12, zoom + 1); redessiner(); });
        annuler.setOnAction(e -> annuler());
        refaire.setOnAction(e -> refaire());
        ouvrir.setOnAction(e -> ouvrirAvec());
        choisir.setOnAction(e -> choisirLogiciel());
        ouvrir.setTooltip(new Tooltip("Ouvrir l'image dans un logiciel de dessin (réglage : Logiciel…) ;\n"
                + "elle est relue ici dès qu'elle est enregistrée là-bas."));
        grille.setOnAction(e -> redessiner());
        repere.setOnAction(e -> redessiner());
        barre.addAll(List.of(new Separator(), new Label("Zoom"), zm, zp, grille, repere, new Separator(), annuler, refaire,
                new Separator(), ouvrir, choisir));
        ToolBar tb = new ToolBar(barre.toArray(new Node[0]));

        paletteCv.setOnMouseClicked(this::clicPalette);
        aide.setWrapText(true);
        aide.setText(aideTexte());
        VBox bas = new VBox(6, new HBox(12, new Label("Encres :"), paletteCv), new HBox(20, info, pos), aide);
        bas.setPadding(new Insets(8));

        canvas.setOnMousePressed(this::souris);
        canvas.setOnMouseDragged(this::souris);
        canvas.setOnMouseReleased(this::relache);
        canvas.setOnMouseMoved(e -> montrePos(e));
        ScrollPane sp = new ScrollPane(new StackPane(canvas));
        sp.setStyle("-fx-background: #202020;");

        BorderPane bp = new BorderPane(sp, tb, null, bas, null);
        bp.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.isShortcutDown() && e.getCode() == KeyCode.Z) { annuler(); e.consume(); }
            if (e.isShortcutDown() && e.getCode() == KeyCode.Y) { refaire(); e.consume(); }
        });
        setContent(bp);
        zoom = Math.max(1, Math.min(6, 960 / Math.max(1, w * aspect())));
        repere.setSelected(imRepere != null);
        repere.setDisable(imRepere == null);
        redessiner();
        // relit l'image si un autre logiciel l'enregistre (sans modification en cours ici)
        Timeline veille = new Timeline(new KeyFrame(Duration.seconds(1), e -> {
            if (changedOnDisk() && !isDirty()) try { reloadFromDisk(); } catch (Exception ignored) { }
        }));
        veille.setCycleCount(javafx.animation.Animation.INDEFINITE);
        veille.play();
        setOnClosed(e -> veille.stop());
    }

    private String aideTexte() {
        String s = "Clic gauche / droit : dessiner avec l'encre de gauche / de droite. Palette : clic = encre de gauche,"
                + " clic droit = encre de droite, double-clic = changer la couleur. Ctrl+Z : annuler, Ctrl+Y : refaire, Ctrl+S : enregistrer.";
        if (file.getParent() != null && file.getParent().getFileName() != null && file.getParent().getFileName().toString().equals("images"))
            s += "\nassets/images : à la compilation, chaque point prend l'encre la plus proche de la palette de l'écran"
               + " (étiquettes IMG_NOM, IMG_NOM_W, IMG_NOM_H).";
        return s + (note.isEmpty() ? "" : "\n" + note);
    }

    // ------------------------------------------------------------------ fichier
    private void charger() throws Exception {
        BufferedImage im = ImageIO.read(file.toFile());
        if (im == null) throw new IllegalArgumentException("image illisible");
        w = im.getWidth(); h = im.getHeight();
        px = new int[h][w];
        pal = new int[16];
        lectureSeule = false;
        note = "";
        if (im.getColorModel() instanceof IndexColorModel icm) {
            boolean ok = true;
            var ras = im.getRaster();
            for (int y = 0; y < h && ok; y++) for (int x = 0; x < w; x++) {
                int v = ras.getSample(x, y, 0);
                if (v >= 16) { ok = false; break; }
                px[y][x] = v;
            }
            if (ok) {
                for (int i = 0; i < Math.min(16, icm.getMapSize()); i++) pal[i] = grb(icm.getRGB(i));
                diskTime = mtime();
                chargerRepere();
                return;
            }
        }
        // image en couleurs vraies : couleurs arrondies au CPC+, encres dans l'ordre d'apparition
        Map<Integer, Integer> enc = new LinkedHashMap<>();
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int c = grb(im.getRGB(x, y));
            Integer e = enc.get(c);
            if (e == null) {
                if (enc.size() == 16) { lectureSeule = true; note = "Plus de 16 couleurs : image en lecture seule (réduisez les couleurs dans votre logiciel de dessin)."; break; }
                e = enc.size(); enc.put(c, e); pal[e] = c;
            }
            px[y][x] = e;
        }
        if (!lectureSeule) note = "Image sans palette : les encres sont numérotées dans l'ordre d'apparition ; elle sera enregistrée en couleurs indexées.";
        diskTime = mtime();
        chargerRepere();
    }

    private void chargerRepere() {
        imRepere = null;
        String base = file.getFileName().toString().replaceAll("(?i)\\.png$", "");
        for (Path r : List.of(file.resolveSibling("repere").resolve(base + ".png"), file.resolveSibling("repere.png")))
            if (Files.exists(r) && !r.equals(file)) {
                try { imRepere = new Image(r.toUri().toString()); } catch (Exception ignored) { }
                break;
            }
    }

    @Override public void save() throws Exception {
        if (lectureSeule) throw new IllegalStateException("plus de 16 couleurs : image non enregistrée");
        byte[] r = new byte[16], g = new byte[16], b = new byte[16];
        for (int i = 0; i < 16; i++) {
            int c = rgb24(pal[i]);
            r[i] = (byte) (c >> 16); g[i] = (byte) (c >> 8); b[i] = (byte) c;
        }
        IndexColorModel cm = new IndexColorModel(4, 16, r, g, b);
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_BINARY, cm);
        var ras = im.getRaster();
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) ras.setSample(x, y, 0, px[y][x]);
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        ImageIO.write(im, "png", tmp.toFile());
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        diskTime = mtime();
        dirty.set(false);
        note = "";
        aide.setText(aideTexte());
    }

    private long mtime() {
        try { return Files.getLastModifiedTime(file).toMillis(); } catch (Exception e) { return 0; }
    }
    @Override public boolean changedOnDisk() { long t = mtime(); return t != 0 && t != diskTime; }
    @Override public void keepEditor() { diskTime = mtime(); }
    @Override public void reloadFromDisk() throws Exception {
        charger();
        undo.clear(); redo.clear();
        dirty.set(false);
        aide.setText(aideTexte());
        redessiner();
    }
    @Override public void refresh() { chargerRepere(); redessiner(); }

    // ------------------------------------------------------------------ couleurs
    static int grb(int argb) {
        int r = (((argb >> 16) & 255) + 8) / 17, g = (((argb >> 8) & 255) + 8) / 17, b = ((argb & 255) + 8) / 17;
        return (g << 8) | (r << 4) | b;
    }
    static int rgb24(int c) {
        int g = (c >> 8) & 15, r = (c >> 4) & 15, b = c & 15;
        return (r * 17) << 16 | (g * 17) << 8 | b * 17;
    }
    private static Color fx(int c) {
        int v = rgb24(c);
        return Color.rgb((v >> 16) & 255, (v >> 8) & 255, v & 255);
    }

    /** largeur d'un point a l'ecran : 2 en mode 0 (points deux fois plus larges que hauts) */
    private int aspect() {
        Project p = project.get();
        return p != null && p.screenMode == 0 && w <= 192 ? 2 : 1;
    }

    // ------------------------------------------------------------------ dessin de l'editeur
    private void redessiner() {
        int sx = zoom * aspect(), sy = zoom;
        canvas.setWidth(w * sx);
        canvas.setHeight(h * sy);
        GraphicsContext g = canvas.getGraphicsContext2D();
        // image deja agrandie (pas de lissage : chaque point reste net, JavaFX 11 compris)
        WritableImage wi = new WritableImage(w * sx, h * sy);
        PixelWriter pw = wi.getPixelWriter();
        int[] ligne = new int[w * sx];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) Arrays.fill(ligne, x * sx, x * sx + sx, 0xFF000000 | rgb24(pal[px[y][x]]));
            for (int j = 0; j < sy; j++) pw.setPixels(0, y * sy + j, w * sx, 1, PixelFormat.getIntArgbInstance(), ligne, 0, w * sx);
        }
        g.drawImage(wi, 0, 0);
        if (ax0 >= 0 && apercuForme()) {                     // ligne ou rectangle en cours
            g.setFill(fx(pal[boutonEnCours == 2 ? penD : penG]));
            for (int[] p : forme()) g.fillRect(p[0] * sx, p[1] * sy, sx, sy);
        }
        if (grille.isSelected() && sx >= 4) {
            g.setStroke(Color.rgb(255, 255, 255, 0.12));
            g.setLineWidth(1);
            for (int x = 0; x <= w; x++) g.strokeLine(x * sx + .5, 0, x * sx + .5, h * sy);
            for (int y = 0; y <= h; y++) g.strokeLine(0, y * sy + .5, w * sx, y * sy + .5);
        }
        if (repere.isSelected() && imRepere != null) g.drawImage(imRepere, 0, 0, w * sx, h * sy);
        // palette
        GraphicsContext p = paletteCv.getGraphicsContext2D();
        p.clearRect(0, 0, paletteCv.getWidth(), paletteCv.getHeight());
        int[] usage = new int[16];
        for (int[] l : px) for (int v : l) usage[v]++;
        for (int i = 0; i < 16; i++) {
            p.setFill(fx(pal[i]));
            p.fillRect(i * 34 + 2, 2, 30, 24);
            p.setStroke(i == penG ? Color.ORANGE : i == penD ? Color.DEEPSKYBLUE : Color.gray(.4));
            p.setLineWidth(i == penG || i == penD ? 3 : 1);
            p.strokeRect(i * 34 + 2, 2, 30, 24);
            p.setFill(usage[i] > 0 ? Color.gray(.1) : Color.gray(.6));
            p.fillText(String.valueOf(i), i * 34 + 10, 38);
        }
        int n = 0;
        for (int u : usage) if (u > 0) n++;
        info.setText(String.format("%d × %d points, %d encres utilisées — gauche : %d, droite : %d%s", w, h, n, penG, penD,
                lectureSeule ? " — LECTURE SEULE" : ""));
    }

    private boolean apercuForme() {
        String t = outil();
        return t.equals("ligne") || t.equals("rect") || t.equals("plein");
    }

    private String outil() {
        Toggle t = tools.getSelectedToggle();
        return t == null ? "crayon" : (String) t.getUserData();
    }

    private int[] point(MouseEvent e) {
        int x = (int) (e.getX() / (zoom * aspect())), y = (int) (e.getY() / zoom);
        return new int[] { Math.max(0, Math.min(w - 1, x)), Math.max(0, Math.min(h - 1, y)) };
    }

    private void montrePos(MouseEvent e) {
        int[] p = point(e);
        pos.setText(String.format("x = %d, y = %d : encre %d", p[0], p[1], px[p[1]][p[0]]));
    }

    // ------------------------------------------------------------------ souris
    private void souris(MouseEvent e) {
        if (lectureSeule) return;
        montrePos(e);
        int[] p = point(e);
        int pen = e.getButton() == MouseButton.SECONDARY ? penD : penG;
        switch (outil()) {
            case "pipette" -> {
                if (e.getButton() == MouseButton.SECONDARY) penD = px[p[1]][p[0]]; else penG = px[p[1]][p[0]];
                redessiner();
            }
            case "remplir" -> {
                if (e.getEventType() == MouseEvent.MOUSE_PRESSED && px[p[1]][p[0]] != pen) { memo(); remplir(p[0], p[1], pen); modifie(); }
            }
            case "crayon" -> {
                if (e.getEventType() == MouseEvent.MOUSE_PRESSED) memo();
                if (px[p[1]][p[0]] != pen) { px[p[1]][p[0]] = pen; modifie(); }
            }
            default -> {                                   // ligne, rectangles : apercu jusqu'au relachement
                if (e.getEventType() == MouseEvent.MOUSE_PRESSED) {
                    ax0 = p[0]; ay0 = p[1];
                    boutonEnCours = e.getButton() == MouseButton.SECONDARY ? 2 : 1;
                }
                axC = p[0]; ayC = p[1];
                redessiner();
            }
        }
    }

    private void relache(MouseEvent e) {
        if (ax0 >= 0 && apercuForme() && !lectureSeule) {
            memo();
            int pen = boutonEnCours == 2 ? penD : penG;
            for (int[] p : forme()) px[p[1]][p[0]] = pen;
            ax0 = -1;
            modifie();
        }
        ax0 = -1;
    }

    private List<int[]> forme() {
        List<int[]> l = new ArrayList<>();
        int x0 = ax0, y0 = ay0, x1 = axC, y1 = ayC;
        switch (outil()) {
            case "ligne" -> {                              // Bresenham
                int dx = Math.abs(x1 - x0), dy = -Math.abs(y1 - y0), sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1, err = dx + dy;
                while (true) {
                    l.add(new int[] { x0, y0 });
                    if (x0 == x1 && y0 == y1) break;
                    int e2 = 2 * err;
                    if (e2 >= dy) { err += dy; x0 += sx; }
                    if (e2 <= dx) { err += dx; y0 += sy; }
                }
            }
            case "rect", "plein" -> {
                int xa = Math.min(x0, x1), xb = Math.max(x0, x1), ya = Math.min(y0, y1), yb = Math.max(y0, y1);
                for (int y = ya; y <= yb; y++) for (int x = xa; x <= xb; x++)
                    if (outil().equals("plein") || x == xa || x == xb || y == ya || y == yb) l.add(new int[] { x, y });
            }
            default -> { }
        }
        return l;
    }

    private void remplir(int x, int y, int pen) {
        int ancienne = px[y][x];
        Deque<int[]> f = new ArrayDeque<>();
        f.push(new int[] { x, y });
        while (!f.isEmpty()) {
            int[] p = f.pop();
            if (p[0] < 0 || p[1] < 0 || p[0] >= w || p[1] >= h || px[p[1]][p[0]] != ancienne) continue;
            px[p[1]][p[0]] = pen;
            f.push(new int[] { p[0] + 1, p[1] }); f.push(new int[] { p[0] - 1, p[1] });
            f.push(new int[] { p[0], p[1] + 1 }); f.push(new int[] { p[0], p[1] - 1 });
        }
    }

    // ------------------------------------------------------------------ palette
    private void clicPalette(MouseEvent e) {
        int i = (int) (e.getX() / 34);
        if (i < 0 || i > 15) return;
        if (e.getButton() == MouseButton.SECONDARY) penD = i; else penG = i;
        if (e.getClickCount() == 2 && !lectureSeule) choisirCouleur(i);
        redessiner();
    }

    private void choisirCouleur(int i) {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle("Encre " + i);
        d.setHeaderText("Couleur de l'encre " + i + " (rouge, vert, bleu : 0 à 15 chacun, 4096 couleurs du CPC+)");
        int c = pal[i];
        Slider r = new Slider(0, 15, (c >> 4) & 15), g = new Slider(0, 15, (c >> 8) & 15), b = new Slider(0, 15, c & 15);
        javafx.scene.shape.Rectangle ap = new javafx.scene.shape.Rectangle(120, 60);
        Label code = new Label();
        Runnable maj = () -> {
            int v = ((int) g.getValue() << 8) | ((int) r.getValue() << 4) | (int) b.getValue();
            ap.setFill(fx(v));
            code.setText(String.format("&%03X (ASIC &0GRB)", v));
        };
        GridPane gp = new GridPane();
        gp.setHgap(8); gp.setVgap(6);
        Slider[] s = { r, g, b };
        String[] n = { "Rouge", "Vert", "Bleu" };
        for (int k = 0; k < 3; k++) {
            s[k].setMajorTickUnit(5); s[k].setMinorTickCount(4); s[k].setSnapToTicks(true);
            s[k].setShowTickMarks(true); s[k].setBlockIncrement(1); s[k].setPrefWidth(260);
            s[k].valueProperty().addListener((o, a, v) -> maj.run());
            gp.addRow(k, new Label(n[k]), s[k]);
        }
        gp.add(ap, 2, 0, 1, 3);
        gp.add(code, 2, 3);
        maj.run();
        d.getDialogPane().setContent(gp);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (d.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
            memo();
            pal[i] = ((int) Math.round(g.getValue()) << 8) | ((int) Math.round(r.getValue()) << 4) | (int) Math.round(b.getValue());
            modifie();
        }
    }

    // ------------------------------------------------------------------ annuler / refaire
    private Object[] etat() {
        int[][] c = new int[h][];
        for (int y = 0; y < h; y++) c[y] = px[y].clone();
        return new Object[] { c, pal.clone() };
    }
    private void memo() {
        undo.push(etat());
        if (undo.size() > 100) undo.removeLast();
        redo.clear();
    }
    private void annuler() {
        if (undo.isEmpty()) return;
        redo.push(etat());
        Object[] e = undo.pop();
        px = (int[][]) e[0]; pal = (int[]) e[1];
        modifie();
    }
    private void refaire() {
        if (redo.isEmpty()) return;
        undo.push(etat());
        Object[] e = redo.pop();
        px = (int[][]) e[0]; pal = (int[]) e[1];
        modifie();
    }
    private void modifie() { dirty.set(true); redessiner(); }

    // ------------------------------------------------------------------ autre logiciel
    private void ouvrirAvec() {
        try {
            if (isDirty()) save();
            if (!settings.imageEditor.isBlank()) {
                List<String> cmd = new ArrayList<>();
                String l = settings.imageEditor;
                if (System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("mac") && l.endsWith(".app"))
                    cmd.addAll(List.of("open", "-a", l));
                else cmd.add(l);
                cmd.add(file.toAbsolutePath().toString());
                new ProcessBuilder(cmd).start();
            } else {
                new Thread(() -> {
                    try { java.awt.Desktop.getDesktop().open(file.toFile()); }
                    catch (Exception ex) { javafx.application.Platform.runLater(() -> alerte("Aucun logiciel n'ouvre les PNG : choisissez-en un avec « Logiciel… ».")); }
                }).start();
            }
        } catch (Exception ex) {
            alerte("Impossible d'ouvrir l'image : " + ex.getMessage());
        }
    }

    private void choisirLogiciel() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Logiciel de dessin (TITAN Paint, GIMP...)");
        if (!settings.imageEditor.isBlank()) {
            Path p = Paths.get(settings.imageEditor);
            if (p.getParent() != null && Files.isDirectory(p.getParent())) fc.setInitialDirectory(p.getParent().toFile());
        }
        var f = fc.showOpenDialog(canvas.getScene() == null ? null : canvas.getScene().getWindow());
        if (f == null) return;
        settings.imageEditor = f.getAbsolutePath();
        settings.save();
        alerte("Les images s'ouvriront avec :\n" + settings.imageEditor + "\n(vide le réglage editeur_images de ~/.gxstudio/settings.properties pour revenir au logiciel du système)");
    }

    private void alerte(String s) {
        Alert a = new Alert(Alert.AlertType.INFORMATION, s, ButtonType.OK);
        a.setHeaderText(null);
        a.showAndWait();
    }
}
