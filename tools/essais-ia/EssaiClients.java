import fr.gxstudio.ai.*;
import fr.gxstudio.ai.AiClient.Message;

import java.nio.file.*;
import java.util.List;

/** Essai des trois clients contre faux_serveur.py (voir LISEZMOI.md). */
public class EssaiClients {
    static int ok, ko;
    static void check(String what, boolean cond) { if (cond) ok++; else { ko++; System.out.println("  ECHEC : " + what); } }
    static String fails(String what, ThrowingRunnable r) {
        try { r.run(); check(what + " (une erreur était attendue)", false); return ""; }
        catch (Exception e) { return String.valueOf(e.getMessage()); }
    }
    interface ThrowingRunnable { void run() throws Exception; }

    public static void main(String[] a) throws Exception {
        String base = a.length > 0 ? a[0] : "http://127.0.0.1:18080";
        String attendu = "Voici une réponse avec « accents » et du code :\n```c\ngx_init();\n```\n";
        List<Message> conv = List.of(Message.system("Consigne « système »."), Message.user("Question\tavec \"guillemets\" et \\ antislash\nligne 2"));

        AiClient o = new OllamaClient(base + "/ollama", 8192);
        check("ollama modèles", o.models().equals(List.of("fanou-expert:latest", "fanou-coder:latest")));
        StringBuilder sb = new StringBuilder();
        check("ollama réponse", o.ask("fanou-expert", conv, sb::append).equals(attendu));
        check("ollama fragments", sb.toString().equals(attendu));
        String req = Files.readString(Path.of("/tmp/derniere_requete.json"));
        check("ollama num_ctx", req.contains("\"num_ctx\": 8192"));
        check("ollama message system", req.contains("\"role\": \"system\""));
        check("ollama modèle inconnu", fails("ollama 404", () -> o.ask("inconnu", conv, null)).contains("not found"));
        check("ollama local", !o.online());

        AiClient c = new ClaudeClient(base + "/claude", "bonne-cle");
        check("claude modèles", c.models().equals(List.of("modele-a", "modele-b")));
        check("claude réponse", c.ask("modele-a", conv, null).equals(attendu));
        req = Files.readString(Path.of("/tmp/derniere_requete.json"));
        check("claude system à part", req.contains("\"system\": \"Consigne « système ».\""));
        check("claude max_tokens", req.contains("\"max_tokens\": 4096"));
        check("claude caractères spéciaux", req.contains("Question\\tavec \\\"guillemets\\\" et \\\\ antislash\\nligne 2"));
        check("claude clé refusée", fails("claude 401", () -> new ClaudeClient(base + "/claude", "mauvaise").models()).contains("clé d'API refusée"));
        check("claude modèle inconnu", fails("claude 404", () -> c.ask("inconnu", conv, null)).contains("modèle inconnu"));
        check("claude erreur en cours de flux", fails("claude surcharge", () -> c.ask("surcharge", conv, null)).contains("Overloaded"));
        check("claude clé vide", fails("clé vide", () -> new ClaudeClient("")).contains("vide"));
        check("claude en ligne", new ClaudeClient("x").online());

        AiClient p = new OpenAiClient(base + "/openai/v1/", "bonne-cle");
        check("openai modèles", p.models().equals(List.of("gpt-x", "mistral-y")));
        check("openai réponse", p.ask("gpt-x", conv, null).equals(attendu));
        check("openai clé refusée", fails("openai 401", () -> new OpenAiClient(base + "/openai/v1", "").models()).contains("refusée"));
        check("openai local", !p.online() && new OpenAiClient("https://api.openai.com/v1", "k").online());

        // arret en cours de generation : le fil est interrompu, ask() doit rendre la main vite
        Thread t = new Thread(() -> {
            try { o.ask("lent", conv, null); check("arrêt : InterruptedException attendue", false); }
            catch (InterruptedException e) { ok++; }
            catch (Exception e) { check("arrêt : " + e, false); }
        });
        t.start(); Thread.sleep(400); t.interrupt(); t.join(3000);
        check("arrêt en moins de 3 s", !t.isAlive());

        check("injoignable", fails("port fermé", () -> new OllamaClient("http://127.0.0.1:9", 0).models()) != null);
        check("isLocal", AiClient.isLocal("http://192.168.1.95:11434") && AiClient.isLocal("http://tour:11434") && !AiClient.isLocal("https://api.anthropic.com"));
        System.out.println(ok + " vérifications réussies, " + ko + " échec(s)");
        System.exit(ko == 0 ? 0 : 1);
    }
}
