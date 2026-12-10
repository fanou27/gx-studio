package fr.gxstudio.ui;

import fr.gxstudio.model.Project;
import javafx.beans.property.*;
import javafx.collections.*;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.control.cell.*;
import javafx.scene.layout.*;
import javafx.stage.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * Banques d'une cartouche CPCteleraNext (0.11.0) : editeur de cfg/cartridge.mk.
 * <p>
 * Une cartouche CPC+ / GX4000 a jusqu'a 32 banques de 16 Ko. La banque 0 (et les suivantes, si
 * PROGRAM_BANKS > 1) contient le demarrage et le programme, recopies en RAM ; les banques 1 a 31 recoivent
 * les fichiers de donnees (ADD_BANK_FILE fichier, banque [, LOWER|UPPER]), mis bout a bout dans l'ordre.
 * LOWER : le fichier est lu par la ROM basse (&0000-&3FFF), sa banque doit etre 1 a 7. Le Makefile ecrit
 * src/banks.h (CART_&lt;FICHIER&gt;_BANK / _OFS / _SIZE / _UPPER) et arrete la compilation si une banque deborde.
 * <p>
 * La boite montre le remplissage de chaque banque (taille des fichiers deja presents ; un fichier produit
 * par la compilation, comme assets/sprite.bin, n'a sa taille qu'apres un premier F7), et reecrit les
 * commandes PROGRAM_BANKS et ADD_BANK_FILE en fin de fichier ; le reste de cartridge.mk n'est pas touche.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class CartBanksDialog {
    static final int BANK = 16384;
    private static final Pattern CALL = Pattern.compile(
            "\\$\\(eval\\s+\\$\\(call\\s+CARTRIDGE\\s*,\\s*(ADD_BANK_FILE|PROGRAM_BANKS)\\s*,([^)]*)\\)\\s*\\)");
    static final String MARK = "# --- Banques (ecrit par GX Studio : Projet > Banques de la cartouche) ---";

    /** Une ligne ADD_BANK_FILE. */
    public static class Entry {
        final StringProperty file = new SimpleStringProperty();
        final IntegerProperty bank = new SimpleIntegerProperty(1);
        final StringProperty rom = new SimpleStringProperty("");
        Entry(String f, int b, String r) { file.set(f); bank.set(b); rom.set(r); }
    }

    /** Lecture de cartridge.mk : les fichiers des banques et le nombre de banques du programme. */
    public static int read(String text, List<Entry> out) {
        int prog = 1;
        Matcher m = CALL.matcher(text);
        while (m.find()) {
            String[] a = m.group(2).split(",");
            for (int i = 0; i < a.length; i++) a[i] = a[i].trim();
            if (m.group(1).equals("PROGRAM_BANKS")) { try { prog = Integer.parseInt(a[0]); } catch (NumberFormatException ignored) { } continue; }
            if (a.length < 2) continue;
            int b;
            try { b = Integer.parseInt(a[1]); } catch (NumberFormatException e) { continue; }
            out.add(new Entry(a[0], b, a.length > 2 ? a[2].toUpperCase(Locale.ROOT) : ""));
        }
        return prog;
    }

    /** Ecriture : les anciennes commandes sont retirees, les nouvelles ajoutees a la fin (PROGRAM_BANKS d'abord). */
    public static String write(String text, int prog, List<Entry> entries) {
        String t = CALL.matcher(text).replaceAll("");
        int k = t.indexOf(MARK);
        if (k >= 0) t = t.substring(0, k);
        t = t.replaceAll("(?m)^[ \\t]+$", "").replaceAll("\\n{3,}", "\n\n").stripTrailing() + "\n\n" + MARK + "\n";
        if (prog > 1) t += "$(eval $(call CARTRIDGE, PROGRAM_BANKS , " + prog + " ))\n";
        for (Entry e : entries)
            t += "$(eval $(call CARTRIDGE, ADD_BANK_FILE , " + e.file.get() + " , " + e.bank.get()
                    + (e.rom.get().isEmpty() ? "" : " , " + e.rom.get()) + " ))\n";
        return t;
    }

    /** Ouvre la boite ; true si cartridge.mk a ete reecrit. */
    public static boolean show(Window owner, Project p) {
        Path mk = p.dir.resolve("cfg/cartridge.mk");
        String text;
        try { text = Files.readString(mk, StandardCharsets.ISO_8859_1); }
        catch (IOException e) { new Alert(Alert.AlertType.ERROR, "Lecture de " + mk + " : " + e.getMessage()).showAndWait(); return false; }
        ObservableList<Entry> rows = FXCollections.observableArrayList();
        int prog0 = read(text, rows);

        Dialog<ButtonType> d = new Dialog<>();
        d.initOwner(owner);
        d.setTitle("Banques de la cartouche - " + p.name);
        d.setHeaderText("Cartouche CPC+ / GX4000 : 32 banques de 16 Ko au plus (cfg/cartridge.mk)");
        Spinner<Integer> prog = new Spinner<>(1, 8, prog0);
        prog.setPrefWidth(70);

        TableView<Entry> table = new TableView<>(rows);
        table.setEditable(true);
        table.setPrefHeight(220);
        TableColumn<Entry, Integer> cBank = new TableColumn<>("Banque");
        cBank.setCellValueFactory(c -> c.getValue().bank.asObject());
        List<Integer> banks = new ArrayList<>();
        for (int i = 1; i < 32; i++) banks.add(i);
        cBank.setCellFactory(ComboBoxTableCell.forTableColumn(FXCollections.observableArrayList(banks)));
        cBank.setOnEditCommit(e -> e.getRowValue().bank.set(e.getNewValue()));
        TableColumn<Entry, String> cFile = new TableColumn<>("Fichier (relatif au projet)");
        cFile.setCellValueFactory(c -> c.getValue().file);
        cFile.setCellFactory(TextFieldTableCell.forTableColumn());
        cFile.setOnEditCommit(e -> e.getRowValue().file.set(e.getNewValue().trim()));
        cFile.setPrefWidth(280);
        TableColumn<Entry, String> cRom = new TableColumn<>("Lu par");
        cRom.setCellValueFactory(c -> c.getValue().rom);
        cRom.setCellFactory(ComboBoxTableCell.forTableColumn("", "UPPER", "LOWER"));
        cRom.setOnEditCommit(e -> e.getRowValue().rom.set(e.getNewValue()));
        TableColumn<Entry, String> cSize = new TableColumn<>("Taille");
        cSize.setCellValueFactory(c -> new SimpleStringProperty(sizeText(p, c.getValue().file.get())));
        cSize.setPrefWidth(150);
        table.getColumns().addAll(List.of(cBank, cFile, cRom, cSize));

        VBox fill = new VBox(4);
        Label progInfo = new Label();
        progInfo.setWrapText(true);
        progInfo.setMaxWidth(650);
        Runnable refresh = () -> {
            table.refresh();
            fill.getChildren().clear();
            Map<Integer, Long> used = new TreeMap<>();
            for (Entry e : rows) used.merge(e.bank.get(), Math.max(0, size(p, e.file.get())), Long::sum);
            for (var e : used.entrySet()) {
                ProgressBar pb = new ProgressBar(Math.min(1.0, e.getValue() / (double) BANK));
                pb.setPrefWidth(220);
                boolean over = e.getValue() > BANK, bad = e.getKey() < prog.getValue();
                Label l = new Label("banque " + e.getKey() + " : " + e.getValue() + " / " + BANK + " octets"
                        + (over ? "  DÉBORDE" : "") + (bad ? "  (réservée au programme !)" : ""));
                if (over || bad) l.setStyle("-fx-text-fill: #c00000; -fx-font-weight: bold;");
                fill.getChildren().add(new HBox(8, pb, l));
            }
            for (Entry e : rows)
                if (e.rom.get().equals("LOWER") && e.bank.get() > 7) {
                    Label l = new Label(e.file.get() + " : lu par la ROM basse, sa banque doit être 1 à 7");
                    l.setStyle("-fx-text-fill: #c00000;");
                    fill.getChildren().add(l);
                }
            long bin = programSize(p);
            int need = bin < 0 ? 0 : (int) ((bin + 256 + BANK - 1) / BANK);
            progInfo.setText("Banques 0 à " + (prog.getValue() - 1) + " : démarrage (256 octets) et programme, recopiés en RAM. "
                    + (bin < 0 ? "Taille du programme connue après une compilation (F7)."
                       : "Programme compilé : " + bin + " octets, soit " + need + " banque(s)"
                         + (need > prog.getValue() ? " : AUGMENTEZ « banques du programme »." : ".")));
            progInfo.setStyle(need > prog.getValue() ? "-fx-text-fill: #c00000;" : "");
        };
        prog.valueProperty().addListener((o, a, b) -> refresh.run());
        rows.addListener((ListChangeListener<Entry>) c -> refresh.run());
        for (TableColumn<Entry, ?> c : table.getColumns()) c.addEventHandler(TableColumn.editCommitEvent(), e -> refresh.run());

        Button add = new Button("Ajouter un fichier…"), del = new Button("Retirer"), up = new Button("▲"), down = new Button("▼");
        add.setOnAction(e -> {
            FileChooser fc = new FileChooser();
            fc.setTitle("Fichier à mettre dans une banque (.bin, musique, niveau...)");
            fc.setInitialDirectory(p.dir.toFile());
            File f = fc.showOpenDialog(d.getDialogPane().getScene().getWindow());
            if (f == null) return;
            Path rel = p.dir.toAbsolutePath().normalize().relativize(f.toPath().toAbsolutePath().normalize());
            int b = Math.max(prog.getValue(), 1);
            Entry last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
            if (last != null) b = Math.max(b, last.bank.get());
            rows.add(new Entry(rel.toString().replace('\\', '/'), b, ""));
        });
        del.setOnAction(e -> rows.remove(table.getSelectionModel().getSelectedItem()));
        up.setOnAction(e -> move(table, rows, -1));
        down.setOnAction(e -> move(table, rows, 1));

        Label help = new Label("Les fichiers d'une banque y sont mis bout à bout, dans l'ordre de la liste (▲ ▼). "
                + "Le code les trouve dans src/banks.h : CART_<NOM>_BANK, _OFS, _SIZE (et _UPPER : adresse vue par la ROM haute). "
                + "Lu par : vide ou UPPER = ROM haute (&C000, toutes banques), LOWER = ROM basse (&0000, banques 1 à 7). "
                + "Double-clic sur une case pour la modifier.");
        help.setWrapText(true);
        help.setMaxWidth(640);
        VBox box = new VBox(10, new HBox(8, new Label("Banques du programme (PROGRAM_BANKS) :"), prog), progInfo,
                table, new HBox(8, add, del, up, down), new Label("Remplissage :"), fill, help);
        box.setPadding(new Insets(10));
        box.setPrefWidth(680);
        d.getDialogPane().setContent(box);
        d.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        d.setResizable(true);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        refresh.run();
        if (d.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return false;
        rows.removeIf(e -> e.file.get() == null || e.file.get().isBlank());
        try {
            Files.writeString(mk, write(text, prog.getValue(), rows), StandardCharsets.ISO_8859_1);
            return true;
        } catch (IOException e) {
            new Alert(Alert.AlertType.ERROR, "Écriture de " + mk + " : " + e.getMessage()).showAndWait();
            return false;
        }
    }

    private static void move(TableView<Entry> t, ObservableList<Entry> rows, int dir) {
        int i = t.getSelectionModel().getSelectedIndex(), j = i + dir;
        if (i < 0 || j < 0 || j >= rows.size()) return;
        Entry e = rows.remove(i);
        rows.add(j, e);
        t.getSelectionModel().select(j);
    }

    /**
     * Taille du programme recopie en RAM : de s__CODE a s__ENDPROG (obj/PROJNAME.noi, ecrit par l'editeur
     * de liens). obj/PROJNAME.bin ne convient pas : hex2bin le remplit depuis l'adresse 0. -1 si inconnue.
     */
    static long programSize(Project p) {
        try {
            Integer code = null, end = null;
            for (String l : Files.readAllLines(p.dir.resolve("obj/" + p.cpctName() + ".noi"), StandardCharsets.ISO_8859_1)) {
                String[] w = l.trim().split("\\s+");
                if (w.length < 3 || !w[0].equals("DEF")) continue;
                if (w[1].equals("s__CODE")) code = Integer.decode(w[2]);
                if (w[1].equals("s__ENDPROG")) end = Integer.decode(w[2]);
            }
            return code != null && end != null && end >= code ? end - code + 1 : -1;
        } catch (Exception e) { return -1; }
    }

    static long size(Project p, String rel) {
        try { return Files.size(p.dir.resolve(rel)); } catch (Exception e) { return -1; }
    }

    static String sizeText(Project p, String rel) {
        long s = size(p, rel);
        return s < 0 ? "produit à la compilation" : s + " octets";
    }
}
