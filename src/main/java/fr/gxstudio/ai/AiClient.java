package fr.gxstudio.ai;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/**
 * Un fournisseur d'IA pour l'assistant : Ollama (modele local), Claude (API d'Anthropic)
 * ou tout service qui parle le protocole d'OpenAI (OpenAI, Mistral, LM Studio, llama.cpp...).
 * Les methodes sont bloquantes : les appeler depuis un fil separe. Interrompre ce fil
 * arrete la generation.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public interface AiClient {

    /** Un message de la conversation. Le role vaut "system", "user" ou "assistant". */
    record Message(String role, String content) {
        public static Message system(String content) { return new Message("system", content); }
        public static Message user(String content) { return new Message("user", content); }
        public static Message assistant(String content) { return new Message("assistant", content); }
    }

    /** Nom du fournisseur, pour l'affichage : "Ollama", "Claude"... */
    String name();

    /** Adresse du service, pour l'affichage. */
    String where();

    /** Vrai si les questions (et le code joint) quittent le reseau local. */
    boolean online();

    /** Noms des modeles proposes par le service. */
    List<String> models() throws IOException, InterruptedException;

    /**
     * Envoie une conversation et renvoie la reponse complete.
     *
     * @param model    nom du modele
     * @param messages la conversation, du plus ancien au plus recent
     * @param onChunk  appele a chaque morceau de texte recu ; peut etre null
     * @throws IOException          service injoignable, cle refusee, modele inconnu...
     * @throws InterruptedException si le fil appelant est interrompu (arret demande)
     */
    String ask(String model, List<Message> messages, Consumer<String> onChunk) throws IOException, InterruptedException;

    /** Vrai si l'adresse designe cette machine ou le reseau local (rien ne part sur Internet). */
    static boolean isLocal(String url) {
        try {
            String h = java.net.URI.create(url.trim()).getHost();
            if (h == null) return false;
            h = h.toLowerCase(java.util.Locale.ROOT);
            if (h.equals("localhost") || h.endsWith(".local") || h.endsWith(".lan") || !h.contains(".") && !h.contains(":")) return true;
            if (h.equals("::1") || h.equals("[::1]")) return true;
            if (h.startsWith("127.") || h.startsWith("10.") || h.startsWith("192.168.")) return true;
            if (h.matches("172\\.(1[6-9]|2\\d|3[01])\\..*")) return true;
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
