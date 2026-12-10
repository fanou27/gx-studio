package fr.gxstudio.ai;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.function.Consumer;

/**
 * Claude par l'API d'Anthropic (Messages API). Il faut une cle d'API, creee dans la
 * Claude Console : l'identifiant et le mot de passe du site claude.ai ne servent pas ici,
 * et l'usage de l'API est facture a part de l'abonnement claude.ai.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public final class ClaudeClient extends HttpAi {
    public static final String URL = "https://api.anthropic.com";
    private static final String VERSION = "2023-06-01";
    /** Longueur maximale d'une reponse, en tokens (obligatoire dans cette API). */
    private static final int MAX_TOKENS = 4096;
    private final String key;

    public ClaudeClient(String key) { this(URL, key); }

    /** Adresse libre : sert aux essais (faux serveur) et aux passerelles d'entreprise. */
    public ClaudeClient(String url, String key) {
        super(url, "de l'API Claude");
        if (key == null || key.isBlank()) throw new IllegalArgumentException("La clé d'API Claude est vide.");
        this.key = key.trim();
    }

    @Override public String name() { return "Claude"; }

    @Override protected void headers(HttpRequest.Builder b) {
        b.header("x-api-key", key).header("anthropic-version", VERSION);
    }

    @Override public List<String> models() throws IOException, InterruptedException {
        String body = get("/v1/models?limit=100");
        int data = body.indexOf("\"data\"");
        return Json.strings(data < 0 ? body : body.substring(data), "id");
    }

    @Override public String ask(String model, List<Message> messages, Consumer<String> onChunk) throws IOException, InterruptedException {
        // dans cette API, les consignes "system" ne sont pas des messages : elles vont dans un champ a part
        StringBuilder system = new StringBuilder();
        for (Message m : messages) if (m.role().equals("system")) system.append(system.length() > 0 ? "\n\n" : "").append(m.content());
        StringBuilder json = new StringBuilder(256);
        json.append("{\"model\":").append(Json.quote(model)).append(",\"max_tokens\":").append(MAX_TOKENS).append(",\"stream\":true");
        if (system.length() > 0) json.append(",\"system\":").append(Json.quote(system.toString()));
        json.append(",\"messages\":").append(messagesJson(messages, true)).append('}');
        return stream("/v1/messages", json.toString(), onChunk);
    }

    /** Lignes "data: {...}" ; le texte arrive dans les evenements content_block_delta. */
    @Override protected String chunk(String line) throws IOException {
        if (!line.startsWith("data:")) return null;
        String d = line.substring(5).trim();
        String type = Json.string(d, "type", 0);
        if ("error".equals(type)) throw new IOException("Claude : " + message(d));
        if (!"content_block_delta".equals(type)) return null;
        int delta = d.indexOf("\"delta\"");
        return delta < 0 ? null : Json.string(d, "text", delta);
    }

    @Override protected String error(int code, String body) {
        String m = message(body);
        return switch (code) {
            case 401 -> "Claude : clé d'API refusée (Outils > Réglages de l'assistant IA)";
            case 403 -> "Claude : cette clé n'a pas le droit d'utiliser ce modèle" + (m.isEmpty() ? "" : " (" + m + ")");
            case 404 -> "Claude : modèle inconnu" + (m.isEmpty() ? "" : " (" + m + ")");
            case 429 -> "Claude : trop de demandes ou crédit épuisé" + (m.isEmpty() ? "" : " (" + m + ")");
            case 529 -> "Claude : service surchargé, réessayez dans un instant";
            default -> "Claude a répondu " + code + (m.isEmpty() ? "" : " : " + m);
        };
    }

    private static String message(String body) {
        int e = body.indexOf("\"error\"");
        String m = Json.string(body, "message", Math.max(e, 0));
        return m == null ? "" : m;
    }
}
