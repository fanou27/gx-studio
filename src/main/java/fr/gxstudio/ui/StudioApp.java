package fr.gxstudio.ui;

import fr.gxstudio.build.*;
import fr.gxstudio.model.*;
import javafx.application.*;
import javafx.collections.*;
import javafx.concurrent.Task;
import javafx.embed.swing.SwingFXUtils;
import javafx.geometry.*;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.stage.*;

import javax.imageio.ImageIO;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

/**
 * Fenetre principale de GX Studio.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class StudioApp extends Application {
    private Stage stage;
    private Project project;
    private final Settings settings = Settings.load();
    private final TreeView<Path> tree = new TreeView<>();
    private final TabPane editors = new TabPane();
    private final TextArea console = new TextArea();
    private final TextArea profText = new TextArea("Débogage > Mesurer les performances (Ctrl+F6), ou le bouton « Profil 5 s » de l'onglet Débogage,\n"
            + "pendant que le programme tourne : le rapport s'affiche ici.");
    private Tab profTab;
    private final ListView<Builder.Message> problems = new ListView<>();
    /** Resultat de recherche dans le projet. */
    public record Hit(Path file, int line, int col, String text) { }
    private final ListView<Hit> hits = new ListView<>();
    private Tab searchTab;
    private final TabPane bottom = new TabPane();
    private final Label status = new Label("Prêt");
    private final ToggleGroup targetGroup = new ToggleGroup();
    private final ComboBox<Integer> ramBox = new ComboBox<>();
    private final ComboBox<Integer> modeBox = new ComboBox<>(FXCollections.observableArrayList(0, 1, 2));
    private final Emulator emulator = new Emulator();
    /** emulateur integre (Java) : projets CPC sur disquette */
    private fr.gxstudio.emu.EmuWindow emuWindow;
    private boolean integratedLaunch;            // la connexion du debogueur vient de l'emulateur integre
    private final Map<String, Set<Integer>> breakpoints = new TreeMap<>();
    private boolean updatingUi;
    private BorderPane root;
    // ---- debogage dans le studio (Caprice32 corrige : serveur de debogage)
    private DebugPanel debugPanel;
    private Tab debugTab, crashTab;
    private AssistantPane assistant;            // assistant IA (0.10.0)
    private Tab assistantTab;
    private final ListView<fr.gxstudio.build.CrashAnalyzer.Item> crashList = new ListView<>();
    private final CheckMenuItem crashGuard = new CheckMenuItem("Détecter les plantages automatiquement");
    private Builder lastBuild;
    private final Set<Integer> liveBps = new HashSet<>();
    private AsmEditor pcEditor;
    private SplitPane center;

    @Override public void start(Stage st) {
        stage = st;
        console.setEditable(false);
        console.getStyleClass().add("console");
        problems.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(Builder.Message m, boolean empty) {
                super.updateItem(m, empty);
                setText(empty || m == null ? null : (m.error() ? "Erreur  " : "Avert.  ") + m);
                getStyleClass().removeAll("problem-error", "problem-warning");
                if (!empty && m != null) getStyleClass().add(m.error() ? "problem-error" : "problem-warning");
            }
        });
        problems.setOnMouseClicked(e -> {
            Builder.Message m = problems.getSelectionModel().getSelectedItem();
            if (e.getClickCount() == 2 && m != null && m.file() != null) openFile(m.file(), m.line());
        });
        Tab tc = new Tab("Console", console), tp = new Tab("Problèmes", problems);
        tc.setClosable(false); tp.setClosable(false);
        searchTab = new Tab("Recherche", hits);
        searchTab.setClosable(false);
        debugPanel = new DebugPanel(new DebugPanel.Host() {
            @Override public void showPc(Builder.SourceLine l, int pc) { showPcLine(l); }
            @Override public void debugStatus(String s) { status.setText(s); }
            @Override public void debugEnded() { liveBps.clear(); }
            @Override public void watchesChanged() { saveWatches(); }
            @Override public void log(String s) { StudioApp.this.log(s); }
            @Override public void crashReport(fr.gxstudio.build.CrashAnalyzer.Report r) { showCrashReport(r); }
        });
        debugTab = new Tab("Débogage", debugPanel);
        debugTab.setClosable(false);
        profText.setEditable(false);
        profText.getStyleClass().add("console");
        profTab = new Tab("Profil", profText);
        profTab.setClosable(false);
        crashList.getStyleClass().add("crash-report");
        crashList.getItems().add(new fr.gxstudio.build.CrashAnalyzer.Item(
                "Aucune analyse. Quand un jeu lancé par F5 plante (sortie du programme, pile hors de sa zone, HALT interruptions coupées,"));
        crashList.getItems().add(new fr.gxstudio.build.CrashAnalyzer.Item(
                "retour en &0000), il s'arrête et l'analyse s'affiche ici. Jeu figé : Débogage > Analyser le plantage (Ctrl+F7)."));
        crashList.setCellFactory(lv -> new ListCell<>() {
            {
                setWrapText(true);                                    // les explications tiennent dans la largeur
                prefWidthProperty().bind(lv.widthProperty().subtract(24));
                setMaxWidth(Control.USE_PREF_SIZE);
            }
            @Override protected void updateItem(fr.gxstudio.build.CrashAnalyzer.Item it, boolean empty) {
                super.updateItem(it, empty);
                getStyleClass().removeAll("crash-h", "crash-title", "crash-src", "crash-tip");
                if (empty || it == null) { setText(null); setTooltip(null); return; }
                setText(it.text());
                if (it.style() != null) getStyleClass().add(it.text().startsWith("== ") ? "crash-title" : "crash-" + it.style());
                setTooltip(it.src() == null ? null : new Tooltip("Double-clic : ouvrir " + it.src().file() + " ligne " + it.src().line()));
            }
        });
        crashList.setOnMouseClicked(e -> {
            fr.gxstudio.build.CrashAnalyzer.Item it = crashList.getSelectionModel().getSelectedItem();
            if (e.getClickCount() == 2 && it != null && it.src() != null && project != null)
                openFile(project.dir.resolve(it.src().file()), it.src().line());
        });
        // copier : la selection (Ctrl+C, plusieurs lignes avec Maj / Ctrl ou Ctrl+A) ou tout le rapport
        crashList.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        MenuItem copySel = new MenuItem("Copier la sélection");
        copySel.setAccelerator(new javafx.scene.input.KeyCodeCombination(javafx.scene.input.KeyCode.C, javafx.scene.input.KeyCombination.SHORTCUT_DOWN));
        copySel.setOnAction(e -> copyCrash(true));
        MenuItem copyAll = new MenuItem("Copier tout le rapport");
        copyAll.setOnAction(e -> copyCrash(false));
        MenuItem selAll = new MenuItem("Tout sélectionner");
        selAll.setAccelerator(new javafx.scene.input.KeyCodeCombination(javafx.scene.input.KeyCode.A, javafx.scene.input.KeyCombination.SHORTCUT_DOWN));
        selAll.setOnAction(e -> crashList.getSelectionModel().selectAll());
        crashList.setContextMenu(new ContextMenu(copySel, copyAll, selAll));
        crashList.setOnKeyPressed(e -> {
            if (e.isShortcutDown() && e.getCode() == javafx.scene.input.KeyCode.C) { copyCrash(true); e.consume(); }
        });
        Button copyBtn = new Button("Copier le rapport");
        copyBtn.setFocusTraversable(false);
        copyBtn.setOnAction(e -> copyCrash(false));
        Label copyHint = new Label("ou sélectionner des lignes (Maj/Ctrl + clic, Ctrl+A) puis Ctrl+C ; clic droit pour le menu");
        copyHint.setStyle("-fx-opacity: 0.7;");
        HBox crashBar = new HBox(8, copyBtn, copyHint);
        crashBar.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        crashBar.setPadding(new javafx.geometry.Insets(2, 4, 2, 4));
        VBox crashBox = new VBox(crashBar, crashList);
        VBox.setVgrow(crashList, Priority.ALWAYS);
        crashTab = new Tab("Plantage", crashBox);
        crashTab.setClosable(false);
        assistant = new AssistantPane(assistantHost());
        assistantTab = new Tab("Assistant IA", assistant);
        assistantTab.setClosable(false);
        bottom.getTabs().addAll(tc, tp, searchTab, debugTab, profTab, crashTab, assistantTab);
        hits.getStyleClass().add("search-hit");
        hits.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(Hit h, boolean empty) {
                super.updateItem(h, empty);
                setText(empty || h == null ? null : project == null ? h.text() :
                        String.format("%-28s %5d : %s", project.dir.relativize(h.file()), h.line(), h.text().strip()));
            }
        });
        hits.setOnMouseClicked(e -> {
            Hit h = hits.getSelectionModel().getSelectedItem();
            if (e.getClickCount() == 2 && h != null) openAt(h);
        });

        tree.setShowRoot(true);
        tree.setCellFactory(tv -> new ProjectCell());
        tree.setOnMouseClicked(e -> {
            TreeItem<Path> it = tree.getSelectionModel().getSelectedItem();
            if (e.getClickCount() == 2 && it != null && it.getValue() != null && Files.isRegularFile(it.getValue())) openFile(it.getValue(), 0);
        });
        editors.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);
        editors.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { if (a instanceof AsmEditor e) e.hideAssist(); });

        center = new SplitPane(editors, bottom);
        center.setOrientation(Orientation.VERTICAL);
        center.setDividerPositions(0.74);
        SplitPane main = new SplitPane(tree, center);
        main.setDividerPositions(0.2);
        SplitPane.setResizableWithParent(tree, false);

        root = new BorderPane(main, new VBox(menuBar(), toolBar()), null, statusBar(), null);
        Scene scene = new Scene(root, Integer.getInteger("gx.largeur", 1280), Integer.getInteger("gx.hauteur", 820));
        scene.getStylesheets().add(StudioApp.class.getResource("/fr/gxstudio/studio.css").toExternalForm());
        st.setScene(scene);
        st.setTitle("GX Studio");
        st.setOnCloseRequest(e -> { if (!confirmDiscard()) e.consume(); else { assistant.stop(); stopEmulator(); } });
        st.show();
        st.focusedProperty().addListener((o, was, now) -> { if (now && project != null) Platform.runLater(this::syncFromDisk); });

        List<String> args = getParameters().getRaw();
        if (args.size() >= 3 && args.get(0).equals("--snapshot")) { snapshotMode(Paths.get(args.get(1)), Paths.get(args.get(2)), args.subList(3, args.size())); return; }
        if (!args.isEmpty() && Files.exists(Paths.get(args.get(0)).resolve(Project.FILE))) openProject(Paths.get(args.get(0)));
        else if (!settings.lastProject.isBlank() && Files.exists(Paths.get(settings.lastProject).resolve(Project.FILE))) openProject(Paths.get(settings.lastProject));
        else showWelcome();
    }

    // ================================================================ menus, barre d'outils
    private MenuBar menuBar() {
        Menu file = new Menu("Fichier");
        file.getItems().addAll(
                item("Nouveau projet…", "Shortcut+Shift+N", this::newProject),
                item("Ouvrir un projet…", "Shortcut+O", this::openProjectDialog),
                new SeparatorMenuItem(),
                item("Enregistrer", "Shortcut+S", this::saveCurrent),
                item("Tout enregistrer", "Shortcut+Shift+S", this::saveAll),
                new SeparatorMenuItem(),
                item("Quitter", "Shortcut+Q", () -> { if (confirmDiscard()) { stopEmulator(); Platform.exit(); } }));
        Menu proj = new Menu("Projet");
        proj.getItems().addAll(
                item("Nouveau fichier source…", null, this::newSource),
                item("Nouveau sprite…", null, this::newSprite),
                item("Nouveau son…", null, this::newSound),
                item("Importer une image PNG…", null, this::importImage),
                new SeparatorMenuItem(),
                item("Nouveau jeu de tuiles…", null, this::newTileset),
                item("Nouvelle carte…", null, this::newMap),
                item("Nouvelle animation…", null, this::newAnimation),
                item("Nouvelle scène (niveau)…", null, this::newScene),
                item("Nouvelle table de rasters…", null, this::newRaster),
                new SeparatorMenuItem(),
                item("Éditeur d'énigmes (jeu d'enquête)", "Shortcut+E", this::ouvrirEnigmes),
                new SeparatorMenuItem(),
                item("Propriétés du projet…", null, this::projectProperties),
                item("Mettre à jour la bibliothèque (lib/)", null, this::updateLib),
                item("Banques de la cartouche (CPCteleraNext)…", null, this::cartBanks),
                item("Ouvrir le dossier build/ (fichiers générés)", null, () -> openFile(project.build().resolve("gen.asm"), 0)));
        Menu build = new Menu("Construire");
        build.getItems().addAll(
                item("Compiler", "F7", () -> build(false)),
                item("Compiler et lancer", "F5", () -> build(true)),
                item("Arrêter l'émulateur", "Shift+F5", this::stopEmulator),
                item("Émulateur seul (sans projet)…", "Shortcut+F5", this::openFreeEmulator),
                new SeparatorMenuItem(),
                item("Envoyer vers la PicoGX (carte SD en USB)", "Shortcut+Shift+F5", this::sendToPicoGX),
                item("PicoGX : revenir au menu (retirer AutoFlash)", null, this::picoGXMenu),
                new SeparatorMenuItem(),
                item("Point d'arrêt sur la ligne", "F9", () -> { if (current() instanceof AsmEditor a) a.toggleBreakpointAtCaret(); }),
                item("Supprimer tous les points d'arrêt", null, this::clearBreakpoints));
        java.util.prefs.Preferences prefs = java.util.prefs.Preferences.userNodeForPackage(StudioApp.class);
        crashGuard.setSelected(prefs.getBoolean("crashGuard", true));
        crashGuard.setOnAction(e -> prefs.putBoolean("crashGuard", crashGuard.isSelected()));
        Menu debug = new Menu("Débogage");
        debug.getItems().addAll(
                item("Lancer avec le débogueur", null, () -> build(true)),
                item("Continuer", "F8", () -> debugPanel.cont()),
                item("Pause", "F6", () -> debugPanel.pause()),
                item("Pas à pas (entre dans les CALL)", "F11", () -> debugPanel.step()),
                item("Pas principal (passe les CALL)", "F10", () -> debugPanel.stepOver()),
                item("Sortir de la routine", "Shift+F11", () -> debugPanel.stepOut()),
                item("Mesurer les performances (profil 5 s)", "Ctrl+F6", () -> debugPanel.profile(5)),
                item("Analyser le plantage (ou le jeu figé)", "Ctrl+F7", () -> debugPanel.analyzeCrash()),
                crashGuard,
                new SeparatorMenuItem(),
                item("Point d'arrêt sur la ligne", null, () -> { if (current() instanceof AsmEditor a) a.toggleBreakpointAtCaret(); }),
                item("Ajouter la variable sous le curseur", "Shortcut+Shift+W", this::watchWordAtCaret),
                item("Afficher l'onglet Débogage", null, () -> bottom.getSelectionModel().select(debugTab)));
        Menu tools = new Menu("Outils");
        tools.getItems().addAll(item("Émulateur seul (sans projet)…", null, this::openFreeEmulator),
                item("Assistant IA", "Shortcut+Shift+A", this::showAssistant),
                new SeparatorMenuItem(),
                item("Réglages (rasm, SDCC, CPCteleraNext, émulateur)…", null, this::settingsDialog),
                item("Réglages de l'assistant IA…", null, this::aiSettingsDialog));
        Menu help = new Menu("Aide");
        help.getItems().addAll(item("Routines de la bibliothèque…", "F1", this::libraryHelp),
                item("Documentation de GX Studio (PDF)", null, () -> openDoc("GX_Studio_documentation.pdf")),
                item("Manuel de l'émulateur intégré (PDF)", null, () -> openDoc(fr.gxstudio.emu.EmuWindow.MANUAL)),
                item("Manuel de l'émulateur intégré (PDF, English)", null, () -> openDoc("Emulateur_integre_GXStudio_en.pdf")),
                item("Manuel : fonctionnement interne de l'émulateur (PDF)", null, () -> openDoc("Emulateur_fonctionnement_interne.pdf")),
                item("Fiche : plan mémoire et périphériques des CPC (PDF)", null, () -> openDoc("Fiche_plan_memoire_CPC.pdf")),
                item("Installation rapide (PDF)", null, () -> openDoc("Installation_rapide_GXStudio.pdf")),
                item("Fiche : assistant IA (PDF)", null, () -> openDoc("Assistant_IA_GXStudio.pdf")),
                item("Fiche : importer une musique d'Arkos Tracker (YM) (PDF)", null, () -> openDoc("Import_YM_Arkos_GXStudio.pdf")),
                item("Fiche : écran overscan et grands sprites (PDF)", null, () -> openDoc("Overscan_grands_sprites_GXStudio.pdf")),
                item("Tutoriel : mon premier jeu de plateau avec l'assistant IA (PDF)", null, () -> openDoc("Tutoriel_plateau_assistant_IA.pdf")),
                item("Manuel de référence de CPCteleraNext (navigateur)", null, this::cpctDoc),
                new SeparatorMenuItem(),
                item("À propos", null, this::about));
        Menu edit = new Menu("Édition");
        edit.getItems().addAll(
                item("Rechercher…", "Shortcut+F", () -> { if (current() instanceof AsmEditor a) a.showFind(false); }),
                item("Remplacer…", "Shortcut+H", () -> { if (current() instanceof AsmEditor a) a.showFind(true); }),
                item("Suivant", "F3", () -> { if (current() instanceof AsmEditor a) a.findNext(true); }),
                item("Précédent", "Shift+F3", () -> { if (current() instanceof AsmEditor a) a.findNext(false); }),
                new SeparatorMenuItem(),
                item("Rechercher dans le projet…", "Shortcut+Shift+F", this::searchProject),
                item("Aller à la définition", "F12", this::gotoDefinition),
                new SeparatorMenuItem(),
                item("Compléter le code", "Shortcut+Space", () -> { if (current() instanceof AsmEditor a) a.complete(); }),
                item("Aide / paramètres de la fonction", "Shortcut+Shift+Space", () -> { if (current() instanceof AsmEditor a) a.helpAtCaret(); }),
                item("Aller à la ligne…", "Shortcut+G", this::gotoLineDialog));
        return new MenuBar(file, edit, proj, build, debug, tools, help);
    }

    private MenuItem item(String text, String key, Runnable r) {
        MenuItem m = new MenuItem(text);
        if (key != null) m.setAccelerator(KeyCombination.keyCombination(key));
        boolean free = text.startsWith("Nouveau projet") || text.startsWith("Ouvrir un projet") || text.equals("Quitter")
                || text.startsWith("Réglages") || text.startsWith("À propos") || text.startsWith("Émulateur seul")
                || text.startsWith("Documentation") || text.startsWith("Manuel") || text.startsWith("Installation rapide")
                || text.startsWith("Fiche") || text.startsWith("Assistant IA") || text.startsWith("Tutoriel")
                || text.startsWith("Manuel de référence");
        m.setOnAction(e -> { if (free || project != null) r.run(); else alert("Ouvrez ou créez d'abord un projet."); });
        return m;
    }

    private ToolBar toolBar() {
        Button nb = new Button("Nouveau"), ob = new Button("Ouvrir"), sb = new Button("Enregistrer"),
               bb = new Button("⚙ Compiler (F7)"), rb = new Button("▶ Lancer (F5)");
        nb.setOnAction(e -> newProject());
        ob.setOnAction(e -> openProjectDialog());
        sb.setOnAction(e -> saveAll());
        bb.setOnAction(e -> { if (project != null) build(false); });
        rb.setOnAction(e -> { if (project != null) build(true); });
        rb.setStyle("-fx-font-weight: bold;");
        HBox targets = new HBox(8, new Label("Cible :"));
        for (Target t : Target.values()) {
            RadioButton r = new RadioButton(t == Target.CPC ? "CPC" : t == Target.CPC_PLUS ? "CPC+" : "GX4000");
            r.setUserData(t);
            r.setToggleGroup(targetGroup);
            r.setTooltip(new Tooltip(t.label + (t.plus ? " : cartouche, sprites matériels, DMA" : " : disquette, sprites logiciels")
                    + (t.keyboard ? "" : " (pas de clavier : manettes seulement)")));
            targets.getChildren().add(r);
        }
        targets.setAlignment(Pos.CENTER_LEFT);
        targets.getStyleClass().add("target-box");
        targetGroup.selectedToggleProperty().addListener((o, a, b) -> { if (!updatingUi && b != null) changeTarget((Target) b.getUserData(), a); });
        ramBox.setOnAction(e -> {
            if (updatingUi || project == null || ramBox.getValue() == null) return;
            project.ramKb = ramBox.getValue();
            saveProjectFile();
        });
        modeBox.setOnAction(e -> {
            if (updatingUi || project == null || modeBox.getValue() == null) return;
            project.screenMode = modeBox.getValue();
            saveProjectFile();
            editors.getTabs().forEach(t -> ((EditorTab) t).refresh());
        });
        return new ToolBar(nb, ob, sb, new Separator(), bb, rb, new Separator(), targets,
                new Label("RAM :"), ramBox, new Label("Ko"), new Separator(), new Label("Mode écran :"), modeBox);
    }

    private HBox statusBar() {
        HBox h = new HBox(status);
        h.setPadding(new Insets(3, 8, 3, 8));
        return h;
    }

    // ================================================================ projet
    private void showWelcome() {
        Label t = new Label("GX Studio");
        t.setStyle("-fx-font-size: 30px; -fx-font-weight: bold;");
        Label s = new Label("Atelier de création de jeux pour Amstrad CPC, CPC+ et GX4000\n(assembleur rasm, émulateur Caprice32)");
        s.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        Button n = new Button("Nouveau projet…"), o = new Button("Ouvrir un projet…");
        n.setOnAction(e -> newProject());
        o.setOnAction(e -> openProjectDialog());
        VBox v = new VBox(16, t, s, new HBox(10, n, o));
        ((HBox) v.getChildren().get(2)).setAlignment(Pos.CENTER);
        v.setAlignment(Pos.CENTER);
        Tab w = new Tab("Bienvenue", v);
        editors.getTabs().setAll(w);
    }

    private void newProject() {
        if (!confirmDiscard()) return;
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle("Nouveau projet");
        d.initOwner(stage);
        TextField name = new TextField("MonJeu");
        TextField dir = new TextField(Settings.defaultProjectsDir().toString());
        Button browse = new Button("…");
        browse.setOnAction(e -> {
            DirectoryChooser dc = new DirectoryChooser();
            File f = dc.showDialog(d.getOwner());
            if (f != null) dir.setText(f.getPath());
        });
        ToggleGroup tg = new ToggleGroup();
        HBox tbox = new HBox(10);
        ComboBox<Integer> ram = new ComboBox<>(), mode = new ComboBox<>(FXCollections.observableArrayList(0, 1));
        for (Target t : Target.values()) {
            RadioButton r = new RadioButton(t.label);
            r.setUserData(t);
            r.setToggleGroup(tg);
            tbox.getChildren().add(r);
        }
        tg.selectedToggleProperty().addListener((o, a, b) -> {
            Target t = (Target) b.getUserData();
            ram.setItems(FXCollections.observableArrayList(Arrays.stream(t.ramChoices()).boxed().toList()));
            ram.setValue(t.ramChoices()[0]);
            mode.setValue(t.plus ? 1 : 0);
        });
        tg.selectToggle(tg.getToggles().get(2));
        ToggleGroup lg = new ToggleGroup();
        RadioButton lAsm = new RadioButton("Assembleur Z80"), lC = new RadioButton("C (SDCC) + assembleur"),
                lCpct = new RadioButton("C avec CPCteleraNext");
        lAsm.setToggleGroup(lg); lC.setToggleGroup(lg); lCpct.setToggleGroup(lg); lAsm.setSelected(true);
        lCpct.setTooltip(new Tooltip("Moteur CPCteleraNext (Arnaud Bouche, d'après CPCtelera) : SDCC 4.6, sa bibliothèque,\n"
                + "son Makefile ; cartouche .cpr (CPC+ / GX4000) ou disquette .dsk (CPC)"));
        if (snapNewName != null) {                                                         // captures (documentation)
            if (snapNewName.endsWith("#0")) { snapNewName = snapNewName.substring(0, snapNewName.length() - 2); mode.setValue(0); }
            name.setText(snapNewName); lC.setSelected(true); snapNewName = null;
        }   // captures (documentation)
        ComboBox<String> model = new ComboBox<>();
        model.getItems().add("Projet de départ (un vaisseau, un ennemi)");
        for (String[] gm : ProjectFactory.GAMES) model.getItems().add("Modèle de jeu : " + gm[1]);
        model.getSelectionModel().select(0);
        if (snapGame >= 0) { model.getSelectionModel().select(snapGame + 1); snapGame = -1; }   // captures (documentation)
        Label modelNote = new Label();
        modelNote.setWrapText(true);
        modelNote.setMaxWidth(520);
        model.setOnAction(e -> {
            int i = model.getSelectionModel().getSelectedIndex();
            boolean game = i > 0;
            if (game) {
                lC.setSelected(true);
                if (!((Target) tg.getSelectedToggle().getUserData()).plus) tg.selectToggle(tg.getToggles().get(2));
                mode.setValue(0);
            }
            lAsm.setDisable(game);
            mode.setDisable(game);
            for (Toggle tt : tg.getToggles()) ((RadioButton) tt).setDisable(game && !((Target) tt.getUserData()).plus);
            boolean enq = game && ProjectFactory.GAMES.get(i - 1)[2].equals("aventure");
            modelNote.setText(!game ? "" : enq
                    ? "Jeu d'enquête sans programmation : les salles sont des images (assets/salles), le plan un fichier "
                    + "texte, l'enquête se fait dans l'éditeur d'énigmes (assets/enigmes/enquete.txt). Le moteur (lib/aventure) "
                    + "est fourni par le studio. Exemple jouable de 3 salles. CPC+ / GX4000, mode 0, 64 Ko."
                    : "Jeu de départ en C avec l'API des modèles (lib/gdk) et un niveau à modifier dans "
                    + "l'éditeur de scène (Scènes > " + (i == 4 ? "plateau1" : i == 5 ? "salle1" : "niveau1") + ".scn). CPC+ / GX4000, mode 0.");
        });
        if (model.getSelectionModel().getSelectedIndex() > 0) model.getOnAction().handle(null);   // (captures : la note du modele choisi)
        Path cpctFound = settings.cpctPath();
        lg.selectedToggleProperty().addListener((o, a, b) -> {
            boolean cp = b == lCpct;
            if (cp) model.getSelectionModel().select(0);
            model.setDisable(cp);
            mode.setDisable(cp || model.getSelectionModel().getSelectedIndex() > 0);
            if (!cp) { model.getOnAction().handle(null); return; }
            for (Toggle tt : tg.getToggles()) ((RadioButton) tt).setDisable(false);
            modelNote.setText(cpctFound == null
                    ? "CPCteleraNext introuvable : indiquez son dossier dans Outils > Réglages (ou la variable CPCT_PATH) avant de créer le projet."
                    : "Projet créé par cpct_mkproject de CPCteleraNext (" + cpctFound + ") : CPC+ / GX4000 = cartouche .cpr (banques), "
                    + "CPC = disquette .dsk. Compilation par make ; écran de présentation de GX Studio en C (src/gxstudio/)."
                    + (Settings.isCpctBuilt(cpctFound) ? "" : "\nATTENTION : CPCteleraNext n'est pas encore compilé (lancer son setup.sh)."));
        });
        if (snapCpct) { snapCpct = false; name.setText("MonJeuCPCT"); lCpct.setSelected(true); }   // captures (documentation)
        Label note = new Label("CPC : disquette .dsk, sprites logiciels en mode 0, son par interruption.\n"
                + "CPC+ / GX4000 : cartouche .cpr, sprites matériels, rasters, son DMA (GX4000 : 64 Ko, pas de clavier).");
        GridPane g = new GridPane();
        g.setHgap(8); g.setVgap(10); g.setPadding(new Insets(14));
        g.addRow(0, new Label("Nom du jeu :"), name);
        g.addRow(1, new Label("Dossier parent :"), new HBox(4, dir, browse));
        g.addRow(2, new Label("Machine :"), tbox);
        g.addRow(3, new Label("Mémoire (Ko) :"), ram);
        g.addRow(4, new Label("Mode écran :"), mode);
        g.addRow(5, new Label("Langage :"), new HBox(10, lAsm, lC, lCpct));
        g.addRow(6, new Label("Modèle :"), model);
        g.add(modelNote, 1, 7);
        g.add(note, 0, 8, 2, 1);
        HBox.setHgrow(dir, Priority.ALWAYS);
        dir.setPrefColumnCount(30);
        d.getDialogPane().setContent(g);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (d.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
        String n = name.getText().trim().isEmpty() ? "MonJeu" : name.getText().trim();
        Path pdir = Paths.get(dir.getText()).resolve(n.replaceAll("[^A-Za-z0-9_-]", "_"));
        if (lCpct.isSelected()) { newCpctProject(pdir, n, (Target) tg.getSelectedToggle().getUserData(), ram.getValue()); return; }
        try {
            Target t = (Target) tg.getSelectedToggle().getUserData();
            int mi = model.getSelectionModel().getSelectedIndex();
            String game = mi > 0 ? ProjectFactory.GAMES.get(mi - 1)[0] : null;
            ProjectFactory.create(pdir, n, t, ram.getValue(), mode.getValue(), settings.templatesDir(), lC.isSelected(), game);
            openProject(pdir);
            log("Projet créé : " + pdir);
        } catch (Exception ex) {
            error("Création impossible", ex);
        }
    }

    /** Projet > Editeur d'enigmes (0.12.0) : assets/enigmes/enquete.txt d'un jeu d'enquete / aventure isometrique */
    private void ouvrirEnigmes() {
        if (project == null) return;
        Path f = project.dir.resolve("assets/enigmes/enquete.txt");
        if (!Files.isRegularFile(f)) {
            alert("Ce projet n'est pas un jeu d'enquête : pas de assets/enigmes/enquete.txt.\n"
                    + "Fichier > Nouveau projet, modèle « Enquête / aventure isométrique », crée un jeu de départ avec son moteur.");
            return;
        }
        openFile(f, 0);
    }

    /** Projet CPCteleraNext (0.11.0) : cpct_mkproject tourne quelques secondes, hors de l'interface. */
    private void newCpctProject(Path pdir, String n, Target t, int ramKb) {
        console.clear();
        bottom.getSelectionModel().select(0);
        status.setText("Création du projet CPCteleraNext…");
        log("== Nouveau projet CPCteleraNext : " + pdir);
        Path cpct = settings.cpctPath();
        Task<Project> task = new Task<>() {
            @Override protected Project call() throws Exception {
                return ProjectFactory.createCpct(pdir, n, t, ramKb, settings.templatesDir(), cpct, s -> Platform.runLater(() -> log(s)));
            }
        };
        task.setOnSucceeded(e -> {
            openProject(pdir);
            log("Projet créé : " + pdir + "  (F5 : compiler par make et lancer)");
        });
        task.setOnFailed(e -> { status.setText("Création impossible"); error("Création impossible", task.getException()); });
        Thread th = new Thread(task, "cpct_mkproject");
        th.setDaemon(true);
        th.start();
    }

    /** Projet > Banques de la cartouche : editeur de cfg/cartridge.mk (projets CPCteleraNext en cartouche). */
    private void cartBanks() {
        if (!project.isCpct() || !Files.isRegularFile(project.dir.resolve("cfg/cartridge.mk"))) {
            alert("Les banques se règlent dans les projets CPCteleraNext en cartouche (CPC+ / GX4000) : cfg/cartridge.mk.\n"
                    + "Les projets GX Studio placent leurs pages eux-mêmes (bank dans main.asm).");
            return;
        }
        saveAll();
        if (CartBanksDialog.show(stage, project)) {
            syncFromDisk();
            log("cfg/cartridge.mk mis à jour (F7 pour recompiler)");
        }
    }

    /** Aide > Manuel de reference de CPCteleraNext : docs/ du depot, sinon le site de CPCtelera. */
    private void cpctDoc() {
        Path c = settings.cpctPath();
        String url = "https://lronaldo.github.io/cpctelera/files/readme-txt.html";
        if (c != null) for (Path d : List.of(c.resolve("docs/index.html"), c.resolve("../docs/index.html")))
            if (Files.isRegularFile(d)) { url = d.toAbsolutePath().normalize().toUri().toString(); break; }
        getHostServices().showDocument(url);
        log("Manuel de CPCteleraNext : " + url);
    }

    private void openProjectDialog() {
        if (!confirmDiscard()) return;
        DirectoryChooser dc = new DirectoryChooser();
        dc.setTitle("Dossier du projet (contenant " + Project.FILE + ")");
        File f = dc.showDialog(stage);
        if (f == null) return;
        if (!Files.exists(f.toPath().resolve(Project.FILE))) { alert("Ce dossier ne contient pas de " + Project.FILE); return; }
        openProject(f.toPath());
    }

    private void openProject(Path dir) {
        try {
            project = Project.load(dir);
            settings.lastProject = dir.toAbsolutePath().toString();
            settings.save();
            loadBreakpoints();
            loadWatches();
            editors.getTabs().clear();
            refreshTree();
            updateToolbar();
            stage.setTitle("GX Studio - " + project.name + " (" + project.target.label + (project.isCpct() ? ", CPCteleraNext" : "") + ")");
            Path main = dir.resolve(project.mainFile);
            if (Files.exists(main)) openFile(main, 0);
            status.setText("Projet " + project.name + " : " + dir);
            if (ProjectFactory.oldDmaLib(project)) Platform.runLater(this::offerDmaFix);
            if (project.isCpct() && settings.cpctPath() == null)
                log("ATTENTION : projet CPCteleraNext, mais CPCteleraNext est introuvable : Outils > Réglages, champ « CPCteleraNext »");
        } catch (Exception e) {
            error("Ouverture impossible", e);
        }
    }

    private void updateToolbar() {
        updatingUi = true;
        for (Toggle t : targetGroup.getToggles()) if (t.getUserData() == project.target) targetGroup.selectToggle(t);
        ramBox.setItems(FXCollections.observableArrayList(Arrays.stream(project.target.ramChoices()).boxed().toList()));
        ramBox.setValue(project.ramKb);
        ramBox.setDisable(project.target.ramChoices().length == 1);
        modeBox.setValue(project.screenMode);
        updatingUi = false;
    }

    private void changeTarget(Target t, Toggle previous) {
        if (project == null || t == project.target) return;
        boolean family = t.plus != project.target.plus;
        if (family && project.isCpct()) {        // CPCteleraNext : cartouche et disquette sont deux modeles de cpct_mkproject
            alert("Ce projet CPCteleraNext est une " + (project.target.plus ? "cartouche (CPC+ / GX4000)" : "disquette (CPC)")
                    + " : son Makefile et son démarrage en dépendent.\nPour l'autre famille, créez un nouveau projet CPCteleraNext "
                    + "et recopiez-y votre code (src/).");
            updatingUi = true; targetGroup.selectToggle(previous); updatingUi = false;
            return;
        }
        if (family) {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION,
                    "Passer de " + project.target.label + " à " + t.label + " change de bibliothèque :\n"
                    + (t.plus ? "sprites matériels, rasters et son DMA (cartouche)." : "sprites logiciels et son par interruption (disquette).")
                    + "\n\nLa bibliothèque correspondante sera ajoutée dans lib/, mais votre code (src/) "
                    + "doit être adapté : le plus simple est de partir d'un nouveau projet pour cette cible.\n\nContinuer ?",
                    ButtonType.OK, ButtonType.CANCEL);
            a.initOwner(stage);
            if (a.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
                updatingUi = true; targetGroup.selectToggle(previous); updatingUi = false;
                return;
            }
        }
        project.target = t;
        project.fixRam();
        if (family) {
            project.screenMode = t.plus ? 1 : 0;
            try { ProjectFactory.updateLib(project, settings.templatesDir()); } catch (Exception e) { error("Bibliothèque", e); }
        }
        saveProjectFile();
        updateToolbar();
        refreshTree();
        editors.getTabs().forEach(x -> ((EditorTab) x).refresh());
        stage.setTitle("GX Studio - " + project.name + " (" + project.target.label + ")");
        log("Cible : " + t.label + ", " + project.ramKb + " Ko" + (t.keyboard ? "" : " (manettes seulement)"));
    }

    private void saveProjectFile() {
        try { project.save(); } catch (Exception e) { error("Enregistrement du projet", e); }
    }

    private void projectProperties() {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle("Propriétés du projet");
        d.initOwner(stage);
        TextField name = new TextField(project.name), main = new TextField(project.mainFile), defs = new TextField(project.defines);
        GridPane g = new GridPane();
        g.setHgap(8); g.setVgap(10); g.setPadding(new Insets(14));
        g.addRow(0, new Label("Nom :"), name);
        g.addRow(1, new Label("Fichier principal :"), main);
        g.addRow(2, new Label("Définitions rasm (-D) :"), defs);
        g.add(new Label("Exemple : GOD_MODE=1, START_WAVE=4 (séparées par des virgules)"), 1, 3);
        d.getDialogPane().setContent(g);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (d.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
        project.name = name.getText().trim();
        project.mainFile = main.getText().trim();
        project.defines = defs.getText().trim();
        saveProjectFile();
        refreshTree();
    }

    /** onglet Plantage : copie la selection (ou tout si rien n'est selectionne / all) dans le presse-papiers */
    private void copyCrash(boolean selection) {
        List<fr.gxstudio.build.CrashAnalyzer.Item> items = selection && !crashList.getSelectionModel().getSelectedItems().isEmpty()
                ? List.copyOf(crashList.getSelectionModel().getSelectedItems()) : List.copyOf(crashList.getItems());
        StringBuilder sb = new StringBuilder();
        for (fr.gxstudio.build.CrashAnalyzer.Item it : items) sb.append(it.text()).append('\n');
        javafx.scene.input.ClipboardContent cc = new javafx.scene.input.ClipboardContent();
        cc.putString(sb.toString());
        javafx.scene.input.Clipboard.getSystemClipboard().setContent(cc);
        status.setText(items.size() + " ligne(s) du rapport copiée(s) dans le presse-papiers");
    }

    // ---------------------------------------------------------------- PicoGX (0.9.0)
    // La PicoGX de Rodrik, branchee en USB, montre sa carte microSD comme un disque. Son mode developpeur
    // (PicoGX.cfg, [Special] AutoFlash=Dev/jeu.cpr) flashe et lance ce jeu a chaque mise sous tension.

    private void sendToPicoGX() {
        if (project == null) return;
        if (!project.target.plus) {
            info("PicoGX", "La PicoGX est une cartouche : elle ne sert qu'aux cibles CPC+ et GX4000 (fichier .cpr).");
            return;
        }
        build(false, () -> {
            Path card = chooseCard();
            if (card == null) return;
            Path cpr = project.output();
            bottom.getSelectionModel().select(0);
            status.setText("Envoi vers la PicoGX…");
            Task<String> t = new Task<>() {
                boolean ejected;
                @Override protected String call() throws Exception {
                    java.util.function.Consumer<String> lg = m -> Platform.runLater(() -> console.appendText(m + "\n"));
                    String entry = fr.gxstudio.build.PicoGX.send(card, cpr, lg);
                    ejected = fr.gxstudio.build.PicoGX.eject(card, lg);
                    return entry + (ejected ? "" : "!");
                }
            };
            t.setOnSucceeded(e -> {
                String r = t.getValue();
                boolean ej = !r.endsWith("!");
                String entry = ej ? r : r.substring(0, r.length() - 1);
                status.setText("PicoGX prête : " + entry);
                console.appendText("== PicoGX : " + entry + (ej ? " - carte éjectée" : " - éjectez la carte avant de débrancher") + "\n");
                info("PicoGX prête", (ej ? "La carte SD est éjectée.\n\n" : "Éjectez la carte SD depuis le gestionnaire de fichiers (le studio n'a pas pu le faire).\n\n")
                        + "1. Débranchez le câble USB de la PicoGX.\n"
                        + "2. Allumez la console : la PicoGX flashe " + entry + " et le lance, sans menu.\n\n"
                        + "Le jeu sera relancé à chaque mise sous tension. Pour retrouver le menu de la PicoGX : "
                        + "Construire > PicoGX : revenir au menu.");
            });
            t.setOnFailed(e -> { status.setText("Envoi vers la PicoGX impossible"); error("PicoGX", t.getException()); });
            new Thread(t, "picogx").start();
        });
    }

    /** retire AutoFlash : a la prochaine mise sous tension, la PicoGX rouvre son menu */
    private void picoGXMenu() {
        Path card = chooseCard();
        if (card == null) return;
        try {
            java.util.function.Consumer<String> lg = m -> console.appendText(m + "\n");
            fr.gxstudio.build.PicoGX.setAutoFlash(card, null, lg);
            boolean ej = fr.gxstudio.build.PicoGX.eject(card, lg);
            info("PicoGX", "AutoFlash est retiré : la PicoGX rouvrira son menu à la prochaine mise sous tension.\n\n"
                    + (ej ? "La carte est éjectée, vous pouvez débrancher le câble USB." : "Éjectez la carte avant de débrancher le câble USB."));
        } catch (Exception e) { error("PicoGX", e); }
    }

    /** carte SD de la PicoGX : celle trouvee, celle choisie la derniere fois, ou un dossier choisi a la main */
    private boolean snapCpct;               // captures : boite Nouveau projet en CPCteleraNext

    private Path chooseCard() {
        java.util.prefs.Preferences pr = java.util.prefs.Preferences.userNodeForPackage(StudioApp.class);
        List<Path> cards = fr.gxstudio.build.PicoGX.findCards();
        String last = pr.get("picogxCard", null);
        if (last != null) {
            Path lp = Paths.get(last);
            if (Files.isDirectory(lp) && !cards.contains(lp) && fr.gxstudio.build.PicoGX.looksLikeCard(lp)) cards.add(0, lp);
        }
        Path card;
        if (cards.size() == 1) card = cards.get(0);
        else if (cards.size() > 1) {
            ChoiceDialog<Path> d = new ChoiceDialog<>(cards.get(0), cards);
            d.initOwner(stage);
            d.setTitle("PicoGX");
            d.setHeaderText("Plusieurs cartes de PicoGX sont branchées : laquelle ?");
            card = d.showAndWait().orElse(null);
        } else {
            Alert a = new Alert(Alert.AlertType.INFORMATION, "", new ButtonType("Choisir le dossier…", ButtonBar.ButtonData.OK_DONE), ButtonType.CANCEL);
            a.initOwner(stage);
            a.setTitle("PicoGX");
            a.setHeaderText("Carte SD de la PicoGX introuvable");
            a.setContentText("Branchez la PicoGX au PC avec son câble USB-C (elle peut rester dans la console éteinte) : "
                    + "sa carte microSD apparaît comme un disque. Le studio la reconnaît au fichier PicoGX.cfg ou au dossier saves/.\n\n"
                    + "Sinon, choisissez la racine de la carte à la main.");
            a.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
            if (a.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.CANCEL) return null;
            javafx.stage.DirectoryChooser dc = new javafx.stage.DirectoryChooser();
            dc.setTitle("Racine de la carte SD de la PicoGX");
            java.io.File f = dc.showDialog(stage);
            card = f == null ? null : f.toPath();
        }
        if (card != null) pr.put("picogxCard", card.toString());
        return card;
    }

    /** 0.8.6 : projet CPC+ avec l'ancien lib/plus/dma.asm (jeu qui peut se figer apres un son) */
    private void offerDmaFix() {
        ButtonType fix = new ButtonType("Corriger dma.asm", ButtonBar.ButtonData.YES);
        ButtonType later = new ButtonType("Plus tard", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert a = new Alert(Alert.AlertType.WARNING, "", fix, later);
        a.initOwner(stage);
        a.setTitle("Bibliothèque son (DMA)");
        a.setHeaderText("Ce projet utilise l'ancienne bibliothèque son lib/plus/dma.asm");
        a.setContentText("Avant la 0.8.6, un son terminé pouvait être relancé par erreur quand un autre son démarrait : "
                + "le canal DMA lisait alors la RAM comme des instructions et le jeu pouvait se figer "
                + "(interruption DMA sans fin), sur la vraie console comme dans l'émulateur.\n\n"
                + "« Corriger dma.asm » remplace seulement ce fichier par la version corrigée du studio "
                + "(le reste de lib/ n'est pas touché). Recompilez ensuite (F7).");
        a.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        if (a.showAndWait().orElse(later) == fix) {
            try {
                ProjectFactory.fixDmaLib(project, settings.templatesDir());
                log("lib/plus/dma.asm remplacé par la version 0.8.6 (sons DMA sans blocage). Recompiler (F7).");
                refreshTree();
            } catch (Exception e) { error("Bibliothèque", e); }
        }
    }

    private void updateLib() {
        if (project.isCpct()) {
            try {
                ProjectFactory.updateCpctLib(project, settings.templatesDir());
                log("Écran de présentation (src/gxstudio/) mis à jour depuis " + settings.templatesDir()
                        + " ; la bibliothèque CPCteleraNext elle-même se met à jour dans son dépôt (git pull, setup.sh)");
                refreshTree();
            } catch (Exception e) { error("Bibliothèque", e); }
            return;
        }
        try {
            ProjectFactory.updateLib(project, settings.templatesDir());
            log("Bibliothèque mise à jour depuis " + settings.templatesDir());
            refreshTree();
        } catch (Exception e) { error("Bibliothèque", e); }
    }

    // ================================================================ arbre du projet
    private void refreshTree() {
        TreeItem<Path> r = new TreeItem<>(project.dir);
        r.setExpanded(true);
        if (project.isCpct()) {                       // projet CPCteleraNext : ses dossiers a lui
            r.getChildren().add(folder("Code (src)", project.dir.resolve("src"), ".c", ".h", ".s", ".asm"));
            r.getChildren().add(folder("Configuration (cfg)", project.dir.resolve("cfg"), ".mk"));
            if (Files.isDirectory(project.dir.resolve("cart"))) {
                TreeItem<Path> cart = folder("Démarrage de la cartouche (cart)", project.dir.resolve("cart"), ".s");
                cart.setExpanded(false);
                r.getChildren().add(cart);
            }
            r.getChildren().add(folder("Ressources (resources)", project.dir.resolve("resources"), ".png", ".aks", ".tmx", ".txt"));
            if (Files.isDirectory(project.dir.resolve("music"))) r.getChildren().add(folder("Musiques (music)", project.dir.resolve("music"), ".aks"));
            if (Files.isDirectory(project.dir.resolve("dsk"))) r.getChildren().add(folder("Fichiers ajoutés à la disquette (dsk)", project.dir.resolve("dsk"), ""));
            TreeItem<Path> mk = new TreeItem<>(project.dir.resolve("Makefile"));
            r.getChildren().add(mk);
            tree.setRoot(r);
            return;
        }
        // les autres dossiers de assets/ (0.11.4) : ressources propres au jeu, converties par
        // sa commande « avant_compilation » (ex. assets/salles : images des salles et plan)
        try (Stream<Path> ds = Files.list(project.dir.resolve("assets"))) {
            for (Path d : ds.filter(Files::isDirectory).sorted().toList())
                if (!Set.of("sprites", "sons", "palettes", "images", "tuiles", "cartes", "animations", "scenes", "rasters")
                        .contains(d.getFileName().toString()))
                    r.getChildren().add(folder(switch (d.getFileName().toString()) {
                        case "enigmes" -> "Énigmes (l'enquête : éditeur d'énigmes)";
                        case "salles" -> "Salles (images et plan salles.txt)";
                        case "overscan" -> "Images overscan (192 x 272, mode 0)";
                        case "grands_sprites" -> "Grands sprites (combattants : un dossier par personnage)";
                        default -> "Ressources du jeu : " + d.getFileName();
                    }, d, ".png", ".txt"));
        } catch (Exception ignored) { }
        r.getChildren().add(folder("Code (src)", project.dir.resolve("src"), ".asm", ".inc", ".c", ".h"));
        r.getChildren().add(folder("Sprites", project.assets("sprites"), ".spr"));
        r.getChildren().add(folder("Sons", project.assets("sons"), ".snd"));
        r.getChildren().add(folder("Palettes", project.assets("palettes"), ".pal"));
        r.getChildren().add(folder("Images", project.assets("images"), ".png"));
        r.getChildren().add(folder("Décors : tuiles", project.assets("tuiles"), ".til"));
        r.getChildren().add(folder("Décors : cartes", project.assets("cartes"), ".map"));
        r.getChildren().add(folder("Animations", project.assets("animations"), ".ani"));
        r.getChildren().add(folder("Scènes (niveaux)", project.assets("scenes"), ".scn", ".txt"));
        r.getChildren().add(folder("Rasters" + (project.target.plus ? "" : " (CPC+/GX)"), project.assets("rasters"), ".ras"));
        TreeItem<Path> lib = folder("Bibliothèque (lib)", project.dir.resolve("lib"), ".asm", ".inc", ".c", ".h");
        lib.setExpanded(false);
        r.getChildren().add(lib);
        tree.setRoot(r);
    }

    private final Map<Path, String> labels = new HashMap<>();

    private TreeItem<Path> folder(String label, Path dir, String... ext) {
        labels.put(dir, label);
        TreeItem<Path> it = new TreeItem<>(dir);
        it.setExpanded(true);
        if (Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.walk(dir)) {
                for (Path f : s.filter(Files::isRegularFile).filter(f -> !dir.relativize(f).toString().replace('\\', '/').startsWith("repere/")).sorted().toList())
                    if (Arrays.stream(ext).anyMatch(x -> f.toString().toLowerCase(Locale.ROOT).endsWith(x))) it.getChildren().add(new TreeItem<>(f));
            } catch (Exception ignored) { }
        }
        return it;
    }

    private class ProjectCell extends TreeCell<Path> {
        @Override protected void updateItem(Path p, boolean empty) {
            super.updateItem(p, empty);
            setContextMenu(null);
            setGraphic(null);
            if (empty || p == null) { setText(null); return; }
            if (project != null && p.equals(project.dir)) setText(project.name + "  [" + project.target.label + ", "
                    + (project.isCpct() ? "CPCteleraNext" : project.ramKb + " Ko") + "]");
            else if (labels.containsKey(p)) {
                setText(labels.get(p));
                ContextMenu cm = new ContextMenu();
                String l = labels.get(p);
                if (l.startsWith("Code")) cm.getItems().add(menu("Nouveau fichier source…", StudioApp.this::newSource));
                if (l.startsWith("Configuration") && project.isCpct() && project.target.plus)
                    cm.getItems().add(menu("Banques de la cartouche…", StudioApp.this::cartBanks));
                if (l.startsWith("Sprites")) cm.getItems().add(menu("Nouveau sprite…", StudioApp.this::newSprite));
                if (l.startsWith("Sons")) cm.getItems().add(menu("Nouveau son…", StudioApp.this::newSound));
                if (l.startsWith("Images")) cm.getItems().add(menu("Importer une image PNG…", StudioApp.this::importImage));
                if (l.startsWith("Décors : tuiles")) cm.getItems().add(menu("Nouveau jeu de tuiles…", StudioApp.this::newTileset));
                if (l.startsWith("Décors : cartes")) cm.getItems().add(menu("Nouvelle carte…", StudioApp.this::newMap));
                if (l.startsWith("Animations")) cm.getItems().add(menu("Nouvelle animation…", StudioApp.this::newAnimation));
                if (l.startsWith("Scènes")) cm.getItems().add(menu("Nouvelle scène…", StudioApp.this::newScene));
                if (l.startsWith("Rasters")) cm.getItems().add(menu("Nouvelle table de rasters…", StudioApp.this::newRaster));
                setContextMenu(cm.getItems().isEmpty() ? null : cm);
            } else {
                Path rel = getTreeItem().getParent() != null && getTreeItem().getParent().getValue() != null ? getTreeItem().getParent().getValue().relativize(p) : p.getFileName();
                setText(rel.toString());
                if (p.toString().endsWith(".spr")) {
                    try {
                        Sprite s = Sprite.load(p);
                        Palette pal = sprPalette();
                        Image im = SwingFXUtils.toFXImage(SpriteEditor.thumbnail(s, pal, project.target), null);
                        ImageView iv = new ImageView(im);
                        iv.setFitHeight(16); iv.setPreserveRatio(true); iv.setSmooth(false);
                        setGraphic(iv);
                    } catch (Exception ignored) { }
                }
                ContextMenu cm = new ContextMenu(menu("Ouvrir", () -> openFile(p, 0)), menu("Renommer…", () -> rename(p)), menu("Supprimer", () -> delete(p)));
                if (p.toString().endsWith(".spr")) cm.getItems().add(1, menu("Dupliquer", () -> duplicate(p)));
                setContextMenu(cm);
            }
        }
    }

    private static MenuItem menu(String t, Runnable r) { MenuItem m = new MenuItem(t); m.setOnAction(e -> r.run()); return m; }

    // ================================================================ fichiers et editeurs
    private EditorTab current() { return (EditorTab) (editors.getSelectionModel().getSelectedItem() instanceof EditorTab e ? e : null); }

    public void openFile(Path f, int line) {
        f = f.toAbsolutePath().normalize();
        for (Tab t : editors.getTabs())
            if (t instanceof EditorTab e && e.file.toAbsolutePath().normalize().equals(f)) {
                editors.getSelectionModel().select(t);
                if (line > 0 && e instanceof AsmEditor a) a.gotoLine(line);
                if (line > 0 && e instanceof EnigmesEditor en) en.allerALaLigne(line);
                return;
            }
        try {
            String n = f.getFileName().toString().toLowerCase(Locale.ROOT);
            EditorTab tab;
            if (n.endsWith(".spr")) tab = new SpriteEditor(f, () -> project, this::sprPalette);
            else if (n.endsWith(".pal")) tab = new PaletteEditor(f, () -> project, this::palettesChanged);
            else if (n.endsWith(".snd")) tab = new MusicEditor(f);
            else if (n.equals("enquete.txt") && f.getParent() != null && f.getParent().getFileName().toString().equals("enigmes"))
                tab = new EnigmesEditor(f, () -> project, this::sprPalette);       // editeur d'enigmes (0.12.0)
            else if (n.endsWith(".png")) tab = new ImageEditor(f, () -> project, this::screenPalette, settings);
            else if (n.endsWith(".til")) tab = new TilesetEditor(f, () -> project, this::screenPalette, this::tilesetEdited);
            else if (n.endsWith(".map")) tab = new MapEditor(f, () -> project, this::screenPalette, this::liveTileset, this::tilesetNames, this::tilesetImported);
            else if (n.endsWith(".ani")) tab = new AnimEditor(f, () -> project, this::sprPalette, this::projectSprites);
            else if (n.endsWith(".scn")) tab = new SceneEditor(f, () -> project, this::screenPalette, this::sprPalette, this::liveTileset, this::projectSprites, () -> build(true));
            else if (n.endsWith(".ras")) tab = new RasterEditor(f, () -> project, this::screenPalette);
            else {
                String rel = relKey(f);
                Path ff = f;
                tab = new AsmEditor(f, breakpoints.getOrDefault(rel, Set.of()).stream().map(x -> x - 1).collect(Collectors.toSet()),
                        () -> breakpointsChanged(ff));
            }
            editors.getTabs().removeIf(t -> !(t instanceof EditorTab));
            editors.getTabs().add(tab);
            editors.getSelectionModel().select(tab);
            tab.setOnCloseRequest(e -> {
                if (tab.isDirty()) {
                    Alert a = new Alert(Alert.AlertType.CONFIRMATION, tab.file.getFileName() + " a été modifié. L'enregistrer ?",
                            ButtonType.YES, ButtonType.NO, ButtonType.CANCEL);
                    a.initOwner(stage);
                    ButtonType r = a.showAndWait().orElse(ButtonType.CANCEL);
                    if (r == ButtonType.CANCEL) e.consume();
                    else if (r == ButtonType.YES) try { tab.save(); } catch (Exception ex) { error("Enregistrement", ex); }
                }
            });
            if (line > 0 && tab instanceof AsmEditor a) Platform.runLater(() -> a.gotoLine(line));
            if (line > 0 && tab instanceof EnigmesEditor en) Platform.runLater(() -> en.allerALaLigne(line));
        } catch (Exception e) {
            error("Ouverture de " + f.getFileName(), e);
        }
    }

    /** Palette ouverte (et peut-etre modifiee) dans un onglet, sinon celle du disque. */
    private Palette livePalette(String name) {
        Path f = project.assets("palettes").resolve(name + ".pal");
        for (Tab t : editors.getTabs())
            if (t instanceof PaletteEditor pe && pe.file.toAbsolutePath().equals(f.toAbsolutePath())) return pe.palette();
        try { return Files.exists(f) ? Palette.load(f) : name.equals("ecran") ? fr.gxstudio.gen.AssetCompiler.defaultScreen() : fr.gxstudio.gen.AssetCompiler.defaultSprites(); }
        catch (Exception e) { return new Palette(); }
    }
    private Palette screenPalette() { return livePalette("ecran"); }
    private Palette sprPalette() { return project.target.plus ? livePalette("sprites") : livePalette("ecran"); }

    private void palettesChanged() {
        for (Tab t : editors.getTabs()) if (!(t instanceof PaletteEditor) && t instanceof EditorTab e) e.refresh();
        tree.refresh();
    }

    private void saveCurrent() {
        EditorTab t = current();
        if (t == null) return;
        try { t.save(); status.setText("Enregistré : " + t.file.getFileName()); tree.refresh(); } catch (Exception e) { error("Enregistrement", e); }
    }

    /**
     * Fichiers ouverts modifies hors du studio (remplaces, edites ailleurs) : relus s'ils n'ont pas
     * ete modifies dans l'editeur ; sinon on demande quelle version garder (0.8.8).
     */
    private void syncFromDisk() {
        for (Tab t : List.copyOf(editors.getTabs())) {
            if (!(t instanceof EditorTab e) || !e.changedOnDisk()) continue;
            try {
                if (!e.isDirty()) {
                    e.reloadFromDisk();
                    log("== " + e.file.getFileName() + " relu : il a été modifié hors du studio");
                    continue;
                }
                ButtonType disk = new ButtonType("Version du disque", ButtonBar.ButtonData.YES);
                ButtonType mine = new ButtonType("Garder l'éditeur", ButtonBar.ButtonData.NO);
                Alert a = new Alert(Alert.AlertType.WARNING, "", disk, mine);
                a.initOwner(stage);
                a.setTitle("Fichier modifié hors du studio");
                a.setHeaderText(e.file.getFileName() + " a changé sur le disque et dans l'éditeur");
                a.setContentText("Version du disque : relit le fichier (les modifications de l'éditeur sont perdues).\n"
                        + "Garder l'éditeur : l'enregistrement écrasera la version du disque.");
                if (a.showAndWait().orElse(mine) == disk) { e.reloadFromDisk(); log("== " + e.file.getFileName() + " relu depuis le disque"); }
                else e.keepEditor();
            } catch (Exception ex) { error("Relecture de " + e.file.getFileName(), ex); }
        }
    }

    private boolean saveAll() {
        syncFromDisk();
        for (Tab t : editors.getTabs())
            if (t instanceof EditorTab e && e.isDirty())
                try { e.save(); } catch (Exception ex) { error("Enregistrement de " + e.file.getFileName(), ex); return false; }
        tree.refresh();
        return true;
    }

    private boolean confirmDiscard() {
        boolean dirty = editors.getTabs().stream().anyMatch(t -> t instanceof EditorTab e && e.isDirty());
        if (!dirty) return true;
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, "Des fichiers sont modifiés. Les enregistrer ?", ButtonType.YES, ButtonType.NO, ButtonType.CANCEL);
        a.initOwner(stage);
        ButtonType r = a.showAndWait().orElse(ButtonType.CANCEL);
        if (r == ButtonType.YES) return saveAll();
        return r == ButtonType.NO;
    }

    private String ask(String title, String prompt, String def) {
        TextInputDialog d = new TextInputDialog(def);
        d.setTitle(title);
        d.setHeaderText(null);
        d.setContentText(prompt);
        d.initOwner(stage);
        return d.showAndWait().map(String::trim).filter(s -> !s.isEmpty()).orElse(null);
    }

    private static String fileName(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_@-]", "_"); }

    private void newSprite() {
        String n = ask("Nouveau sprite", "Nom du sprite (devient F_NOM dans le code) :", "sprite");
        if (n == null) return;
        Path f = project.assets("sprites").resolve(fileName(n) + ".spr");
        try {
            if (Files.exists(f)) { alert("Ce sprite existe déjà."); return; }
            new Sprite(16, 16).save(f);
            refreshTree();
            openFile(f, 0);
        } catch (Exception e) { error("Nouveau sprite", e); }
    }

    private void newSound() {
        String n = ask("Nouveau son", "Nom du son (devient NOM_OFS, NOM_SPEED, NOM_CH) :", "son");
        if (n == null) return;
        Path f = project.assets("sons").resolve(fileName(n) + ".snd");
        try {
            if (Files.exists(f)) { alert("Ce son existe déjà."); return; }
            Files.createDirectories(f.getParent());
            Files.writeString(f, "; " + n + "\ncanal 0\nvitesse 51\nduree 24\nvolume A 12\nrelache A 8\nA: C5 E5 G5 C6*2\n", StandardCharsets.UTF_8);
            refreshTree();
            openFile(f, 0);
        } catch (Exception e) { error("Nouveau son", e); }
    }

    private void newSource() {
        String n = ask("Nouveau fichier source", "Nom du fichier (.asm, ou .c pour du C) :", "module");
        if (n == null) return;
        boolean c = n.trim().toLowerCase(Locale.ROOT).endsWith(".c") || project.isCpct() && !n.trim().toLowerCase(Locale.ROOT).endsWith(".s");
        if (project.isCpct()) {                      // CPCteleraNext : .c (ou .s pour sdasz80), compiles tous par le Makefile
            boolean asm = !c;
            Path f = project.dir.resolve("src").resolve(fileName(n.trim().replaceAll("(?i)\\.(s|c)$", "")) + (asm ? ".s" : ".c"));
            try {
                if (Files.exists(f)) { alert("Ce fichier existe déjà."); return; }
                Files.writeString(f, asm
                        ? ";; " + f.getFileName() + " : assemble par sdasz80 avec les autres fichiers .s de src/ (syntaxe ASxxxx)\n\n.module "
                          + f.getFileName().toString().replace(".s", "") + "\n\n"
                        : "/* " + f.getFileName() + " : compile automatiquement avec les autres fichiers .c de src/ (make) */\n"
                          + "#include <cpctelera.h>\n\n", StandardCharsets.ISO_8859_1);
                refreshTree();
                openFile(f, 0);
            } catch (Exception e) { error("Nouveau fichier", e); }
            return;
        }
        String ext = c ? ".c" : ".asm";
        Path f = project.dir.resolve("src").resolve(fileName(n.trim().replaceAll("(?i)\\.(asm|c)$", "")) + ext);
        try {
            if (Files.exists(f)) { alert("Ce fichier existe déjà."); return; }
            if (c) Files.writeString(f, "/* " + f.getFileName() + " : compile automatiquement avec les autres fichiers .c de src/ */\n"
                    + "#include \"gx.h\"\n\n", StandardCharsets.ISO_8859_1);
            else Files.writeString(f, ";=============================================================================\n; " + f.getFileName()
                    + "\n; (a inclure dans " + project.mainFile + " : include \"" + f.getFileName() + "\")\n;=============================================================================\n\n",
                    StandardCharsets.ISO_8859_1);
            refreshTree();
            openFile(f, 0);
        } catch (Exception e) { error("Nouveau fichier", e); }
    }

    // ---------------------------------------------------------------- decors, animations, rasters
    /** Jeu de tuiles ouvert dans un onglet (modifications en cours), sinon lu sur le disque. */
    private Tileset liveTileset(String name) {
        Path f = project.assets("tuiles").resolve(name + ".til").toAbsolutePath();
        for (Tab t : editors.getTabs()) if (t instanceof TilesetEditor te && te.file.toAbsolutePath().equals(f)) return te.ts;
        try { return Files.exists(f) ? Tileset.load(f) : null; } catch (Exception e) { return null; }
    }

    private List<String> tilesetNames() {
        try { return project.list("tuiles", "til").stream().map(Project::baseName).toList(); } catch (Exception e) { return List.of(); }
    }

    private void tilesetEdited() {
        for (Tab t : editors.getTabs()) if (t instanceof MapEditor m) m.refresh();
    }

    /** Une carte a ajoute des tuiles (import PNG) : onglet du jeu a enregistrer, ou enregistrement direct. */
    private void tilesetImported(String name, Tileset ts) {
        Path f = project.assets("tuiles").resolve(name + ".til").toAbsolutePath();
        for (Tab t : editors.getTabs()) if (t instanceof TilesetEditor te && te.file.toAbsolutePath().equals(f)) { te.externalChange(); return; }
        try { ts.save(f); } catch (Exception e) { error("Jeu de tuiles", e); }
    }

    private Map<String, Sprite> projectSprites() {
        Map<String, Sprite> m = new TreeMap<>();
        try {
            for (Path f : project.list("sprites", "spr")) {
                Sprite s = null;
                for (Tab t : editors.getTabs()) if (t instanceof SpriteEditor se && se.file.toAbsolutePath().equals(f.toAbsolutePath())) s = se.sprite();
                m.put(Project.baseName(f).toLowerCase(Locale.ROOT), s != null ? s : Sprite.load(f));
            }
        } catch (Exception ignored) { }
        return m;
    }

    private Path newAsset(String kind, String ext, String title, String prompt, String def) {
        String n = ask(title, prompt, def);
        if (n == null) return null;
        Path f = project.assets(kind).resolve(fileName(n) + "." + ext);
        if (Files.exists(f)) { alert("Ce fichier existe déjà."); return null; }
        return f;
    }

    private void newTileset() {
        Path f = newAsset("tuiles", "til", "Nouveau jeu de tuiles", "Nom (devient TILES_NOM dans le code) :", "decor");
        if (f == null) return;
        try {
            Tileset t = new Tileset();
            t.w = 8; t.h = 8;
            t.addTile();                                  // tuile 0 : vide (encre 0)
            int b = t.addTile();                          // tuile 1 : bloc plein, solide
            for (int[] r : t.tiles.get(b)) java.util.Arrays.fill(r, Math.min(3, Gfx.inks(project.screenMode) - 1));
            t.flags.set(b, 1);
            t.save(f);
            refreshTree();
            openFile(f, 0);
        } catch (Exception e) { error("Nouveau jeu de tuiles", e); }
    }

    private void newMap() {
        List<String> names = tilesetNames();
        if (names.isEmpty()) { alert("Créez d'abord un jeu de tuiles (Projet > Nouveau jeu de tuiles)."); return; }
        Path f = newAsset("cartes", "map", "Nouvelle carte", "Nom (devient MAP_NOM dans le code) :", "niveau1");
        if (f == null) return;
        try {
            TileMap m = new TileMap();
            m.tileset = names.get(0);
            Tileset t = liveTileset(m.tileset);
            int tw = t == null ? 8 : t.w, th = t == null ? 8 : t.h;
            m.resize(Math.max(1, (project.screenMode == 0 ? 160 : 320) / tw), Math.max(1, 200 / th));   // un ecran
            m.save(f);
            refreshTree();
            openFile(f, 0);
        } catch (Exception e) { error("Nouvelle carte", e); }
    }

    private void newScene() {
        Path f = newAsset("scenes", "scn", "Nouvelle scène", "Nom (devient SCN_NOM dans le code) :", "niveau2");
        if (f == null) return;
        try {
            fr.gxstudio.model.GameScene sc = new fr.gxstudio.model.GameScene();
            List<Path> scenes = project.list("scenes", "scn");
            if (!scenes.isEmpty()) sc.type = fr.gxstudio.model.GameScene.load(scenes.get(0)).type;   // meme genre que le projet
            List<Path> maps = project.list("cartes", "map");
            if (!maps.isEmpty()) sc.map = Project.baseName(maps.get(0));
            sc.save(f);
            Path cat = fr.gxstudio.model.SceneCatalog.file(project);
            if (!Files.exists(cat)) Files.writeString(cat, "; GX Studio - catalogue de l'editeur de scene\n"
                    + "; objet NOM sprite=IMAGE prop=defaut ... ; zone NOM couleur=#RGB prop=defaut ...\n"
                    + "objet joueur sprite=" + (project.list("sprites", "spr").isEmpty() ? "" : Project.baseName(project.list("sprites", "spr").get(0))) + "   ; depart du joueur\n"
                    + "zone declencheur couleur=#F80 action=0   ; une zone a programmer\n");
            refreshTree();
            openFile(f, 0);
        } catch (Exception e) { error("Nouvelle scène", e); }
    }

    private void newAnimation() {
        Path f = newAsset("animations", "ani", "Nouvelle animation", "Nom (devient ANIM_NOM dans le code) :", "marche");
        if (f == null) return;
        try {
            new fr.gxstudio.model.Animation().save(f);
            refreshTree();
            openFile(f, 0);
        } catch (Exception e) { error("Nouvelle animation", e); }
    }

    private void newRaster() {
        if (!project.target.plus) alert("Les rasters sont réservés au CPC+ et à la GX4000 : la table sera ignorée pour un CPC.");
        Path f = newAsset("rasters", "ras", "Nouvelle table de rasters", "Nom (devient RASTER_NOM dans le code) :", "ciel");
        if (f == null) return;
        try {
            RasterTable r = new RasterTable();
            int a = 8, z = 96;
            for (int l = a; l <= z; l += 8) {                       // exemple : degrade du fond (encre 0)
                double k = (double) (l - a) / (z - a);
                r.entries.add(new RasterTable.Entry(l, 0, (int) Math.round(2 + 6 * k) << 4 | (int) Math.round(12 - 6 * k)));
            }
            r.entries.add(new RasterTable.Entry(104, 0, 0x000));
            r.save(f);
            refreshTree();
            openFile(f, 0);
        } catch (Exception e) { error("Nouvelle table de rasters", e); }
    }

    private void importImage() {
        FileChooser fc = new FileChooser();
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Images PNG", "*.png"));
        File f = fc.showOpenDialog(stage);
        if (f == null) return;
        try {
            Path to = project.assets("images").resolve(fileName(f.getName().replaceAll("\\.png$", "")) + ".png");
            Files.createDirectories(to.getParent());
            Files.copy(f.toPath(), to, StandardCopyOption.REPLACE_EXISTING);
            refreshTree();
            openFile(to, 0);
        } catch (Exception e) { error("Import", e); }
    }

    private void rename(Path p) {
        String base = Project.baseName(p), ext = p.getFileName().toString().substring(base.length());
        String n = ask("Renommer", "Nouveau nom :", base);
        if (n == null) return;
        try {
            editors.getTabs().removeIf(t -> t instanceof EditorTab e && e.file.equals(p) && !e.isDirty());
            Files.move(p, p.resolveSibling(fileName(n) + ext));
            refreshTree();
        } catch (Exception e) { error("Renommer", e); }
    }

    private void duplicate(Path p) {
        try {
            Path to = p.resolveSibling(Project.baseName(p) + "_2.spr");
            Files.copy(p, to);
            refreshTree();
            openFile(to, 0);
        } catch (Exception e) { error("Dupliquer", e); }
    }

    private void delete(Path p) {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, "Supprimer " + p.getFileName() + " ?", ButtonType.OK, ButtonType.CANCEL);
        a.initOwner(stage);
        if (a.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
        try {
            editors.getTabs().removeIf(t -> t instanceof EditorTab e && e.file.equals(p));
            Files.delete(p);
            refreshTree();
        } catch (Exception e) { error("Supprimer", e); }
    }

    // ================================================================ points d'arret
    private String relKey(Path f) { return project.dir.toAbsolutePath().normalize().relativize(f.toAbsolutePath().normalize()).toString().replace('\\', '/'); }

    private void loadBreakpoints() {
        breakpoints.clear();
        Path f = project.dir.resolve(".breakpoints");
        try {
            if (Files.exists(f)) for (String l : Files.readAllLines(f)) {
                int i = l.lastIndexOf(':');
                if (i > 0) breakpoints.computeIfAbsent(l.substring(0, i), k -> new TreeSet<>()).add(Integer.parseInt(l.substring(i + 1).trim()));
            }
        } catch (Exception ignored) { }
    }

    private void breakpointsChanged(Path f) {
        for (Tab t : editors.getTabs())
            if (t instanceof AsmEditor a && a.file.equals(f)) {
                Set<Integer> s = new TreeSet<>();
                for (int l : a.breakpoints) s.add(l + 1);
                if (s.isEmpty()) breakpoints.remove(relKey(f)); else breakpoints.put(relKey(f), s);
            }
        StringBuilder sb = new StringBuilder();
        breakpoints.forEach((k, v) -> v.forEach(l -> sb.append(k).append(':').append(l).append('\n')));
        try { Files.writeString(project.dir.resolve(".breakpoints"), sb.toString()); } catch (Exception ignored) { }
        status.setText(breakpoints.values().stream().mapToInt(Set::size).sum() + " point(s) d'arrêt");
        syncLiveBreakpoints();
    }

    /** Programme en cours dans Caprice32 : envoie les points d'arret ajoutes ou retires. */
    private void syncLiveBreakpoints() {
        if (!debugPanel.connected() || lastBuild == null) return;
        Set<Integer> want = new HashSet<>();
        breakpoints.forEach((f, set) -> set.forEach(l -> { Integer a = lastBuild.addressOf(f, l); if (a != null) want.add(a); }));
        for (int a : new ArrayList<>(liveBps)) if (!want.contains(a)) { debugPanel.client().removeBreakpoint(a); liveBps.remove(a); }
        for (int a : want) if (liveBps.add(a)) debugPanel.client().addBreakpoint(a);
        boolean edited = editors.getTabs().stream().anyMatch(t -> t instanceof AsmEditor e && e.dirty.get());
        if (edited) status.setText(status.getText() + " (source modifié depuis la compilation : adresses approximatives, recompiler)");
    }

    private void clearBreakpoints() {
        breakpoints.clear();
        for (Tab t : editors.getTabs()) if (t instanceof AsmEditor a) a.clearBreakpoints();
        try { Files.deleteIfExists(project.dir.resolve(".breakpoints")); } catch (Exception ignored) { }
        syncLiveBreakpoints();
    }

    // ================================================================ debogage
    private void stopEmulator() {
        if (debugPanel.client() != null) debugPanel.client().close();
        emulator.stop();
        if (emuWindow != null) { emuWindow.close(); emuWindow = null; }
    }

    /** Emulateur integre pour ce projet ? (toutes les cibles depuis la 0.8 ; sinon Caprice32) */
    private boolean useIntegrated() { return settings.integratedEmu; }

    private void launchIntegrated(Builder b) throws Exception {
        if (emuWindow != null) emuWindow.close();
        integratedLaunch = true;
        int em = Emulator.model(project);
        fr.gxstudio.emu.Cpc.Model m = em == 3 ? fr.gxstudio.emu.Cpc.Model.CPC6128PLUS
                : em == 1 ? fr.gxstudio.emu.Cpc.Model.CPC664 : fr.gxstudio.emu.Cpc.Model.CPC6128;
        int ram = m == fr.gxstudio.emu.Cpc.Model.CPC664 ? 64 : Math.max(128, project.ramKb);
        if (project.target == Target.GX4000) ram = 128;
        log("== Émulateur intégré : " + (m == fr.gxstudio.emu.Cpc.Model.CPC6128PLUS
                ? (project.target == Target.GX4000 ? "GX4000" : "CPC 6128+") + ", cartouche " + project.output().getFileName()
                : (m == fr.gxstudio.emu.Cpc.Model.CPC664 ? "CPC 664, 64 Ko" : "CPC 6128, " + ram + " Ko")
                  + ", disquette " + project.output().getFileName() + ", run\"" + project.runName()));
        fr.gxstudio.emu.EmuWindow w = fr.gxstudio.emu.EmuWindow.launch(m, ram, project.output(), "run\"" + project.runName() + "\n",
                "GX Studio - émulateur CPC - " + project.name, stage, s -> Platform.runLater(() -> log(s)),
                port -> connectDebugger(port, b));
        w.setDebug(new fr.gxstudio.emu.EmuWindow.Debug() {
            @Override public void pause() { debugPanel.pause(); }
            @Override public void cont() { debugPanel.cont(); }
            @Override public void step() { debugPanel.step(); }
            @Override public void stepOver() { debugPanel.stepOver(); }
        });
        w.setOnClose(() -> { if (debugPanel.client() != null) debugPanel.client().close(); if (emuWindow == w) emuWindow = null; });
        w.setOnDetach(() -> {                       // autre programme charge par le menu de l'emulateur (F12)
            if (debugPanel.client() != null) debugPanel.client().close();
            showPcLine(null);
            if (emuWindow == w) emuWindow = null;  // F5 rouvrira une fenetre pour le projet
            log("== Émulateur : un autre programme a été chargé (F12) : le débogueur n'est plus relié au projet");
        });
        emuWindow = w;
    }

    private void openDoc(String file) {
        if (!fr.gxstudio.emu.EmuWindow.openDocument(file, this::log)) alert("Document introuvable : doc/" + file);
    }

    /** Emulateur independant du projet ouvert (menu Outils, Ctrl+F5) : sa propre fenetre, menu F12 ouvert. */
    private void openFreeEmulator() {
        try {
            fr.gxstudio.emu.EmuWindow.openFree(null, null, null, s -> Platform.runLater(() -> log(s)));
        } catch (Exception e) { alert("Émulateur : " + e.getMessage()); }
    }

    private void connectDebugger(int port, Builder b) {
        try {
            DebugClient c = new DebugClient(port, debugPanel);
            debugPanel.attach(c, b, project.target.plus);
            if (crashGuard.isSelected()) {                  // detection des plantages (Caprice32 corrige 0.6.2)
                List<String> g = fr.gxstudio.build.CrashAnalyzer.guardCommands(b, project.target.plus);
                // correctif 0.6.2 present ? (commande histrom) ; sinon pas de garde de pile :
                // l'ancienne garde se declenchait a tort pendant le BASIC (pile en &BFxx)
                c.command("histrom 1", h -> {
                    boolean v062 = h.startsWith("HISTROM");
                    if (!g.isEmpty()) c.command(g.get(0), r -> {
                        if (!r.startsWith("OK")) Platform.runLater(() -> log("== Détection des plantages indisponible : ce Caprice32 n'a pas le correctif "
                                + "GX Studio 0.6.2 (caprice32/LISEZMOI.txt) ; Ctrl+F7 donne une analyse partielle"));
                        else if (!v062) Platform.runLater(() -> log("== Caprice32 avec l'ancien correctif 0.6.1 : surveillance de la pile coupée "
                                + "(relancer construire-outils pour le correctif 0.6.2)"));
                    });
                    for (int i = 1; i < g.size(); i++) {
                        String cmd = g.get(i);
                        if (!v062 && cmd.startsWith("guard sp ")) cmd = "guard sp 0000 FFFF";
                        c.command(cmd, r -> { });
                    }
                });
            }
            liveBps.clear();
            c.clearBreakpoints();
            for (int a : b.breakpointAddrs) { c.addBreakpoint(a); liveBps.add(a); }
            if (center.getDividerPositions()[0] > 0.62) center.setDividerPositions(0.6);   // place pour les registres
            log("== Débogueur relié à " + (integratedLaunch ? "l'émulateur intégré" : "Caprice32") + " (port " + port + ") : F6 pause, F8 continuer, F10/F11 pas à pas, onglet Débogage ; fenêtre de l'émulateur : F11 plein écran, F12 menu");
        } catch (Exception e) { log("Débogueur : connexion impossible (" + e.getMessage() + ")"); }
    }

    /** Rapport d'analyse d'un plantage : onglet Plantage, resume dans la console, ligne fautive marquee. */
    private void showCrashReport(CrashAnalyzer.Report r) {
        crashList.getItems().setAll(r.items);
        if (center.getDividerPositions()[0] > 0.5) center.setDividerPositions(0.45);   // place pour le rapport
        bottom.getSelectionModel().select(crashTab);
        log("== Analyse du plantage : " + r.title);
        status.setText("Plantage : " + r.title);
        if (r.where != null) showPcLine(r.where);
        bottom.getSelectionModel().select(crashTab);
    }

    /** Marque la ligne ou le programme est arrete (ouvre le fichier si besoin). */
    private void showPcLine(Builder.SourceLine l) {
        if (pcEditor != null) { pcEditor.setPcLine(-1); pcEditor = null; }
        if (l == null || project == null) return;
        Path f = project.dir.resolve(l.file());
        openFile(f, 0);
        for (Tab t : editors.getTabs())
            if (t instanceof AsmEditor a && a.file.toAbsolutePath().normalize().equals(f.toAbsolutePath().normalize())) {
                editors.getSelectionModel().select(t);
                a.setPcLine(l.line() - 1);
                pcEditor = a;
            }
        if (bottom.getSelectionModel().getSelectedItem() != debugTab) bottom.getSelectionModel().select(debugTab);
    }

    private void watchWordAtCaret() {
        if (!(current() instanceof AsmEditor a)) return;
        String w = a.wordAtCaret();
        if (w.isEmpty()) return;
        List<String> n = new ArrayList<>(debugPanel.watchNames());
        if (!n.contains(w)) n.add(w);
        debugPanel.setWatches(n);
        saveWatches();
        bottom.getSelectionModel().select(debugTab);
    }

    private void saveWatches() {
        try { Files.write(project.dir.resolve(".watches"), debugPanel.watchNames()); } catch (Exception ignored) { }
    }

    private void loadWatches() {
        try {
            Path f = project.dir.resolve(".watches");
            debugPanel.setWatches(Files.exists(f) ? Files.readAllLines(f) : List.of());
        } catch (Exception ignored) { }
    }

    // ================================================================ compilation et lancement
    private void build(boolean run) { build(run, null); }

    /** then : action lancee apres une compilation reussie, a la place de l'emulateur (PicoGX, 0.9.0) */
    private void build(boolean run, Runnable then) {
        if (project == null || !saveAll()) return;
        console.clear();
        problems.getItems().clear();
        bottom.getSelectionModel().select(0);
        status.setText("Compilation…");
        Map<String, Set<Integer>> bps = new HashMap<>(breakpoints);
        Builder b = new Builder(project, settings, s -> Platform.runLater(() -> console.appendText(s + "\n")));
        Task<Boolean> task = new Task<>() {
            @Override protected Boolean call() throws Exception { return b.build(bps); }
        };
        task.setOnSucceeded(e -> {
            problems.getItems().setAll(b.messages);
            if (task.getValue()) {
                status.setText("Compilation réussie : " + project.output().getFileName()
                        + (b.breakpointAddrs.isEmpty() ? "" : " - " + b.breakpointAddrs.size() + " point(s) d'arrêt"));
                lastBuild = b;
                debugPanel.setMap(b);
                if (then != null) { then.run(); return; }
                if (run) {
                    try {
                        if (debugPanel.client() != null) debugPanel.client().close();
                        showPcLine(null);
                        if (useIntegrated()) { emulator.stop(); launchIntegrated(b); return; }
                        if (emuWindow != null) { emuWindow.close(); emuWindow = null; }
                        integratedLaunch = false;
                        emulator.run(project, settings, s -> Platform.runLater(() -> console.appendText(s + "\n")),
                                port -> Platform.runLater(() -> connectDebugger(port, b)));
                        PauseTransitionHelper.after(5000, () -> {
                            if (!debugPanel.connected() && emulator.running())
                                console.appendText("== Débogage dans le studio indisponible : ce Caprice32 n'a pas le correctif GX Studio 0.4 "
                                        + "(caprice32/LISEZMOI.txt). Au point d'arrêt, Caprice32 ouvre ses propres outils (Maj+F2).\n");
                        });
                    } catch (Exception ex) { error("Émulateur", ex); }
                }
            } else {
                status.setText("Échec de la compilation : " + b.messages.stream().filter(Builder.Message::error).count() + " erreur(s)");
                bottom.getSelectionModel().select(1);
                b.messages.stream().filter(m -> m.error() && m.file() != null).findFirst().ifPresent(m -> openFile(m.file(), m.line()));
            }
        });
        task.setOnFailed(e -> { status.setText("Erreur"); error("Compilation", task.getException()); });
        Thread th = new Thread(task, "build");
        th.setDaemon(true);
        th.start();
    }

    public void log(String s) {
        if (s.startsWith("== Profil sur")) {                                     // rapport : onglet Profil
            profText.setText(s);
            System.out.println(s);
            bottom.getSelectionModel().select(profTab);
            return;
        }
        console.appendText(s + "\n");
    }


    // ================================================================ recherche dans le projet
    private List<Path> sourceFiles() {
        List<Path> out = new ArrayList<>();
        for (String d : List.of("src", "lib")) {
            Path dir = project.dir.resolve(d);
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> s = Files.walk(dir)) {
                s.filter(f -> f.toString().matches(".*\\.(asm|inc|c|h)$")).sorted().forEach(out::add);
            } catch (Exception ignored) { }
        }
        for (String g : List.of("gen.asm", "config.inc", "gen.h")) { Path f = project.build().resolve(g); if (Files.exists(f)) out.add(f); }
        return out;
    }

    /** Texte d'un fichier : celui de l'onglet ouvert (modifications comprises), sinon le disque. */
    private List<String> lines(Path f) {
        for (Tab t : editors.getTabs())
            if (t instanceof AsmEditor a && a.file.toAbsolutePath().equals(f.toAbsolutePath())) return Arrays.asList(a.area.getText().split("\n", -1));
        try { return Files.readAllLines(f, StandardCharsets.ISO_8859_1); } catch (Exception e) { return List.of(); }
    }

    private void searchProject() {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle("Rechercher dans le projet");
        d.initOwner(stage);
        TextField q = new TextField(current() instanceof AsmEditor a ? (a.area.getSelectedText().contains("\n") ? "" : a.area.getSelectedText()) : "");
        q.setPrefColumnCount(32);
        CheckBox cs = new CheckBox("Respecter les majuscules"), word = new CheckBox("Mot entier"), re = new CheckBox("Expression régulière"),
                lib = new CheckBox("Inclure la bibliothèque (lib/) et les fichiers générés");
        lib.setSelected(true);
        VBox v = new VBox(8, new Label("Texte à chercher dans tous les fichiers .asm / .inc / .c / .h :"), q, cs, word, re, lib);
        v.setPadding(new Insets(12));
        d.getDialogPane().setContent(v);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Platform.runLater(q::requestFocus);
        if (d.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK || q.getText().isEmpty()) return;
        searchProjectRun(q.getText(), cs.isSelected(), word.isSelected(), re.isSelected(), lib.isSelected());
    }

    private void searchProjectRun(String text, boolean caseSensitive, boolean wholeWord, boolean regex, boolean withLib) {
        String rx = regex ? text : java.util.regex.Pattern.quote(text);
        if (wholeWord) rx = "(?<![\\w.@])" + rx + "(?![\\w@])";
        java.util.regex.Pattern p;
        try { p = java.util.regex.Pattern.compile(rx, caseSensitive ? 0 : java.util.regex.Pattern.CASE_INSENSITIVE); }
        catch (Exception e) { alert("Expression invalide : " + e.getMessage()); return; }
        List<Hit> res = new ArrayList<>();
        for (Path f : sourceFiles()) {
            String rel = project.dir.relativize(f).toString();
            if (!withLib && !rel.startsWith("src")) continue;
            List<String> ls = lines(f);
            for (int i = 0; i < ls.size() && res.size() < 5000; i++) {
                java.util.regex.Matcher m = p.matcher(ls.get(i));
                if (m.find()) res.add(new Hit(f, i + 1, m.start(), ls.get(i)));
            }
        }
        showHits(res, "« " + text + " »");
    }

    private void showHits(List<Hit> res, String what) {
        hits.getItems().setAll(res);
        searchTab.setText("Recherche (" + res.size() + ")");
        bottom.getSelectionModel().select(searchTab);
        status.setText(res.size() + " résultat(s) pour " + what + " - double-clic pour ouvrir");
    }

    private void openAt(Hit h) {
        openFile(h.file(), h.line());
        Platform.runLater(() -> { if (current() instanceof AsmEditor a) a.gotoLineAndColumn(h.line(), h.col()); });
    }

    /** F12 : cherche la definition de l'etiquette sous le curseur (etiquette:, equ, VAR, macro). */
    private void gotoDefinition() {
        if (!(current() instanceof AsmEditor a)) return;
        String w = a.wordAtCaret();
        if (w.isEmpty()) return;
        String name = java.util.regex.Pattern.quote(w.startsWith(".") ? w.substring(1) : w);
        java.util.regex.Pattern def = java.util.regex.Pattern.compile(
                "^(\\.?" + name + "\\s*:|\\.?" + name + "\\s+(equ|=)\\b|\\s*VAR\\s+" + name + "\\s*,|\\s*macro\\s+" + name + "\\b|" + name + "(\\s|$))",
                java.util.regex.Pattern.CASE_INSENSITIVE);
        List<Hit> res = new ArrayList<>();
        for (Path f : sourceFiles()) {
            List<String> ls = lines(f);
            for (int i = 0; i < ls.size(); i++) {
                String l = ls.get(i);
                if (l.isEmpty() || Character.isWhitespace(l.charAt(0)) && !l.trim().toUpperCase(Locale.ROOT).startsWith("VAR") && !l.trim().toLowerCase(Locale.ROOT).startsWith("macro")) continue;
                if (def.matcher(l).find()) res.add(new Hit(f, i + 1, 0, l));
            }
        }
        if (res.isEmpty()) { status.setText("Définition de « " + w + " » introuvable (étiquette générée par rasm ou faute de frappe ?)"); return; }
        if (res.size() == 1) { openAt(res.get(0)); status.setText("Définition de « " + w + " »"); }
        else showHits(res, "la définition de « " + w + " »");
    }

    private void gotoLineDialog() {
        if (!(current() instanceof AsmEditor a)) return;
        String n = ask("Aller à la ligne", "Numéro de ligne (1 à " + a.area.getParagraphs().size() + ") :", Integer.toString(a.area.getCurrentParagraph() + 1));
        if (n == null) return;
        try { a.gotoLine(Integer.parseInt(n.trim())); } catch (NumberFormatException ignored) { }
    }

    // ================================================================ reglages, aide
    private void settingsDialog() {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle("Réglages");
        d.initOwner(stage);
        TextField rasm = new TextField(settings.rasm), cap = new TextField(settings.caprice), opt = new TextField(settings.capriceOptions),
                tpl = new TextField(settings.templates), sdcc = new TextField(settings.sdcc), cpct = new TextField(settings.cpctelera);
        for (TextField t : List.of(rasm, cap, opt, tpl, sdcc, cpct)) t.setPrefColumnCount(36);
        GridPane g = new GridPane();
        g.setHgap(8); g.setVgap(10); g.setPadding(new Insets(14));
        g.addRow(0, new Label("rasm :"), rasm, pick(rasm, false));
        g.addRow(1, new Label("Caprice32 (facultatif) :"), cap, pick(cap, false));
        g.addRow(2, new Label("Options Caprice32 :"), opt);
        g.add(new Label("ex. : -O system.limit_speed=1   (-O section.option=valeur, voir cap32.cfg)"), 1, 3);
        g.addRow(4, new Label("Dossier des modèles :"), tpl, pick(tpl, true));
        g.add(new Label("vide = " + settings.templatesDir()), 1, 5);
        g.addRow(6, new Label("Compilateur C (sdcc) :"), sdcc, pick(sdcc, false));
        g.add(new Label("pour les projets en C (sudo apt install sdcc)"), 1, 7);
        CheckBox integ = new CheckBox("Émulateur intégré (CPC, CPC+, GX4000)");
        integ.setSelected(settings.integratedEmu);
        g.add(integ, 1, 8);
        g.add(new Label("décoché : Caprice32 externe ci-dessus (facultatif, pour comparer ; non installé par le pack)"), 1, 9);
        g.addRow(10, new Label("CPCteleraNext :"), cpct, pick(cpct, true));
        Path found = settings.cpctPath();
        Label cpctNote = new Label(found == null ? "dossier « cpctelera » du dépôt CPCteleraNext (celui de CPCT_PATH) ; vide = CPCT_PATH ou ~/cpcteleranext"
                : "vide = " + found + (Settings.isCpctBuilt(found) ? "" : "  (pas encore compilé : setup.sh)"));
        g.add(cpctNote, 1, 11);
        d.getDialogPane().setContent(g);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (d.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
        settings.rasm = rasm.getText().trim();
        settings.caprice = cap.getText().trim();
        settings.capriceOptions = opt.getText().trim();
        settings.templates = tpl.getText().trim();
        settings.sdcc = sdcc.getText().trim().isEmpty() ? "sdcc" : sdcc.getText().trim();
        settings.integratedEmu = integ.isSelected();
        settings.cpctelera = cpct.getText().trim();
        settings.save();
    }

    // ================================================================ assistant IA (0.10.0)
    private void showAssistant() {
        bottom.getSelectionModel().select(assistantTab);
        if (center.getDividerPositions()[0] > 0.62) center.setDividerPositions(0.5);      // l'onglet du bas est petit : lui donner de la place
        assistant.focusInput();
    }

    private static boolean isC(Path f) {
        String n = f.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".c") || n.endsWith(".h");
    }

    /** Ce que l'assistant demande au studio : editeur actif, symboles de la completion, reglages. */
    private AssistantPane.Host assistantHost() {
        return new AssistantPane.Host() {
            private AsmEditor editor() { return current() instanceof AsmEditor a ? a : null; }
            @Override public String selection() { AsmEditor a = editor(); return a == null ? null : a.area.getSelectedText(); }
            @Override public String currentFileName() { AsmEditor a = editor(); return a == null ? null : a.file.getFileName().toString(); }
            @Override public String currentFileText() { AsmEditor a = editor(); return a == null ? null : a.area.getText(); }
            @Override public boolean insert(String code) {
                AsmEditor a = editor();
                if (a == null) return false;
                // le code prend le retrait de la ligne ou il arrive (les modeles rendent souvent un bloc colle a gauche)
                int start = a.area.getSelection().getStart();
                int par = a.area.offsetToPosition(start, org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMajor();
                int col = a.area.offsetToPosition(start, org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMinor();
                String line = a.area.getParagraph(par).getText();
                String indent = line.substring(0, line.length() - line.stripLeading().length());
                a.area.replaceSelection(AssistantPane.reindent(code, indent, col <= indent.length() ? col : -1));
                a.area.requestFocus();
                return true;
            }
            @Override public List<SymbolIndex.Sym> symbols() {
                if (project == null) return List.of();
                AsmEditor a = editor();
                if (a != null) return SymbolIndex.forFile(a.file, a.area.getText(), isC(a.file));
                Path main = project.dir.resolve(project.mainFile);              // pas d'editeur de code : le source principal
                return SymbolIndex.forFile(main, String.join("\n", lines(main)), isC(main));
            }
            @Override public Set<String> asmLabels() {
                if (project == null) return Set.of();
                return SymbolIndex.asmLabels(project.dir.resolve(project.mainFile));
            }
            @Override public Set<String> headerWords() {
                return project == null ? Set.of() : SymbolIndex.headerWords(project.dir.resolve(project.mainFile));
            }
            @Override public Map<String, String> structs() {
                return project == null ? Map.of() : SymbolIndex.structs(project.dir.resolve(project.mainFile));
            }
            @Override public boolean cMode() {
                AsmEditor a = editor();
                if (a != null) return isC(a.file);
                return project != null && isC(Paths.get(project.mainFile));
            }
            @Override public String target() { return project == null ? null : project.target.label + ", " + project.ramKb + " Ko"; }
            @Override public Settings settings() { return settings; }
            @Override public void openSettings() { aiSettingsDialog(); }
            @Override public boolean confirm(String title, String text) {
                Alert a = new Alert(Alert.AlertType.CONFIRMATION, text, ButtonType.OK, ButtonType.CANCEL);
                a.initOwner(stage);
                a.setTitle(title);
                a.setHeaderText(null);
                a.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
                return a.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
            }
        };
    }

    /** Fournisseur de l'assistant : Ollama (local), Claude (cle d'API) ou API compatible OpenAI. */
    private void aiSettingsDialog() {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle("Réglages de l'assistant IA");
        d.initOwner(stage);
        ToggleGroup tg = new ToggleGroup();
        RadioButton rOllama = new RadioButton("Ollama : modèle local, sur cette machine ou une autre du réseau");
        RadioButton rClaude = new RadioButton("Claude : API d'Anthropic (service en ligne, clé d'API)");
        RadioButton rOpen = new RadioButton("API compatible OpenAI : OpenAI, Mistral, LM Studio, llama.cpp…");
        for (RadioButton r : List.of(rOllama, rClaude, rOpen)) { r.setToggleGroup(tg); r.setStyle("-fx-font-weight: bold;"); }
        tg.selectToggle(settings.aiProvider.equals("claude") ? rClaude : settings.aiProvider.equals("openai") ? rOpen : rOllama);

        TextField ollamaUrl = new TextField(settings.ollamaUrl), ctx = new TextField(String.valueOf(settings.ollamaContext)),
                openUrl = new TextField(settings.openaiUrl);
        PasswordField claudeKey = new PasswordField(), openKey = new PasswordField();
        claudeKey.setText(settings.claudeKey);
        openKey.setText(settings.openaiKey);
        boolean envClaude = System.getenv("ANTHROPIC_API_KEY") != null, envOpen = System.getenv("OPENAI_API_KEY") != null;
        claudeKey.setPromptText(envClaude ? "vide : variable ANTHROPIC_API_KEY (trouvée)" : "sk-ant-…");
        openKey.setPromptText(envOpen ? "vide : variable OPENAI_API_KEY (trouvée)" : "vide pour un serveur local sans clé");
        for (TextField t : List.of(ollamaUrl, openUrl, claudeKey, openKey)) t.setPrefColumnCount(34);
        ctx.setPrefColumnCount(7);

        GridPane g = new GridPane();
        g.setHgap(8); g.setVgap(8); g.setPadding(new Insets(14));
        int r = 0;
        g.add(rOllama, 0, r++, 2, 1);
        g.addRow(r++, new Label("    Adresse :"), ollamaUrl);
        g.addRow(r++, new Label("    Contexte (tokens) :"), new HBox(8, ctx, new Label("8192 convient à une carte de 12 Go avec un modèle 14B")));
        g.add(new Separator(), 0, r++, 2, 1);
        g.add(rClaude, 0, r++, 2, 1);
        g.addRow(r++, new Label("    Clé d'API :"), claudeKey);
        g.add(new Label("La clé se crée dans la Claude Console. L'identifiant et le mot de passe du site claude.ai\n"
                + "ne servent pas ici, et l'usage de l'API est facturé à part de l'abonnement claude.ai."), 1, r++);
        g.add(new Separator(), 0, r++, 2, 1);
        g.add(rOpen, 0, r++, 2, 1);
        g.addRow(r++, new Label("    Adresse de l'API :"), openUrl);
        g.add(new Label("ex. : https://api.openai.com/v1   https://api.mistral.ai/v1   http://localhost:1234/v1"), 1, r++);
        g.addRow(r++, new Label("    Clé d'API :"), openKey);
        g.add(new Separator(), 0, r++, 2, 1);
        Label note = new Label("Les clés sont rangées dans " + Settings.KEYS + ", lisible par vous seul.\n"
                + "Avec un service en ligne, la question et le code joint quittent la machine : le studio le rappelle au premier envoi.\n"
                + "Le modèle se choisit ensuite dans l'onglet Assistant IA, parmi ceux que le service propose.");
        note.setStyle("-fx-text-fill: #555555;");
        g.add(note, 0, r, 2, 1);
        d.getDialogPane().setContent(g);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (d.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;

        settings.aiProvider = tg.getSelectedToggle() == rClaude ? "claude" : tg.getSelectedToggle() == rOpen ? "openai" : "ollama";
        settings.ollamaUrl = ollamaUrl.getText().trim().isEmpty() ? "http://localhost:11434" : ollamaUrl.getText().trim();
        try { settings.ollamaContext = Math.max(1024, Integer.parseInt(ctx.getText().trim())); } catch (NumberFormatException e) { /* garde l'ancienne valeur */ }
        settings.openaiUrl = openUrl.getText().trim();
        settings.claudeKey = claudeKey.getText().trim();
        settings.openaiKey = openKey.getText().trim();
        settings.save();
        assistant.newConversation();          // autre fournisseur : on repart d'une conversation vide
        assistant.reconnect();
    }

    private Button pick(TextField t, boolean dir) {
        Button b = new Button("…");
        b.setOnAction(e -> {
            File f;
            if (dir) f = new DirectoryChooser().showDialog(stage);
            else f = new FileChooser().showOpenDialog(stage);
            if (f != null) t.setText(f.getPath());
        });
        return b;
    }

    /** Liste des routines de la bibliotheque du projet (lignes de commentaire "; nom : ..."). */
    private void libraryHelp() {
        if (project == null) return;
        StringBuilder sb = new StringBuilder();
        try (Stream<Path> s = Files.walk(project.dir.resolve("lib"))) {
            for (Path f : s.filter(x -> x.toString().endsWith(".asm")).sorted().toList()) {
                sb.append("==== ").append(project.dir.relativize(f)).append('\n');
                for (String l : Files.readAllLines(f, StandardCharsets.ISO_8859_1))
                    if (l.matches(";\\s*[a-z_0-9]+\\s*:.*")) sb.append("  ").append(l.substring(1).trim()).append('\n');
            }
        } catch (Exception e) { sb.append(e.getMessage()); }
        TextArea ta = new TextArea(sb.toString());
        ta.setEditable(false);
        ta.getStyleClass().add("console");
        Stage w = new Stage();
        w.initOwner(stage);
        w.setTitle("Routines de la bibliothèque (" + (project.target.plus ? "CPC+ / GX4000" : "CPC") + ")");
        w.setScene(new Scene(ta, 820, 600));
        w.show();
    }

    /** Boite "A propos" : logo et mentions de l'auteur (Stephane ALONSO). */
    private void about() {
        Alert aboutAlert = new Alert(Alert.AlertType.INFORMATION);
        aboutAlert.initOwner(stage);
        aboutAlert.setTitle("À propos de GX Studio");
        aboutAlert.setHeaderText("GX Studio 0.14.1 - Environnement de Développement CPC / CPC+ / GX4000");
        ImageView logoView = new ImageView();
        try {
            logoView.setImage(new Image(getClass().getResourceAsStream("/fr/gxstudio/logo.jpeg")));
            logoView.setFitWidth(128);
            logoView.setPreserveRatio(true);
            logoView.setSmooth(true);
        } catch (Exception e) {
            System.err.println("Impossible de charger le logo : " + e.getMessage());
        }
        javafx.scene.text.Text copyrightText = new javafx.scene.text.Text("(c) 2026 ALONSO Stéphane [Fanou]");
        copyrightText.setStyle("-fx-font-family: 'Courier New'; -fx-font-weight: bold; -fx-fill: #333333;");
        javafx.scene.text.Text descriptionText = new javafx.scene.text.Text(
                "Enseignant & Développeur Passionné d'Architecture 8-bits.\n"
                + "Outil de cross-développement ASM / C optimisé pour Amstrad.\n\n"
                + "Assembleur : rasm (Édouard Bergé) - Compilateur C : SDCC\n"
                + "Moteur C : CPCteleraNext (Arnaud Bouche, d'après CPCtelera de F. Gallego)\n"
                + "Émulateur : Caprice32 - Interface : JavaFX, RichTextFX\n"
                + "Assistant IA : Ollama, Claude ou API compatible OpenAI, au choix");
        descriptionText.setStyle("-fx-text-alignment: center;");
        VBox contentBox = new VBox(15);
        contentBox.setAlignment(Pos.CENTER);
        contentBox.setPadding(new Insets(10, 10, 10, 10));
        contentBox.getChildren().addAll(logoView, copyrightText, descriptionText);
        aboutAlert.getDialogPane().setContent(contentBox);
        aboutAlert.getDialogPane().getStylesheets().add(getClass().getResource("/fr/gxstudio/studio.css").toExternalForm());
        aboutAlert.showAndWait();
    }

    private void alert(String s) {
        Alert a = new Alert(Alert.AlertType.INFORMATION, s);
        a.initOwner(stage);
        a.setHeaderText(null);
        a.showAndWait();
    }

    private void info(String title, String text) {
        Alert a = new Alert(Alert.AlertType.INFORMATION, text);
        a.initOwner(stage);
        a.setTitle(title);
        a.setHeaderText(null);
        a.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        a.showAndWait();
    }

    private void error(String what, Throwable e) {
        log("ERREUR " + what + " : " + e);
        Alert a = new Alert(Alert.AlertType.ERROR, what + " :\n" + e.getMessage());
        a.initOwner(stage);
        a.showAndWait();
    }

    // ================================================================ captures (tests / documentation)
    /**
     * Mode capture (tests, documentation) : ouvre le projet puis execute une liste d'actions :
     * "fichier[:ligne]" (relatif au projet) ouvre un fichier, "@bp:N" pose un point d'arret ligne N,
     * "@build" compile, "@shot:nom" enregistre une capture, "@new:nom" capture la boite "Nouveau projet",
     * "@props:nom" la boite des proprietes, "@bottom:N" choisit l'onglet du bas,
     * "@ai:question" ouvre l'assistant IA et envoie la question, "@aifix" demande la correction,
     * "@select:debut:fin" selectionne des lignes,
     * "@aiset:nom" capture ses reglages.
     */
    private String snapNewName;
    private int snapGame = -1;                  // captures : modele de jeu choisi dans Nouveau projet

    private void snapshotMode(Path project, Path outDir, List<String> actions) {
        openProject(project);
        List<Runnable> steps = new ArrayList<>();
        if (actions.isEmpty()) actions = List.of(this.project.mainFile, "@shot:ui1_main", "assets/sprites/vaisseau.spr", "@shot:ui2_vaisseau",
                "assets/sons/musique.snd", "@shot:ui3_musique", "assets/palettes/ecran.pal", "@shot:ui4_ecran",
                this.project.mainFile + ":120", "@bp:120", "@build", "@shot:ui9_build", "@clearbp");
        for (String act : actions) {
            if (act.startsWith("@shot:")) steps.add(() -> shot(outDir.resolve(act.substring(6) + ".png")));
            else if (act.startsWith("@bp:")) steps.add(() -> { if (current() instanceof AsmEditor a) a.toggleBreakpoint(Integer.parseInt(act.substring(4)) - 1); });
            else if (act.equals("@build")) { steps.add(() -> build(false)); steps.add(() -> { }); steps.add(() -> { }); steps.add(() -> { }); }
            else if (act.equals("@clearbp")) steps.add(this::clearBreakpoints);
            else if (act.equals("@run")) steps.add(() -> build(true));
            else if (act.startsWith("@wait:")) { for (int k = 0; k < Integer.parseInt(act.substring(6)) / 700; k++) steps.add(() -> { }); }
            else if (act.startsWith("@dbg:")) steps.add(() -> {
                switch (act.substring(5)) {
                    case "cont" -> debugPanel.cont();
                    case "pause" -> debugPanel.pause();
                    case "step" -> debugPanel.step();
                    case "over" -> debugPanel.stepOver();
                    case "out" -> debugPanel.stepOut();
                    case "analyze" -> debugPanel.analyzeCrash();
                    default -> { }
                }
            });
            else if (act.startsWith("@key:")) steps.add(() -> {          // @key:ligne:bit:0|1 (manette 1 = ligne 9)
                String[] k = act.split(":");
                if (debugPanel.client() != null) debugPanel.client().key(Integer.parseInt(k[1]), Integer.parseInt(k[2]), k[3].equals("1"));
            });
            else if (act.startsWith("@emushot:")) steps.add(() -> { if (debugPanel.client() != null) debugPanel.client().screenshot(outDir.resolve(act.substring(9) + ".png").toAbsolutePath().toString()); });
            else if (act.startsWith("@prof:")) steps.add(() -> debugPanel.profile(Integer.parseInt(act.substring(6))));
            else if (act.startsWith("@watch:")) steps.add(() -> { List<String> n = new ArrayList<>(debugPanel.watchNames()); n.add(act.substring(7)); debugPanel.setWatches(n); });
            else if (act.startsWith("@mem:")) steps.add(() -> debugPanel.setMemAddress(act.substring(5)));
            else if (act.equals("@stop")) steps.add(this::stopEmulator);
            else if (act.startsWith("@insert:")) steps.add(() -> {          // @insert:ligne:nombre (tests)
                String[] a = act.split(":");
                if (current() instanceof AsmEditor e) {
                    int n = Integer.parseInt(a[2]);
                    if (n >= 0) e.area.insertText(Integer.parseInt(a[1]) - 1, 0, "\n".repeat(n));
                    else e.area.deleteText(Integer.parseInt(a[1]) - 1, 0, Integer.parseInt(a[1]) - 1 - n, 0);
                }
            });
            else if (act.equals("@save")) steps.add(this::saveAll);
            else if (act.startsWith("@glisser:") || act.startsWith("@cliquer:")) steps.add(() -> {   // @glisser:x0:y0:x1:y1[:fin] @cliquer:x:y (editeur d'enigmes)
                String[] q = act.split(":");
                if (current() instanceof EnigmesEditor en) {
                    if (q[0].equals("@cliquer")) en.cliquer(Integer.parseInt(q[1]), Integer.parseInt(q[2]));
                    else en.glisser(Integer.parseInt(q[1]), Integer.parseInt(q[2]), Integer.parseInt(q[3]), Integer.parseInt(q[4]), q.length > 5);
                }
            });
            else if (act.startsWith("@menu:")) steps.add(() -> {           // @menu:bouton:article : article d'un bouton-menu de l'onglet (captures)
                String[] q = act.split(":", 3);
                Tab t = editors.getSelectionModel().getSelectedItem();
                if (t != null && t.getContent() != null)
                    for (javafx.scene.Node n : t.getContent().lookupAll(".menu-button"))
                        if (n instanceof MenuButton mb && q[1].equals(mb.getText()))
                            for (MenuItem mi : mb.getItems()) if (q[2].equals(mi.getText())) mi.fire();
            });
            else if (act.startsWith("@fire:")) steps.add(() -> {           // @fire:texte : clic sur un bouton de l'onglet courant (captures)
                Tab t = editors.getSelectionModel().getSelectedItem();
                if (t != null && t.getContent() != null) {
                    List<javafx.scene.Node> ns = new ArrayList<>(t.getContent().lookupAll(".button"));
                    ns.addAll(t.getContent().lookupAll(".toggle-button"));
                    for (javafx.scene.Node n : ns)
                        if (n instanceof ButtonBase b && act.substring(6).equals(b.getText())) { b.fire(); break; }
                }
            });
            else if (act.startsWith("@goto:")) steps.add(() -> {           // @goto:ligne:colonne
                String[] a2 = act.split(":");
                if (current() instanceof AsmEditor a) { a.gotoLineAndColumn(Integer.parseInt(a2[1]), Integer.parseInt(a2[2])); a.area.requestFocus(); }
            });
            else if (act.startsWith("@type:")) steps.add(() -> {           // @type:texte (frappe reelle, \n = Entree)
                if (current() instanceof AsmEditor a)
                    for (char ch : act.substring(6).replace("\\n", "\n").toCharArray())
                        javafx.event.Event.fireEvent(a.area, new KeyEvent(KeyEvent.KEY_TYPED, String.valueOf(ch), "", KeyCode.UNDEFINED, false, false, false, false));
            });
            else if (act.startsWith("@keys:")) steps.add(() -> {           // @keys:CTRL+SPACE,DOWN,ENTER...
                if (current() instanceof AsmEditor a)
                    for (String k : act.substring(6).split(",")) {
                        boolean ctrl = k.contains("CTRL+"), shift = k.contains("SHIFT+");
                        KeyCode code = KeyCode.valueOf(k.replace("CTRL+", "").replace("SHIFT+", ""));
                        javafx.event.Event.fireEvent(a.area, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, ctrl, false, false));
                    }
            });
            else if (act.startsWith("@xshot:")) steps.add(() -> {          // capture de tout l'ecran (fenetres surgissantes comprises)
                try {
                    Files.createDirectories(outDir);
                    new ProcessBuilder("import", "-window", "root", outDir.resolve(act.substring(7) + ".png").toString()).inheritIO().start().waitFor();
                } catch (Exception e) { System.err.println("capture : " + e); }
            });
            else if (act.startsWith("@find:")) steps.add(() -> { if (current() instanceof AsmEditor a) { a.area.selectRange(0, 0); a.showFind(act.startsWith("@find:R")); a.setFindText(act.substring(act.startsWith("@find:R") ? 7 : 6)); a.findNext(true); } });
            else if (act.startsWith("@psearch:")) steps.add(() -> searchProjectRun(act.substring(9), false, true, false, true));
            else if (act.startsWith("@def:")) steps.add(() -> {
                String[] a2 = act.split(":");
                if (current() instanceof AsmEditor a) { a.gotoLineAndColumn(Integer.parseInt(a2[1]), Integer.parseInt(a2[2])); gotoDefinition(); }
            });
            else if (act.startsWith("@scroll:")) steps.add(() -> {         // @scroll:h:v (0 a 1) : vues defilantes de l'onglet courant
                String[] a2 = act.split(":");
                Tab t = editors.getSelectionModel().getSelectedItem();
                if (t != null && t.getContent() != null)
                    for (javafx.scene.Node n : t.getContent().lookupAll(".scroll-pane"))
                        if (n instanceof ScrollPane sp) { sp.setHvalue(Double.parseDouble(a2[1])); sp.setVvalue(Double.parseDouble(a2[2])); }
            });
            else if (act.startsWith("@bottom:")) steps.add(() -> bottom.getSelectionModel().select(Integer.parseInt(act.substring(8))));
            else if (act.startsWith("@select:")) steps.add(() -> {             // @select:debut:fin (lignes de l'editeur de code)
                String[] q = act.split(":");
                if (current() instanceof AsmEditor e) e.area.selectRange(Integer.parseInt(q[1]) - 1, 0, Integer.parseInt(q[2]), 0);
            });
            else if (act.equals("@aiinsert")) steps.add(() -> assistant.insertCode());   // bouton « Inserer le code »
            else if (act.equals("@aifix")) steps.add(() -> assistant.askFix());        // bouton « Corriger avec la bibliotheque »
            else if (act.startsWith("@ai:")) steps.add(() -> { showAssistant(); assistant.submit(act.substring(4).replace("\\n", "\n")); });
            else if (act.startsWith("@new:") || act.startsWith("@newc:") || act.startsWith("@props:") || act.startsWith("@about:") || act.startsWith("@aiset:")
                    || act.startsWith("@banks:") || act.startsWith("@settings:") || act.startsWith("@newcpct:")) steps.add(() -> {
                String name = act.substring(act.indexOf(':') + 1);
                if (act.startsWith("@newc:")) {                 // @newc:fichier[:nom du jeu]
                    String[] q = name.split(":", 2);
                    name = q[0];
                    snapNewName = q.length > 1 ? q[1] : "Casse-Brique C";
                    int at = snapNewName.indexOf('@');                // @newc:fichier:Nom@platform
                    if (at > 0) {
                        String gname = snapNewName.substring(at + 1);
                        snapNewName = snapNewName.substring(0, at);
                        for (int gi = 0; gi < ProjectFactory.GAMES.size(); gi++) if (ProjectFactory.GAMES.get(gi)[0].equals(gname)) snapGame = gi;
                    }
                }
                final String shotName = name;
                PauseTransitionHelper.after(900, () -> {
                    for (Window w : new ArrayList<>(Window.getWindows()))
                        if (w != stage && w instanceof Stage st) {
                            try {
                                WritableImage im = st.getScene().snapshot(null);
                                Files.createDirectories(outDir);
                                ImageIO.write(SwingFXUtils.fromFXImage(im, null), "png", outDir.resolve(shotName + ".png").toFile());
                            } catch (Exception e) { System.err.println("capture : " + e); }
                            st.close();
                        }
                });
                if (act.startsWith("@newcpct")) { snapCpct = true; newProject(); }
                else if (act.startsWith("@banks")) cartBanks();
                else if (act.startsWith("@settings")) settingsDialog();
                else if (act.startsWith("@new")) newProject(); else if (act.startsWith("@about")) about();
                else if (act.startsWith("@aiset")) aiSettingsDialog(); else projectProperties();
            });
            else {
                String f = act;
                int line = 0;
                int c = act.lastIndexOf(':');
                if (c > 1) { f = act.substring(0, c); line = Integer.parseInt(act.substring(c + 1)); }
                Path path = project.resolve(f);
                int ln = line;
                steps.add(() -> openFile(path, ln));
            }
        }
        steps.add(() -> { stopEmulator(); Platform.exit(); });
        runSteps(steps, 0);
    }

    private void runSteps(List<Runnable> steps, int i) {
        if (i >= steps.size()) return;
        // runLater : une boite de dialogue (showAndWait) est interdite pendant une animation
        PauseTransitionHelper.after(700, () -> Platform.runLater(() -> { steps.get(i).run(); runSteps(steps, i + 1); }));
    }

    private void shot(Path f) {
        try {
            Files.createDirectories(f.getParent());
            WritableImage im = stage.getScene().snapshot(null);
            ImageIO.write(SwingFXUtils.fromFXImage(im, null), "png", f.toFile());
        } catch (Exception e) { System.err.println("capture : " + e); }
    }

    static class PauseTransitionHelper {
        static void after(int ms, Runnable r) {
            javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.millis(ms));
            p.setOnFinished(e -> r.run());
            p.play();
        }
    }
}
