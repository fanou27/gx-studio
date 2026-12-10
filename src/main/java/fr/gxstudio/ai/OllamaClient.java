package fr.gxstudio.ai;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.function.Consumer;

/**
 * Serveur Ollama (modele local, port 11434 par defaut), sur cette machine ou une autre du reseau.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public final class OllamaClient extends HttpAi {
    private final int contextSize;        // num_ctx ; 0 = reglage du modele

    /** @param url adresse du serveur, par exemple http://localhost:11434 */
    public OllamaClient(String url, int contextSize) {
        super(url, "du serveur Ollama");
        this.contextSize = contextSize;
    }

    @Override public String name() { return "Ollama"; }
    @Override protected void headers(HttpRequest.Builder b) { }

    @Override public List<String> models() throws IOException, InterruptedException {
        return Json.strings(get("/api/tags"), "name");
    }

    @Override public String ask(String model, List<Message> messages, Consumer<String> onChunk) throws IOException, InterruptedException {
        StringBuilder json = new StringBuilder(256);
        json.append("{\"model\":").append(Json.quote(model)).append(",\"stream\":true,\"messages\":").append(messagesJson(messages, false));
        if (contextSize > 0) json.append(",\"options\":{\"num_ctx\":").append(contextSize).append('}');
        return stream("/api/chat", json.append('}').toString(), onChunk);
    }

    @Override protected String chunk(String line) throws IOException {
        String err = Json.string(line, "error", 0);
        if (err != null) throw new IOException("Ollama : " + err);
        return Json.string(line, "content", 0);
    }

    @Override protected String error(int code, String body) {
        String err = Json.string(body, "error", 0);
        return "Ollama a répondu " + code + (err != null ? " : " + err : "");
    }
}
