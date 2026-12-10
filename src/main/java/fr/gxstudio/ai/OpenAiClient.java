package fr.gxstudio.ai;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.function.Consumer;

/**
 * Tout service qui parle le protocole "chat completions" d'OpenAI : OpenAI, Mistral,
 * et les serveurs locaux LM Studio, llama.cpp, Open WebUI... L'adresse est la base de
 * l'API, par exemple https://api.openai.com/v1 ou http://localhost:1234/v1.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public final class OpenAiClient extends HttpAi {
    private final String key;      // vide : pas d'en-tete (serveur local sans cle)

    public OpenAiClient(String url, String key) {
        super(url, "de l'API");
        this.key = key == null ? "" : key.trim();
    }

    @Override public String name() { return "API compatible OpenAI"; }

    @Override protected void headers(HttpRequest.Builder b) {
        if (!key.isEmpty()) b.header("Authorization", "Bearer " + key);
    }

    @Override public List<String> models() throws IOException, InterruptedException {
        return Json.strings(get("/models"), "id");
    }

    @Override public String ask(String model, List<Message> messages, Consumer<String> onChunk) throws IOException, InterruptedException {
        String json = "{\"model\":" + Json.quote(model) + ",\"stream\":true,\"messages\":" + messagesJson(messages, false) + "}";
        return stream("/chat/completions", json, onChunk);
    }

    /** Lignes "data: {...}" puis "data: [DONE]" ; le texte est dans choices[0].delta.content. */
    @Override protected String chunk(String line) throws IOException {
        if (!line.startsWith("data:")) return null;
        String d = line.substring(5).trim();
        if (d.equals("[DONE]")) return null;
        if (d.startsWith("{\"error\"")) throw new IOException(name() + " : " + message(d));
        int delta = d.indexOf("\"delta\"");
        return delta < 0 ? null : Json.string(d, "content", delta);
    }

    @Override protected String error(int code, String body) {
        String m = message(body);
        return switch (code) {
            case 401 -> "Clé d'API refusée par " + url + " (Outils > Réglages de l'assistant IA)";
            case 404 -> "Adresse ou modèle inconnu sur " + url + (m.isEmpty() ? "" : " (" + m + ")");
            case 429 -> "Trop de demandes ou crédit épuisé" + (m.isEmpty() ? "" : " (" + m + ")");
            default -> "Le service a répondu " + code + (m.isEmpty() ? "" : " : " + m);
        };
    }

    private static String message(String body) {
        String m = Json.string(body, "message", 0);
        if (m == null) m = Json.string(body, "error", 0);
        return m == null ? "" : m;
    }
}
