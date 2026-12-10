/*
 * GX Studio - emulateur CPC integre : session d'emulation et debogueur.
 *
 * Une session = une machine Cpc animee par son propre fil (50 images par seconde, ou au plus
 * vite), avec le debogueur : points d'arret, pas a pas, sortie de routine, historique des
 * adresses et des sauts, profil, gardes de plantage (memes regles que le Caprice32 corrige
 * 0.6.2). Elle parle le protocole texte de gxdebug.cpp (Caprice32 corrige par GX Studio) sur
 * 127.0.0.1 : le panneau de debogage et l'analyse des plantages du studio s'en servent sans
 * savoir quel emulateur est derriere.
 *
 * Toutes les operations sur la machine passent par le fil d'emulation (file de commandes).
 *
 * (c) 2026 ALONSO Stéphane [Fanou] - portage de Caprice32 sous GPL v2
 */
package fr.gxstudio.emu;

import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

public final class EmuSession {

    /** Ce que la fenetre recoit du fil d'emulation. */
    public interface View {
        /** nouvelle image : SCR_W x 2*SCR_H points ARGB (lignes doublees) */
        void frame(int[] argb);
        /** etat : en marche / arrete (et pourquoi) */
        void state(boolean running, String why);
    }

    public final Cpc cpc;
    /** cartouche chargee (CPC+ / GX4000), sinon null */
    public final byte[] cartridge;
    private final Thread thread;
    private final ConcurrentLinkedQueue<Runnable> queue = new ConcurrentLinkedQueue<>();
    private volatile boolean quit;
    private volatile View view;
    private Consumer<String> log = s -> { };

    // ---- execution
    private boolean paused;              // arrete par le debogueur ou par l'utilisateur
    private boolean bpSkip;              // a la reprise, l'instruction de PC s'execute (z80_bp_skip)
    private boolean stepIn;
    private boolean stepOut; private int stepOutSp;
    private volatile boolean maxSpeed;
    private volatile boolean hold;       // menu de la fenetre ouvert (F12) : emulation figee, sans le debogueur
    private final BitSet breakpoints = new BitSet(65536);
    private final BitSet ephemeral = new BitSet(65536);
    private long frames;

    // ---- historique (comme z80.cpp corrige)
    private final int[] hist = new int[4096];
    private final boolean[] histRom = new boolean[4096];
    private int hpos, prevPc;
    private final int[] jfrom = new int[512], jto = new int[512];
    private int jpos;

    // ---- gardes de plantage (GX Studio 0.6.2)
    private int guard;                   // 0 coupees, 1 en attente, 2 armees
    private int garm = -1;
    private int spLo = 0, spHi = 0xFFFF;
    private boolean haltGuard, romOk, resetGuard, spSeen;
    private final List<int[]> code = new ArrayList<>();   // {lo, hi, page}
    private String crash;

    // ---- profil
    private final int[] prof = new int[65536];
    private boolean profOn;

    // ---- son : 44 100 Hz, 16 bits, stereo (echantillons du PSG)
    private javax.sound.sampled.SourceDataLine line;
    private volatile boolean sound = true;
    private boolean lineFailed;
    private final byte[] audio = new byte[44100 * 4];
    private int audioLen;

    // ---- clavier automatique (frappe de run"NOM)
    private final TreeMap<Long, List<int[]>> autotype = new TreeMap<>();

    // ---- serveur gxdebug
    private ServerSocket server;
    private volatile Socket client;
    private volatile Writer out;
    private String shotFile;             // capture demandee pour la fin de l'image

    public EmuSession(Cpc.Model model, int ramKb) throws IOException {
        this(model, ramKb, null);
    }

    /** CPC+ / GX4000 : cartouche obligatoire (.cpr) ; CPC : cartridge = null. */
    public EmuSession(Cpc.Model model, int ramKb, byte[] cartridge) throws IOException {
        cpc = new Cpc(model, ramKb);
        this.cartridge = cartridge;
        if (model == Cpc.Model.CPC6128PLUS) {
            if (cartridge == null) throw new IOException("CPC+ / GX4000 : il faut une cartouche .cpr");
            cpc.loadCartridge(cartridge);
            cpc.reset();
            cpc.psg.sink = this::audioSample;
            thread = new Thread(this::loop, "cpc");
            thread.setDaemon(true);
            return;
        }
        String rom = switch (model) { case CPC464 -> "cpc464.rom"; case CPC664 -> "cpc664.rom"; default -> "cpc6128.rom"; };
        cpc.loadSystemRom(resource(rom));
        if (model != Cpc.Model.CPC464) cpc.loadExpansionRom(7, resource("amsdos.rom"));
        cpc.reset();
        cpc.psg.sink = this::audioSample;
        thread = new Thread(this::loop, "cpc");
        thread.setDaemon(true);
    }

