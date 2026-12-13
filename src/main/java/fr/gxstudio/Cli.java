package fr.gxstudio;

import fr.gxstudio.build.*;
import fr.gxstudio.model.*;

import java.nio.file.*;
import java.util.*;

/**
 * Commandes sans interface (scripts, integration continue) :
 *   gxstudio new DOSSIER NOM CIBLE RAM [MODE] [C] [MODELE]  (CIBLE = CPC, CPC_PLUS, GX4000 ; C = projet en C ;
 *                                                MODELE = shmup_h, shmup_v, platform, board, adventure, enquete)
 *   gxstudio new DOSSIER NOM CIBLE RAM [MODE] CPCT          projet CPCteleraNext (0.11.0) : cartouche ou disquette
 *   gxstudio build DOSSIER [fichier:ligne ...]    (points d'arret)
 *   gxstudio run DOSSIER
 *   gxstudio emu [FICHIER.dsk|.cpr] [464|664|6128]   (emulateur seul, sans projet)
 *   gxstudio import MUSIQUE.mid|.mp3|.wav SORTIE.snd [bpm] [secondes]
 *   gxstudio import MUSIQUE.ym SORTIE.snd [AB|ABC] [secondes] [sans-boucle]   (YM d'Arkos Tracker, 0.13.0)
 *   gxstudio picogx DOSSIER [CARTE_SD]       (compile, copie le .cpr sur la carte de la PicoGX, AutoFlash, ejecte)
 *   gxstudio picogx-menu [CARTE_SD]          (retire AutoFlash : la PicoGX rouvre son menu)
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class Cli {
    public static int run(String[] a) throws Exception {
        Settings s = Settings.load();
        switch (a[0]) {
            case "new" -> {
                Target t = Target.valueOf(a[3]);
                int mode = a.length > 5 ? Integer.parseInt(a[5]) : (t.plus ? 1 : 0);
                if (a.length > 6 && a[6].equalsIgnoreCase("CPCT")) {      // projet CPCteleraNext (0.11.0)
                    Project p = ProjectFactory.createCpct(Paths.get(a[1]), a[2], t, Integer.parseInt(a[4]), s.templatesDir(), s.cpctPath(), System.out::println);
                    System.out.println("Projet CPCteleraNext cree : " + p.dir.toAbsolutePath());
                    return 0;
                }
                boolean c = a.length > 6 && a[6].equalsIgnoreCase("C");
                String game = a.length > 7 ? a[7] : null;   // modele de jeu (0.6) : shmup_h, shmup_v, platform, board, adventure, enquete (0.12.0)
                Project p = ProjectFactory.create(Paths.get(a[1]), a[2], t, Integer.parseInt(a[4]), mode, s.templatesDir(), c, game);
                System.out.println("Projet cree : " + p.dir.toAbsolutePath());
                return 0;
            }
            case "build" -> {
                Project p = Project.load(Paths.get(a[1]));
                Map<String, Set<Integer>> bps = new HashMap<>();
                for (int i = 2; i < a.length; i++) {
                    String[] fl = a[i].split(":");
                    bps.computeIfAbsent(fl[0], k -> new TreeSet<>()).add(Integer.parseInt(fl[1]));
                }
                Builder b = new Builder(p, s, System.out::println);
                boolean ok = b.build(bps);
                for (Builder.Message m : b.messages) System.out.println((m.error() ? "E " : "W ") + m);
                return ok ? 0 : 1;
            }
            case "run" -> {
                Project p = Project.load(Paths.get(a[1]));
                if (s.integratedEmu) {                       // emulateur integre (0.8) : sa fenetre seule
                    int em = Emulator.model(p);
                    fr.gxstudio.emu.Cpc.Model m = em == 3 ? fr.gxstudio.emu.Cpc.Model.CPC6128PLUS
                            : em == 1 ? fr.gxstudio.emu.Cpc.Model.CPC664 : fr.gxstudio.emu.Cpc.Model.CPC6128;
                    int ram = m == fr.gxstudio.emu.Cpc.Model.CPC664 ? 64 : Math.max(128, p.ramKb);
                    return fr.gxstudio.emu.EmuWindow.runStandalone(m, ram, p.output(), "run\"" + p.runName() + "\n",
                            "GX Studio - " + p.name);
                }
                System.out.println(String.join(" ", Emulator.command(p, s)));
                new Emulator().run(p, s, System.out::println);
                return 0;
            }
            case "emu" -> {                         // emulateur seul (0.8.1) : fichier facultatif, machine facultative
                Path f = null;
                fr.gxstudio.emu.Cpc.Model m = null;
                for (int i = 1; i < a.length; i++) {
                    switch (a[i]) {
                        case "464" -> m = fr.gxstudio.emu.Cpc.Model.CPC464;
                        case "664" -> m = fr.gxstudio.emu.Cpc.Model.CPC664;
                        case "6128" -> m = fr.gxstudio.emu.Cpc.Model.CPC6128;
                        default -> f = Paths.get(a[i]);
                    }
                }
                if (f != null && !Files.isRegularFile(f)) { System.err.println("fichier introuvable : " + f); return 1; }
                return fr.gxstudio.emu.EmuWindow.runFree(f == null ? null : f.toAbsolutePath(), m);
            }
            case "import" -> {                      // import MUSIQUE.mid|.mp3|.wav SORTIE.snd [bpm] [secondes] ; MUSIQUE.ym SORTIE.snd [AB|ABC] [secondes] [sans-boucle]
                if (a[1].toLowerCase().endsWith(".ym")) {               // YM (0.13.0) : Arkos Tracker, Vortex Tracker...
                    fr.gxstudio.gen.YmImport.Options yo = new fr.gxstudio.gen.YmImport.Options();
                    for (int i = 3; i < a.length; i++) {
                        String o = a[i].toUpperCase();
                        if (o.equals("ABC")) yo.voixC = true;
                        else if (o.equals("AB")) yo.voixC = false;
                        else if (o.equals("SANS-BOUCLE") || o.equals("NOLOOP")) yo.loop = false;
                        else yo.maxSeconds = Double.parseDouble(a[i]);
                    }
                    fr.gxstudio.gen.YmImport.Result yr = fr.gxstudio.gen.YmImport.importFile(new java.io.File(a[1]), yo, System.out::println);
                    java.nio.file.Files.writeString(Paths.get(a[2]), yr.text);
                    fr.gxstudio.gen.SoundCompiler.Result cr = fr.gxstudio.gen.SoundCompiler.compile(yr.text);
                    System.out.printf(java.util.Locale.ROOT, "%.1f s, %d LOAD, %d PAUSE, %d octets, erreurs : %s%n", yr.seconds, yr.loads, yr.pauses, cr.words.size() * 2, cr.errors);
                    return cr.errors.isEmpty() ? 0 : 1;
                }
                fr.gxstudio.gen.MusicImport.Options o = new fr.gxstudio.gen.MusicImport.Options();
                if (a.length > 3) o.bpm = Double.parseDouble(a[3]);
                if (a.length > 4) o.maxSeconds = Double.parseDouble(a[4]);
                java.io.File f = new java.io.File(a[1]);
                fr.gxstudio.gen.MusicGrid g = f.getName().toLowerCase().matches(".*\\.(mid|midi)$")
                        ? fr.gxstudio.gen.MusicImport.fromMidi(f, o, System.out::println)
                        : fr.gxstudio.gen.MusicImport.fromAudio(fr.gxstudio.gen.MusicImport.decode(f, System.out::println), o, System.out::println);
                java.nio.file.Files.writeString(Paths.get(a[2]), g.toText());
                fr.gxstudio.gen.SoundCompiler.Result r = fr.gxstudio.gen.SoundCompiler.compile(g.toText());
                System.out.println(g.size() + " pas, " + r.words.size() * 2 + " octets, erreurs : " + r.errors);
                return 0;
            }
            case "picogx", "picogx-menu" -> {             // PicoGX de Rodrik (0.9.0)
                boolean menu = a[0].equals("picogx-menu");
                Path card = a.length > (menu ? 1 : 2) ? Paths.get(a[menu ? 1 : 2]) : null;
                if (card == null) {
                    List<Path> cards = PicoGX.findCards();
                    if (cards.size() != 1) {
                        System.err.println(cards.isEmpty() ? "carte SD de la PicoGX introuvable (PicoGX.cfg ou saves/) : indiquez sa racine"
                                : "plusieurs cartes PicoGX : indiquez la racine voulue " + cards);
                        return 1;
                    }
                    card = cards.get(0);
                }
                if (menu) {
                    PicoGX.setAutoFlash(card, null, System.out::println);
                } else {
                    Project p = Project.load(Paths.get(a[1]));
                    if (!p.target.plus) { System.err.println("la PicoGX ne sert qu'aux cibles CPC+ et GX4000"); return 1; }
                    Builder b = new Builder(p, s, System.out::println);
                    if (!b.build(new HashMap<>())) return 1;
                    PicoGX.send(card, p.output(), System.out::println);
                }
                System.out.println(PicoGX.eject(card, System.out::println) ? "carte ejectee : debranchez le cable USB puis allumez la console"
                        : "ejectez la carte avant de debrancher le cable USB");
                return 0;
            }
            default -> { System.err.println("commande inconnue : " + a[0]); return 2; }
        }
    }
}
