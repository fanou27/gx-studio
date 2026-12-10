package fr.gxstudio.ui;

import fr.gxstudio.model.*;
import fr.gxstudio.model.Enquete.Section;
import javafx.application.Platform;
import javafx.geometry.*;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.canvas.*;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;
import java.util.stream.Stream;

/**
 * Editeur d'enigmes (0.12.0) : l'enquete d'un jeu d'aventure isometrique (assets/enigmes/enquete.txt)
 * sans ecrire une ligne de code ni de texte a la main.
 * <ul>
 * <li>a gauche : les elements de l'enquete (reglages, fins, drapeaux, objets, indices, regles,
 *     obstacles, decors, encres), filtres par salle ;</li>
 * <li>au milieu : l'image de la salle (assets/salles), avec son repere (grille, obstacles, portes),
 *     les zones des regles, les objets, les decors animes et le depart du heros. On y dessine une
 *     zone a la souris, on y place un objet ou un decor d'un clic ; un clic sur une zone la choisit ;</li>
 * <li>a droite : le formulaire de l'element choisi (listes deroulantes pour les drapeaux, objets,
 *     indices, sons, salles et portes ; nombre de caracteres des textes) ;</li>
 * <li>« Texte » : le fichier tel quel, pour qui prefere l'ecrire ; « Verifier » : enregistre et lance
 *     lib/aventure/outils/GenEnigmes.java (les erreurs s'affichent en bas, double-clic : l'element).</li>
 * </ul>
 * Le fichier est reecrit sans rien perdre (commentaires, ordre, lignes non touchees : model/Enquete).
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class EnigmesEditor extends EditorTab {

    private final Supplier<Project> project;
    private final Supplier<Palette> sprPal;
    private Enquete doc;
    private PlanSalles plan;
    private Section sel;
    private int salleVue = 1;
    private long diskTime;

    // ---- interface
    private final TreeView<Object> arbre = new TreeView<>();
    private final ComboBox<Object> filtre = new ComboBox<>();
    private final Canvas cv = new Canvas();
    private final VBox form = new VBox(8);
    private final Label coord = new Label(" "), aideVue = new Label();
    private final ListView<String> messages = new ListView<>();
    private final TextArea texte = new TextArea();
    private final ToggleButton modeTexte = new ToggleButton("Texte");
    private final CheckBox voirRepere = new CheckBox("Repère"), voirTout = new CheckBox("Toutes les zones");
    private final BorderPane centre = new BorderPane();
    private SplitPane vueEtForm;
    private double z = 2;                                   // zoom : 1 point du mode 0 = 2z x z pixels
    private boolean zoomAuto = true;                        // le zoom suit la largeur de la vue (jusqu'a + / -)

    // ---- outils de la vue (dessiner une zone, placer un point)
    private enum Outil { AUCUN, ZONE, CASES, POINT, PIXEL }
    private Outil outil = Outil.AUCUN;
    private Consumer<int[]> quandFini;
    private double[] dragDebut, dragFin;

    // ---- images
    private final Map<Path, Image> images = new HashMap<>();
    private final Map<String, Sprite> sprites = new HashMap<>();

    public EnigmesEditor(Path file, Supplier<Project> project, Supplier<Palette> sprPal) throws Exception {
        super(file);
        this.project = project;
        this.sprPal = sprPal;
        setText("Énigmes : " + file.getFileName());
        dirty.addListener((o, a, d) -> setText((d ? "* " : "") + "Énigmes : " + file.getFileName()));
        charger();

        // ---- barre d'outils
        MenuButton nouveau = new MenuButton("Nouveau");
        nouveau.getItems().addAll(
                item("Règle : Tir 2 dans une zone", () -> nouvelle("regle", "tir2")),
                item("Règle : porte (sortie)", () -> nouvelle("regle", "sortie")),
                item("Règle : piège (position)", () -> nouvelle("regle", "position")),
                item("Règle : à une heure", () -> nouvelle("regle", "heure")),
                item("Règle : toutes les N images", () -> nouvelle("regle", "periode")),
                new SeparatorMenuItem(),
                item("Indice", () -> nouvelle("indice", null)),
                item("Objet", this::nouvelObjet),
                item("Drapeau", this::nouveauDrapeau),
                new SeparatorMenuItem(),
                item("Décor animé (sprite)", () -> nouvelle("decor", null)),
                item("Obstacle (cases bloquées)", () -> nouvelle("obstacle", null)),
                item("Encre qui change", () -> nouvelle("encre", null)));
        Button dup = new Button("Dupliquer"), sup = new Button("Supprimer"), haut = new Button("▲"), bas = new Button("▼");
        dup.setOnAction(e -> dupliquer());
        sup.setOnAction(e -> supprimer());
        haut.setOnAction(e -> deplacer(-1));
        bas.setOnAction(e -> deplacer(1));
        haut.setTooltip(new Tooltip("Monter : pour Tir 2, la première règle qui convient agit"));
        bas.setTooltip(new Tooltip("Descendre"));
        Button verif = new Button("Vérifier");
        verif.setTooltip(new Tooltip("Enregistre, puis contrôle l'enquête (GenEnigmes) : salles, portes, objets, sons, textes"));
        verif.setOnAction(e -> verifier());
        modeTexte.setTooltip(new Tooltip("Le fichier enquete.txt tel quel"));
        modeTexte.setOnAction(e -> basculerTexte());
        filtre.setOnAction(e -> { remplirArbre(); Object f = filtre.getValue(); if (f instanceof PlanSalles.Salle s) { salleVue = s.numero; dessiner(); } });
        filtre.setTooltip(new Tooltip("N'afficher que ce qui concerne une salle"));
        Button zp = new Button("+"), zm = new Button("−");
        zp.setOnAction(e -> { zoomAuto = false; if (z < 6) { z = Math.floor(z) + 1; dessiner(); } });
        zm.setOnAction(e -> { zoomAuto = false; if (z > 1) { z = Math.ceil(z) - 1; dessiner(); } });
        voirRepere.setSelected(true);
        voirRepere.setOnAction(e -> dessiner());
        voirTout.setSelected(true);
        voirTout.setOnAction(e -> dessiner());
        ToolBar tb = new ToolBar(nouveau, dup, sup, haut, bas, new Separator(), new Label("Salle :"), filtre,
                new Separator(), voirRepere, voirTout, new Label("Zoom"), zm, zp, new Separator(), verif, modeTexte);

        // ---- arbre
        arbre.setShowRoot(false);
        arbre.setCellFactory(t -> new TreeCell<>() {
            @Override protected void updateItem(Object it, boolean empty) {
                super.updateItem(it, empty);
                setText(empty || it == null ? null : libelle(it));
                setStyle(it instanceof String ? "-fx-font-weight: bold" : "");
            }
        });
        arbre.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null && b.getValue() instanceof Section s && s != sel) choisir(s, false);
        });
        arbre.setPrefWidth(250);

        // ---- vue de la salle
        StackPane fond = new StackPane(cv);
        fond.setAlignment(Pos.TOP_LEFT);
        fond.setStyle("-fx-background-color: #202028");
        ScrollPane sv = new ScrollPane(fond);
        sv.viewportBoundsProperty().addListener((o, a, b) -> {
            if (!zoomAuto) return;
            double nz = Math.max(1, Math.min(6, Math.floor((b.getWidth() - 4) / 320 * 4) / 4));
            if (nz != z) { z = nz; dessiner(); }
        });
        aideVue.setWrapText(true);
        aideVue.setStyle("-fx-text-fill: #2060c0");
        VBox vue = new VBox(4, sv, coord, aideVue);
        VBox.setVgrow(sv, Priority.ALWAYS);
        vue.setPadding(new Insets(4));
        cv.setOnMousePressed(this::souris);
        cv.setOnMouseDragged(this::souris);
        cv.setOnMouseReleased(this::souris);
        cv.setOnMouseMoved(this::survol);

        form.setPadding(new Insets(8));
        ScrollPane sf = new ScrollPane(form);
        sf.setFitToWidth(true);
        sf.setPrefWidth(430);
        vueEtForm = new SplitPane(vue, sf);
        vueEtForm.setDividerPositions(0.63);
        centre.setCenter(vueEtForm);

        texte.setFont(Font.font("Monospaced", 13));
        texte.textProperty().addListener((o, a, b) -> { if (modeTexte.isSelected()) dirty.set(true); });

        messages.setPrefHeight(70);
        messages.setOnMouseClicked(e -> { if (e.getClickCount() == 2) allerAuMessage(messages.getSelectionModel().getSelectedItem()); });
        messages.setPlaceholder(new Label("« Vérifier » contrôle l'enquête ; les erreurs s'affichent ici."));

        SplitPane gauche = new SplitPane(arbre, centre);
        gauche.setDividerPositions(0.16);
        SplitPane.setResizableWithParent(arbre, false);
        BorderPane bp = new BorderPane(gauche, tb, null, messages, null);
        setContent(bp);
        remplirFiltre();
        remplirArbre();
        Section premiere = doc.deType("regle").isEmpty() ? doc.premiere("jeu") : doc.deType("regle").get(0);
        if (premiere != null) choisir(premiere, true);
        else dessiner();
    }

    private static MenuItem item(String t, Runnable r) { MenuItem m = new MenuItem(t); m.setOnAction(e -> r.run()); return m; }

    private Path racine() { return project.get() != null ? project.get().dir : file.getParent().getParent().getParent(); }

    private void charger() throws IOException {
        doc = Enquete.lire(file);
        plan = PlanSalles.lire(racine());
        if (!plan.salles.isEmpty() && !plan.salles.containsKey(salleVue)) salleVue = plan.salles.firstKey();
        diskTime = Files.getLastModifiedTime(file).toMillis();
    }

    // ================================================================ fichier
    @Override public void save() throws Exception {
        if (modeTexte.isSelected()) doc = Enquete.lire(texte.getText());
        doc.ecrire(file);
        diskTime = Files.getLastModifiedTime(file).toMillis();
        dirty.set(false);
    }

    @Override public boolean changedOnDisk() {
        try { return Files.getLastModifiedTime(file).toMillis() != diskTime; } catch (IOException e) { return false; }
    }

    @Override public void reloadFromDisk() throws Exception {
        String nom = sel != null ? sel.entete() : null;
        charger();
        dirty.set(false);
        remplirFiltre();
        remplirArbre();
        Section s = null;
        for (Section x : doc.sections) if (x.entete().equals(nom)) s = x;
        if (s != null) choisir(s, true); else { sel = null; form.getChildren().clear(); dessiner(); }
        if (modeTexte.isSelected()) texte.setText(doc.texte());
    }

    @Override public void keepEditor() {
        try { diskTime = Files.getLastModifiedTime(file).toMillis(); } catch (IOException ignored) { }
    }

    @Override public void refresh() { sprites.clear(); images.clear(); agrandies.clear(); plan = PlanSalles.lire(racine()); dessiner(); }

    /** va a l'element qui contient la ligne n du fichier (message de compilation) */
    public void allerALaLigne(int n) {
        doc.texte();                                       // numerote les lignes
        Section s = doc.sectionALaLigne(n);
        if (s != null) {
            if (modeTexte.isSelected()) { modeTexte.setSelected(false); basculerTexte(); }
            choisir(s, true);
        }
    }

    private void modifie() {
        dirty.set(true);
        arbre.refresh();
        dessiner();
    }

    private void basculerTexte() {
        if (modeTexte.isSelected()) {
            boolean d = dirty.get();
            texte.setText(doc.texte());
            dirty.set(d);
            centre.setCenter(texte);
        } else {
            String nom = sel != null ? sel.entete() : null;
            doc = Enquete.lire(texte.getText());
            remplirArbre();
            Section s = null;
            for (Section x : doc.sections) if (x.entete().equals(nom)) s = x;
            centre.setCenter(vueEtForm);
            if (s != null) choisir(s, true); else { sel = null; form.getChildren().clear(); dessiner(); }
        }
    }

    // ================================================================ arbre et filtre
    private static final String[][] GROUPES = {
            { "jeu", "Réglages du jeu" }, { "fins", "Fins (victoire, minuit)" }, { "drapeaux", "Drapeaux" }, { "objets", "Objets" },
            { "indice", "Indices (carnet)" }, { "regle", "Règles" }, { "obstacle", "Obstacles" }, { "decor", "Décors animés" },
            { "encre", "Encres qui changent" } };

    private void remplirFiltre() {
        Object v = filtre.getValue();
        filtre.getItems().setAll("Toutes");
        filtre.getItems().addAll(plan.salles.values());
        filtre.setValue(v != null && filtre.getItems().contains(v) ? v : "Toutes");
    }

    private int salleFiltre() { return filtre.getValue() instanceof PlanSalles.Salle s ? s.numero : -1; }

    private void remplirArbre() {
        TreeItem<Object> r = new TreeItem<>("");
        int f = salleFiltre();
        TreeItem<Object> aChoisir = null;
        for (String[] g : GROUPES) {
            TreeItem<Object> gi = new TreeItem<>(g[1]);
            gi.setExpanded(true);
            for (Section s : doc.deType(g[0])) {
                boolean parSalle = Set.of("regle", "obstacle", "decor", "encre").contains(g[0]);
                if (f >= 0 && parSalle && s.salle() != f && s.salle() >= 0) continue;
                TreeItem<Object> it = new TreeItem<>(s);
                gi.getChildren().add(it);
                if (s == sel) aChoisir = it;
            }
            if (Set.of("jeu", "fins", "drapeaux", "objets").contains(g[0]) && gi.getChildren().size() == 1) {
                // une seule section : elle remplace son groupe
                TreeItem<Object> seul = new TreeItem<>(gi.getChildren().get(0).getValue());
                if (seul.getValue() == sel) aChoisir = seul;
                gi = seul;
            }
            r.getChildren().add(gi);
        }
        arbre.setRoot(r);
        if (aChoisir != null) arbre.getSelectionModel().select(aChoisir);
    }

    private String libelle(Object it) {
        if (it instanceof String s) return s;
        Section s = (Section) it;
        String n = s.nom == null || s.nom.isEmpty() ? "" : s.nom;
        switch (s.type) {
            case "jeu": return "Réglages du jeu";
            case "fins": return "Fins (victoire, minuit)";
            case "drapeaux": return "Drapeaux (" + doc.drapeaux().size() + ")";
            case "objets": return "Objets (" + doc.objets().size() + ")";
            case "indice": return n + (s.get("titre") != null ? " : " + s.get("titre") : "");
            case "regle": {
                String q = s.get("quand");
                String quoi = q == null ? "?" : q.split("\\s+")[0];
                String ic = switch (quoi) { case "tir2" -> "Tir 2"; case "sortie" -> "porte " + q.substring(6).strip();
                    case "position" -> "piège"; case "heure" -> "à " + q.substring(5).strip() + " min"; case "periode" -> "période"; default -> quoi; };
                return (s.salle() > 0 ? "s" + s.salle() + " · " : "") + ic + " · " + n;
            }
            default: return (s.salle() > 0 ? "s" + s.salle() + " · " : "") + n;
        }
    }

    // ================================================================ choix d'un element
    private void choisir(Section s, boolean arbreAussi) {
        sel = s;
        annulerOutil();
        if (s.salle() > 0 && plan.salles.containsKey(s.salle())) salleVue = s.salle();
        if (s.type.equals("objets")) {                       // la salle du premier objet pose (si la vue n'en a aucun)
            Integer premier = null;
            boolean ici = false;
            for (Enquete.Ligne li : s.lignes) {
                if (li.estCommentaire()) continue;
                String[] p = li.val.split(";");
                if (p.length < 3) continue;
                String[] q = Enquete.sansAccent(p[2].strip().toLowerCase(Locale.ROOT)).split("\\s+");
                if (q.length < 4 || !q[0].equals("salle")) continue;
                int n = parse(q[1], -1);
                if (premier == null) premier = n;
                if (n == salleVue) ici = true;
            }
            if (!ici && premier != null && plan.salles.containsKey(premier)) salleVue = premier;
        }
        if (arbreAussi) remplirArbre();
        construireFormulaire();
        dessiner();
    }

    // ================================================================ formulaires
    private void construireFormulaire() {
        form.getChildren().clear();
        if (sel == null) return;
        Label titre = new Label(titreType(sel.type));
        titre.setStyle("-fx-font-weight: bold; -fx-font-size: 15px");
        form.getChildren().add(titre);
        switch (sel.type) {
            case "regle" -> formRegle();
            case "indice" -> formIndice();
            case "objets" -> formObjets();
            case "drapeaux" -> formDrapeaux();
            case "decor" -> formDecor();
            case "obstacle" -> formObstacle();
            case "encre" -> formEncre();
            default -> formCles();
        }
        pasCoupe(form);
    }

    /** libelles, boutons et cases a cocher gardent leur largeur (jamais « ... ») */
    private static void pasCoupe(Node n) {
        if (n instanceof Label || n instanceof Button || n instanceof CheckBox) ((Region) n).setMinWidth(Region.USE_PREF_SIZE);
        if (n instanceof Spinner<?> sp) sp.setMinWidth(70);
        if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) pasCoupe(c);
    }

    private static String titreType(String t) {
        return switch (t) {
            case "regle" -> "Règle : QUAND ... SI ... ALORS ...";
            case "indice" -> "Indice (une ligne du carnet d'enquête)";
            case "objets" -> "Objets (nom affiché ; sprite ; salle de départ)";
            case "drapeaux" -> "Drapeaux (ce qui s'est passé : vrai ou faux)";
            case "decor" -> "Décor animé (un sprite posé sur la salle)";
            case "obstacle" -> "Obstacle (cases où l'on ne passe pas)";
            case "encre" -> "Encre qui change (une couleur de la salle)";
            case "jeu" -> "Réglages du jeu";
            case "fins" -> "Les fins";
            default -> t;
        };
    }

    private TextField champNom(String aide) {
        TextField t = new TextField(sel.nom);
        t.setTooltip(new Tooltip(aide));
        t.textProperty().addListener((o, a, b) -> {
            String old = sel.nom;
            sel.renommer(b.strip());
            if (sel.type.equals("indice")) renommerPartout(old, sel.nom);
            modifie();
        });
        return t;
    }

    private GridPane grille() {
        GridPane g = new GridPane();
        g.setHgap(6);
        g.setVgap(6);
        ColumnConstraints c0 = new ColumnConstraints();
        c0.setMinWidth(Region.USE_PREF_SIZE);              // les libelles ne sont jamais coupes
        g.getColumnConstraints().add(c0);
        return g;
    }

    private ComboBox<Object> comboSalle(int val, IntConsumer change) {
        ComboBox<Object> c = new ComboBox<>();
        c.getItems().addAll(plan.salles.values());
        PlanSalles.Salle s = plan.salles.get(val);
        if (s != null) c.setValue(s);
        else if (val > 0) { c.getItems().add("salle " + val + " (absente de salles.txt)"); c.setValue(c.getItems().get(c.getItems().size() - 1)); }
        c.setOnAction(e -> { if (c.getValue() instanceof PlanSalles.Salle x) change.accept(x.numero); });
        return c;
    }

    private Spinner<Integer> spin(int min, int max, int val, IntConsumer change) {
        Spinner<Integer> s = new Spinner<>(min, max, Math.max(min, Math.min(max, val)));
        s.setEditable(true);
        s.setPrefWidth(76);
        s.valueProperty().addListener((o, a, b) -> { if (b != null) change.accept(b); });
        return s;
    }

    /** un texte du jeu : lignes de 40 caracteres au plus (\n = a la ligne) ; compteur en direct */
    private Node champTexte(String val, int maxLignes, int largeur, Consumer<String> change) {
        TextArea t = new TextArea(val == null ? "" : val.replace("\\n", "\n"));
        t.setPrefRowCount(Math.min(maxLignes, 6));
        t.setWrapText(false);
        t.setFont(Font.font("Monospaced", 12));
        Label n = new Label();
        Runnable compte = () -> {
            String[] ls = t.getText().split("\n", -1);
            int max = 0;
            for (String l : ls) max = Math.max(max, l.length());
            boolean ok = ls.length <= maxLignes && max <= largeur;
            n.setText(ls.length + "/" + maxLignes + " ligne(s), " + max + "/" + largeur + " caractères" + (ok ? "" : "  : trop long !"));
            n.setStyle(ok ? "-fx-text-fill: #707070" : "-fx-text-fill: #c02020; -fx-font-weight: bold");
        };
        compte.run();
        t.textProperty().addListener((o, a, b) -> { compte.run(); change.accept(b.replace("\n", "\\n")); });
        return new VBox(2, t, n);
    }

    // ---------------------------------------------------------------- regle
    private void formRegle() {
        GridPane g = grille();
        int r = 0;
        g.addRow(r++, new Label("Nom :"), champNom("Le nom de la règle (pour s'y retrouver)"));
        String q = sel.get("quand") == null ? "tir2" : sel.get("quand");
        String[] qp = q.strip().split("\\s+");
        String quoi = qp[0];
        ComboBox<String> cq = new ComboBox<>();
        cq.getItems().addAll("tir2", "sortie", "position", "heure", "periode");
        cq.setValue(quoi);
        cq.setConverter(conv(Map.of("tir2", "Tir 2 (examiner, utiliser)", "sortie", "pousser une porte", "position", "marcher dans une zone (piège)",
                "heure", "à une heure (toutes les salles)", "periode", "toutes les N images (dans la salle)")));
        cq.setOnAction(e -> {
            String n = cq.getValue();
            String v = switch (n) {
                case "tir2" -> "tir2 zone 20 20 43 43";
                case "position" -> "position zone 20 20 43 43";
                case "sortie" -> { PlanSalles.Salle s = plan.salles.get(salleVue); yield "sortie " + (s != null && !s.portes.isEmpty() ? s.portes.get(0).code() : "N0"); }
                case "heure" -> "heure 30";
                default -> "periode 50";
            };
            sel.set("quand", v);
            if (n.equals("heure")) sel.set("salle", null);
            else if (sel.get("salle") == null) sel.set("salle", "" + salleVue);
            modifie();
            construireFormulaire();
        });
        if (!quoi.equals("heure")) g.addRow(r++, new Label("Salle :"), comboSalle(sel.salle(), n -> { sel.set("salle", "" + n); salleVue = n; modifie(); construireFormulaire(); }));
        g.addRow(r++, new Label("QUAND :"), cq);
        form.getChildren().add(g);

        switch (quoi) {
            case "tir2", "position" -> {
                int[] zn = { 0, 0, 63, 63 };
                boolean toute = qp.length < 6;
                if (!toute) for (int i = 0; i < 4; i++) try { zn[i] = Integer.parseInt(qp[2 + i]); } catch (Exception ignored) { }
                form.getChildren().add(editeurZone(zn, quoi.equals("tir2"), toute, (v, t) ->
                        sel.set("quand", quoi + (t ? "" : " zone " + v[0] + " " + v[1] + " " + v[2] + " " + v[3]))));
                aide(quoi.equals("tir2")
                        ? "Tir 2 relâché dans la zone : les règles de la salle sont essayées dans l'ordre de la liste, la première qui convient agit (▲ ▼ pour l'ordre)."
                        : "À chaque image où le héros est dans la zone : la première règle « piège » qui convient agit (souvent : place / va + pénalité).");
            }
            case "sortie" -> {
                PlanSalles.Salle s = plan.salles.get(sel.salle());
                ComboBox<String> cp = new ComboBox<>();
                if (s != null) for (PlanSalles.Porte p : s.portes) cp.getItems().add(p.code() + "  → " + p.vers);
                String cur = qp.length > 1 ? qp[1].toUpperCase(Locale.ROOT) : "";
                for (String it : cp.getItems()) if (it.startsWith(cur + " ")) cp.setValue(it);
                if (cp.getValue() == null && !cur.isEmpty()) { cp.getItems().add(cur + "  (pas dans salles.txt)"); cp.setValue(cp.getItems().get(cp.getItems().size() - 1)); }
                cp.setOnAction(e -> { if (cp.getValue() != null) { sel.set("quand", "sortie " + cp.getValue().substring(0, 2)); modifie(); } });
                form.getChildren().add(new HBox(6, new Label("Porte :"), cp));
                aide("Quand le héros pousse cette porte : TOUTES les règles « porte » qui conviennent agissent ; l'action « bloque » l'empêche de passer.");
            }
            case "heure" -> {
                int m = qp.length > 1 ? parse(qp[1], 30) : 30;
                form.getChildren().add(new HBox(6, new Label("Minute (après le début) :"), spin(0, 99, m, v -> { sel.set("quand", "heure " + v); modifie(); })));
                aide("À cette minute de jeu, où que soit le héros (ex. 55 : « plus que cinq minutes »).");
            }
            default -> {
                int m = qp.length > 1 ? parse(qp[1], 50) : 50;
                form.getChildren().add(new HBox(6, new Label("Toutes les"), spin(1, 255, m, v -> { sel.set("quand", "periode " + v); modifie(); }), new Label("images (50 = 1 seconde)")));
                aide("Dans la salle, à intervalles réguliers (un tic-tac, une goutte...).");
            }
        }
        form.getChildren().add(new Separator());
        form.getChildren().add(editeurConditions("SI (toutes vraies) :", "si"));
        form.getChildren().add(new Separator());
        form.getChildren().add(editeurActions());
    }

    private void aide(String t) {
        Label l = new Label(t);
        l.setWrapText(true);
        l.setStyle("-fx-text-fill: #606060; -fx-font-style: italic");
        form.getChildren().add(l);
    }

    private interface ZoneChange { void accepte(int[] v, boolean toute); }

    /** x0 y0 x1 y1 (1/8 de case) + « Dessiner sur l'image » ; toute = toute la salle (tir2 seul) */
    private Node editeurZone(int[] zn, boolean peutEtreToute, boolean toute, ZoneChange change) {
        GridPane g = grille();
        List<Spinner<Integer>> sp = new ArrayList<>();
        CheckBox ct = new CheckBox("toute la salle");
        Runnable maj = () -> {
            int[] v = new int[4];
            for (int i = 0; i < 4; i++) v[i] = sp.get(i).getValue();
            if (v[0] > v[2]) { int t = v[0]; v[0] = v[2]; v[2] = t; }
            if (v[1] > v[3]) { int t = v[1]; v[1] = v[3]; v[3] = t; }
            change.accepte(v, ct.isSelected());
            modifie();
        };
        for (int i = 0; i < 4; i++) { Spinner<Integer> s = spin(0, 63, zn[i], v -> maj.run()); sp.add(s); }
        g.addRow(0, new Label("de x"), sp.get(0), new Label("y"), sp.get(1));
        g.addRow(1, new Label("à x"), sp.get(2), new Label("y"), sp.get(3));
        Button des = new Button("Dessiner la zone sur l'image");
        des.setOnAction(e -> outil(Outil.ZONE, "Faites glisser la souris sur le sol de la salle pour dessiner la zone (Échap : annuler).", v -> {
            ct.setSelected(false);
            for (int i = 0; i < 4; i++) sp.get(i).getValueFactory().setValue(v[i]);
            maj.run();
        }));
        ct.setSelected(toute);
        ct.setOnAction(e -> { for (Spinner<Integer> s : sp) s.setDisable(ct.isSelected()); maj.run(); });
        for (Spinner<Integer> s : sp) s.setDisable(toute);
        VBox v = new VBox(6, new Label("Zone (positions au sol, 1/8 de case : 0 à 63) :"), g, des);
        if (peutEtreToute) v.getChildren().add(ct);
        return v;
    }

    // ---------------------------------------------------------------- conditions
    private static final Map<String, String> COND = new LinkedHashMap<>();
    static {
        COND.put("drapeau", "drapeau");
        COND.put("indice", "indice trouvé");
        COND.put("main", "objet en main");
        COND.put("possede", "objet possédé");
        COND.put("clignotant", "clignotant allumé");
        COND.put("pousse", "manette poussée vers");
    }

    /** liste des conditions (cle « si » : une condition par ligne) */
    private Node editeurConditions(String titre, String cle) {
        VBox lignes = new VBox(4);
        List<String> conds = new ArrayList<>();
        for (String v : sel.tous(cle)) for (String c : v.split(";")) if (!c.isBlank()) conds.add(c.strip());
        Runnable[] enregistrer = new Runnable[1];
        List<Supplier<String>> lecteurs = new ArrayList<>();
        enregistrer[0] = () -> {
            List<String> v = new ArrayList<>();
            for (Supplier<String> l : lecteurs) { String s = l.get(); if (s != null) v.add(s); }
            sel.setTous(cle, v);
            modifie();
        };
        Consumer<String> ajouterLigne = new Consumer<>() {
            @Override public void accept(String c) {
                String[] p = c.split("\\s+");
                boolean non = p[0].equals("non") || p[0].equals("pas");
                String mot = non && p.length > 1 ? p[1] : p[0];
                mot = Enquete.sansAccent(mot.toLowerCase(Locale.ROOT));
                String arg = (non ? 2 : 1) < p.length ? p[non ? 2 : 1] : "";
                CheckBox cn = new CheckBox("non");
                cn.setMinWidth(Region.USE_PREF_SIZE);
                cn.setSelected(non);
                ComboBox<String> ct = new ComboBox<>();
                ct.getItems().addAll(COND.keySet());
                ct.setConverter(conv(COND));
                ct.setValue(COND.containsKey(mot) ? mot : "drapeau");
                ComboBox<String> ca = new ComboBox<>();
                ca.setEditable(false);
                Runnable remplir = () -> {
                    String t = ct.getValue();
                    List<String> l = switch (t) {
                        case "drapeau" -> doc.drapeaux();
                        case "indice" -> doc.indices();
                        case "main", "possede" -> doc.objets();
                        case "pousse" -> List.of("gauche", "droite", "haut", "bas");
                        default -> List.of();
                    };
                    ca.getItems().setAll(l);
                    ca.setVisible(!l.isEmpty());
                    if (ca.getValue() == null || !l.contains(ca.getValue())) ca.setValue(l.isEmpty() ? null : l.get(0));
                };
                remplir.run();
                if (ca.getItems().contains(arg)) ca.setValue(arg);
                else if (!arg.isEmpty()) { ca.getItems().add(arg); ca.setValue(arg); }
                Button x = new Button("✕");
                HBox h = new HBox(4, cn, ct, ca, x);
                h.setAlignment(Pos.CENTER_LEFT);
                Supplier<String> lect = () -> (cn.isSelected() ? "non " : "") + ct.getValue() + (ca.isVisible() && ca.getValue() != null ? " " + ca.getValue() : "");
                lecteurs.add(lect);
                x.setOnAction(e -> { lignes.getChildren().remove(h); lecteurs.remove(lect); enregistrer[0].run(); });
                cn.setOnAction(e -> enregistrer[0].run());
                ct.setOnAction(e -> { remplir.run(); enregistrer[0].run(); });
                ca.setOnAction(e -> enregistrer[0].run());
                lignes.getChildren().add(h);
            }
        };
        for (String c : conds) ajouterLigne.accept(c);
        Button plus = new Button("+ condition");
        plus.setOnAction(e -> { ajouterLigne.accept(doc.drapeaux().isEmpty() ? "clignotant" : "drapeau " + doc.drapeaux().get(0)); enregistrer[0].run(); });
        Label t = new Label(titre);
        t.setStyle("-fx-font-weight: bold");
        Label vide = new Label("(aucune : toujours)");
        vide.setStyle("-fx-text-fill: #808080");
        vide.visibleProperty().bind(javafx.beans.binding.Bindings.isEmpty(lignes.getChildren()));
        vide.managedProperty().bind(vide.visibleProperty());
        return new VBox(4, t, vide, lignes, plus);
    }

    // ---------------------------------------------------------------- actions
    private static final Map<String, String> ACT = new LinkedHashMap<>();
    static {
        ACT.put("message", "message dans le panneau");
        ACT.put("indice", "indice trouvé");
        ACT.put("drapeau", "lever un drapeau");
        ACT.put("efface", "baisser un drapeau");
        ACT.put("apparait", "faire apparaître un objet (aux pieds)");
        ACT.put("consomme", "faire disparaître un objet");
        ACT.put("son", "jouer un son");
        ACT.put("penalite", "pénalité (minutes)");
        ACT.put("va", "envoyer le héros dans une salle");
        ACT.put("place", "replacer le héros");
        ACT.put("bloque", "bloquer la porte");
        ACT.put("noir", "écran noir (images)");
        ACT.put("attente", "attendre (images)");
        ACT.put("etage", "monte-charge");
        ACT.put("code", "clavier à code");
        ACT.put("victoire", "VICTOIRE");
        ACT.put("defaite", "défaite (fin de minuit)");
    }

    private Node editeurActions() {
        VBox lignes = new VBox(6);
        List<Supplier<String>> lecteurs = new ArrayList<>();
        List<Node> boites = new ArrayList<>();
        Runnable[] enregistrer = new Runnable[1];
        enregistrer[0] = () -> {
            List<String> v = new ArrayList<>();
            for (Supplier<String> l : lecteurs) v.add(l.get());
            sel.setTous("alors", v);
            modifie();
        };
        BiConsumer<String, Integer>[] ajouter = new BiConsumer[1];
        ajouter[0] = (a, pos) -> {
            String mot = Enquete.sansAccent(a.split("\\s+")[0].toLowerCase(Locale.ROOT));
            String reste = a.length() > a.split("\\s+")[0].length() ? a.substring(a.split("\\s+")[0].length()).strip() : "";
            ComboBox<String> ct = new ComboBox<>();
            ct.getItems().addAll(ACT.keySet());
            ct.setConverter(conv(ACT));
            ct.setValue(ACT.containsKey(mot) ? mot : "message");
            VBox arg = new VBox(2);
            String[] val = { reste };
            Supplier<String> lect = () -> ct.getValue() + (val[0].isEmpty() ? "" : " " + val[0]);
            Runnable construireArg = new Runnable() {
                @Override public void run() {
                    arg.getChildren().clear();
                    String t = ct.getValue();
                    String[] p = val[0].isEmpty() ? new String[0] : val[0].split("\\s+");
                    switch (t) {
                        case "message" -> arg.getChildren().add(champTexte(val[0], 2, 40, s -> { val[0] = s; enregistrer[0].run(); }));
                        case "indice", "drapeau", "efface", "apparait", "consomme", "son" -> {
                            List<String> l = switch (t) {
                                case "indice" -> doc.indices();
                                case "drapeau", "efface" -> doc.drapeaux();
                                case "son" -> sons();
                                default -> doc.objets();
                            };
                            ComboBox<String> c = new ComboBox<>();
                            c.getItems().addAll(l);
                            if (p.length > 0 && !l.contains(p[0])) c.getItems().add(p[0]);
                            c.setValue(p.length > 0 ? p[0] : l.isEmpty() ? null : l.get(0));
                            val[0] = c.getValue() == null ? "" : c.getValue();
                            c.setOnAction(e -> { val[0] = c.getValue(); enregistrer[0].run(); });
                            arg.getChildren().add(c);
                        }
                        case "penalite", "noir", "attente" -> {
                            int d = t.equals("penalite") ? 2 : 50;
                            int v = p.length > 0 ? parse(p[0], d) : d;
                            val[0] = "" + v;
                            arg.getChildren().add(spin(t.equals("penalite") ? 0 : 1, t.equals("penalite") ? 60 : 255, v, n -> { val[0] = "" + n; enregistrer[0].run(); }));
                        }
                        case "va" -> {
                            int s = p.length > 0 ? parse(p[0], salleVue) : salleVue, x = p.length > 1 ? parse(p[1], 32) : 32, y = p.length > 2 ? parse(p[2], 32) : 32;
                            int[] v = { s, x, y };
                            val[0] = v[0] + " " + v[1] + " " + v[2];
                            Runnable m = () -> { val[0] = v[0] + " " + v[1] + " " + v[2]; enregistrer[0].run(); };
                            Spinner<Integer> sx = spin(2, 61, x, n -> { v[1] = n; m.run(); }), sy = spin(2, 61, y, n -> { v[2] = n; m.run(); });
                            arg.getChildren().addAll(comboSalle(s, n -> { v[0] = n; m.run(); }), new HBox(4, new Label("x"), sx, new Label("y"), sy));
                        }
                        case "place" -> {
                            String x = p.length > 0 ? p[0] : "32", y = p.length > 1 ? p[1] : "32";
                            String[] v = { x, y };
                            val[0] = v[0] + " " + v[1];
                            TextField tx = new TextField(x), ty = new TextField(y);
                            tx.setPrefColumnCount(3); ty.setPrefColumnCount(3);
                            tx.setTooltip(new Tooltip("2 à 61, ou - : ne pas changer"));
                            ty.setTooltip(new Tooltip("2 à 61, ou - : ne pas changer"));
                            Runnable m = () -> { v[0] = tx.getText().strip(); v[1] = ty.getText().strip(); val[0] = v[0] + " " + v[1]; enregistrer[0].run(); };
                            tx.textProperty().addListener((o, a2, b) -> m.run());
                            ty.textProperty().addListener((o, a2, b) -> m.run());
                            Button pl = new Button("Cliquer sur l'image");
                            pl.setOnAction(e -> outil(Outil.POINT, "Cliquez sur le sol, là où le héros doit être replacé.", q -> { tx.setText("" + q[0]); ty.setText("" + q[1]); }));
                            arg.getChildren().add(new HBox(4, new Label("x"), tx, new Label("y"), ty, pl));
                        }
                        case "etage" -> {
                            ComboBox<String> c = new ComboBox<>();
                            c.getItems().addAll("suivant", "hasard");
                            c.setValue(p.length > 0 && p[0].equals("hasard") ? "hasard" : "suivant");
                            val[0] = c.getValue();
                            c.setOnAction(e -> { val[0] = c.getValue(); enregistrer[0].run(); });
                            arg.getChildren().add(c);
                        }
                        case "code" -> {
                            TextField c = new TextField(p.length > 0 ? p[0] : "1234");
                            c.setPrefColumnCount(5);
                            c.setTooltip(new Tooltip("Le bon code : 4 chiffres. Les actions qui suivent n'ont lieu que si le joueur le trouve."));
                            val[0] = c.getText();
                            c.textProperty().addListener((o, a2, b) -> { val[0] = b.strip(); enregistrer[0].run(); });
                            arg.getChildren().add(new HBox(4, new Label("bon code (4 chiffres)"), c));
                        }
                        default -> val[0] = "";
                    }
                }
            };
            construireArg.run();
            ct.setOnAction(e -> { val[0] = ""; construireArg.run(); enregistrer[0].run(); });
            Button up = new Button("▲"), x = new Button("✕");
            HBox tete = new HBox(4, ct, up, x);
            tete.setAlignment(Pos.CENTER_LEFT);
            VBox boite = new VBox(3, tete, arg);
            boite.setPadding(new Insets(4));
            boite.setStyle("-fx-border-color: #c8c8d8; -fx-border-radius: 4");
            int i = pos < 0 ? lecteurs.size() : pos;
            lecteurs.add(i, lect);
            boites.add(i, boite);
            lignes.getChildren().add(i, boite);
            x.setOnAction(e -> { int k = boites.indexOf(boite); boites.remove(k); lecteurs.remove(k); lignes.getChildren().remove(boite); enregistrer[0].run(); });
            up.setOnAction(e -> {
                int k = boites.indexOf(boite);
                if (k <= 0) return;
                Collections.swap(boites, k, k - 1);
                Collections.swap(lecteurs, k, k - 1);
                lignes.getChildren().setAll(boites);
                enregistrer[0].run();
            });
        };
        for (String a : sel.tous("alors")) ajouter[0].accept(a, -1);
        MenuButton plus = new MenuButton("+ action");
        for (var e : ACT.entrySet())
            plus.getItems().add(item(e.getValue(), () -> {
                ajouter[0].accept(e.getKey().equals("message") ? "message ..." : e.getKey(), -1);
                enregistrer[0].run();
            }));
        Label t = new Label("ALORS (dans l'ordre) :");
        t.setStyle("-fx-font-weight: bold");
        return new VBox(4, t, lignes, plus);
    }

    // ---------------------------------------------------------------- indice
    private void formIndice() {
        GridPane g = grille();
        g.addRow(0, new Label("Nom :"), champNom("Identifiant de l'indice : lettres minuscules, chiffres et _ (sans accent)"));
        form.getChildren().add(g);
        form.getChildren().add(new Label("Titre (dans le carnet) :"));
        form.getChildren().add(champTexte(sel.get("titre"), 1, 38, s -> { sel.set("titre", s); modifie(); }));
        form.getChildren().add(new Label("Texte court (le panneau, quand on le trouve) :"));
        form.getChildren().add(champTexte(sel.get("court"), 2, 40, s -> { sel.set("court", s); modifie(); }));
        form.getChildren().add(new Label("Texte long (le carnet d'enquête) :"));
        form.getChildren().add(champTexte(String.join("\\n", sel.tous("long")), 6, 40, s -> { sel.setTous("long", List.of(s.split("\\\\n", -1))); modifie(); }));
        aide("Un indice se trouve par l'action « indice » d'une règle. Le carnet en montre 8 au plus.");
        utilisations(sel.nom, "indice");
    }

    /** les regles qui citent ce nom (indice, objet, drapeau) */
    private void utilisations(String nom, String quoi) {
        List<Section> l = new ArrayList<>();
        for (Section s : doc.sections) {
            if (!Set.of("regle", "decor", "obstacle", "encre").contains(s.type)) continue;
            for (Enquete.Ligne li : s.lignes)
                if (!li.estCommentaire() && (li.cle.equals("si") || li.cle.equals("alors")) && Arrays.asList(li.val.split("[\\s;]+")).contains(nom)) { l.add(s); break; }
        }
        if (l.isEmpty()) { aide("Aucune règle ne cite « " + nom + " »."); return; }
        form.getChildren().add(new Label("Utilisé par :"));
        for (Section s : l) {
            Hyperlink h = new Hyperlink(libelle(s));
            h.setOnAction(e -> choisir(s, true));
            form.getChildren().add(h);
        }
    }

    // ---------------------------------------------------------------- objets
    private void formObjets() {
        VBox lignes = new VBox(6);
        for (Enquete.Ligne li : sel.lignes) {
            if (li.estCommentaire()) continue;
            lignes.getChildren().add(ligneObjet(li));
        }
        form.getChildren().add(lignes);
        Button plus = new Button("+ objet");
        plus.setOnAction(e -> { nouvelObjet(); });
        form.getChildren().add(plus);
        aide("« caché » : l'objet n'est nulle part au début ; une règle le fait apparaître (action « faire apparaître »). "
                + "Le sprite est une image de assets/sprites (o_...). Le nom s'affiche dans le panneau (13 caractères au plus).");
    }

    private Node ligneObjet(Enquete.Ligne li) {
        String[] p = li.val.split(";");
        String nom = p.length > 0 ? p[0].strip() : "", spr = p.length > 1 ? p[1].strip() : "";
        String ou = p.length > 2 ? Enquete.sansAccent(p[2].strip().toLowerCase(Locale.ROOT)) : "cache";
        String[] q = ou.split("\\s+");
        boolean cache = !q[0].equals("salle") || q.length < 4;
        int[] pos = { cache ? salleVue : parse(q[1], salleVue), cache ? 32 : parse(q[2], 32), cache ? 32 : parse(q[3], 32) };
        TextField id = new TextField(li.cle), tn = new TextField(nom);
        id.setPrefColumnCount(7);
        tn.setPrefColumnCount(9);
        ComboBox<String> cs = new ComboBox<>();
        cs.getItems().addAll(spritesProjet("o_"));
        if (!cs.getItems().contains(spr)) cs.getItems().add(spr);
        cs.setValue(spr);
        CheckBox cc = new CheckBox("caché");
        cc.setSelected(cache);
        Spinner<Integer>[] sxy = new Spinner[2];
        ComboBox<Object> salle = comboSalle(pos[0], n -> { });
        Runnable maj = () -> {
            String old = li.cle;
            li.cle = id.getText().strip();
            if (salle.getValue() instanceof PlanSalles.Salle s) pos[0] = s.numero;
            pos[1] = sxy[0].getValue(); pos[2] = sxy[1].getValue();
            li.val = tn.getText().strip() + " ; " + cs.getValue() + " ; " + (cc.isSelected() ? "caché" : "salle " + pos[0] + " " + pos[1] + " " + pos[2]);
            li.brut = null;
            if (!old.equals(li.cle)) renommerPartout(old, li.cle);
            modifie();
        };
        sxy[0] = spin(2, 61, pos[1], v -> maj.run());
        sxy[1] = spin(2, 61, pos[2], v -> maj.run());
        id.textProperty().addListener((o, a, b) -> maj.run());
        tn.textProperty().addListener((o, a, b) -> maj.run());
        cs.setOnAction(e -> maj.run());
        salle.setOnAction(e -> { maj.run(); if (salle.getValue() instanceof PlanSalles.Salle s) { salleVue = s.numero; dessiner(); } });
        cc.setOnAction(e -> { salle.setDisable(cc.isSelected()); sxy[0].setDisable(cc.isSelected()); sxy[1].setDisable(cc.isSelected()); maj.run(); });
        salle.setDisable(cache); sxy[0].setDisable(cache); sxy[1].setDisable(cache);
        Button pl = new Button("Placer");
        pl.setTooltip(new Tooltip("Cliquer sur l'image de la salle affichée"));
        pl.setOnAction(e -> {
            cc.setSelected(false);
            salle.setDisable(false); sxy[0].setDisable(false); sxy[1].setDisable(false);
            for (Object o : salle.getItems()) if (o instanceof PlanSalles.Salle s && s.numero == salleVue) salle.setValue(s);
            outil(Outil.POINT, "Cliquez sur le sol de la salle, là où l'objet est posé au début.", v -> {
                sxy[0].getValueFactory().setValue(Math.max(2, Math.min(61, v[0])));
                sxy[1].getValueFactory().setValue(Math.max(2, Math.min(61, v[1])));
                maj.run();
            });
        });
        Button x = new Button("✕");
        HBox l1 = new HBox(4, new Label("id"), id, new Label("nom"), tn, x), l2 = new HBox(6, new Label("sprite"), cs, cc),
                l3 = new HBox(4, new Label("au départ :"), salle), l4 = new HBox(4, new Label("x"), sxy[0], new Label("y"), sxy[1], pl);
        for (HBox h : List.of(l1, l2, l3, l4)) h.setAlignment(Pos.CENTER_LEFT);
        VBox b = new VBox(3, l1, l2, l3, l4);
        b.setPadding(new Insets(4));
        b.setStyle("-fx-border-color: #c8c8d8; -fx-border-radius: 4");
        x.setOnAction(e -> { sel.lignes.remove(li); modifie(); construireFormulaire(); });
        return b;
    }

    private void nouvelObjet() {
        Section s = doc.premiere("objets");
        if (s == null) { s = new Section("objets", ""); doc.ajouter(s, null); }
        int n = 1;
        while (doc.objets().contains("objet" + n)) n++;
        List<String> spr = spritesProjet("o_");
        s.lignes.add(new Enquete.Ligne("objet" + n, "Objet " + n + " ; " + (spr.isEmpty() ? "o_objet" : spr.get(0)) + " ; salle " + salleVue + " 32 32"));
        modifie();
        choisir(s, true);
    }

    // ---------------------------------------------------------------- drapeaux
    private void formDrapeaux() {
        VBox lignes = new VBox(4);
        for (Enquete.Ligne li : sel.lignes) {
            if (li.estCommentaire()) continue;
            TextField id = new TextField(li.cle);
            id.setPrefColumnCount(12);
            CheckBox sc = new CheckBox("sans score");
            sc.setSelected(li.val.equals("sans score"));
            TextField com = new TextField(li.commentaire.replaceFirst("^#\\s*", ""));
            com.setPrefColumnCount(14);
            com.setPromptText("à quoi il sert");
            HBox.setHgrow(com, Priority.ALWAYS);
            Runnable maj = () -> {
                String old = li.cle;
                li.cle = id.getText().strip();
                li.val = sc.isSelected() ? "sans score" : "";
                li.commentaire = com.getText().isBlank() ? "" : "# " + com.getText().strip();
                li.brut = (li.cle + (li.val.isEmpty() ? "" : " = " + li.val) + (li.commentaire.isEmpty() ? "" : "   " + li.commentaire));
                if (!old.equals(li.cle)) renommerPartout(old, li.cle);
                modifie();
            };
            id.textProperty().addListener((o, a, b) -> maj.run());
            sc.setOnAction(e -> maj.run());
            com.textProperty().addListener((o, a, b) -> maj.run());
            Button x = new Button("✕");
            x.setOnAction(e -> { sel.lignes.remove(li); modifie(); construireFormulaire(); });
            HBox h = new HBox(4, id, sc, com, x);
            h.setAlignment(Pos.CENTER_LEFT);
            lignes.getChildren().add(h);
        }
        form.getChildren().add(lignes);
        Button plus = new Button("+ drapeau");
        plus.setOnAction(e -> nouveauDrapeau());
        form.getChildren().add(plus);
        aide("Un drapeau retient ce qui s'est passé (« le feu est éteint »). Une règle le lève (action « lever un drapeau »), "
                + "une autre le teste (condition « drapeau »). Chaque drapeau levé rapporte des points, sauf « sans score ». 32 au plus.");
    }

    private void nouveauDrapeau() {
        Section s = doc.premiere("drapeaux");
        if (s == null) { s = new Section("drapeaux", ""); doc.ajouter(s, null); }
        int n = 1;
        while (doc.drapeaux().contains("drapeau" + n)) n++;
        Enquete.Ligne l = new Enquete.Ligne("drapeau" + n, "");
        l.brut = "drapeau" + n;
        s.lignes.add(l);
        modifie();
        choisir(s, true);
    }

    /** un identifiant (objet, drapeau) a change : les regles qui le citent suivent */
    private void renommerPartout(String old, String nouv) {
        if (old.isEmpty() || nouv.isEmpty()) return;
        for (Section s : doc.sections)
            for (Enquete.Ligne li : s.lignes)
                if (!li.estCommentaire() && (li.cle.equals("si") || li.cle.equals("alors") || (s.type.equals("jeu") && li.cle.equals("lampe")))) {
                    String v = li.val.replaceAll("(?<=^|[\\s;])" + java.util.regex.Pattern.quote(old) + "(?=$|[\\s;])", nouv);
                    if (!v.equals(li.val) && !li.val.startsWith("message")) { li.val = v; li.brut = null; }
                }
    }

    // ---------------------------------------------------------------- decor
    private void formDecor() {
        GridPane g = grille();
        int r = 0;
        g.addRow(r++, new Label("Nom :"), champNom("Le nom du décor"));
        g.addRow(r++, new Label("Salle :"), comboSalle(sel.salle(), n -> { sel.set("salle", "" + n); salleVue = n; modifie(); }));
        String[] im = (sel.get("images") == null ? "" : sel.get("images")).split("\\s+");
        List<String> spr = spritesProjet("");
        ComboBox<String> i0 = new ComboBox<>(), i1 = new ComboBox<>();
        i0.getItems().addAll(spr);
        i1.getItems().add("(aucune)");
        i1.getItems().addAll(spr);
        i0.setValue(im.length > 0 && !im[0].isEmpty() ? im[0] : null);
        i1.setValue(im.length > 1 ? im[1] : "(aucune)");
        Runnable majIm = () -> {
            String v = (i0.getValue() == null ? "" : i0.getValue()) + (i1.getValue() == null || i1.getValue().equals("(aucune)") ? "" : " " + i1.getValue());
            sel.set("images", v.strip());
            modifie();
        };
        i0.setOnAction(e -> majIm.run());
        i1.setOnAction(e -> majIm.run());
        g.addRow(r++, new Label("Image :"), i0);
        g.addRow(r++, new Label("2e image :"), i1);
        String[] ps = (sel.get("position") == null ? "80 60" : sel.get("position")).split("\\s+");
        Spinner<Integer> px = spin(0, 159, parse(ps[0], 80), v -> { }), py = spin(0, 143, ps.length > 1 ? parse(ps[1], 60) : 60, v -> { });
        Runnable majPos = () -> { sel.set("position", px.getValue() + " " + py.getValue()); modifie(); };
        px.valueProperty().addListener((o, a, b) -> majPos.run());
        py.valueProperty().addListener((o, a, b) -> majPos.run());
        Button pl = new Button("Placer sur l'image");
        pl.setOnAction(e -> outil(Outil.PIXEL, "Cliquez à l'endroit du coin haut gauche du sprite.", v -> {
            px.getValueFactory().setValue(v[0]);
            py.getValueFactory().setValue(v[1]);
        }));
        g.addRow(r++, new Label("Position :"), new HBox(4, new Label("x"), px, new Label("y"), py));
        g.add(pl, 1, r++);
        ComboBox<String> zc = new ComboBox<>();
        zc.getItems().addAll("1x1", "2x1", "4x1", "2x2", "4x2", "4x4");
        zc.setValue(sel.get("zoom") == null ? "4x2" : sel.get("zoom"));
        zc.setOnAction(e -> { sel.set("zoom", zc.getValue()); modifie(); });
        g.addRow(r++, new Label("Zoom :"), zc);
        form.getChildren().add(g);
        aide("Position : point du mode 0 (0 à 159) et ligne (0 à 143) du coin haut gauche. Deux images : elles alternent "
                + "(animation). Zoom 4x2 : 1 point du sprite = 1 point du mode 0. 3 décors visibles à la fois par salle.");
        form.getChildren().add(new Separator());
        form.getChildren().add(editeurConditions("Visible SI (toutes vraies) :", "si"));
    }

    // ---------------------------------------------------------------- obstacle
    private void formObstacle() {
        GridPane g = grille();
        g.addRow(0, new Label("Nom :"), champNom("Le nom de l'obstacle"));
        g.addRow(1, new Label("Salle :"), comboSalle(sel.salle(), n -> { sel.set("salle", "" + n); salleVue = n; modifie(); }));
        form.getChildren().add(g);
        String[] c = (sel.get("cases") == null ? "3 3 3 3" : sel.get("cases")).split("\\s+");
        int[] v = new int[4];
        for (int i = 0; i < 4; i++) v[i] = i < c.length ? parse(c[i], 3) : 3;
        GridPane h = grille();
        List<Spinner<Integer>> sp = new ArrayList<>();
        Runnable maj = () -> { sel.set("cases", sp.get(0).getValue() + " " + sp.get(1).getValue() + " " + sp.get(2).getValue() + " " + sp.get(3).getValue()); modifie(); };
        for (int i = 0; i < 4; i++) sp.add(spin(0, 7, v[i], n -> maj.run()));
        h.addRow(0, new Label("de la case x"), sp.get(0), new Label("y"), sp.get(1));
        h.addRow(1, new Label("à la case x"), sp.get(2), new Label("y"), sp.get(3));
        Button des = new Button("Dessiner sur l'image");
        des.setOnAction(e -> outil(Outil.CASES, "Faites glisser la souris sur les cases à bloquer.", q -> {
            for (int i = 0; i < 4; i++) sp.get(i).getValueFactory().setValue(q[i]);
        }));
        form.getChildren().addAll(new Label("Cases (0 à 7) :"), h, des);
        aide("En plus des obstacles de salles.txt : des cases bloquées tant que la condition est vraie (un feu, un garde...).");
        form.getChildren().add(new Separator());
        form.getChildren().add(editeurConditions("Bloque SI (toutes vraies) :", "si"));
    }

    // ---------------------------------------------------------------- encre
    private void formEncre() {
        GridPane g = grille();
        int r = 0;
        g.addRow(r++, new Label("Nom :"), champNom("Le nom"));
        g.addRow(r++, new Label("Salle :"), comboSalle(sel.salle(), n -> { sel.set("salle", "" + n); salleVue = n; modifie(); construireFormulaire(); }));
        int[] palSalle = paletteSalle(sel.salle());
        Integer en = sel.entier("encre");
        Canvas avant = new Canvas(28, 20), apres = new Canvas(28, 20);
        Spinner<Integer> se = spin(0, 15, en == null ? 13 : en, n -> { });
        TextField co = new TextField(sel.get("couleur") == null ? "F11" : sel.get("couleur"));
        co.setPrefColumnCount(4);
        Runnable peindre = () -> {
            int e = se.getValue();
            avant.getGraphicsContext2D().setFill(palSalle == null ? Color.GRAY : Color.rgb((palSalle[e] >> 16) & 255, (palSalle[e] >> 8) & 255, palSalle[e] & 255));
            avant.getGraphicsContext2D().fillRect(0, 0, 28, 20);
            Color c = Color.GRAY;
            String t = co.getText().strip();
            if (t.matches("[0-9A-Fa-f]{3}"))
                c = Color.rgb(Character.digit(t.charAt(0), 16) * 17, Character.digit(t.charAt(1), 16) * 17, Character.digit(t.charAt(2), 16) * 17);
            apres.getGraphicsContext2D().setFill(c);
            apres.getGraphicsContext2D().fillRect(0, 0, 28, 20);
        };
        se.valueProperty().addListener((o, a, b) -> { sel.set("encre", "" + b); peindre.run(); modifie(); });
        co.textProperty().addListener((o, a, b) -> { sel.set("couleur", b.strip()); peindre.run(); modifie(); });
        peindre.run();
        g.addRow(r++, new Label("Encre :"), new HBox(6, se, new Label("couleur de l'image :"), avant));
        g.addRow(r++, new Label("Devient :"), new HBox(6, co, new Label("RVB (0 à F)"), apres));
        form.getChildren().add(g);
        aide("Tant que la condition est vraie, l'encre de la salle prend cette couleur (lasers qui clignotent, alarme...). "
                + "Couleur : rouge, vert, bleu en chiffres hexadécimaux, comme dans l'éditeur d'images.");
        form.getChildren().add(new Separator());
        form.getChildren().add(editeurConditions("SI (toutes vraies) :", "si"));
    }

    // ---------------------------------------------------------------- jeu, fins : cle = valeur
    private static final Map<String, String> AIDE_CLES = new HashMap<>();
    static {
        AIDE_CLES.put("titre", "titre (page d'introduction)");
        AIDE_CLES.put("intro", "introduction (une ligne ; 12 au plus)");
        AIDE_CLES.put("duree", "durée de la partie (minutes)");
        AIDE_CLES.put("images_par_minute", "images par minute : Facile Normal Difficile");
        AIDE_CLES.put("lampe", "objet qui éclaire les salles noires");
        AIDE_CLES.put("noir", "message des salles noires");
        AIDE_CLES.put("rien", "Tir 2 sans effet");
        AIDE_CLES.put("clignotant", "clignotant : images allumé, images éteint");
        AIDE_CLES.put("points", "points : indice, drapeau, salle, seconde");
        AIDE_CLES.put("tempo", "vitesse de la musique (plus petit = plus vite)");
        AIDE_CLES.put("tempo_salle", "tempo d'une salle : salle tempo");
        AIDE_CLES.put("tempo_urgence", "urgence : minute tempo");
        AIDE_CLES.put("code_titre", "clavier à code : titre (28 car.)");
        AIDE_CLES.put("code_penalite", "clavier : minutes perdues si faux");
        AIDE_CLES.put("code_faux", "clavier : message si faux");
        AIDE_CLES.put("code_renonce", "clavier : message si on renonce");
        AIDE_CLES.put("victoire_heure", "victoire : début de la phrase de l'heure");
        AIDE_CLES.put("victoire", "victoire : une ligne (4 au plus)");
        AIDE_CLES.put("victoire_fin", "victoire : dernière ligne (rouge)");
        AIDE_CLES.put("minuit_message", "fin du temps : message du panneau");
        AIDE_CLES.put("minuit_titre", "fin du temps : titre");
        AIDE_CLES.put("minuit", "fin du temps : une ligne (3 au plus)");
    }

    private void formCles() {
        VBox lignes = new VBox(4);
        for (Enquete.Ligne li : sel.lignes) {
            if (li.estCommentaire()) continue;
            String k1 = li.cle.split("\\s+")[0];
            Label k = new Label(li.cle);
            k.setMinWidth(130);
            k.setPrefWidth(130);
            k.setTooltip(new Tooltip(AIDE_CLES.getOrDefault(k1, li.cle)));
            TextField v = new TextField(li.val);
            v.setPrefColumnCount(16);
            HBox.setHgrow(v, Priority.ALWAYS);
            v.setPromptText(AIDE_CLES.getOrDefault(k1, ""));
            boolean texte = Enquete.CLES_TEXTE.contains(k1);
            Label n = new Label();
            Runnable compte = () -> {
                if (!texte) { n.setText(""); return; }
                int m = 0;
                for (String s : v.getText().split("\\\\n", -1)) m = Math.max(m, s.length());
                n.setText(m + "");
                n.setStyle(m > 40 ? "-fx-text-fill: #c02020; -fx-font-weight: bold" : "-fx-text-fill: #909090");
            };
            compte.run();
            v.textProperty().addListener((o, a, b) -> { li.val = b; li.brut = null; compte.run(); modifie(); });
            Button x = new Button("✕");
            x.setOnAction(e -> { sel.lignes.remove(li); modifie(); construireFormulaire(); });
            HBox h = new HBox(4, k, v, n, x);
            h.setAlignment(Pos.CENTER_LEFT);
            lignes.getChildren().add(h);
        }
        form.getChildren().add(lignes);
        ComboBox<String> nk = new ComboBox<>();
        List<String> cles = sel.type.equals("fins")
                ? List.of("victoire_heure", "victoire", "victoire_fin", "minuit_message", "minuit_titre", "minuit")
                : List.of("intro", "titre", "duree", "images_par_minute", "lampe", "noir", "rien", "clignotant", "points", "tempo",
                          "tempo_salle", "tempo_urgence", "code_titre", "code_penalite", "code_faux", "code_renonce");
        nk.getItems().addAll(cles);
        nk.setPromptText("ajouter une ligne...");
        nk.setConverter(conv(AIDE_CLES));
        nk.setOnAction(e -> {
            if (nk.getValue() == null) return;
            String c = nk.getValue();
            int pos = sel.lignes.size();
            for (int i = 0; i < sel.lignes.size(); i++) if (c.equals(sel.lignes.get(i).cle)) pos = i + 1;
            sel.lignes.add(pos, new Enquete.Ligne(c, ""));
            modifie();
            construireFormulaire();
        });
        form.getChildren().add(nk);
        aide(sel.type.equals("fins")
                ? "La victoire arrive par l'action « VICTOIRE » d'une règle ; la défaite quand le temps est écoulé (ou action « défaite »). \\n : à la ligne."
                : "Passez la souris sur une clé pour son rôle. Les nombres de droite : la plus longue ligne du texte (40 au plus). \\n : à la ligne.");
    }

    // ================================================================ nouveaux elements
    private void nouvelle(String type, String quand) {
        int s = salleVue;
        String nom = switch (type) { case "regle" -> "nouvelle règle"; case "indice" -> "indice" + (doc.indices().size() + 1); case "decor" -> "nouveau décor"; case "encre" -> "nouvelle encre"; default -> "nouvel " + type; };
        Section x = new Section(type, nom);
        switch (type) {
            case "regle" -> {
                if (!quand.equals("heure")) x.lignes.add(new Enquete.Ligne("salle", "" + s));
                PlanSalles.Salle ps = plan.salles.get(s);
                x.lignes.add(new Enquete.Ligne("quand", switch (quand) {
                    case "tir2" -> "tir2 zone 20 20 43 43";
                    case "position" -> "position zone 20 20 43 43";
                    case "sortie" -> "sortie " + (ps != null && !ps.portes.isEmpty() ? ps.portes.get(0).code() : "N0");
                    case "heure" -> "heure 30";
                    default -> "periode 50";
                }));
                x.lignes.add(new Enquete.Ligne("alors", quand.equals("sortie") ? "message La porte est fermée." : "message ..."));
                if (quand.equals("sortie")) x.lignes.add(new Enquete.Ligne("alors", "bloque"));
            }
            case "indice" -> {
                x.lignes.add(new Enquete.Ligne("titre", "Nouvel indice"));
                x.lignes.add(new Enquete.Ligne("court", "Ce que dit le panneau."));
                x.lignes.add(new Enquete.Ligne("long", "Ce que dit le carnet."));
            }
            case "decor" -> {
                x.lignes.add(new Enquete.Ligne("salle", "" + s));
                List<String> spr = spritesProjet("x_");
                x.lignes.add(new Enquete.Ligne("images", spr.isEmpty() ? "x_decor" : spr.get(0)));
                x.lignes.add(new Enquete.Ligne("position", "72 60"));
                x.lignes.add(new Enquete.Ligne("zoom", "4x2"));
            }
            case "obstacle" -> {
                x.lignes.add(new Enquete.Ligne("salle", "" + s));
                x.lignes.add(new Enquete.Ligne("cases", "3 3 3 3"));
            }
            case "encre" -> {
                x.lignes.add(new Enquete.Ligne("salle", "" + s));
                x.lignes.add(new Enquete.Ligne("encre", "13"));
                x.lignes.add(new Enquete.Ligne("couleur", "F11"));
                x.lignes.add(new Enquete.Ligne("si", "clignotant"));
            }
            default -> { }
        }
        Section apres = sel != null && sel.type.equals(type) ? sel : null;
        doc.ajouter(x, apres);
        modifie();
        choisir(x, true);
    }

    private void dupliquer() {
        if (sel == null || !Set.of("regle", "indice", "decor", "obstacle", "encre").contains(sel.type)) return;
        Section x = new Section(sel.type, sel.nom + " (copie)");
        for (Enquete.Ligne l : sel.lignes) {
            if (l.estCommentaire()) continue;
            Enquete.Ligne n = new Enquete.Ligne(l.cle, l.val);
            n.commentaire = l.commentaire;
            x.lignes.add(n);
        }
        doc.ajouter(x, sel);
        modifie();
        choisir(x, true);
    }

    private void supprimer() {
        if (sel == null || Set.of("jeu", "fins").contains(sel.type)) return;
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, "Supprimer « " + libelle(sel) + " » ?", ButtonType.YES, ButtonType.NO);
        if (a.showAndWait().orElse(ButtonType.NO) != ButtonType.YES) return;
        int i = doc.sections.indexOf(sel);
        // les commentaires de tete (separateurs « # ---- ») passent a la section suivante
        if (i + 1 < doc.sections.size()) {
            List<String> av = new ArrayList<>(sel.avant);
            while (!av.isEmpty() && av.get(av.size() - 1).isBlank()) av.remove(av.size() - 1);
            if (av.stream().anyMatch(s -> s.strip().startsWith("#"))) doc.sections.get(i + 1).avant.addAll(0, av);
        }
        doc.sections.remove(sel);
        sel = null;
        form.getChildren().clear();
        modifie();
        remplirArbre();
    }

    private void deplacer(int d) {
        if (sel == null) return;
        int i = doc.sections.indexOf(sel);
        int f = salleFiltre();
        for (int j = i + d; j >= 0 && j < doc.sections.size(); j += d) {
            Section o = doc.sections.get(j);
            if (!o.type.equals(sel.type)) continue;
            if (f >= 0 && o.salle() != f) continue;
            // les commentaires « avant » restent a leur place dans le fichier
            List<String> a1 = new ArrayList<>(sel.avant), a2 = new ArrayList<>(o.avant);
            sel.avant.clear(); sel.avant.addAll(a2);
            o.avant.clear(); o.avant.addAll(a1);
            doc.sections.set(i, o);
            doc.sections.set(j, sel);
            modifie();
            remplirArbre();
            return;
        }
    }

    // ================================================================ la vue de la salle
    private int[] paletteSalle(int salle) {
        Path im = plan.image(salle);
        if (im == null || !Files.isRegularFile(im)) return null;
        try {
            java.awt.image.BufferedImage b = javax.imageio.ImageIO.read(im.toFile());
            if (b.getColorModel() instanceof java.awt.image.IndexColorModel cm) {
                int[] r = new int[16];
                for (int i = 0; i < Math.min(16, cm.getMapSize()); i++) r[i] = cm.getRGB(i) & 0xFFFFFF;
                return r;
            }
        } catch (Exception ignored) { }
        return null;
    }

    private Image image(Path p) {
        if (p == null || !Files.isRegularFile(p)) return null;
        return images.computeIfAbsent(p, k -> {
            try (InputStream in = Files.newInputStream(k)) { return new Image(in); } catch (IOException e) { return null; }
        });
    }

    private final Map<String, Image> agrandies = new HashMap<>();

    /** l'image agrandie point par point (fx x fy), coupee a w x h ; fx = 0 : telle quelle (repere, deja agrandi) */
    private Image agrandie(Path p, int fx, int fy, int w, int h) {
        Image src = image(p);
        if (src == null || fx == 0) return src;
        return agrandies.computeIfAbsent(p + "@" + fx + "x" + fy, k -> {
            int sw = (int) Math.min(src.getWidth(), w), sh = (int) Math.min(src.getHeight(), h);
            PixelReader r = src.getPixelReader();
            WritableImage d = new WritableImage(sw * fx, sh * fy);
            PixelWriter pw = d.getPixelWriter();
            for (int y = 0; y < sh; y++)
                for (int x = 0; x < sw; x++) {
                    int c = r.getArgb(x, y);
                    for (int j = 0; j < fy; j++) for (int i = 0; i < fx; i++) pw.setArgb(x * fx + i, y * fy + j, c);
                }
            return d;
        });
    }

    private Sprite sprite(String nom) {
        return sprites.computeIfAbsent(nom, k -> {
            Path f = racine().resolve("assets/sprites/" + k + ".spr");
            try { return Files.isRegularFile(f) ? Sprite.load(f) : null; } catch (IOException e) { return null; }
        });
    }

    private List<String> spritesProjet(String prefixe) {
        List<String> r = new ArrayList<>();
        try (Stream<Path> s = Files.list(racine().resolve("assets/sprites"))) {
            s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".spr") && n.startsWith(prefixe))
                    .map(n -> n.substring(0, n.length() - 4)).sorted().forEach(r::add);
        } catch (IOException ignored) { }
        return r;
    }

    private List<String> sons() {
        List<String> r = new ArrayList<>();
        try (Stream<Path> s = Files.list(racine().resolve("assets/sons"))) {
            s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".snd")).map(n -> n.substring(0, n.length() - 4))
                    .filter(n -> !n.equals("psg")).sorted().forEach(r::add);
        } catch (IOException ignored) { }
        return r;
    }

    // ---- coordonnees : point du mode 0 (mx, my) <-> pixels du canevas
    private double px(double mx) { return mx * 2 * z; }
    private double py(double my) { return my * z; }
    private double[] solVersCv(double x, double y) { double[] e = PlanSalles.ecran(x, y); return new double[] { px(e[0]), py(e[1]) }; }

    private void dessiner() {
        int W = 160, H = 144;
        cv.setWidth(px(W));
        cv.setHeight(py(H));
        GraphicsContext g = cv.getGraphicsContext2D();
        g.setFill(Color.rgb(24, 24, 32));
        g.fillRect(0, 0, cv.getWidth(), cv.getHeight());
        PlanSalles.Salle s = plan.salles.get(salleVue);
        Image im = agrandie(plan.image(salleVue), (int) Math.ceil(2 * z), (int) Math.ceil(z), 160, 144);
        if (im != null) g.drawImage(im, 0, 0, px(im.getWidth() / Math.ceil(2 * z)), py(im.getHeight() / Math.ceil(z)));
        if (voirRepere.isSelected()) {
            Image rep = agrandie(plan.repere(salleVue), 0, 0, 0, 0);
            if (rep != null) g.drawImage(rep, 0, 0, px(W), py(H));
            else grilleSol(g);
        }
        // obstacles de l'enquete
        for (Section o : doc.deType("obstacle")) {
            if (o.salle() != salleVue) continue;
            String[] c = (o.get("cases") == null ? "" : o.get("cases")).split("\\s+");
            if (c.length < 4) continue;
            int x0 = parse(c[0], 0), y0 = parse(c[1], 0), x1 = parse(c[2], 0), y1 = parse(c[3], 0);
            losange(g, x0 * 8, y0 * 8, x1 * 8 + 8, y1 * 8 + 8, Color.rgb(220, 40, 40, o == sel ? 0.55 : 0.25), Color.rgb(255, 80, 80), o == sel ? 2.5 : 1);
            if (o == sel) etiquette(g, (x0 + x1 + 1) * 4, (y0 + y1 + 1) * 4, o.nom, Color.rgb(255, 120, 120));
        }
        // zones des regles
        for (Section r : doc.deType("regle")) {
            if (r.salle() != salleVue || (r != sel && !voirTout.isSelected())) continue;
            String q = r.get("quand");
            if (q == null) continue;
            String[] p = q.strip().split("\\s+");
            boolean pos = p[0].equals("position");
            if (p[0].equals("tir2") || pos) {
                int[] zn = { 0, 0, 63, 63 };
                if (p.length >= 6) for (int i = 0; i < 4; i++) zn[i] = parse(p[2 + i], zn[i]);
                Color c = pos ? Color.rgb(255, 150, 30) : Color.rgb(60, 150, 255);
                boolean ch = r == sel;
                losange(g, zn[0], zn[1], zn[2] + 1, zn[3] + 1, c.deriveColor(0, 1, 1, ch ? 0.40 : 0.12), c, ch ? 3 : 1);
                if (ch) etiquette(g, (zn[0] + zn[2] + 1) / 2.0, (zn[1] + zn[3] + 1) / 2.0, (pos ? "piège : " : "") + r.nom, Color.WHITE);
            } else if (p[0].equals("sortie") && p.length > 1 && p[1].length() == 2) {
                PlanSalles.Porte po = new PlanSalles.Porte();
                po.cote = Character.toUpperCase(p[1].charAt(0));
                po.cas = p[1].charAt(1) - '0';
                int[] ps = PlanSalles.porteSol(po);
                double[] e = solVersCv(ps[0], ps[1]);
                g.setStroke(r == sel ? Color.YELLOW : Color.rgb(255, 230, 80, 0.8));
                g.setLineWidth(r == sel ? 3 : 1.5);
                g.strokeOval(e[0] - 4 * z, e[1] - 4 * z, 8 * z, 8 * z);
                if (r == sel) etiquette(g, ps[0], ps[1] + (po.cote == 'S' ? -6 : 6), "porte : " + r.nom, Color.rgb(255, 230, 80));
            }
        }
        // portes du plan (le repere les montre deja)
        if (s != null && (!voirRepere.isSelected() || image(plan.repere(salleVue)) == null))
            for (PlanSalles.Porte po : s.portes) {
                int[] ps = PlanSalles.porteSol(po);
                double[] e = solVersCv(ps[0], ps[1]);
                g.setFill(Color.rgb(255, 255, 255, 0.85));
                g.setFont(Font.font("SansSerif", FontWeight.BOLD, 9 + 2 * z));
                g.fillText(po.code(), e[0] - 6 * z, e[1] + 2);
            }
        // objets au depart
        Section ob = doc.premiere("objets");
        if (ob != null)
            for (Enquete.Ligne li : ob.lignes) {
                if (li.estCommentaire()) continue;
                String[] p = li.val.split(";");
                if (p.length < 3) continue;
                String[] q = Enquete.sansAccent(p[2].strip().toLowerCase(Locale.ROOT)).split("\\s+");
                if (q.length < 4 || !q[0].equals("salle") || parse(q[1], -1) != salleVue) continue;
                int x = parse(q[2], 32), y = parse(q[3], 32);
                double[] e = PlanSalles.ecran(x, y);
                dessinerSprite(g, p[1].strip(), e[0] - 4, e[1] - 13, 2, 1, ob == sel ? 1 : 0.85);
                etiquette(g, x, y + 3, li.cle, Color.rgb(140, 255, 140));
            }
        // depart du heros
        if (plan.departSalle == salleVue) {
            double[] e = PlanSalles.ecran(plan.departX, plan.departY);
            dessinerSprite(g, "clara_face_d0", e[0] - 8, e[1] - 30, 4, 2, 0.5);
            etiquette(g, plan.departX, plan.departY + 4, "départ", Color.rgb(200, 200, 255));
        }
        // decors animes
        for (Section d : doc.deType("decor")) {
            if (d.salle() != salleVue) continue;
            String[] ps = (d.get("position") == null ? "" : d.get("position")).split("\\s+");
            if (ps.length < 2) continue;
            int x = parse(ps[0], 0), y = parse(ps[1], 0);
            String[] zz = (d.get("zoom") == null ? "4x2" : d.get("zoom")).split("x");
            int zx = parse(zz[0], 4), zy = zz.length > 1 ? parse(zz[1], 2) : 2;
            String img = (d.get("images") == null ? "" : d.get("images")).split("\\s+")[0];
            double[] taille = dessinerSprite(g, img, x, y, zx, zy, d == sel ? 1 : 0.7);
            if (d == sel || voirTout.isSelected()) {
                g.setStroke(d == sel ? Color.YELLOW : Color.rgb(255, 255, 0, 0.4));
                g.setLineWidth(d == sel ? 2 : 1);
                g.strokeRect(px(x), py(y), px(taille[0]), py(taille[1]));
                if (d == sel) {
                    g.setFill(Color.YELLOW);
                    g.setFont(Font.font("SansSerif", FontWeight.BOLD, 10 + 2 * z));
                    g.fillText(d.nom, px(x), py(y) - 3);
                }
            }
        }
        // zone en cours de dessin
        if (dragDebut != null && dragFin != null && (outil == Outil.ZONE || outil == Outil.CASES)) {
            int[] v = zoneDrag();
            if (outil == Outil.CASES) losange(g, v[0] * 8, v[1] * 8, v[2] * 8 + 8, v[3] * 8 + 8, Color.rgb(255, 255, 255, 0.3), Color.WHITE, 2);
            else losange(g, v[0], v[1], v[2] + 1, v[3] + 1, Color.rgb(255, 255, 255, 0.3), Color.WHITE, 2);
        }
        if (s == null) {
            g.setFill(Color.WHITE);
            g.fillText("Salle " + salleVue + " : absente de assets/salles/salles.txt", 10, 20);
        }
    }

    private void grilleSol(GraphicsContext g) {
        g.setStroke(Color.rgb(255, 255, 255, 0.35));
        g.setLineWidth(1);
        for (int i = 0; i <= 8; i++) {
            double[] a = solVersCv(i * 8, 0), b = solVersCv(i * 8, 64), c = solVersCv(0, i * 8), d = solVersCv(64, i * 8);
            g.strokeLine(a[0], a[1], b[0], b[1]);
            g.strokeLine(c[0], c[1], d[0], d[1]);
        }
    }

    /** le rectangle du sol (x0, y0) - (x1, y1) en 1/8 de case : un losange a l'ecran */
    private void losange(GraphicsContext g, double x0, double y0, double x1, double y1, Color fond, Color bord, double epais) {
        double[][] p = { solVersCv(x0, y0), solVersCv(x1, y0), solVersCv(x1, y1), solVersCv(x0, y1) };
        double[] xs = new double[4], ys = new double[4];
        for (int i = 0; i < 4; i++) { xs[i] = p[i][0]; ys[i] = p[i][1]; }
        g.setFill(fond);
        g.fillPolygon(xs, ys, 4);
        g.setStroke(bord);
        g.setLineWidth(epais);
        g.strokePolygon(xs, ys, 4);
    }

    private void etiquette(GraphicsContext g, double x, double y, String t, Color c) {
        double[] e = solVersCv(x, y);
        g.setFont(Font.font("SansSerif", FontWeight.BOLD, 9 + 2 * z));
        g.setFill(Color.rgb(0, 0, 0, 0.6));
        double w = t.length() * (6 + z * 1.2);
        g.fillRect(e[0] - w / 2 - 2, e[1] - 9 - 2 * z, w + 4, 12 + 2 * z);
        g.setFill(c);
        g.fillText(t, e[0] - w / 2, e[1]);
    }

    /** dessine un sprite (coin haut gauche en points du mode 0) ; zoom en points du mode 2 x lignes ; renvoie sa taille (mode 0) */
    private double[] dessinerSprite(GraphicsContext g, String nom, double mx, double my, int zx, int zy, double opacite) {
        Sprite sp = sprite(nom);
        if (sp == null) return new double[] { 4, 8 };
        Palette pal = sprPal.get();
        double pw = zx / 4.0, ph = zy;                     // taille d'un point du sprite, en points du mode 0 / lignes
        g.setGlobalAlpha(opacite);
        for (int y = 0; y < sp.h; y++)
            for (int x = 0; x < sp.w; x++) {
                int c = sp.px[y][x];
                if (c == 0) continue;
                int rgb = pal != null ? Palette.toRgb24(pal.rgb[c]) : 0xFFFFFF;
                g.setFill(Color.rgb((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255));
                g.fillRect(px(mx + x * pw), py(my + y * ph), Math.ceil(px(pw)), Math.ceil(py(ph)));
            }
        g.setGlobalAlpha(1);
        return new double[] { sp.w * pw, sp.h * ph };
    }

    // ================================================================ souris
    private double[] solSouris(MouseEvent e) {
        return PlanSalles.sol(e.getX() / (2.0 * z), e.getY() / z);
    }

    private void survol(MouseEvent e) {
        double[] s = solSouris(e);
        int x = (int) Math.floor(s[0]), y = (int) Math.floor(s[1]);
        String t = "Point du mode 0 : " + (int) (e.getX() / (2 * z)) + ", " + (int) (e.getY() / z);
        if (x >= 0 && x <= 63 && y >= 0 && y <= 63) t += "    Sol : x = " + x + ", y = " + y + "  (case " + (x >> 3) + ", " + (y >> 3) + ")";
        coord.setText(t);
    }

    private void souris(MouseEvent e) {
        survol(e);
        if (e.getButton() == MouseButton.SECONDARY) { annulerOutil(); dessiner(); return; }
        double[] s = solSouris(e);
        switch (outil) {
            case ZONE, CASES -> {
                if (e.getEventType() == MouseEvent.MOUSE_PRESSED) dragDebut = s;
                dragFin = s;
                if (e.getEventType() == MouseEvent.MOUSE_RELEASED && dragDebut != null) {
                    int[] v = zoneDrag();
                    Consumer<int[]> f = quandFini;
                    annulerOutil();
                    if (f != null) f.accept(v);
                }
                dessiner();
            }
            case POINT -> {
                if (e.getEventType() != MouseEvent.MOUSE_RELEASED) return;
                int[] v = { clamp((int) Math.round(s[0]), 2, 61), clamp((int) Math.round(s[1]), 2, 61) };
                Consumer<int[]> f = quandFini;
                annulerOutil();
                if (f != null) f.accept(v);
            }
            case PIXEL -> {
                if (e.getEventType() != MouseEvent.MOUSE_RELEASED) return;
                int[] v = { clamp((int) (e.getX() / (2 * z)), 0, 159), clamp((int) (e.getY() / z), 0, 143) };
                Consumer<int[]> f = quandFini;
                annulerOutil();
                if (f != null) f.accept(v);
            }
            default -> {
                if (e.getEventType() != MouseEvent.MOUSE_RELEASED || e.isStillSincePress() == false) return;
                choisirSous(e, s);
            }
        }
    }

    /** clic sans outil : choisit le decor, la regle ou l'obstacle sous la souris (le plus petit) */
    private void choisirSous(MouseEvent e, double[] s) {
        double mx = e.getX() / (2 * z), my = e.getY() / z;
        for (Section d : doc.deType("decor")) {
            if (d.salle() != salleVue) continue;
            String[] ps = (d.get("position") == null ? "" : d.get("position")).split("\\s+");
            if (ps.length < 2) continue;
            int x = parse(ps[0], 0), y = parse(ps[1], 0);
            Sprite sp = sprite((d.get("images") == null ? "" : d.get("images")).split("\\s+")[0]);
            String[] zz = (d.get("zoom") == null ? "4x2" : d.get("zoom")).split("x");
            double w = sp == null ? 4 : sp.w * parse(zz[0], 4) / 4.0, h = sp == null ? 8 : sp.h * (zz.length > 1 ? parse(zz[1], 2) : 2);
            if (mx >= x && mx < x + w && my >= y && my < y + h) { choisir(d, true); return; }
        }
        Section best = null;
        int bestAire = Integer.MAX_VALUE;
        for (Section r : doc.deType("regle")) {
            if (r.salle() != salleVue || r.get("quand") == null) continue;
            String[] p = r.get("quand").strip().split("\\s+");
            if (!p[0].equals("tir2") && !p[0].equals("position")) continue;
            int[] zn = { 0, 0, 63, 63 };
            if (p.length >= 6) for (int i = 0; i < 4; i++) zn[i] = parse(p[2 + i], zn[i]);
            if (s[0] >= zn[0] && s[0] < zn[2] + 1 && s[1] >= zn[1] && s[1] < zn[3] + 1) {
                int aire = (zn[2] - zn[0] + 1) * (zn[3] - zn[1] + 1);
                if (aire < bestAire) { bestAire = aire; best = r; }
            }
        }
        if (best != null) { choisir(best, true); return; }
        for (Section o : doc.deType("obstacle")) {
            if (o.salle() != salleVue) continue;
            String[] c = (o.get("cases") == null ? "" : o.get("cases")).split("\\s+");
            if (c.length < 4) continue;
            int cx = (int) Math.floor(s[0]) >> 3, cy = (int) Math.floor(s[1]) >> 3;
            if (cx >= parse(c[0], 0) && cx <= parse(c[2], 0) && cy >= parse(c[1], 0) && cy <= parse(c[3], 0)) { choisir(o, true); return; }
        }
    }

    private int[] zoneDrag() {
        int x0 = clamp((int) Math.floor(Math.min(dragDebut[0], dragFin[0])), 0, 63), x1 = clamp((int) Math.floor(Math.max(dragDebut[0], dragFin[0])), 0, 63);
        int y0 = clamp((int) Math.floor(Math.min(dragDebut[1], dragFin[1])), 0, 63), y1 = clamp((int) Math.floor(Math.max(dragDebut[1], dragFin[1])), 0, 63);
        if (outil == Outil.CASES) return new int[] { x0 >> 3, y0 >> 3, x1 >> 3, y1 >> 3 };
        return new int[] { x0, y0, x1, y1 };
    }

    private void outil(Outil o, String aide, Consumer<int[]> fini) {
        outil = o;
        quandFini = fini;
        dragDebut = dragFin = null;
        aideVue.setText(aide + "  (clic droit : annuler)");
        cv.setCursor(javafx.scene.Cursor.CROSSHAIR);
        cv.requestFocus();
    }

    private void annulerOutil() {
        outil = Outil.AUCUN;
        quandFini = null;
        dragDebut = dragFin = null;
        aideVue.setText("Clic sur une zone, un décor ou un obstacle : le choisir.");
        cv.setCursor(javafx.scene.Cursor.DEFAULT);
    }

    /** captures de la documentation (mode --snapshot) : un glisser de la souris sur le sol, de (x0, y0) a (x1, y1) ;
     *  fin = false : le glisser reste en cours (la zone blanche se voit) ; true : la souris est relachee */
    public void glisser(int x0, int y0, int x1, int y1, boolean fin) {
        if (outil != Outil.ZONE && outil != Outil.CASES) return;
        dragDebut = new double[] { x0 + .5, y0 + .5 };
        dragFin = new double[] { x1 + .5, y1 + .5 };
        if (fin) {
            int[] v = zoneDrag();
            Consumer<int[]> f = quandFini;
            annulerOutil();
            if (f != null) f.accept(v);
        }
        dessiner();
    }

    /** captures : un clic de l'outil en cours (POINT : position au sol ; PIXEL : point du mode 0) */
    public void cliquer(int x, int y) {
        Consumer<int[]> f = quandFini;
        if (outil != Outil.POINT && outil != Outil.PIXEL) return;
        annulerOutil();
        if (f != null) f.accept(new int[] { x, y });
        dessiner();
    }

    // ================================================================ verifier
    private void verifier() {
        try { save(); } catch (Exception e) { messages.getItems().setAll("Enregistrement impossible : " + e.getMessage()); return; }
        messages.getItems().setAll("Vérification...");
        Path rac = racine();
        Thread t = new Thread(() -> {
            List<String> sortie = new ArrayList<>();
            int code;
            try {
                String java = Paths.get(System.getProperty("java.home"), "bin",
                        System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java").toString();
                Path jar = rac.resolve("lib/aventure/outils/gen-aventure.jar"), src = rac.resolve("lib/aventure/outils/GenEnigmes.java");
                if (!Files.isRegularFile(jar) && !Files.isRegularFile(src)) { sortie.add("lib/aventure/outils absent : Projet > Mettre à jour la bibliothèque"); code = 1; }
                else {
                    // le jar se lance avec un JRE (pack) ; la source demande un JDK
                    ProcessBuilder pb = (Files.isRegularFile(jar) ? new ProcessBuilder(java, "-cp", "lib/aventure/outils/gen-aventure.jar", "GenEnigmes")
                            : new ProcessBuilder(java, "lib/aventure/outils/GenEnigmes.java")).directory(rac.toFile()).redirectErrorStream(true);
                    pb.environment().remove("JAVA_TOOL_OPTIONS");
                    pb.environment().remove("_JAVA_OPTIONS");
                    Process p = pb.start();
                    try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                        for (String l; (l = r.readLine()) != null; ) if (!l.startsWith("Picked up")) sortie.add(l);
                    }
                    code = p.waitFor();
                }
            } catch (Exception ex) { sortie.add("Impossible de lancer GenEnigmes : " + ex.getMessage()); code = 1; }
            int c = code;
            Platform.runLater(() -> {
                messages.getItems().setAll(sortie);
                if (c == 0) messages.getItems().add(0, "✔ L'enquête est correcte (elle sera compilée avec le jeu).");
                else messages.getItems().add(0, "✘ Des erreurs (double-clic : aller à l'élément).");
            });
        }, "GenEnigmes");
        t.setDaemon(true);
        t.start();
    }

    private void allerAuMessage(String m) {
        if (m == null) return;
        java.util.regex.Matcher mm = java.util.regex.Pattern.compile("enquete\\.txt:(\\d+):").matcher(m);
        if (mm.find()) allerALaLigne(Integer.parseInt(mm.group(1)));
    }

    // ================================================================ petits outils
    private static int parse(String s, int d) { try { return Integer.parseInt(s.strip()); } catch (Exception e) { return d; } }

    private static int clamp(int v, int a, int b) { return Math.max(a, Math.min(b, v)); }

    private static javafx.util.StringConverter<String> conv(Map<String, String> m) {
        return new javafx.util.StringConverter<>() {
            @Override public String toString(String s) { return s == null ? "" : m.getOrDefault(s, s); }
            @Override public String fromString(String s) {
                for (var e : m.entrySet()) if (e.getValue().equals(s)) return e.getKey();
                return s;
            }
        };
    }
}