    private static byte[] resource(String n) throws IOException {
        try (InputStream in = EmuSession.class.getResourceAsStream(n)) {
            if (in == null) throw new IOException("ROM " + n + " absente du programme");
            return in.readAllBytes();
        }
    }

    public void setView(View v) { view = v; }
    public void setLog(Consumer<String> l) { log = l; }

    /**
     * Sauvegarde PicoGX (firmware 1.0.5+) : comme sur la carte SD de la PicoGX, un fichier
     * saves/<cartouche>.sav a cote du .cpr, relu au lancement et ecrit quand le jeu le demande.
     */
    public void attachPicoGXSave(java.nio.file.Path cpr) {
        if (cpr == null || !plus()) return;
        String n = cpr.getFileName().toString();
        int p = n.lastIndexOf('.');
        java.nio.file.Path sav = cpr.toAbsolutePath().getParent().resolve("saves").resolve((p > 0 ? n.substring(0, p) : n) + ".sav");
        cpc.pgxLoad(sav.toFile());
        cpc.pgxListener = f -> { if (log != null) log.accept("PicoGX : sauvegarde écrite dans " + f); };
    }
    public void start() { thread.start(); }
    public boolean isPaused() { return paused; }

    /** Execute r dans le fil d'emulation. */
    public void post(Runnable r) { queue.add(r); }

    // ================================================================== commandes publiques (fenetre)
    public void insertDisk(Path dsk) throws IOException { cpc.fdc.driveA.load(dsk); }
    public Cpc.Model model() { return cpc.model; }
    public int ramKb() { return cpc.ramSize; }
    public boolean plus() { return cpc.plus; }
    /** Disquette du lecteur A (null : vide). */
    public Path disk() { return cpc.fdc.driveA.inserted() ? cpc.fdc.driveA.file() : null; }
    /** Fige l'emulation (menu ouvert) sans arreter le debogueur ni changer l'etat affiche. */
    public void setHold(boolean h) { hold = h; }
    /** Reinitialise la machine puis tape le texte quand le BASIC est pret (1,5 s). */
    public void resetAndType(String text) {
        post(() -> { cpc.reset(); autotype.clear(); hpos = jpos = 0; typeAt(text, frames + 75); });
    }
    public void pauseUser() { post(() -> { if (!paused) stop("pause"); }); }
    public void resumeUser() { post(() -> { if (paused) { ephemeral.clear(); resume(); send("OK"); } }); }
    public void stepUser() { post(() -> { if (paused) { stepIn = true; resume(); } }); }
    public void reset() { post(() -> { cpc.reset(); autotype.clear(); hpos = jpos = 0; }); }
    public void key(int line, int bit, boolean down) { post(() -> cpc.key(line, bit, down)); }
    public void setMaxSpeed(boolean m) { maxSpeed = m; }
    public void setSound(boolean on) { sound = on; }
    public boolean sound() { return sound; }
    public boolean maxSpeed() { return maxSpeed; }
    public void close() {
        quit = true;
        try { if (line != null) line.close(); } catch (RuntimeException ignored) { }
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        try { Socket c = client; if (c != null) c.close(); } catch (IOException ignored) { }
    }

    /** Tape un texte au clavier CPC a partir de l'image 'from' ('\n' = Return). */
    public void typeText(String text, long from) {
        post(() -> typeAt(text, from));
    }

    private void typeAt(String text, long from) {
        {
            long f = Math.max(from, frames + 1);
            for (char ch : text.toCharArray()) {
                int[] k = Keyboard.forChar(ch);
                if (k == null) continue;
                if (k[2] != 0) add(f, 2, 5, 1);
                add(f, k[0], k[1], 1);
                add(f + 3, k[0], k[1], 0);
                if (k[2] != 0) add(f + 3, 2, 5, 0);
                f += 6;
            }
        }
    }
    private void add(long f, int l, int b, int d) { autotype.computeIfAbsent(f, x -> new ArrayList<>()).add(new int[]{l, b, d}); }

