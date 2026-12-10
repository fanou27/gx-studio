/*
 * GX Studio - emulateur integre : manettes USB (2 au plus).
 *   Linux   : /dev/input/js0 et js1 (interface « joystick » du noyau, lue directement).
 *   Windows : outils/manette/manette.exe (winmm), lance par le studio, qui ecrit l'etat
 *             des manettes sur sa sortie.
 * Croix ou stick gauche ; boutons 1 et 3 = tir 1, boutons 2 et 4 = tir 2 (comme Caprice32 :
 * bouton 1 = tir 1). Etat transmis : bit 0 haut, 1 bas, 2 gauche, 3 droite, 4 tir 1, 5 tir 2.
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
package fr.gxstudio.emu;

import java.io.*;
import java.nio.file.*;

public final class Gamepad {

    /** Recoit l'etat d'une manette (0 ou 1) et les messages (branchee, debranchee). */
    public interface Sink {
        void state(int pad, int bits);
        void info(String message);
    }

    private final Sink sink;
    private volatile boolean stop;
    private Process helper;
    private final String[] names = new String[2];

    private Gamepad(Sink sink) { this.sink = sink; }

    /** Demarre la lecture des manettes (rien si le systeme n'est pas gere). */
    public static Gamepad start(Sink sink) {
        Gamepad g = new Gamepad(sink);
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.startsWith("windows")) g.startWindows();
        else if (os.contains("linux")) for (int n = 0; n < 2; n++) g.startLinux(n, Paths.get("/dev/input/js" + n));
        return g;
    }

    /** Pour les essais : lit des evenements « joystick » Linux dans un fichier ou un tube. */
    public static Gamepad startLinuxFile(Sink sink, Path device) {
        Gamepad g = new Gamepad(sink);
        g.startLinux(0, device);
        return g;
    }

    public void stop() {
        stop = true;
        Process p = helper;
        if (p != null) p.destroy();
    }

    /** Nom des manettes branchees (pour l'OSD), ou "aucune". */
    public String describe() {
        StringBuilder b = new StringBuilder();
        for (int n = 0; n < 2; n++) if (names[n] != null) b.append(b.length() > 0 ? ", " : "").append(n + 1).append(" : ").append(names[n]);
        return b.length() == 0 ? "aucune" : b.toString();
    }

    // ------------------------------------------------------------------ Linux
    private void startLinux(int pad, Path dev) {
        Thread t = new Thread(() -> linuxLoop(pad, dev), "manette-" + pad);
        t.setDaemon(true);
        t.start();
    }

    private void linuxLoop(int pad, Path dev) {
        while (!stop) {
            if (!Files.exists(dev)) { sleep(2000); continue; }
            String name = linuxName(dev);
            int[] axis = new int[16];
            boolean[] button = new boolean[32];
            int last = -1;
            try (InputStream in = new BufferedInputStream(Files.newInputStream(dev), 64)) {
                names[pad] = name;
                sink.info("manette USB " + (pad + 1) + " : " + name);
                byte[] e = new byte[8];
                while (!stop) {
                    if (in.readNBytes(e, 0, 8) < 8) break;
                    int value = (short) ((e[4] & 0xFF) | (e[5] << 8));
                    int type = e[6] & 0x7F;                    // 0x80 = etat initial
                    int number = e[7] & 0xFF;
                    if (type == 1 && number < button.length) button[number] = value != 0;
                    else if (type == 2 && number < axis.length) axis[number] = value;
                    else continue;
                    int bits = linuxBits(axis, button);
                    if (bits != last) { last = bits; sink.state(pad, bits); }
                }
            } catch (IOException ex) {
                if (names[pad] == null) {                      // pas le droit de lire : on le dit une fois
                    sink.info("manette USB " + (pad + 1) + " illisible (" + dev + " : " + ex.getMessage() + ")");
                    return;
                }
            }
            if (names[pad] != null) sink.info("manette USB " + (pad + 1) + " débranchée");
            names[pad] = null;
            if (last > 0) sink.state(pad, 0);
            sleep(1000);
        }
    }

    /** Croix (axes 6 et 7 sur beaucoup de manettes) ou stick gauche (axes 0 et 1). */
    static int linuxBits(int[] axis, boolean[] button) {
        final int T = 16000;
        int b = 0;
        if (axis[1] < -T || axis[7] < -T) b |= 1;
        if (axis[1] > T || axis[7] > T) b |= 2;
        if (axis[0] < -T || axis[6] < -T) b |= 4;
        if (axis[0] > T || axis[6] > T) b |= 8;
        if (button[0] || button[2]) b |= 16;
        if (button[1] || button[3]) b |= 32;
        return b;
    }

    private static String linuxName(Path dev) {
        try {
            Path n = Paths.get("/sys/class/input", dev.getFileName().toString(), "device", "name");
            if (Files.exists(n)) return Files.readString(n).trim();
        } catch (IOException | RuntimeException ignored) { }
        return dev.toString();
    }

    // ------------------------------------------------------------------ Windows
    private void startWindows() {
        Path exe = helperPath();
        if (exe == null) { sink.info("manette USB : outils\\manette\\manette.exe absent (réinstaller GX Studio)"); return; }
        Thread t = new Thread(() -> {
            try {
                helper = new ProcessBuilder(exe.toString()).redirectErrorStream(true).start();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(helper.getInputStream()))) {
                    String l;
                    while (!stop && (l = r.readLine()) != null) {
                        String[] f = l.split(" ", 3);
                        try {
                            switch (f[0]) {
                                case "J" -> sink.state(Integer.parseInt(f[1]), Integer.parseInt(f[2]));
                                case "NOM" -> { int n = Integer.parseInt(f[1]); names[n] = f.length > 2 ? f[2] : "manette";
                                                sink.info("manette USB " + (n + 1) + " : " + names[n]); }
                                case "ABSENT" -> { int n = Integer.parseInt(f[1]); names[n] = null;
                                                   sink.state(n, 0); sink.info("manette USB " + (n + 1) + " débranchée"); }
                                default -> { }
                            }
                        } catch (RuntimeException ignored) { }
                    }
                }
            } catch (IOException e) {
                sink.info("manette USB : manette.exe ne démarre pas (" + e.getMessage() + ")");
            }
        }, "manette");
        t.setDaemon(true);
        t.start();
    }

    /** outils/manette/manette.exe (installation) ou pack/manette/manette.exe (sources). */
    private static Path helperPath() {
        for (Path home : homes()) {
            for (Path c : new Path[] {home.resolve("outils").resolve("manette").resolve("manette.exe"),
                                      home.resolve("pack").resolve("manette").resolve("manette.exe")})
                if (Files.isRegularFile(c)) return c;
        }
        return null;
    }

    /** Dossier d'installation de GX Studio (GXSTUDIO_HOME, sinon celui de out/gxstudio.jar). */
    static Path[] homes() {
        java.util.List<Path> l = new java.util.ArrayList<>();
        String h = System.getenv("GXSTUDIO_HOME");
        if (h != null && !h.isBlank()) l.add(Paths.get(h));
        try {
            Path jar = Paths.get(Gamepad.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (jar.getParent() != null && jar.getParent().getParent() != null) l.add(jar.getParent().getParent());   // <home>/out/gxstudio.jar
        } catch (Exception ignored) { }
        return l.toArray(new Path[0]);
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }
}
