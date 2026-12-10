package fr.gxstudio.emu;

import java.awt.image.BufferedImage;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;

/**
 * Banc d'essai sans fenetre pour les cartouches CPC+ / GX4000 de GX Studio 0.12.0.
 * Joue un script (manette, attentes, captures d'ecran, son, lecture/ecriture memoire)
 * sur l'emulateur integre du studio : sert a verifier un jeu sans ecran ni clavier.
 *
 *   java -cp out/gxstudio.jar:banc BancEssai jeu.cpr [jeu.sym|-] script.txt dossier_sortie
 *   -Dpgx=fichier.sav : charge une sauvegarde PicoGX (16 Ko)
 *
 * Commandes du script (une par ligne, # = commentaire) :
 *   w N                  attendre N images (1/50 s), manette relachee
 *   k TOUCHES N          tenir la manette N images : U D L R 1 2 (ex. k R1 20)
 *   t TOUCHES            appui court (3 images) puis 6 images d'attente
 *   kb LIGNE BIT N       tenir une touche de la matrice clavier CPC N images
 *   shot NOM             capture d'ecran NOM.png
 *   rec DOSSIER | rec off   enregistre une image sur 2 en PNG + le son (audio.wav)
 *   peek SYM|&ADR [N]    affiche N octets (symbole du .sym ou adresse hexa &xxxx)
 *   poke SYM|&ADR VAL    ecrit un octet
 *   tient SYM|&ADR VAL   reecrit l'octet a chaque image (mode dieu, etc.) ; tient off
 *   sav N                affiche les N premiers octets de la sauvegarde PicoGX
 *   regs                 registres du Z80
 * (c) 2026 ALONSO Stephane [Fanou]
 */
public class BancEssai {
    static EmuSession s; static Method run; static StringWriter sw = new StringWriter();
    static Map<String, Integer> sym = new HashMap<>();
    static int frame = 0, recN = 0; static String recDir = null;
    static int tientAdr = -1, tientVal = 0;
    static ByteArrayOutputStream pcm = new ByteArrayOutputStream();

