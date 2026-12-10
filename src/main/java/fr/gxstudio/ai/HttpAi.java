package fr.gxstudio.ai;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Partie commune des clients : requetes HTTP (java.net.http) et lecture de la reponse
 * ligne par ligne, au fil de l'eau.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
abstract class HttpAi implements AiClient {
    protected final String url;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    protected HttpAi(String url, String what) {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("L'adresse " + what + " est vide.");
        String u = url.trim();
        this.url = u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }

    @Override public String where() { return url; }
    @Override public boolean online() { return !AiClient.isLocal(url); }

    /** En-tetes propres au service (cle d'API...). */
    protected abstract void headers(HttpRequest.Builder b);

    /** Message d'erreur lisible a partir du code HTTP et du corps de la reponse. */
    protected abstract String error(int code, String body);

    /** Extrait le morceau de texte d'une ligne de la reponse ; null si la ligne n'en porte pas. */
    protected abstract String chunk(String line) throws IOException;

    protected String get(String path) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(15)).GET();
        headers(b);
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (r.statusCode() != 200) throw new IOException(error(r.statusCode(), r.body()));
        return r.body();
    }

    /** Envoie le corps JSON et lit la reponse en continu. */
    protected String stream(String path, String body, Consumer<String> onChunk) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        headers(b);
        HttpResponse<Stream<String>> r = http.send(b.build(), HttpResponse.BodyHandlers.ofLines());
        StringBuilder text = new StringBuilder();
        try (Stream<String> lines = r.body()) {
            Iterator<String> it = lines.iterator();
            if (r.statusCode() != 200) {
                StringBuilder sb = new StringBuilder();
                it.forEachRemaining(l -> sb.append(l).append('\n'));
                throw new IOException(error(r.statusCode(), sb.toString()));
            }
            while (it.hasNext()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Génération interrompue.");
                String line = it.next();
                if (line.isBlank()) continue;
                String c = chunk(line);
                if (c != null && !c.isEmpty()) {
                    text.append(c);
                    if (onChunk != null) onChunk.accept(c);
                }
            }
        } catch (java.io.UncheckedIOException e) {
            if (interrupted(e)) throw new InterruptedException("Génération interrompue.");
            throw e.getCause();
        }
        return text.toString();
    }

    private URI uri(String path) throws IOException {
        try { return URI.create(url + path); }
        catch (IllegalArgumentException e) { throw new IOException("Adresse invalide : " + url); }
    }

    /** Une lecture bloquee qu'on interrompt remonte comme une erreur d'entree-sortie : on la reconnait ici. */
    private static boolean interrupted(Throwable err) {
        if (Thread.currentThread().isInterrupted()) return true;
        for (Throwable t = err; t != null; t = t.getCause())
            if (t instanceof InterruptedException || String.valueOf(t.getMessage()).contains("InterruptedException")) return true;
        return false;
    }

    /** Tableau JSON des messages {"role":..,"content":..} ; skipSystem : sans les messages "system". */
    protected static String messagesJson(List<Message> messages, boolean skipSystem) {
        StringBuilder json = new StringBuilder("[");
        boolean first = true;
        for (Message m : messages) {
            if (skipSystem && m.role().equals("system")) continue;
            if (!first) json.append(',');
            first = false;
            json.append("{\"role\":").append(Json.quote(m.role())).append(",\"content\":").append(Json.quote(m.content())).append('}');
        }
        return json.append(']').toString();
    }
}
