import fr.gxstudio.ui.AiContext;
import fr.gxstudio.ui.SymbolIndex;
import fr.gxstudio.ui.SymbolIndex.Sym;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/**
 * Essai des garde-fous de l'assistant sur les projets du dossier exemples/ :
 *   1. chaque source reel, presente comme une reponse du modele, ne doit rien signaler ;
 *   2. des fonctions et routines inventees doivent etre signalees ;
 *   3. affichage de l'extrait joint a quelques questions (option -v).
 * Usage : java ... EssaiBibliotheque <dossier exemples> [-v]
 */
public class EssaiBibliotheque {
    public static void main(String[] a) throws Exception {
        Path ex = Paths.get(a[0]);
        boolean verbose = a.length > 1 && a[1].equals("-v");
        int files = 0, flagged = 0, ko = 0;
        List<Path> projects;
        try (Stream<Path> s = Files.list(ex)) { projects = new ArrayList<>(s.filter(d -> Files.exists(d.resolve("projet.gxs"))).sorted().toList()); }
        // les cinq modeles de jeux (API gdk), crees dans un dossier temporaire a partir de templates/
        Path tmp = Files.createTempDirectory("gx-essai");
        Path templates = ex.toAbsolutePath().getParent().resolve("templates");
        for (String[] g : fr.gxstudio.build.ProjectFactory.GAMES) {
            Path d = tmp.resolve(g[0]);
            fr.gxstudio.build.ProjectFactory.create(d, "Essai " + g[0], fr.gxstudio.model.Target.GX4000, 64, 0, templates, true, g[0]);
            // build/gen.h (sons, images, objets) : la compilation l'ecrit avant d'appeler SDCC, qui peut manquer ici
            try { new fr.gxstudio.build.Builder(fr.gxstudio.model.Project.load(d), fr.gxstudio.build.Settings.load(), x -> { }).build(new HashMap<>()); }
            catch (Exception e) { /* sans SDCC : les ressources sont quand meme generees */ }
            if (!Files.exists(d.resolve("build/gen.h"))) { System.out.println("ECHEC : build/gen.h absent pour " + g[0]); flagged++; }
            projects.add(d);
        }
        for (Path proj : projects) {
            List<Path> src;
            try (Stream<Path> s = Files.walk(proj.resolve("src"))) { src = s.filter(f -> f.toString().matches(".*\\.(asm|c)$")).sorted().toList(); }
            for (Path f : src) {
                boolean c = f.toString().endsWith(".c");
                String text = Files.readString(f, StandardCharsets.ISO_8859_1);
                List<Sym> syms = SymbolIndex.forFile(f, text, c);
                // le fichier est vu comme une reponse : le modele n'a que la bibliotheque et les autres fichiers
                List<String> pb = AiContext.check(syms, SymbolIndex.asmLabels(f), SymbolIndex.headerWords(f), "Voici le code :\n```\n" + text + "\n```\n", c);
                files++;
                if (!pb.isEmpty()) { flagged++; System.out.println("FAUX POSITIF " + proj.getFileName() + "/" + f.getFileName() + " : " + pb); }
            }
        }
        System.out.println(files + " sources réels contrôlés, " + flagged + " signalé(s) à tort");

        Path cFile = ex.resolve("CasseBriqueC/src/main.c"), asmFile = ex.resolve("CasseBrique/src/main.asm");
        List<Sym> cs = SymbolIndex.forFile(cFile, Files.readString(cFile, StandardCharsets.ISO_8859_1), true);
        List<Sym> as = SymbolIndex.forFile(asmFile, Files.readString(asmFile, StandardCharsets.ISO_8859_1), false);

        String inventC = """
                Voici :
                ```c
                #include "gx.h"
                static void dessiner(void) { gx_text(0, 0, "gx_faux dans une chaine"); }   // gx_commentaire
                void main(void) {
                    gx_init();
                    gx_draw_sprite(0, 10, 20);      /* invention */
                    gx_set_colour(1, 0x0F0);
                    if (joy & JOY_BUTTON_A) dessiner();
                    gx_wait_frame();
                    printf("ok");
                }
                ```
                """;
        List<String> pc = AiContext.check(cs, inventC, true);
        System.out.println("C inventé -> " + pc.size() + " problème(s)"); pc.forEach(x -> System.out.println("   " + x));
        if (pc.size() != 3) { ko++; System.out.println("ECHEC : 3 attendus (gx_draw_sprite, gx_set_colour, JOY_BUTTON_A)"); }

        String inventAsm = """
                ```
                boucle:
                    call wait_vbl          ; invention
                    call nz, draw_all_sprites
                    call clear_screen
                    call locale
                    jr boucle
                locale: ret
                ```
                """;
        List<String> pa = AiContext.check(as, SymbolIndex.asmLabels(asmFile), inventAsm, false);
        System.out.println("ASM inventé -> " + pa.size() + " problème(s)"); pa.forEach(x -> System.out.println("   " + x));
        if (pa.size() != 2) { ko++; System.out.println("ECHEC : 2 attendus (wait_vbl, draw_all_sprites)"); }

        // reponse reelle d'un modele local sur le modele « plateau » : SON_SAUT est un son du projet, pas une invention
        Path board = tmp.resolve("board/src/main.c");
        List<Sym> bs = SymbolIndex.forFile(board, Files.readString(board, StandardCharsets.ISO_8859_1), true);
        List<String> pr = AiContext.check(bs, Set.of(), SymbolIndex.headerWords(board),
                "```c\nelse if (o->kind == K_GEMME) {\n    GX_SOUND(SON_SAUT);\n    gemme_count++;\n    gdk_hud_num(1, lives, 2);\n    GX_SOUND(SON_INCONNU);\n}\n```", true);
        System.out.println("Plateau, sons -> " + pr);
        if (pr.size() != 1 || !pr.get(0).startsWith("SON_INCONNU")) { ko++; System.out.println("ECHEC : seul SON_INCONNU devait être signalé"); }

        if (AiContext.check(cs, "Du texte sans code : gx_nimporte_quoi()", true).size() != 0) { ko++; System.out.println("ECHEC : texte hors bloc lu"); }

        for (String q : List.of("Comment afficher le score en haut de l'écran ?", "Je veux déplacer un lutin avec la manette", "Joue un son quand la balle touche une brique")) {
            String api = AiContext.relevantApi(cs, q, 6000);
            System.out.println("\n[C] " + q + "  -> " + api.length() + " caractères, détaillé : " + first(api));
            if (verbose) System.out.println(api);
            if (api.length() > 8100) { ko++; System.out.println("ECHEC : budget dépassé"); }
        }
        String api = AiContext.relevantApi(as, "afficher un sprite et lire la manette", 6000);
        System.out.println("\n[ASM] afficher un sprite et lire la manette -> " + api.length() + " caractères, détaillé : " + first(api));
        if (verbose) System.out.println(api);
        System.out.println(ko == 0 && flagged == 0 ? "\nTOUT EST BON" : "\n" + (ko + flagged) + " PROBLÈME(S)");
        System.exit(ko == 0 && flagged == 0 ? 0 : 1);
    }

    /** Noms des entrees detaillees (lignes non indentees avant la liste des signatures). */
    static String first(String api) {
        List<String> names = new ArrayList<>();
        for (String l : api.split("\n")) {
            if (l.startsWith("Le reste") || l.startsWith("Bibliothèque (")) break;
            if (!l.startsWith(" ") && !l.isBlank()) names.add(l.length() > 40 ? l.substring(0, 40) + "…" : l);
        }
        return names.toString();
    }
}