    static int adr(String t) {
        if (t.startsWith("&") || t.startsWith("#")) return Integer.parseInt(t.substring(1), 16);
        Integer a = sym.get(t.toUpperCase());
        if (a == null) throw new IllegalArgumentException("symbole inconnu : " + t);
        return a;
    }
    static void joy(String l) {
        s.cpc.key(9, 0, l.contains("U")); s.cpc.key(9, 1, l.contains("D")); s.cpc.key(9, 2, l.contains("L"));
        s.cpc.key(9, 3, l.contains("R")); s.cpc.key(9, 4, l.contains("1")); s.cpc.key(9, 5, l.contains("2"));
    }
    static void png(String f) throws IOException {
        int[] px = s.cpc.screen(); int W = Cpc.screenWidth(), H = Cpc.screenHeight();
        BufferedImage im = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB); im.setRGB(0, 0, W, H, px, 0, W);
        javax.imageio.ImageIO.write(im, "png", new File(f));
    }
    static void step() throws Exception {
        if (!(Boolean) run.invoke(s)) { System.out.println("ARRET image " + frame + " : " + sw); System.exit(1); }
        frame++;
        if (tientAdr >= 0) s.cpc.poke(tientAdr, tientVal);
        if (recDir != null && frame % 2 == 0) png(recDir + String.format("/%05d.png", recN++));
    }
    static void steps(int n) throws Exception { for (int i = 0; i < n; i++) step(); }
    static void wav(String dir) throws IOException {
        byte[] d = pcm.toByteArray(); pcm.reset();
        ByteArrayOutputStream o = new ByteArrayOutputStream(); DataOutputStream w = new DataOutputStream(o);
        w.writeBytes("RIFF"); w.writeInt(Integer.reverseBytes(36 + d.length)); w.writeBytes("WAVEfmt ");
        w.writeInt(Integer.reverseBytes(16)); w.writeShort(Short.reverseBytes((short) 1)); w.writeShort(Short.reverseBytes((short) 2));
        w.writeInt(Integer.reverseBytes(44100)); w.writeInt(Integer.reverseBytes(44100 * 4));
        w.writeShort(Short.reverseBytes((short) 4)); w.writeShort(Short.reverseBytes((short) 16));
        w.writeBytes("data"); w.writeInt(Integer.reverseBytes(d.length)); w.write(d);
        Files.write(Paths.get(dir, "audio.wav"), o.toByteArray());
    }

    public static void main(String[] a) throws Exception {
        if (a.length < 4) { System.err.println("usage : BancEssai jeu.cpr jeu.sym|- script.txt dossier_sortie"); System.exit(2); }
        if (!a[1].equals("-"))
            for (String l : Files.readAllLines(Paths.get(a[1]))) {
                String[] t = l.trim().split("\\s+");
                if (t.length > 1 && (t[1].startsWith("#") || t[1].startsWith("&") || t[1].startsWith("$")))
                    sym.put(t[0].toUpperCase(), Integer.parseInt(t[1].substring(1), 16));
            }
        new File(a[3]).mkdirs();
        s = new EmuSession(Cpc.Model.CPC6128PLUS, 64, Files.readAllBytes(Paths.get(a[0])));
        String sav = System.getProperty("pgx"); if (sav != null) s.cpc.pgxLoad(new File(sav));
        s.cpc.psg.sink = (l, r) -> { if (recDir != null) { pcm.write(l & 255); pcm.write((l >> 8) & 255); pcm.write(r & 255); pcm.write((r >> 8) & 255); } };
        Field fo = EmuSession.class.getDeclaredField("out"); fo.setAccessible(true); fo.set(s, sw);
        run = EmuSession.class.getDeclaredMethod("runUntilFrameOrStop"); run.setAccessible(true);
        for (String line : Files.readAllLines(Paths.get(a[2]))) {
            line = line.trim(); if (line.isEmpty() || line.startsWith("#")) continue;
            String[] c = line.split("\\s+");
            switch (c[0]) {
                case "w" -> { joy(""); steps(Integer.parseInt(c[1])); }
                case "k" -> { joy(c[1]); steps(Integer.parseInt(c[2])); joy(""); }
                case "t" -> { joy(c[1]); steps(3); joy(""); steps(6); }
                case "kb" -> { int li = Integer.parseInt(c[1]), b = Integer.parseInt(c[2]);
                    s.cpc.key(li, b, true); steps(Integer.parseInt(c[3])); s.cpc.key(li, b, false); }
                case "shot" -> { png(a[3] + "/" + c[1] + ".png"); System.out.println("  image " + frame + " : " + c[1] + ".png"); }
                case "rec" -> { if (recDir != null) wav(recDir); recDir = c[1].equals("off") ? null : c[1]; recN = 0;
                    if (recDir != null) new File(recDir).mkdirs(); }
                case "peek" -> { int ad = adr(c[1]), n = c.length > 2 ? Integer.parseInt(c[2]) : 1; StringBuilder b = new StringBuilder();
                    for (int i = 0; i < n; i++) b.append(String.format("%02X ", s.cpc.peek(ad + i) & 255));
                    System.out.println(String.format("  [%d] %s (&%04X) : %s", frame, c[1], ad, b)); }
                case "poke" -> s.cpc.poke(adr(c[1]), Integer.parseInt(c[2]));
                case "tient" -> { if (c[1].equals("off")) tientAdr = -1; else { tientAdr = adr(c[1]); tientVal = Integer.parseInt(c[2]); } }
                case "sav" -> { int n = Integer.parseInt(c[1]); StringBuilder b = new StringBuilder();
                    for (int i = 0; i < n; i++) b.append(String.format("%02X ", s.cpc.pgxSave[i] & 255));
                    System.out.println("  sauvegarde : " + b); }
                case "regs" -> { Method m = EmuSession.class.getDeclaredMethod("regsLine"); m.setAccessible(true);
                    System.out.println("  [" + frame + "] " + m.invoke(s)); }
                default -> System.out.println("  commande inconnue : " + line);
            }
        }
        if (recDir != null) wav(recDir);
        System.out.println("fin, image " + frame);
    }
}