    // ================================================================== boucle d'emulation
    private void loop() {
        long next = System.nanoTime();
        final long period = 19_968_000L;       // 312 lignes x 64 us
        while (!quit) {
            Runnable r;
            while ((r = queue.poll()) != null) {
                try { r.run(); } catch (RuntimeException e) { log.accept("emulateur : " + e); }
            }
            if (paused || hold) {
                sleep(5);
                next = System.nanoTime();
                continue;
            }
            boolean done = runUntilFrameOrStop();
            if (done) {
                frames++;
                List<int[]> ks = autotype.remove(frames);
                if (ks != null) for (int[] k : ks) cpc.key(k[0], k[1], k[2] != 0);
                publishFrame();
                playAudio();
                if (shotFile != null) { send(saveShot(shotFile) ? "OK" : "ERR shot"); shotFile = null; }
                if (!maxSpeed) {
                    next += period;
                    long wait = next - System.nanoTime();
                    if (wait > 0) sleepNanos(wait);
                    else if (wait < -200_000_000L) next = System.nanoTime();   // trop en retard : on ne rattrape pas
                } else {
                    next = System.nanoTime();
                }
            }
        }
    }

    private void audioSample(short l, short r) {
        if (audioLen + 4 <= audio.length) {
            audio[audioLen++] = (byte) l; audio[audioLen++] = (byte) (l >> 8);
            audio[audioLen++] = (byte) r; audio[audioLen++] = (byte) (r >> 8);
        }
    }

    /** echantillons de l'image vers la carte son (sans bloquer : en cas de retard, on jette) */
    private void playAudio() {
        int n = audioLen;
        audioLen = 0;
        if (!sound || maxSpeed || n == 0) return;
        if (line == null && !lineFailed) {
            try {
                javax.sound.sampled.AudioFormat f = new javax.sound.sampled.AudioFormat(44100, 16, 2, true, false);
                line = javax.sound.sampled.AudioSystem.getSourceDataLine(f);
                line.open(f, 44100 * 4 / 8);                // 125 ms de tampon
                line.start();
            } catch (Exception e) {
                lineFailed = true;
                log.accept("== Émulateur intégré : pas de sortie son (" + e.getMessage() + ")");
                return;
            }
        }
        if (line == null) return;
        int free = line.available();
        if (free < n) n = free & ~3;
        if (n > 0) line.write(audio, 0, n);
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }
    private static void sleepNanos(long ns) { try { Thread.sleep(ns / 1_000_000, (int) (ns % 1_000_000)); } catch (InterruptedException ignored) { } }

    /** Emule jusqu'a la fin de l'image (true) ou un arret du debogueur (false). */
    private boolean runUntilFrameOrStop() {
        Z80 z = cpc.z80;
        Crtc crtc = cpc.crtc;
        while (true) {
            int pc = z.PC;
            if (!breakpoints.isEmpty() || !ephemeral.isEmpty()) {
                if (bpSkip) bpSkip = false;
                else if (breakpoints.get(pc) || ephemeral.get(pc)) {
                    stop(ephemeral.get(pc) && !breakpoints.get(pc) ? "step" : "bp");
                    return false;
                }
            } else bpSkip = false;
            if (guardCheck(pc)) {
                guard = 0;
                String r = "crash:" + crash;
                crash = null;
                stop(r);
                return false;
            }
            int sp0 = z.SP;
            boolean ret = stepOut && isRet(pc);
            z.step();
            if (profOn) prof[pc] += z.cyc;
            if (cpc.watchpointReached) { cpc.watchpointReached = false; stop("watch"); return false; }
            if (stepIn) { stepIn = false; stop("step"); return false; }
            if (ret && z.SP > stepOutSp && z.SP > sp0) { stepOut = false; stop("step"); return false; }
            if (crtc.vduFrameCompleted != 0) {
                crtc.vduFrameCompleted = 0;
                cpc.frameDone();
                return true;
            }
        }
    }

    private boolean isRet(int pc) {
        int op = cpc.peek(pc);
        if (op == 0xC9 || (op & 0xC7) == 0xC0) return true;
        if (op == 0xED) { int o2 = cpc.peek(pc + 1); return (o2 & 0xC7) == 0x45; }
        return false;
    }

    private final int[] frameBuf = new int[Crtc.SCR_W * Crtc.SCR_H * 2];
    private void publishFrame() {
        View v = view;
        if (v == null) return;
        int[] s = cpc.screen();
        int w = Crtc.SCR_W;
        for (int y = 0; y < Crtc.SCR_H; y++) {
            System.arraycopy(s, y * w, frameBuf, 2 * y * w, w);
            System.arraycopy(s, y * w, frameBuf, (2 * y + 1) * w, w);
        }
        v.frame(frameBuf);
    }

