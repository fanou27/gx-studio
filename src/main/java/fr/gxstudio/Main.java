package fr.gxstudio;

/**
 * Point d'entree : interface graphique, ou commandes (new / build / run).
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class Main {
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && !args[0].startsWith("-")) System.exit(Cli.run(args));
        // Interface : une erreur au demarrage est notee dans ~/.gxstudio/erreur.log
        // (sous Windows, gxstudio.bat lance javaw : aucune console pour la voir).
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> journal(e));
        try {
            javafx.application.Application.launch(fr.gxstudio.ui.StudioApp.class, args);
        } catch (Throwable e) {
            journal(e);
            throw e;
        }
    }

    static void journal(Throwable e) {
        try {
            java.nio.file.Path d = java.nio.file.Paths.get(System.getProperty("user.home"), ".gxstudio");
            java.nio.file.Files.createDirectories(d);
            java.io.StringWriter w = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(w));
            java.nio.file.Files.writeString(d.resolve("erreur.log"), java.time.LocalDateTime.now() + "\n" + w + "\n",
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignored) { }
        e.printStackTrace();
    }
}
