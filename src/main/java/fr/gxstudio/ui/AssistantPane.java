package fr.gxstudio.ui;

import fr.gxstudio.ai.*;
import fr.gxstudio.ai.AiClient.Message;
import fr.gxstudio.build.Settings;
import fr.gxstudio.ui.SymbolIndex.Sym;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Onglet « Assistant IA » (Ctrl+Maj+A) : pose une question a un modele de langage, au choix
 * (Outils > Reglages de l'assistant IA) :
 *   - Ollama : modele local, sur cette machine ou une autre du reseau, rien ne sort ;
 *   - Claude : API d'Anthropic, avec une cle d'API ;
 *   - API compatible OpenAI : OpenAI, Mistral, LM Studio, llama.cpp...
 * La selection ou le fichier affiche peuvent etre joints ; le code propose s'insere d'un clic.
 *
 * Aucun modele ne connait la bibliotheque de GX Studio. L'assistant joint donc a chaque
 * question la vraie documentation des fonctions concernees (AiContext.relevantApi), puis
 * relit la reponse : ce qui n'existe pas est signale, et « Corriger avec la bibliotheque »
 * renvoie la liste au modele.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class AssistantPane extends BorderPane {

    /** Ce dont l'assistant a besoin du reste du studio. */
    public interface Host {
        /** Texte selectionne dans l'editeur de code actif, ou null. */
        String selection();
        /** Nom du fichier affiche par l'editeur de code actif, ou null. */
        String currentFileName();
        /** Contenu affiche par l'editeur de code actif (meme non enregistre), ou null. */
        String currentFileText();
        /** Insere le code a la place de la selection (ou au curseur) ; faux s'il n'y a pas d'editeur de code actif. */
        boolean insert(String code);
        /** Symboles connus pour le fichier actif, sinon pour le projet ; vide sans projet. */
        List<Sym> symbols();
        /** Toutes les etiquettes assembleur du projet, en minuscules (SymbolIndex.asmLabels) ; vide sans projet. */
        Set<String> asmLabels();
        /** Identificateurs des en-tetes C du projet (SymbolIndex.headerWords) ; vide sans projet. */
        Set<String> headerWords();
        /** Structures de la bibliotheque, nom -> texte (SymbolIndex.structs) ; vide sans projet. */
        Map<String, String> structs();
        /** Vrai si le fichier actif (sinon le projet) est en C, faux pour l'assembleur. */
        boolean cMode();
        /** Machine visee par le projet ("CPC+ / GX4000", "CPC"), ou null sans projet. */
        String target();
        Settings settings();
        /** Ouvre la boite des reglages de l'assistant. */
        void openSettings();
        /** Demande une confirmation a l'utilisateur. */
        boolean confirm(String title, String text);
    }

    private static final Pattern CODE_BLOCK = Pattern.compile("```[A-Za-z0-9_+-]*\\n(.*?)```", Pattern.DOTALL);
    /** Un token vaut environ trois caracteres : sert a repartir le contexte entre code joint, bibliotheque et reponse. */
    private static final int CHARS_PER_TOKEN = 3;
    /** Budget retenu pour les services en ligne, dont le contexte depasse largement celui d'un modele local. */
    private static final int ONLINE_CONTEXT = 48000;

    private final Host host;
    private AiClient client;
    private final ComboBox<String> models = new ComboBox<>();
    private final CheckBox withSelection = new CheckBox("Joindre la sélection");
    private final CheckBox withFile = new CheckBox("Joindre le fichier");
    private final CheckBox withApi = new CheckBox("Joindre la bibliothèque");
    private final Label provider = new Label();
    private final Label state = new Label();
    private final TextArea conversation = new TextArea();
    private final TextArea input = new TextArea();
    private final Button send = new Button("Envoyer");
    private final Button stop = new Button("■ Arrêter");
    private final Button insert = new Button("Insérer le code");
    private final Button copy = new Button("Copier le code");
    private final Button fix = new Button("Corriger avec la bibliothèque");
    /** Choix du bloc de code a inserer ou copier, quand la reponse en contient plusieurs. */
    private final ComboBox<String> blocks = new ComboBox<>();
    private List<String> codeBlocks = List.of();

    private final List<Message> history = new ArrayList<>();
    private Thread worker;
    private String lastAnswer = "";
    /** Ce que la derniere reponse utilise et qui n'existe pas. */
    private List<String> lastProblems = List.of();
    /** Services en ligne deja acceptes pendant cette session (adresse). */
    private final Set<String> accepted = new HashSet<>();
    private boolean filling;

    public AssistantPane(Host host) {
        this.host = host;
        models.setPromptText("modèle");
        models.setPrefWidth(210);
        models.setOnAction(e -> {
            if (filling || models.getValue() == null) return;
            host.settings().aiModel(models.getValue());
            host.settings().save();
        });
        withSelection.setSelected(true);
        withSelection.setTooltip(new Tooltip("Ajoute à la question le texte sélectionné dans l'éditeur de code"));
        withFile.setTooltip(new Tooltip("Ajoute à la question tout le fichier affiché (coupé s'il est très long)"));
        withApi.setSelected(true);
        withApi.setTooltip(new Tooltip("Ajoute à la question la vraie documentation des fonctions de la bibliothèque concernées,\npour que le modèle n'invente rien"));
        Button refresh = new Button("↻");
        refresh.setTooltip(new Tooltip("Se reconnecter et relire la liste des modèles"));
        refresh.setOnAction(e -> reconnect());
        Button prefs = new Button("Réglages…");
        prefs.setTooltip(new Tooltip("Choisir le fournisseur : Ollama (local), Claude, API compatible OpenAI"));
        prefs.setOnAction(e -> host.openSettings());
        Button clear = new Button("Nouvelle conversation");
        clear.setOnAction(e -> newConversation());
        provider.setStyle("-fx-font-weight: bold;");
        state.setPadding(new Insets(0, 0, 0, 6));
        setTop(new ToolBar(provider, models, refresh, prefs, new Separator(), withSelection, withFile, withApi));

        conversation.setEditable(false);
        conversation.setWrapText(true);
        conversation.setPromptText("Posez une question sur votre code, sur la bibliothèque ou sur la machine (CPC, CPC+, GX4000).");
        setCenter(conversation);

        input.setWrapText(true);
        input.setPrefRowCount(2);
        input.setPromptText("Votre question (Ctrl+Entrée pour envoyer)");
        input.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER && e.isShortcutDown()) { send(); e.consume(); }
        });
        send.setOnAction(e -> send());
        stop.setOnAction(e -> stop());
        stop.setDisable(true);
        insert.setTooltip(new Tooltip("Remplace la sélection de l'éditeur (ou insère au curseur) par le bloc de code proposé,\nremis au retrait de la ligne où il arrive"));
        insert.setOnAction(e -> insertCode());
        insert.setDisable(true);
        copy.setOnAction(e -> copyCode());
        copy.setDisable(true);
        fix.setTooltip(new Tooltip("Renvoie au modèle la liste de ce qui n'existe pas, avec la vraie documentation, pour qu'il corrige"));
        fix.setOnAction(e -> askFix());
        fix.setDisable(true);
        // une HBox et non une ToolBar : le message d'etat se raccourcit ("...") au lieu de disparaitre dans le menu ">>"
        javafx.scene.layout.HBox actions = new javafx.scene.layout.HBox(6, send, stop, blocks, insert, copy, fix, clear, state);
        blocks.setVisible(false);
        blocks.setManaged(false);
        blocks.setMaxWidth(230);
        blocks.setTooltip(new Tooltip("La réponse contient plusieurs blocs de code : celui-ci sera inséré ou copié.\nLe plus long est proposé d'abord."));
        actions.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        actions.setPadding(new Insets(5, 6, 5, 6));
        for (Button bt : List.of(send, stop, insert, copy, fix, clear)) bt.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        javafx.scene.layout.HBox.setHgrow(state, javafx.scene.layout.Priority.ALWAYS);
        state.setMaxWidth(Double.MAX_VALUE);
        Tooltip stateTip = new Tooltip();
        stateTip.textProperty().bind(state.textProperty());
        state.setTooltip(stateTip);
        setBottom(new VBox(input, actions));

        reconnect();
    }

    /** Fabrique le client du fournisseur choisi dans les reglages. */
    static AiClient create(Settings s) {
        return switch (s.aiProvider) {
            case "claude" -> new ClaudeClient(s.claudeKeyOrEnv());
            case "openai" -> new OpenAiClient(s.openaiUrl, s.openaiKeyOrEnv());
            default -> new OllamaClient(s.ollamaUrl, s.ollamaContext);
        };
    }

    /** Relit les reglages (fournisseur, adresse, cle) et recharge la liste des modeles. */
    public final void reconnect() {
        Settings s = host.settings();
        AiClient c;
        try {
            c = create(s);
        } catch (IllegalArgumentException ex) {
            client = null;
            provider.setText(s.aiProvider.equals("claude") ? "Claude" : s.aiProvider.equals("openai") ? "API OpenAI" : "Ollama");
            models.getItems().clear();
            state.setText(ex.getMessage() + " Bouton « Réglages… ».");
            return;
        }
        client = c;
        provider.setText(c.name());
        provider.setTooltip(new Tooltip(c.where() + (c.online() ? "\nService en ligne : les questions et le code joint quittent votre machine."
                                                              : "\nRéseau local : rien ne part sur Internet.")));
        state.setText("Connexion à " + c.where() + "…");
        Thread t = new Thread(() -> {
            try {
                List<String> names = c.models();
                Platform.runLater(() -> { if (client == c) showModels(names, c); });
            } catch (Exception ex) {
                if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
                String why = ex instanceof java.net.ConnectException || ex instanceof java.net.http.HttpTimeoutException
                        || ex.getMessage() == null ? c.name() + " injoignable à " + c.where() : ex.getMessage();
                Platform.runLater(() -> { if (client == c) { models.getItems().clear(); state.setText(why); } });
            }
        }, "assistant-modeles");
        t.setDaemon(true);
        t.start();
    }

    private void showModels(List<String> names, AiClient c) {
        String wanted = host.settings().aiModel();
        filling = true;
        models.getItems().setAll(names);
        if (names.contains(wanted)) models.setValue(wanted);
        else if (!names.isEmpty()) models.setValue(names.get(0));
        else models.setValue(null);
        filling = false;
        state.setText(names.isEmpty() ? "Aucun modèle proposé par " + c.where()
                : names.size() + " modèle(s)" + (c.online() ? " · service en ligne" : " · réseau local"));
    }

    /** Donne le focus a la zone de saisie (ouverture de l'onglet). */
    public void focusInput() { input.requestFocus(); }

    /** Ecrit la question dans la zone de saisie et l'envoie (captures de la documentation). */
    public void submit(String question) {
        input.setText(question);
        send();
    }

    /** Efface la conversation : le modele oublie les echanges precedents. */
    public void newConversation() {
        stop();
        history.clear();
        conversation.clear();
        lastAnswer = "";
        lastProblems = List.of();
        showBlocks(List.of());
        insert.setDisable(true);
        copy.setDisable(true);
        fix.setDisable(true);
    }

    /** Arrete la generation en cours (bouton, nouvelle conversation, fermeture du studio). */
    public void stop() {
        Thread t = worker;
        if (t != null) t.interrupt();
    }

    /** Nombre de tokens sur lequel repartir question, code joint et bibliotheque. */
    private int contextTokens() {
        return client != null && client instanceof OllamaClient ? host.settings().ollamaContext : ONLINE_CONTEXT;
    }

    /** Part du contexte reservee a l'extrait de la bibliotheque : un quart environ. */
    private int apiBudget() { return contextTokens() * CHARS_PER_TOKEN / 4; }

    private String systemPrompt() {
        boolean c = host.cMode();
        String target = host.target();
        return "Tu es l'assistant de GX Studio, un atelier de création de jeux pour Amstrad CPC, CPC+ et GX4000 "
                + "(processeur Z80, 8 bits, 64 Ko de mémoire)."
                + (target == null ? "" : " Le projet ouvert vise : " + target + ".")
                + (c ? " Le code est en C, compilé par SDCC pour Z80, avec la bibliothèque gx.h du studio : types uint8_t et uint16_t, "
                     + "pas de nombres flottants, pas de printf ni de malloc."
                     : " Le code est en assembleur Z80, à la syntaxe de l'assembleur rasm, avec les routines du dossier lib/ du projet.")
                + " Tu réponds en français, de façon concise. Le code que tu proposes est dans un bloc de code, commenté en français."
                + " Règle absolue : pour la bibliothèque du studio, tu n'utilises que ce qui figure dans la rubrique"
                + " « Bibliothèque du projet » de la question, avec exactement ces noms" + (c ? " et ces paramètres." : " et ces registres.")
                + " Si ce qu'il faut n'y figure pas, tu le dis clairement et tu n'inventes ni fonction, ni routine, ni constante."
                + " Cette rubrique est une documentation de référence, jointe automatiquement : elle ne fait pas partie de la question."
                + " Le code que l'utilisateur joint (passage sélectionné, fichier) est le code de son projet : les fonctions, variables"
                + " et constantes qu'il définit existent, même si elles ne figurent pas dans la bibliothèque. Quand on te demande"
                + " d'expliquer un passage, tu expliques ce passage tel qu'il est écrit, sans le réécrire.";
    }

    private void send() {
        String question = input.getText().strip();
        if (worker != null || question.isEmpty()) return;

        int maxAttached = contextTokens() * CHARS_PER_TOKEN * 4 / 10;   // 40 % du contexte au plus
        StringBuilder content = new StringBuilder(question);
        String attached = "";
        String sel = withSelection.isSelected() ? host.selection() : null;
        if (withFile.isSelected() && host.currentFileText() != null) {
            content.append("\n\nFichier ").append(host.currentFileName()).append(" (code du projet) :\n```\n")
                   .append(cut(host.currentFileText(), maxAttached)).append("\n```");
            attached = " [+ " + host.currentFileName() + " : " + lineCount(host.currentFileText()) + " lignes]";
        }
        if (sel != null && !sel.isBlank()) {
            content.append("\n\nPassage sélectionné").append(host.currentFileName() == null ? "" : " dans " + host.currentFileName())
                   .append(" (code du projet) :\n```\n").append(cut(sel, maxAttached)).append("\n```");
            attached += " [+ sélection : " + lineCount(sel) + (lineCount(sel) > 1 ? " lignes]" : " ligne]");
        }
        if (ask(question, content.substring(question.length()), "Vous" + attached + " : " + question)) input.clear();
    }

    /** Demande au modele de corriger sa derniere reponse, avec la liste de ce qui n'existe pas et la vraie documentation. */
    void askFix() {
        if (worker != null || lastProblems.isEmpty()) return;
        String content = "Ta réponse utilise des éléments qui n'existent pas :\n- " + String.join("\n- ", lastProblems)
                + "\n\nRécris le code en entier en n'utilisant que ce qui existe vraiment."
                + "\nSi une fonction manque dans la bibliothèque, dis-le et écris-la toi-même dans la réponse.";
        // l'extrait joint est choisi d'apres les noms inventes : gx_draw_frame -> ce qui parle de "draw" et de "frame"
        ask(content, "", AiContext.topic(lastProblems), "Vous : corrige avec la vraie bibliothèque (" + lastProblems.size() + " élément(s) à revoir)");
    }

    /**
     * Envoie un message et affiche la reponse au fil de l'eau.
     *
     * @param question la question
     * @param attached le code joint, a la suite de la question (peut etre vide)
     * @param shown    ce qui s'affiche dans la conversation
     * @return faux si rien n'a ete envoye (pas de modele, envoi refuse)
     */
    private boolean ask(String question, String attached, String shown) {
        return ask(question, attached, question, shown);
    }

    /** @param topic texte qui sert a choisir l'extrait de la bibliotheque (la question, en general) */
    private boolean ask(String question, String attached, String topic, String shown) {
        String content = question + attached;
        AiClient c = client;
        String model = models.getValue();
        if (c == null) { reconnect(); return false; }                  // fournisseur mal regle : reconnect() redit pourquoi
        if (model == null) { state.setText("Choisissez un modèle (↻ relit la liste)"); return false; }
        if (c.online() && !accepted.contains(c.where())) {
            if (!host.confirm("Service en ligne", c.name() + " est un service en ligne.\n\nVotre question, la sélection ou le fichier joints "
                    + "et l'extrait de la bibliothèque seront envoyés à\n" + c.where() + "\n\nN'envoyez ni mot de passe ni donnée personnelle. Continuer ?")) return false;
            accepted.add(c.where());
        }

        if (history.isEmpty()) history.add(Message.system(systemPrompt()));
        history.add(Message.user(content));
        trimHistory();
        // l'extrait de la bibliotheque n'accompagne que la derniere question : il ne s'accumule pas dans l'historique
        List<Message> sent = new ArrayList<>(history);
        List<Sym> symbols = host.symbols();
        boolean cMode = host.cMode();
        Set<String> labels = cMode ? Set.of() : host.asmLabels();
        Set<String> headers = cMode ? host.headerWords() : Set.of();
        if (withApi.isSelected()) {
            String api = AiContext.relevantApi(symbols, cMode ? host.structs() : Map.of(), topic, attached, apiBudget());
            if (!api.isBlank()) sent.set(sent.size() - 1, Message.user(content + "\n\nBibliothèque du projet (n'utilise rien d'autre de la bibliothèque) :\n" + api));
        }

        conversation.appendText(shown + "\n\n" + model + " : ");
        send.setDisable(true);
        stop.setDisable(false);
        insert.setDisable(true);
        copy.setDisable(true);
        fix.setDisable(true);
        state.setText("Génération…");

        worker = new Thread(() -> {
            StringBuilder got = new StringBuilder();
            String end = "";
            try {
                c.ask(model, sent, chunk -> {
                    got.append(chunk);
                    Platform.runLater(() -> { conversation.appendText(chunk); scrollToEnd(); });
                });
            } catch (InterruptedException ex) {
                end = " [arrêté]";
            } catch (Exception ex) {
                String m = ex.getMessage();
                end = " [erreur : " + (m == null || ex instanceof java.net.ConnectException ? c.name() + " injoignable à " + c.where() : m) + "]";
            }
            String suffix = end;
            Platform.runLater(() -> finish(got.toString(), suffix, symbols, labels, headers, cMode));
        }, "assistant-generation");
        worker.setDaemon(true);
        worker.start();
        return true;
    }

    /** Oublie les echanges les plus anciens quand l'historique depasse la moitie du contexte. */
    private void trimHistory() {
        int max = contextTokens() * CHARS_PER_TOKEN / 2;
        while (history.size() > 3 && totalChars() > max) {
            history.remove(1);                                          // la plus ancienne question...
            if (history.size() > 2 && history.get(1).role().equals("assistant")) history.remove(1);   // ...et sa reponse
        }
    }

    private int totalChars() {
        int n = 0;
        for (Message m : history) n += m.content().length();
        return n;
    }

    private void finish(String answer, String suffix, List<Sym> symbols, Set<String> labels, Set<String> headers, boolean cMode) {
        worker = null;
        conversation.appendText(suffix + "\n\n");
        if (!answer.isEmpty()) {
            history.add(Message.assistant(answer));
            lastAnswer = answer;
        } else if (!history.isEmpty()) {
            history.remove(history.size() - 1);   // question restee sans reponse : elle ne compte pas
            if (history.size() == 1) history.clear();
        }
        // controle : ce que le code utilise et qui n'existe pas
        lastProblems = answer.isEmpty() || symbols.isEmpty() ? List.of() : AiContext.check(symbols, labels, headers, answer, cMode);
        if (!lastProblems.isEmpty()) {
            conversation.appendText("⚠ Vérification : ce code utilise " + lastProblems.size()
                    + " élément(s) qui n'existent pas.\n   - " + String.join("\n   - ", lastProblems)
                    + "\n   « Corriger avec la bibliothèque » renvoie cette liste au modèle.\n\n");
        }
        scrollToEnd();                                        // la fin de la reponse (et l'avertissement) reste visible
        List<String> found = new ArrayList<>();
        Matcher bm = CODE_BLOCK.matcher(lastAnswer);
        while (bm.find()) if (!bm.group(1).isBlank()) found.add(bm.group(1));
        showBlocks(found);
        boolean noCode = lastCodeBlock() == null;
        send.setDisable(false);
        stop.setDisable(true);
        insert.setDisable(noCode);
        copy.setDisable(noCode);
        fix.setDisable(lastProblems.isEmpty());
        state.setText(lastProblems.isEmpty() ? "" : "Réponse à vérifier : éléments inconnus");
        input.requestFocus();
    }

    private boolean scrollPending;

    /**
     * Montre la fin de la conversation. La hauteur du texte n'est connue qu'apres la mise en
     * page : on attend un instant, et une seule attente sert a tous les morceaux arrives entre-temps.
     */
    private void scrollToEnd() {
        if (scrollPending) return;
        scrollPending = true;
        javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.millis(80));
        p.setOnFinished(e -> {
            scrollPending = false;
            toEnd();
            // un long texte replie ses lignes en plusieurs passes : on y revient une fois la mise en page stable
            javafx.animation.PauseTransition again = new javafx.animation.PauseTransition(javafx.util.Duration.millis(250));
            again.setOnFinished(e2 -> { if (!scrollPending) toEnd(); });
            again.play();
        });
        p.play();
    }

    private void toEnd() {
        if (conversation.lookup(".scroll-pane") instanceof ScrollPane sp) { sp.layout(); sp.setVvalue(sp.getVmax()); }
        else conversation.setScrollTop(Double.MAX_VALUE);
    }

    void insertCode() {
        String code = lastCodeBlock();
        if (code == null) return;
        if (!host.insert(code)) state.setText("Ouvrez d'abord un fichier source (.asm, .c) dans l'éditeur");
    }

    private void copyCode() {
        String code = lastCodeBlock();
        if (code == null) return;
        ClipboardContent cc = new ClipboardContent();
        cc.putString(code);
        Clipboard.getSystemClipboard().setContent(cc);
        state.setText("Code copié");
    }

    /** Range les blocs de code de la reponse ; s'il y en a plusieurs, montre la liste, le plus long choisi. */
    private void showBlocks(List<String> found) {
        codeBlocks = found;
        List<String> labels = new ArrayList<>();
        int longest = 0;
        for (int i = 0; i < found.size(); i++) {
            String b = found.get(i);
            if (lineCount(b) > lineCount(found.get(longest))) longest = i;
            String first = b.strip().split("\n", 2)[0].strip();
            labels.add("Bloc " + (i + 1) + " (" + lineCount(b) + " l.) : " + (first.length() > 28 ? first.substring(0, 28) + "…" : first));
        }
        blocks.getItems().setAll(labels);
        if (!labels.isEmpty()) blocks.getSelectionModel().select(longest);
        blocks.setVisible(found.size() > 1);
        blocks.setManaged(found.size() > 1);
    }

    /** Bloc de code choisi dans la derniere reponse (le seul, ou celui de la liste), ou null. */
    private String lastCodeBlock() {
        if (codeBlocks.isEmpty()) return null;
        int i = blocks.getSelectionModel().getSelectedIndex();
        return codeBlocks.get(i < 0 || i >= codeBlocks.size() ? 0 : i);
    }

    /**
     * Remet un bloc de code au retrait voulu : le retrait commun du bloc est retire, puis chaque
     * ligne recoit indent. La premiere ligne ne recoit que ce qui manque devant le curseur :
     * firstCol est la colonne ou elle arrive dans le retrait de sa ligne (-1 : apres du texte,
     * elle est inseree telle quelle).
     */
    static String reindent(String code, String indent, int firstCol) {
        String[] ls = code.replace("\r", "").split("\n", -1);
        int common = Integer.MAX_VALUE;
        for (String l : ls) if (!l.isBlank()) common = Math.min(common, l.length() - l.stripLeading().length());
        if (common == Integer.MAX_VALUE) common = 0;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < ls.length; i++) {
            String l = ls[i].isBlank() ? "" : ls[i].substring(common);
            if (i > 0) out.append('\n');
            if (l.isEmpty()) continue;
            if (i == 0) out.append(firstCol < 0 ? "" : indent.substring(Math.min(firstCol, indent.length())));
            else out.append(indent);
            out.append(l);
        }
        return out.toString();
    }

    private static int lineCount(String s) {
        String t = s.strip();
        return t.isEmpty() ? 0 : t.split("\n", -1).length;
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "\n[… texte coupé …]";
    }
}