    private boolean saveShot(String file) {
        try {
            int w = Crtc.SCR_W, h = Crtc.SCR_H * 2;
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
            int[] s = cpc.screen();
            for (int y = 0; y < h; y++) img.setRGB(0, y, w, 1, s, (y / 2) * w, w);
            return javax.imageio.ImageIO.write(img, "png", new File(file));
        } catch (Exception e) { return false; }
    }

    // ================================================================== gardes (z80.cpp corrige 0.6.2)
    private boolean romAt(int pc) {
        return (pc < 0x4000 && (cpc.gaROMconfig & 0x04) == 0) || (pc >= 0xC000 && (cpc.gaROMconfig & 0x08) == 0);
    }
    private boolean inCode(int pc) {
        if (romOk && romAt(pc)) return true;
        for (int[] r : code) {
            if (pc < r[0] || pc > r[1]) continue;
            if (r[2] < 0 || pc < 0xC000) return true;
            if ((cpc.gaROMconfig & 0x08) == 0 && cpc.gaUpperROM == r[2]) return true;
        }
        return false;
    }
    private boolean guardCheck(int pc) {
        int d = (pc - prevPc) & 0xFFFF;
        if (d != 0) {
            histRom[hpos & 4095] = romAt(pc);
            hist[hpos++ & 4095] = pc;
            if (d > 4) { jfrom[jpos & 511] = prevPc; jto[jpos & 511] = pc; jpos++; }
            prevPc = pc;
        }
        if (guard == 0) return false;
        Z80 z = cpc.z80;
        if (guard == 1) {
            if (garm >= 0 ? pc != garm : !inCode(pc)) return false;
            guard = 2;
            return false;
        }
        if (resetGuard && pc == 0) { crash = "reset"; return true; }
        if (!code.isEmpty() && !inCode(pc)) { crash = "pc"; return true; }
        boolean fw = romOk && (romAt(pc) || (pc >= 0xB900 && pc < 0xC000));
        boolean spIn = z.SP >= spLo && z.SP <= spHi;
        if (!fw && spIn) spSeen = true;
        if (spSeen && !fw && z.IFF1 != 0 && !spIn) { crash = "sp"; return true; }
        if (haltGuard && z.IFF1 == 0 && z.EI_issued == 0 && cpc.peek(pc) == 0x76) { crash = "halt"; return true; }
        return false;
    }

    // ================================================================== arret / reprise
    private void stop(String reason) {
        bpSkip = true;
        paused = true;
        stepIn = false;
        stepOut = false;
        ephemeral.clear();
        send("STOP " + reason + " PC=" + h4(cpc.z80.PC));
        send(regsLine());
        View v = view;
        publishFrame();
        if (v != null) v.state(false, reason + " en " + String.format("&%04X", cpc.z80.PC));
    }
    private void resume() {
        paused = false;
        View v = view;
        if (v != null) v.state(true, null);
    }

    private static String h4(int v) { return String.format("%04X", v & 0xFFFF); }
    private static String h2(int v) { return String.format("%02X", v & 0xFF); }

    private String regsLine() {
        Z80 z = cpc.z80;
        return "REGS PC=" + h4(z.PC) + " SP=" + h4(z.SP) + " AF=" + h4(z.AF()) + " BC=" + h4(z.BC())
                + " DE=" + h4(z.DE()) + " HL=" + h4(z.HL()) + " IX=" + h4(z.IX) + " IY=" + h4(z.IY)
                + " AF'=" + h4(z.AFx) + " BC'=" + h4(z.BCx) + " DE'=" + h4(z.DEx) + " HL'=" + h4(z.HLx)
                + " I=" + h2(z.I) + " R=" + h2((z.R & 0x7F) | (z.Rb7 & 0x80))
                + " IM=" + z.IM + " IFF1=" + (z.IFF1 != 0 ? 1 : 0) + " IFF2=" + (z.IFF2 != 0 ? 1 : 0);
    }

    // ================================================================== serveur gxdebug
    /** Ouvre le serveur sur un port libre de 127.0.0.1 ; renvoie le port. */
    public int startServer() throws IOException {
        server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Thread t = new Thread(this::acceptLoop, "gxdebug-serveur");
        t.setDaemon(true);
        t.start();
        return server.getLocalPort();
    }

