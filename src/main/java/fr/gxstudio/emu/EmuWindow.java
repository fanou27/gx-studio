/*
 * GX Studio - emulateur CPC integre : fenetre de l'emulateur.
 * Ecran du CPC, clavier, manette au clavier ou manettes USB, barre d'outils (pause, pas a pas,
 * vitesse, capture, disquette), plein ecran (F11), menu a l'ecran (F12 : charger une disquette
 * ou une cartouche, changer de machine...). Le debogage complet (registres, desassemblage,
 * memoire, points d'arret dans le source) se fait dans le studio, qui se relie a la session
 * par le protocole gxdebug.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
package fr.gxstudio.emu;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class EmuWindow implements EmuSession.View {

    /** Actions de debogage confiees au studio quand il est relie (sinon : la session directement). */
    public interface Debug {
        void pause();
        void cont();
        void step();
        void stepOver();
    }

    private EmuSession session;
    private final Stage stage = new Stage();
    private final WritableImage image = new WritableImage(Crtc.SCR_W, Crtc.SCR_H * 2);
    private final ImageView view = new ImageView(image);
    private final int[] pending = new int[Crtc.SCR_W * Crtc.SCR_H * 2];
    private final AtomicBoolean drawPending = new AtomicBoolean();
    private final Label status = new Label("");
    private final ToggleButton pauseBtn = new ToggleButton("Pause");
    private final CheckBox joystick = new CheckBox("Flèches = manette");
    private final CheckBox fast = new CheckBox("Vitesse max");
    private final CheckBox sound = new CheckBox("Son");
    private final Set<KeyCode> down = new HashSet<>();
    private final BorderPane root;
    private final HBox bar, foot;
    private final StackPane screen;
    private final EmuOsd osd;
    private final Label fsHint = new Label("F11 : fenêtre      F12 : menu");
    private final PauseTransition fsHintTimer = new PauseTransition(Duration.seconds(3));
    private Debug debug;
    private Runnable onClose = () -> { };
    private Runnable onDetach = () -> { };
    private Consumer<String> log = s -> { };
    private final String baseTitle;
    private long frames, fpsFrames, fpsTime = System.nanoTime();
    private volatile boolean running = true;
    private byte[] lastCartridge;
    private Path lastCartridgePath;
    private Gamepad gamepad;
    private final int[] padBits = new int[2];

    public EmuWindow(EmuSession session, String title, Window owner) {
        this.session = session;
        this.baseTitle = title;
        session.setView(this);
        if (session.cartridge != null) lastCartridge = session.cartridge;
        stage.setTitle(title);
        if (owner != null) stage.initOwner(owner);

        view.setPreserveRatio(true);
        view.setSmooth(false);
        osd = new EmuOsd(this);
        fsHint.setStyle("-fx-background-color: rgba(0,0,0,0.6); -fx-text-fill: #ffff80; -fx-font-family: 'Monospaced'; -fx-font-size: 16px; -fx-padding: 6 12 6 12;");
        fsHint.setVisible(false);
        fsHint.setMouseTransparent(true);
        StackPane.setAlignment(fsHint, Pos.BOTTOM_CENTER);
        StackPane.setMargin(fsHint, new Insets(0, 0, 24, 0));
        fsHintTimer.setOnFinished(e -> fsHint.setVisible(false));
        screen = new StackPane(view, osd.node(), fsHint);
        screen.setStyle("-fx-background-color: black;");
        screen.setMinSize(200, 140);
        view.fitWidthProperty().bind(screen.widthProperty());
        view.fitHeightProperty().bind(screen.heightProperty());
        screen.heightProperty().addListener((o, a, h) -> osd.resize(h.doubleValue()));

        Button step = new Button("Pas");
        step.setTooltip(new Tooltip("Une instruction (F7) ; pas par-dessus : F10"));
        Button reset = new Button("Réinitialiser");
        Button shot = new Button("Capture…");
        Button disk = new Button("Disquette…");
        Button menu = new Button("Menu (F12)");
        menu.setTooltip(new Tooltip("Menu à l'écran : charger une disquette ou une cartouche, machine, plein écran (F11)…"));
        pauseBtn.setTooltip(new Tooltip("Pause / continuer (F6 / F8)"));
        joystick.setSelected(true);
        joystick.setTooltip(new Tooltip("Flèches : manette 1, Ctrl : tir 1, Alt : tir 2.\nDécoché : flèches = curseur du CPC, Ctrl = CONTROL, Alt = COPY."));
        fast.setTooltip(new Tooltip("Sans limite de vitesse (chargements, attentes)"));
        pauseBtn.setOnAction(e -> { if (pauseBtn.isSelected()) pause(); else cont(); refocus(); });
        step.setOnAction(e -> { step(); refocus(); });
        reset.setOnAction(e -> { this.session.reset(); refocus(); });
        fast.setOnAction(e -> { this.session.setMaxSpeed(fast.isSelected()); refocus(); });
        sound.setSelected(true);
        sound.setTooltip(new Tooltip("Son de l'AY-3-8912 (coupé en vitesse max)"));
        sound.setOnAction(e -> { this.session.setSound(sound.isSelected()); refocus(); });
        joystick.setOnAction(e -> refocus());
        menu.setOnAction(e -> openOsd(false));
        shot.setOnAction(e -> {
            FileChooser fc = new FileChooser();
            fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Image PNG", "*.png"));
            fc.setInitialFileName("capture.png");
            File f = fc.showSaveDialog(stage);
            if (f != null) { EmuSession s = this.session; s.post(() -> saveShot(s, f)); }
            refocus();
        });
        disk.setOnAction(e -> {
            FileChooser fc = new FileChooser();
            fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Disquette CPC ou cartouche", "*.dsk", "*.DSK", "*.cpr", "*.CPR"));
            Path d = startDir();
            if (d != null && Files.isDirectory(d)) fc.setInitialDirectory(d.toFile());
            File f = fc.showOpenDialog(stage);
            if (f != null) {
                rememberDir(f.toPath().getParent());
                if (f.getName().toLowerCase().endsWith(".cpr")) loadCartridge(f.toPath());
                else if (loadDisk(f.toPath())) openOsdRun();
            }
            refocus();
        });
        // la barre ne prend jamais le clavier : toutes les touches vont au CPC
        for (Control c : new Control[] {pauseBtn, step, reset, joystick, fast, sound, shot, disk, menu}) c.setFocusTraversable(false);
        bar = new HBox(8, pauseBtn, step, reset, new Separator(), joystick, fast, sound, new Separator(), shot, disk, menu);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(4, 6, 4, 6));
        foot = new HBox(status);
        foot.setPadding(new Insets(2, 6, 2, 6));
        root = new BorderPane(screen, bar, null, foot, null);
        Scene scene = new Scene(root, 800, 600);
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::keyDown);
        scene.addEventFilter(KeyEvent.KEY_RELEASED, this::keyUp);
        scene.addEventFilter(KeyEvent.KEY_TYPED, e -> e.consume());
        stage.focusedProperty().addListener((o, a, f) -> { if (!f) releaseAll(); });
        stage.setFullScreenExitKeyCombination(KeyCombination.NO_MATCH);   // Echap reste la touche ESC du CPC
        stage.setFullScreenExitHint("");
        stage.fullScreenProperty().addListener((o, a, fs) -> fullScreenChanged(fs));
        stage.setScene(scene);
        stage.setOnHidden(e -> {
            running = false;
            if (gamepad != null) gamepad.stop();
            this.session.close();
            onClose.run();
        });
        gamepad = Gamepad.start(new Gamepad.Sink() {
            @Override public void state(int pad, int bits) { padState(pad, bits); }
            @Override public void info(String m) { Platform.runLater(() -> { status.setText(m); log.accept("== Émulateur intégré : " + m); }); }
        });
    }

    public void setDebug(Debug d) { debug = d; }
    public void setOnClose(Runnable r) { onClose = r; }
    /** Appele quand un autre programme est charge par le menu : le debogueur du studio n'est plus relie. */
    public void setOnDetach(Runnable r) { onDetach = r; }
    public void setLog(Consumer<String> l) { log = l == null ? s -> { } : l; }
    public Stage stage() { return stage; }
    public EmuSession session() { return session; }
    public void show() { stage.show(); refocus(); }
    public void close() { if (stage.isShowing()) stage.close(); else { running = false; if (gamepad != null) gamepad.stop(); session.close(); } }
    public boolean isOpen() { return running; }
    private void refocus() { view.requestFocus(); }

    private void pause() { if (debug != null) debug.pause(); else session.pauseUser(); }
    private void cont() { if (debug != null) debug.cont(); else session.resumeUser(); }
    private void step() { if (debug != null) debug.step(); else session.stepUser(); }
    private void stepOver() { if (debug != null) debug.stepOver(); else session.stepUser(); }

    private static void saveShot(EmuSession s, File f) {
        int w = Crtc.SCR_W, h = Crtc.SCR_H * 2;
        int[] px = s.cpc.screen();
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) img.setRGB(0, y, w, 1, px, (y / 2) * w, w);
        try { javax.imageio.ImageIO.write(img, "png", f); } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------ plein ecran
    boolean isFullScreen() { return stage.isFullScreen(); }
    void toggleFullScreen() { stage.setFullScreen(!stage.isFullScreen()); }

    private void fullScreenChanged(boolean fs) {
        root.setTop(fs ? null : bar);
        root.setBottom(fs ? null : foot);
        updateCursor();
        if (fs) { fsHint.setVisible(true); fsHintTimer.playFromStart(); } else fsHint.setVisible(false);
        refocus();
    }

    private void updateCursor() {
        stage.getScene().setCursor(stage.isFullScreen() && !osd.isOpen() ? Cursor.NONE : Cursor.DEFAULT);
    }

    // ------------------------------------------------------------------ menu a l'ecran (EmuOsd)
    private void openOsd(boolean files) {
        if (osd.isOpen()) return;
        releaseAll();
        session.setHold(true);
        osd.resize(screen.getHeight());
        osd.open(files);
        updateCursor();
    }

    private void openOsdRun() {
        if (osd.isOpen()) return;
        releaseAll();
        session.setHold(true);
        osd.resize(screen.getHeight());
        osd.openRun();
        updateCursor();
    }

    void osdClosed() {
        session.setHold(false);
        updateCursor();
        refocus();
    }

    boolean joystickOnArrows() { return joystick.isSelected(); }
    void setJoystickOnArrows(boolean b) { joystick.setSelected(b); }
    void setSound(boolean b) { sound.setSelected(b); session.setSound(b); }
    void setFast(boolean b) { fast.setSelected(b); session.setMaxSpeed(b); }
    String gamepads() { return gamepad == null ? "aucune" : gamepad.describe(); }
    byte[] lastCartridge() { return lastCartridge; }
    void status(String s) { status.setText(s); }
    void quit() { stage.close(); }

    /** Capture rapide dans Documents/GXStudio-captures (sans boite de dialogue, utilisable en plein ecran). */
    void quickShot() {
        Path home = Paths.get(System.getProperty("user.home"));
        Path docs = Files.isDirectory(home.resolve("Documents")) ? home.resolve("Documents") : home;
        Path dir = docs.resolve("GXStudio-captures");
        String name = "capture-" + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".png";
        Path f = dir.resolve(name);
        EmuSession s = session;
        s.post(() -> {
            try { Files.createDirectories(dir); } catch (Exception ignored) { }
            saveShot(s, f.toFile());
            Platform.runLater(() -> { status.setText("Capture : " + f); log.accept("== Émulateur intégré : capture " + f); });
        });
    }

    // dossier de depart de la liste des fichiers (retenu d'une fois sur l'autre)
    private static final String PREF_DIR = "dossierEmulateur";

    Path startDir() {
        try {
            String d = java.util.prefs.Preferences.userNodeForPackage(EmuWindow.class).get(PREF_DIR, null);
            if (d != null && Files.isDirectory(Paths.get(d))) return Paths.get(d);
        } catch (Exception ignored) { }
        Path disk = session.disk();
        if (disk != null && disk.getParent() != null) return disk.toAbsolutePath().getParent();
        return Paths.get(System.getProperty("user.home"));
    }

    void rememberDir(Path d) {
        if (d == null) return;
        try { java.util.prefs.Preferences.userNodeForPackage(EmuWindow.class).put(PREF_DIR, d.toAbsolutePath().toString()); } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------ chargement d'un autre programme
    /** Cartouche .cpr : nouvelle machine CPC 6128+ (cartouche). */
    boolean loadCartridge(Path f) {
        try {
            byte[] data = Files.readAllBytes(f);
            EmuSession ns = new EmuSession(Cpc.Model.CPC6128PLUS, 128, data);
            ns.setLog(log);
            ns.attachPicoGXSave(f);
            replaceSession(ns, "cartouche " + f.getFileName());
            lastCartridge = data;
            lastCartridgePath = f;
            return true;
        } catch (Exception e) {
            status.setText("Cartouche illisible : " + e.getMessage());
            return false;
        }
    }

    /** Disquette .dsk : dans le lecteur A (un CPC+ ou un 464 sans lecteur est remplace par un CPC 6128). */
    boolean loadDisk(Path f) {
        try {
            if (session.plus() || session.model() == Cpc.Model.CPC464)
                replaceSession(new EmuSession(Cpc.Model.CPC6128, 128), "CPC 6128");
            EmuSession s = session;
            s.post(() -> {
                try { s.insertDisk(f); }
                catch (Exception ex) { Platform.runLater(() -> status.setText("Disquette illisible : " + ex.getMessage())); }
            });
            // le catalogue est lu dans le fichier : il faut que la disquette soit dans le lecteur avant
            for (int i = 0; i < 100 && !f.equals(s.disk()); i++) Thread.sleep(5);
            stage.setTitle(baseTitle + " - " + f.getFileName());
            return true;
        } catch (Exception e) {
            status.setText("Disquette illisible : " + e.getMessage());
            return false;
        }
    }

    /** Autre machine (menu) : la disquette reste dans le lecteur ; CPC+ : la derniere cartouche. */
    void changeMachine(Cpc.Model m) {
        try {
            Path disk = session.disk();
            EmuSession s = m == Cpc.Model.CPC6128PLUS ? new EmuSession(m, 128, lastCartridge)
                    : new EmuSession(m, m == Cpc.Model.CPC6128 ? 128 : 64);
            if (m == Cpc.Model.CPC6128PLUS) { s.setLog(log); s.attachPicoGXSave(lastCartridgePath); }
            replaceSession(s, EmuOsd.label(m));
            if (disk != null && m != Cpc.Model.CPC464 && m != Cpc.Model.CPC6128PLUS) s.post(() -> { try { s.insertDisk(disk); } catch (Exception ignored) { } });
        } catch (Exception e) {
            status.setText("Machine : " + e.getMessage());
        }
    }

    private void replaceSession(EmuSession ns, String what) {
        EmuSession old = session;
        old.setView(null);
        old.close();
        if (debug != null) {                       // le studio suivait l'ancien programme
            debug = null;
            onDetach.run();
        }
        session = ns;
        ns.setLog(log);
        ns.setView(this);
        ns.setSound(sound.isSelected());
        ns.setMaxSpeed(fast.isSelected());
        if (osd.isOpen()) ns.setHold(true);
        ns.start();
        for (int p = 0; p < 2; p++) { int b = padBits[p]; padBits[p] = 0; padState(p, b); }
        stage.setTitle(baseTitle + " - " + what);
        log.accept("== Émulateur intégré : " + what);
    }

    // ------------------------------------------------------------------ manettes USB
    private void padState(int pad, int bits) {
        if (pad < 0 || pad > 1) return;
        int line = pad == 0 ? 9 : 6;                // manette 1 : ligne 9 ; manette 2 : ligne 6
        int old = padBits[pad];
        padBits[pad] = bits;
        EmuSession s = session;
        for (int b = 0; b < 6; b++)
            if (((old ^ bits) >> b & 1) != 0) s.key(line, b, (bits >> b & 1) != 0);
    }

    // ------------------------------------------------------------------ EmuSession.View (fil d'emulation)
    @Override public void frame(int[] argb) {
        if (!drawPending.compareAndSet(false, true)) return;          // l'affichage precedent n'est pas fait
        System.arraycopy(argb, 0, pending, 0, pending.length);
        Platform.runLater(() -> {
            image.getPixelWriter().setPixels(0, 0, Crtc.SCR_W, Crtc.SCR_H * 2, PixelFormat.getIntArgbInstance(), pending, 0, Crtc.SCR_W);
            drawPending.set(false);
            frames++; fpsFrames++;
            long now = System.nanoTime();
            if (now - fpsTime > 1_000_000_000L && !session.isPaused()) {
                status.setText(String.format("En marche - %d images/s - %s", fpsFrames * 1_000_000_000L / (now - fpsTime),
                        session.plus() ? "CPC+ / GX4000, cartouche" :
                        EmuOsd.label(session.model()) + (session.disk() != null ? ", disquette A : " + session.disk().getFileName() : ", pas de disquette")));
                fpsFrames = 0; fpsTime = now;
            }
        });
    }

    @Override public void state(boolean run, String why) {
        Platform.runLater(() -> {
            if ("quit".equals(why)) { close(); return; }
            pauseBtn.setSelected(!run);
            pauseBtn.setText(run ? "Pause" : "Continuer");
            if (!run) status.setText("Arrêté : " + why + "  (F8 continuer, F7 pas à pas, F10 pas par-dessus)");
            else { fpsFrames = 0; fpsTime = System.nanoTime(); }
        });
    }

    // ------------------------------------------------------------------ clavier
    private static final Map<KeyCode, int[]> KEYS = new HashMap<>();
    static {
        for (char c = 'A'; c <= 'Z'; c++) KEYS.put(KeyCode.valueOf(String.valueOf(c)), Keyboard.forChar(c));
        for (int d = 0; d <= 9; d++) {
            KEYS.put(KeyCode.valueOf("DIGIT" + d), Keyboard.forChar((char) ('0' + d)));
            // pave numerique = touches f0 a f9 du CPC (comme Caprice32 ; sous BASIC elles tapent aussi les chiffres)
            KEYS.put(KeyCode.valueOf("NUMPAD" + d), Keyboard.FKEYS[d]);   // (choix dans map : touches f ou chiffres)
        }
        // F1 a F5 du PC = f1 a f5 du CPC (menu de la cartouche du Plus : f1 BASIC, f2 Burnin' Rubber) ;
        // F6, F7, F8, F10, F11, F12 restent pour la fenetre (pause, pas a pas, plein ecran, menu)
        for (int f = 1; f <= 5; f++) KEYS.put(KeyCode.valueOf("F" + f), Keyboard.FKEYS[f]);
        KEYS.put(KeyCode.SPACE, Keyboard.SPACE);
        KEYS.put(KeyCode.ENTER, Keyboard.RETURN);
        KEYS.put(KeyCode.ESCAPE, Keyboard.ESC);
        KEYS.put(KeyCode.BACK_SPACE, Keyboard.DEL);
        KEYS.put(KeyCode.DELETE, Keyboard.CLR);
        KEYS.put(KeyCode.TAB, Keyboard.TAB);
        KEYS.put(KeyCode.CAPS, Keyboard.CAPS);
        KEYS.put(KeyCode.SHIFT, Keyboard.SHIFT);
        KEYS.put(KeyCode.MINUS, Keyboard.forChar('-'));
        KEYS.put(KeyCode.SUBTRACT, Keyboard.forChar('-'));
        KEYS.put(KeyCode.COMMA, Keyboard.forChar(','));
        KEYS.put(KeyCode.PERIOD, Keyboard.forChar('.'));
        KEYS.put(KeyCode.DECIMAL, new int[]{0, 7});      // f. du pave
        KEYS.put(KeyCode.SLASH, Keyboard.forChar('/'));
        KEYS.put(KeyCode.DIVIDE, Keyboard.forChar('/'));
        KEYS.put(KeyCode.SEMICOLON, Keyboard.forChar(';'));
        KEYS.put(KeyCode.COLON, Keyboard.forChar(':'));
        KEYS.put(KeyCode.OPEN_BRACKET, Keyboard.forChar('['));
        KEYS.put(KeyCode.CLOSE_BRACKET, Keyboard.forChar(']'));
        KEYS.put(KeyCode.BACK_SLASH, Keyboard.forChar('\\'));
        KEYS.put(KeyCode.AT, Keyboard.forChar('@'));
        KEYS.put(KeyCode.CIRCUMFLEX, Keyboard.forChar('^'));
        KEYS.put(KeyCode.DEAD_CIRCUMFLEX, Keyboard.forChar('^'));
        KEYS.put(KeyCode.EQUALS, Keyboard.forChar('^'));
    }

    // ---- clavier du PC : rangee des chiffres en AZERTY, pave numerique
    private static final String PREF_PAVE = "paveChiffres";
    /** pave numerique : true (defaut) = chiffres de la rangee du haut ; false = touches f0-f9 du CPC (comme le vrai CPC et Caprice32) */
    private boolean numpadDigits = pref(PREF_PAVE, true);
    /** clavier AZERTY : devine par la langue, confirme des qu'une touche propre a l'AZERTY arrive */
    private boolean azerty = guessAzerty();
    /** touches sans code JavaFX (é è ç à) enfoncees : relachees ensemble */
    private final java.util.List<int[]> undefDown = new java.util.ArrayList<>();

    private static boolean guessAzerty() {
        java.util.Locale l = java.util.Locale.getDefault();
        return l.getLanguage().equals("fr") && !l.getCountry().equals("CA") && !l.getCountry().equals("CH");
    }

    private static boolean pref(String k, boolean d) {
        try { return java.util.prefs.Preferences.userNodeForPackage(EmuWindow.class).getBoolean(k, d); } catch (Exception e) { return d; }
    }

    boolean numpadDigits() { return numpadDigits; }
    void setNumpadDigits(boolean b) {
        numpadDigits = b;
        try { java.util.prefs.Preferences.userNodeForPackage(EmuWindow.class).putBoolean(PREF_PAVE, b); } catch (Exception ignored) { }
    }

    private static int[] digit(char c) { int[] k = Keyboard.forChar(c); return new int[] {k[0], k[1]}; }

    /**
     * Rangee des chiffres d'un clavier AZERTY (Linux) : JavaFX donne le caractere sans Maj
     * (& " ' ( - _ ) ou rien (é è ç à). On tape le chiffre de la touche, avec ou sans Maj,
     * comme sur la meme touche d'un CPC (QWERTY) : les jeux qui attendent 1, 2, 3 marchent.
     */
    private int[] azertyRow(KeyCode k) {
        switch (k) {
            case AMPERSAND: azerty = true; return digit('1');
            case QUOTEDBL: azerty = true; return digit('3');
            case LEFT_PARENTHESIS: azerty = true; return digit('5');
            case UNDERSCORE: azerty = true; return digit('8');
            case RIGHT_PARENTHESIS: azerty = true; return digit('-');
            case QUOTE: return azerty ? digit('4') : null;
            case MINUS: return azerty ? digit('6') : null;
            default: return null;
        }
    }

    /** Touche sans code JavaFX : d'apres son texte (é 2, è 7, ç 9, à 0, ou le chiffre tape avec Maj). */
    private int[] byText(String t) {
        if (t == null || t.length() != 1) return null;
        char c = t.charAt(0);
        switch (c) {
            case 'é': azerty = true; return digit('2');
            case 'è': azerty = true; return digit('7');
            case 'ç': azerty = true; return digit('9');
            case 'à': azerty = true; return digit('0');
            default:
                if (c >= '0' && c <= '9') return digit(c);
                int[] k = Keyboard.forChar(c);
                return k == null || k[2] != 0 ? null : new int[] {k[0], k[1]};
        }
    }

    private int[] map(KeyCode k) {
        boolean joy = joystick.isSelected();
        int[] az = azertyRow(k);
        if (az != null) return az;
        if (k.isKeypadKey() && k.isDigitKey()) {
            int d = k.getName().charAt(k.getName().length() - 1) - '0';
            return numpadDigits ? digit((char) ('0' + d)) : Keyboard.FKEYS[d];
        }
        switch (k) {
            case UP: return joy ? Keyboard.JOY_UP : Keyboard.CUR_UP;
            case DOWN: return joy ? Keyboard.JOY_DOWN : Keyboard.CUR_DOWN;
            case LEFT: return joy ? Keyboard.JOY_LEFT : Keyboard.CUR_LEFT;
            case RIGHT: return joy ? Keyboard.JOY_RIGHT : Keyboard.CUR_RIGHT;
            case CONTROL: return joy ? Keyboard.JOY_FIRE1 : Keyboard.CONTROL;
            case ALT: case ALT_GRAPH: return joy ? Keyboard.JOY_FIRE2 : Keyboard.COPY;
            default: return KEYS.get(k);
        }
    }

    private void keyDown(KeyEvent e) {
        if (osd.isOpen()) { osd.key(e); return; }
        KeyCode k = e.getCode();
        switch (k) {                                  // touches de la fenetre et du debogueur
            case F6 -> { pause(); e.consume(); return; }
            case F7 -> { step(); e.consume(); return; }
            case F8 -> { cont(); e.consume(); return; }
            case F10 -> { stepOver(); e.consume(); return; }
            case F11 -> { toggleFullScreen(); e.consume(); return; }
            case F12 -> { openOsd(false); e.consume(); return; }
            default -> { }
        }
        e.consume();                                  // aucune touche ne va aux boutons de la barre
        if (k == KeyCode.UNDEFINED) {                 // é è ç à (AZERTY) : pas de code JavaFX
            int[] t = byText(e.getText());
            if (t != null && undefDown.stream().noneMatch(x -> x[0] == t[0] && x[1] == t[1])) {
                undefDown.add(t);
                session.key(t[0], t[1], true);
            }
            return;
        }
        int[] m = map(k);
        if (m == null) return;
        if (down.add(k)) session.key(m[0], m[1], true);
    }

    private void keyUp(KeyEvent e) {
        e.consume();
        if (osd.isOpen()) return;
        KeyCode k = e.getCode();
        if (k == KeyCode.UNDEFINED) {
            for (int[] t : undefDown) session.key(t[0], t[1], false);
            undefDown.clear();
            return;
        }
        int[] m = map(k);
        if (m == null) return;
        down.remove(k);
        session.key(m[0], m[1], false);
        if (k.isKeypadKey() && k.isDigitKey()) {      // le pave a pu changer de role entre l'appui et le relachement
            int d = k.getName().charAt(k.getName().length() - 1) - '0';
            int[] o = numpadDigits ? Keyboard.FKEYS[d] : digit((char) ('0' + d));
            session.key(o[0], o[1], false);
        }
        // la touche a pu changer de role (case "manette" cochee entre l'appui et le relachement)
        int[] o = joystick.isSelected() ? alt(k, false) : alt(k, true);
        if (o != null) session.key(o[0], o[1], false);
    }

    private static int[] alt(KeyCode k, boolean joy) {
        return switch (k) {
            case UP -> joy ? Keyboard.JOY_UP : Keyboard.CUR_UP;
            case DOWN -> joy ? Keyboard.JOY_DOWN : Keyboard.CUR_DOWN;
            case LEFT -> joy ? Keyboard.JOY_LEFT : Keyboard.CUR_LEFT;
            case RIGHT -> joy ? Keyboard.JOY_RIGHT : Keyboard.CUR_RIGHT;
            case CONTROL -> joy ? Keyboard.JOY_FIRE1 : Keyboard.CONTROL;
            case ALT, ALT_GRAPH -> joy ? Keyboard.JOY_FIRE2 : Keyboard.COPY;
            default -> null;
        };
    }

    private void releaseAll() {
        for (int l = 0; l < 10; l++) for (int b = 0; b < 8; b++) {
            boolean pad = (l == 9 && (padBits[0] >> b & 1) != 0) || (l == 6 && (padBits[1] >> b & 1) != 0);
            if (!pad) session.key(l, b, false);
        }
        down.clear();
        undefDown.clear();
    }

    // ------------------------------------------------------------------ documentation
    /** Manuel de l'emulateur (doc/ du dossier de GX Studio). */
    public static final String MANUAL = "Emulateur_integre_GXStudio.pdf";

    /** Ouvre un PDF de doc/ avec le lecteur du systeme ; false s'il est introuvable. */
    public static boolean openDocument(String file, Consumer<String> log) {
        Path f = null;
        for (Path h : Gamepad.homes()) {
            for (Path c : new Path[] {h.resolve("doc").resolve(file), h.resolve("pack").resolve("modele").resolve(file)})   // installe / sources
                if (f == null && Files.isRegularFile(c)) f = c.toAbsolutePath();
            if (f != null) break;
        }
        if (f == null) { if (log != null) log.accept("== Documentation introuvable : doc/" + file); return false; }
        final Path doc = f;
        Thread t = new Thread(() -> {
            String os = System.getProperty("os.name", "").toLowerCase();
            try {
                if (os.startsWith("windows")) new ProcessBuilder("cmd", "/c", "start", "\"\"", "\"" + doc + "\"").start();
                else if (os.contains("mac")) new ProcessBuilder("open", doc.toString()).start();
                else new ProcessBuilder("xdg-open", doc.toString()).start();
            } catch (Exception e) {
                try { java.awt.Desktop.getDesktop().open(doc.toFile()); }
                catch (Exception e2) { if (log != null) log.accept("== Impossible d'ouvrir " + doc + " : " + e2.getMessage()); }
            }
        }, "doc");
        t.setDaemon(true);
        t.start();
        if (log != null) log.accept("== Documentation : " + doc);
        return true;
    }

    void openManual() {
        if (!openDocument(MANUAL, log)) status.setText("Manuel introuvable : doc/" + MANUAL);
        else status.setText("Manuel de l'émulateur ouvert (doc/" + MANUAL + ")");
    }

    // ------------------------------------------------------------------ lancements
    /** Fenetre seule, sans le studio (commande « gxstudio run ») : rend la main a la fermeture. */
    public static int runStandalone(Cpc.Model model, int ramKb, Path file, String run, String title) throws Exception {
        return runAlone(() -> launch(model, ramKb, file, run, title, null, System.out::println,
                port -> System.out.println("== serveur de débogage : 127.0.0.1:" + port)));
    }

    /** Emulateur seul (commande « gxstudio emu [fichier] [464|664|6128] ») : rend la main a la fermeture. */
    public static int runFree(Path file, Cpc.Model model) throws Exception {
        return runAlone(() -> openFree(file, model, null, System.out::println));
    }

    private interface Opener { EmuWindow open() throws Exception; }

    private static int runAlone(Opener o) throws Exception {
        java.util.concurrent.CountDownLatch fin = new java.util.concurrent.CountDownLatch(1);
        Exception[] err = new Exception[1];
        Platform.startup(() -> {
            try {
                EmuWindow w = o.open();
                w.setOnClose(fin::countDown);
            } catch (Exception e) { err[0] = e; fin.countDown(); }
        });
        fin.await();
        Platform.exit();
        if (err[0] != null) { System.err.println("Émulateur : " + err[0].getMessage()); return 1; }
        return 0;
    }

    /**
     * Emulateur independant de tout projet : un fichier (.dsk lance par RUN", .cpr), ou rien
     * (BASIC du CPC choisi, menu ouvert sur la liste des fichiers).
     */
    public static EmuWindow openFree(Path file, Cpc.Model model, Window owner, Consumer<String> log) throws Exception {
        Cpc.Model m = model == null ? Cpc.Model.CPC6128 : model;
        boolean cart = file != null && file.getFileName().toString().toLowerCase().endsWith(".cpr");
        EmuSession s = cart ? new EmuSession(Cpc.Model.CPC6128PLUS, 128, Files.readAllBytes(file))
                : new EmuSession(m == Cpc.Model.CPC6128PLUS ? Cpc.Model.CPC6128 : m, m == Cpc.Model.CPC6128 || m == Cpc.Model.CPC6128PLUS ? 128 : 64);
        s.setLog(log);
        if (cart) s.attachPicoGXSave(file);
        String title = "GX Studio - émulateur";
        if (file != null && !cart) {
            s.insertDisk(file);
            try {
                DskCatalog.Entry e = DskCatalog.guess(DskCatalog.read(file));
                if (e != null) s.typeText("run\"" + e.runName() + "\n", 75);
            } catch (Exception ignored) { }
        }
        EmuWindow w = new EmuWindow(s, title + (file != null ? " - " + file.getFileName() : ""), owner);
        if (cart) w.lastCartridgePath = file;
        w.setLog(log);
        s.start();
        w.show();
        if (file != null) w.rememberDir(file.toAbsolutePath().getParent());
        else Platform.runLater(() -> w.openOsd(true));
        return w;
    }

    /**
     * Lancement depuis le studio : ouvre la fenetre, insere la disquette, tape run"NOM et ouvre
     * le serveur gxdebug ; onPort recoit le port (connexion du panneau de debogage).
     */
    public static EmuWindow launch(Cpc.Model model, int ramKb, Path file, String run, String title, Window owner,
                                   Consumer<String> log, java.util.function.IntConsumer onPort) throws Exception {
        boolean cart = file != null && file.getFileName().toString().toLowerCase().endsWith(".cpr");
        EmuSession s = cart ? new EmuSession(Cpc.Model.CPC6128PLUS, ramKb, Files.readAllBytes(file))
                            : new EmuSession(model, ramKb);
        s.setLog(log);
        if (cart) s.attachPicoGXSave(file);
        if (file != null && !cart) s.insertDisk(file);
        EmuWindow w = new EmuWindow(s, title, owner);
        if (cart) w.lastCartridgePath = file;
        w.setLog(log);
        int port = s.startServer();
        s.start();
        if (run != null && !cart) s.typeText(run, 75);
        w.show();
        if (onPort != null) onPort.accept(port);
        return w;
    }
}