    private void acceptLoop() {
        while (!quit) {
            try (Socket s = server.accept()) {
                s.setTcpNoDelay(true);
                client = s;
                out = new OutputStreamWriter(s.getOutputStream(), StandardCharsets.ISO_8859_1);
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
                String l;
                while ((l = in.readLine()) != null) {
                    String line = l.endsWith("\r") ? l.substring(0, l.length() - 1) : l;
                    post(() -> command(line));
                }
            } catch (IOException ignored) {
            } finally {
                client = null;
                out = null;
                post(() -> { guard = 0; crash = null; ephemeral.clear(); if (paused) resume(); });  // client parti : on repart
            }
        }
    }

    private void send(String l) {
        Writer w = out;
        if (w == null) return;
        try { synchronized (this) { w.write(l + "\n"); w.flush(); } } catch (IOException e) { out = null; }
    }

    private static int num(String s) {
        String t = s;
        if (t.startsWith("#") || t.startsWith("&") || t.startsWith("$")) t = t.substring(1);
        else if (t.startsWith("0x") || t.startsWith("0X")) t = t.substring(2);
        try { return (int) Long.parseLong(t, 16); } catch (NumberFormatException e) { return 0; }
    }

    private void command(String line) {
        Scanner in = new Scanner(line);
        if (!in.hasNext()) return;
        String c = in.next();
        switch (c) {
            case "hello" -> send("OK gxdebug 1 java");
            case "pause" -> stop("pause");
            case "cont" -> { ephemeral.clear(); resume(); send("OK"); }
            case "step" -> { stepIn = true; resume(); }
            case "over" -> {
                Disassembler.Line d = Disassembler.one(cpc.z80.PC, cpc::peek);
                String ins = d.text();
                boolean call = ins.startsWith("call") || ins.startsWith("rst") || ins.startsWith("ldir") || ins.startsWith("lddr")
                        || ins.startsWith("cpir") || ins.startsWith("cpdr") || ins.startsWith("inir") || ins.startsWith("otir")
                        || ins.startsWith("indr") || ins.startsWith("otdr") || ins.startsWith("djnz") || ins.startsWith("halt");
                if (call) ephemeral.set((cpc.z80.PC + d.size()) & 0xFFFF);
                else stepIn = true;
                resume();
            }
            case "out" -> { stepOut = true; stepOutSp = cpc.z80.SP; resume(); }
            case "regs" -> send(regsLine());
            case "mem", "ram" -> {
                int adr = in.hasNext() ? num(in.next()) : 0;
                int len = in.hasNextInt() ? Math.min(in.nextInt(), 4096) : 16;
                StringBuilder sb = new StringBuilder("MEM ").append(h4(adr)).append(' ');
                for (int i = 0; i < len; i++) {
                    int a = (adr + i) & 0xFFFF;
                    sb.append(h2(c.equals("mem") ? cpc.peek(a) : cpc.mem[a] & 0xFF));
                }
                send(sb.toString());
            }
            case "psg" -> {
                StringBuilder sb = new StringBuilder("PSG");
                for (int i = 0; i < 16; i++) sb.append(' ').append(h2(cpc.psg.reg[i]));
                send(sb.toString());
            }
            case "poke" -> {
                int adr = num(in.next());
                String h = in.hasNext() ? in.next() : "";
                for (int i = 0; i + 1 < h.length(); i += 2) cpc.poke(adr + i / 2, Integer.parseInt(h.substring(i, i + 2), 16));
                send("OK");
            }
            case "bp" -> {
                String op = in.hasNext() ? in.next() : "list";
                switch (op) {
                    case "add" -> { breakpoints.set(num(in.next()) & 0xFFFF); send("OK"); }
                    case "del" -> { breakpoints.clear(num(in.next()) & 0xFFFF); send("OK"); }
                    case "clear" -> { breakpoints.clear(); send("OK"); }
                    default -> {
                        StringBuilder sb = new StringBuilder("BP");
                        for (int a = breakpoints.nextSetBit(0); a >= 0; a = breakpoints.nextSetBit(a + 1)) sb.append(' ').append(h4(a));
                        send(sb.toString());
                    }
                }
            }
            case "shot" -> {
                String f = line.substring(4).trim();
                if (paused) send(saveShot(f) ? "OK" : "ERR shot");
                else shotFile = f;
            }
            case "key" -> {
                int r = in.hasNextInt() ? in.nextInt() : -1, b = in.hasNextInt() ? in.nextInt() : -1, v = in.hasNextInt() ? in.nextInt() : 0;
                if (r >= 0 && r < 16 && b >= 0 && b < 8) { cpc.key(r, b, v != 0); send("OK"); }
                else send("ERR key");
            }
            case "prof" -> {
                String op = in.hasNext() ? in.next() : "";
                String f = line.contains(" save ") ? line.substring(line.indexOf(" save ") + 6).trim() : "";
                switch (op) {
                    case "on" -> profOn = true;
                    case "off" -> profOn = false;
                    case "clear" -> Arrays.fill(prof, 0);
                    case "save" -> {
                        try (OutputStream o = new BufferedOutputStream(Files.newOutputStream(Paths.get(f)))) {
                            for (int v : prof) { o.write(v); o.write(v >> 8); o.write(v >> 16); o.write(v >> 24); }
                        } catch (IOException e) { send("ERR prof"); return; }
                    }
                    default -> { send("ERR prof"); return; }
                }
                send("OK");
            }
            case "hist", "histrom" -> {
                int n = in.hasNextInt() ? in.nextInt() : 256;
                n = Math.min(Math.min(n, 4096), hpos);
                StringBuilder sb = new StringBuilder(c.equals("hist") ? "HIST" : "HISTROM ");
                for (int i = hpos - n; i != hpos; i++) {
                    if (c.equals("hist")) sb.append(' ').append(h4(hist[i & 4095]));
                    else sb.append(histRom[i & 4095] ? '1' : '0');
                }
                send(sb.toString());
            }
            case "jumps" -> {
                int n = in.hasNextInt() ? in.nextInt() : 64;
                n = Math.min(Math.min(n, 512), jpos);
                StringBuilder sb = new StringBuilder("JUMPS");
                for (int i = jpos - n; i != jpos; i++) sb.append(' ').append(h4(jfrom[i & 511])).append('>').append(h4(jto[i & 511]));
                send(sb.toString());
            }
            case "dis" -> {
                int adr = in.hasNext() ? num(in.next()) : cpc.z80.PC;
                int n = in.hasNextInt() ? Math.min(in.nextInt(), 64) : 1;
                StringBuilder sb = new StringBuilder("DIS");
                for (int i = 0; i < n; i++) {
                    Disassembler.Line d = Disassembler.one(adr, cpc::peek);
                    StringBuilder b = new StringBuilder();
                    for (int k = 0; k < d.size(); k++) b.append(h2(cpc.peek(adr + k)));
                    sb.append(i == 0 ? ' ' : '|').append(h4(adr)).append(':').append(b).append(':').append(d.text().replace('|', '/'));
                    adr = (adr + Math.max(1, d.size())) & 0xFFFF;
                }
                send(sb.toString());
            }
            case "rom" -> send("ROM lo=" + ((cpc.gaROMconfig & 0x04) == 0 ? 1 : 0) + " hi=" + ((cpc.gaROMconfig & 0x08) == 0 ? 1 : 0)
                    + " page=" + cpc.gaUpperROM);
            case "guard" -> {
                String op = in.hasNext() ? in.next() : "";
                switch (op) {
                    case "code" -> {
                        code.clear();
                        while (in.hasNext()) {
                            String r = in.next();
                            int m = r.indexOf('-');
                            if (m < 0) continue;
                            int q = r.indexOf(':');
                            int page = q < 0 ? -1 : Integer.parseInt(r.substring(q + 1));
                            code.add(new int[]{num(r.substring(0, m)), num(r.substring(m + 1, q < 0 ? r.length() : q)), page});
                        }
                    }
                    case "sp" -> { spLo = num(in.next()); spHi = num(in.next()); }
                    case "halt" -> haltGuard = in.nextInt() != 0;
                    case "reset" -> resetGuard = in.nextInt() != 0;
                    case "rom" -> romOk = in.nextInt() != 0;
                    case "arm" -> { garm = in.hasNext() ? num(in.next()) : -1; guard = 1; crash = null; spSeen = false; }
                    case "off" -> guard = 0;
                    case "state" -> { send("GUARD " + guard); return; }
                    default -> { }
                }
                send("OK");
            }
            case "quit" -> { send("OK"); View v = view; if (v != null) v.state(false, "quit"); close(); }
            default -> send("ERR commande inconnue : " + c);
        }
    }
}
