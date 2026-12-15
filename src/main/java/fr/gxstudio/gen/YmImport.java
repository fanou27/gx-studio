package fr.gxstudio.gen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;

/**
 * Import d'une musique YM (export d'Arkos Tracker, de Vortex Tracker, de StSound...)
 * en fichier son de GX Studio (.snd en instructions directes).
 *
 * Un fichier YM contient les registres du PSG image par image : c'est le tracker qui a
 * deja tout calcule (instruments, arpeges, enveloppes materielles). L'import ne fait
 * donc que recopier les registres qui changent d'une image a l'autre (LOAD), puis
 * attendre jusqu'a l'image suivante (PAUSE) : le rendu est celui du tracker.
 *
 * Formats lus : YM2!, YM3!, YM3b, YM5!, YM6! (entrelaces ou non), compresses ou non
 * par LHA (methode -lh5-, celle des fichiers YM).
 *
 * Choix des voies :
 *  - AB  (par defaut) : seules les voies A et B sont recopiees, avec le bruit et
 *    l'enveloppe ; la voie C reste libre pour les bruitages du jeu. Dans le registre 7
 *    (melangeur), les bits de la voie C restent « son, sans bruit » (etat de psg.snd) ;
 *  - ABC : les trois voies (musique de titre, sans bruitages pendant).
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
public class YmImport {

    /** Reglages de l'import. */
    public static class Options {
        public boolean voixC = false;        // false : voies A et B seulement (voie C pour les bruitages)
        public boolean loop = true;          // rejouer sans fin (a partir de l'image de boucle du fichier)
        public double maxSeconds = 0;        // 0 = tout le morceau
        public int channel = 0;              // canal DMA (0 pour les musiques)
    }

    /** Le morceau lu. */
    public static class Song {
        public String format = "", title = "", author = "", comment = "";
        public int frames, rate = 50, loopFrame = 0;
        public long clock = 1_000_000;
        public int[][] regs;                 // [image][registre 0..15]
        public boolean effects;              // effets YM6 (SID, digidrums) presents : ignores
        public int digidrums;
    }

    /** Le resultat : le texte .snd et ses chiffres. */
    public static class Result {
        public String text;
        public Song song;
        public int words, loads, pauses;
        public double seconds;
        public final List<String> warnings = new ArrayList<>();
        public int bytes() { return words * 2; }
    }

    // ============================================================ lecture du fichier
    public static Song read(byte[] data) throws IOException {
        if (data.length > 22 && data[2] == '-' && data[3] == 'l' && data[4] == 'h' && data[6] == '-') data = Lha.unpack(data);
        Song s = new Song();
        if (data.length < 4) throw new IOException("fichier trop court");
        String id = new String(data, 0, 4, StandardCharsets.ISO_8859_1);
        s.format = id;
        switch (id) {
            case "YM2!", "YM3!", "YM3b" -> {                    // 14 registres par image, entrelaces, sans en-tete
                int n = (data.length - 4 - (id.equals("YM3b") ? 4 : 0)) / 14;
                if (n <= 0) throw new IOException("aucune image dans le fichier");
                s.frames = n;
                s.regs = new int[n][16];
                for (int r = 0; r < 14; r++) for (int f = 0; f < n; f++) s.regs[f][r] = data[4 + r * n + f] & 255;
                if (id.equals("YM3b")) s.loopFrame = (int) be32(data, 4 + 14 * n);
                s.clock = 2_000_000;                              // Atari ST
                for (int f = 0; f < n; f++) s.regs[f][13] = f == 0 || s.regs[f][13] != s.regs[f - 1][13] ? s.regs[f][13] : 0xFF;
            }
            case "YM5!", "YM6!" -> {
                if (!new String(data, 4, 8, StandardCharsets.ISO_8859_1).equals("LeOnArD!")) throw new IOException("en-tete YM invalide (LeOnArD! attendu)");
                int p = 12;
                s.frames = (int) be32(data, p); p += 4;
                long attr = be32(data, p); p += 4;
                s.digidrums = be16(data, p); p += 2;
                s.clock = be32(data, p); p += 4;
                s.rate = be16(data, p); p += 2;
                s.loopFrame = (int) be32(data, p); p += 4;
                int extra = be16(data, p); p += 2;
                p += extra;
                for (int i = 0; i < s.digidrums; i++) { long sz = be32(data, p); p += 4 + (int) sz; }
                String[] str = new String[3];
                for (int i = 0; i < 3; i++) {
                    int e = p;
                    while (e < data.length && data[e] != 0) e++;
                    str[i] = new String(data, p, e - p, StandardCharsets.ISO_8859_1).strip();
                    p = e + 1;
                }
                s.title = str[0]; s.author = str[1]; s.comment = str[2];
                boolean inter = (attr & 1) != 0;
                int n = s.frames;
                if (n <= 0 || p + 16L * n > data.length) throw new IOException("fichier YM incomplet (" + n + " images annoncees)");
                s.regs = new int[n][16];
                for (int f = 0; f < n; f++)
                    for (int r = 0; r < 16; r++)
                        s.regs[f][r] = data[inter ? p + r * n + f : p + f * 16 + r] & 255;
                if (s.digidrums > 0) s.effects = true;
                for (int f = 0; f < n && !s.effects; f++) {
                    int[] g = s.regs[f];
                    if ((g[1] & 0xF0) != 0 || (g[3] & 0xF0) != 0 || (g[14] | g[15]) != 0) s.effects = true;
                }
            }
            default -> throw new IOException("format inconnu « " + id.replaceAll("[^ -~]", "?") + " » : YM2! YM3! YM3b YM5! YM6! attendu");
        }
        if (s.rate <= 0) s.rate = 50;
        if (s.clock <= 0) s.clock = 1_000_000;
        if (s.loopFrame < 0 || s.loopFrame >= s.frames) s.loopFrame = 0;
        return s;
    }

    // ============================================================ conversion
    public static Result convert(Song s, Options o, String sourceName) {
        Result res = new Result();
        res.song = s;
        if (s.effects) res.warnings.add("effets YM6 (SID, digidrums, sync-buzzer) presents : ignores, seuls les registres du PSG sont recopies");
        double k = 1_000_000.0 / s.clock;                         // horloge du fichier -> 1 MHz du CPC
        if (Math.abs(k - 1) > 1e-6) res.warnings.add(String.format(Locale.ROOT, "horloge du fichier %d Hz : periodes recalculees pour le 1 MHz du CPC", s.clock));
        int frames = s.frames;
        if (o.maxSeconds > 0) frames = Math.min(frames, (int) Math.round(o.maxSeconds * s.rate));
        int loopAt = o.loop && s.loopFrame < frames ? s.loopFrame : 0;
        double linesPerFrame = 15625.0 / s.rate;                 // une ligne d'ecran = 64 us
        boolean useC = o.voixC;

        StringBuilder out = new StringBuilder();
        out.append("; importe d'un fichier YM par GX Studio 0.14.1\n");
        if (sourceName != null) out.append("; source : ").append(sourceName).append('\n');
        if (!s.title.isEmpty()) out.append("; titre : ").append(s.title).append('\n');
        if (!s.author.isEmpty()) out.append("; auteur : ").append(s.author).append('\n');
        out.append(String.format(Locale.ROOT, "; %s, %d images a %d Hz (%.1f s), horloge %d Hz, boucle a l'image %d%n",
                s.format, s.frames, s.rate, s.frames / (double) s.rate, s.clock, s.loopFrame));
        out.append(useC ? "; voies A, B et C\n" : "; voies A et B (la voie C reste libre pour les bruitages)\n");
        out.append("; une image = des LOAD (registres qui changent) puis une PAUSE jusqu'a l'image suivante\n");
        out.append("canal ").append(o.channel).append('\n');
        out.append("vitesse 0\n");

        List<String> lines = new ArrayList<>();
        List<Integer> words = new ArrayList<>();
        int[] last = new int[16];
        Arrays.fill(last, -1);
        double owed = 0;                                          // lignes a attendre (fractionnaire)
        int pendingPause = 0;
        for (int f = 0; f < frames; f++) {
            if (f == loopAt && o.loop) {
                flushPause(lines, words, pendingPause); pendingPause = 0;
                lines.add("REPEAT 4095"); words.add(SoundCompiler.repeat(4095));
                Arrays.fill(last, -1);                            // etat complet au debut de la boucle
            }
            int[] g = frameRegs(s.regs[f], k, useC);
            int nLoads = 0;
            for (int r = 0; r <= 13; r++) {
                if (g[r] < 0) continue;
                if (r == 13) {                                    // ecrire R13 relance l'enveloppe : seulement si demande
                    if (s.regs[f][13] == 0xFF) continue;
                } else if (g[r] == last[r]) continue;
                if (nLoads == 0) { flushPause(lines, words, pendingPause); pendingPause = 0; }
                lines.add("LOAD " + r + " " + g[r]);
                words.add(SoundCompiler.load(r, g[r]));
                last[r] = g[r];
                nLoads++;
            }
            owed += linesPerFrame - nLoads;                       // chaque instruction prend une ligne
            int wait = (int) Math.floor(owed);
            if (wait >= 1) { owed -= wait; pendingPause += wait; }
        }
        flushPause(lines, words, pendingPause);
        if (o.loop) { lines.add("LOOP"); words.add(SoundCompiler.LOOP); }
        else {
            for (int v = 0; v < (useC ? 3 : 2); v++) { lines.add("LOAD " + (8 + v) + " 0"); words.add(SoundCompiler.load(8 + v, 0)); }
        }
        res.loads = (int) lines.stream().filter(l -> l.startsWith("LOAD")).count();
        res.pauses = (int) lines.stream().filter(l -> l.startsWith("PAUSE")).count();
        for (String l : lines) out.append(l).append('\n');
        res.text = out.toString();
        res.words = words.size() + 3;                             // + STOP STOP STOP ajoutes par le compilateur
        res.seconds = frames / (double) s.rate;
        return res;
    }

    /** Registres d'une image, ramenes au 1 MHz du CPC ; -1 = a ne pas ecrire. */
    private static int[] frameRegs(int[] in, double k, boolean useC) {
        int[] g = new int[16];
        for (int c = 0; c < 3; c++) {
            int per = in[c * 2] | (in[c * 2 + 1] & 15) << 8;
            if (k != 1) per = Math.max(0, Math.min(4095, (int) Math.round(per * k)));
            g[c * 2] = per & 255;
            g[c * 2 + 1] = per >> 8;
        }
        int np = in[6] & 31;
        if (k != 1) np = Math.max(0, Math.min(31, (int) Math.round(np * k)));
        g[6] = np;
        g[7] = in[7] & 63;
        for (int c = 0; c < 3; c++) g[8 + c] = in[8 + c] & 31;   // bit 4 : la voie suit l'enveloppe
        int ep = in[11] | in[12] << 8;
        if (k != 1) ep = Math.max(0, Math.min(65535, (int) Math.round(ep * k)));
        g[11] = ep & 255;
        g[12] = ep >> 8;
        g[13] = in[13] & 15;
        g[14] = g[15] = -1;
        if (!useC) {
            g[4] = g[5] = g[10] = -1;
            g[7] = (g[7] & 0b011011) | 0b100000;                 // voie C : son actif, bruit coupe (comme psg.snd)
        }
        return g;
    }

    private static void flushPause(List<String> lines, List<Integer> words, int n) {
        while (n > 0) {
            int p = Math.min(n, 4095);
            lines.add("PAUSE " + p);
            words.add(SoundCompiler.pause(p));
            n -= p;
        }
    }

    /** Lit, convertit et resume l'import (pour la ligne de commande et l'editeur). */
    public static Result importFile(java.io.File f, Options o, Consumer<String> log) throws IOException {
        byte[] data = java.nio.file.Files.readAllBytes(f.toPath());
        if (log != null) log.accept("Lecture de " + f.getName() + "…");
        Song s = read(data);
        Result r = convert(s, o, f.getName());
        if (log != null) {
            log.accept(String.format(Locale.ROOT, "%s : %d images (%.1f s a %d Hz)%s%s", s.format, s.frames, s.frames / (double) s.rate, s.rate,
                    s.title.isEmpty() ? "" : ", « " + s.title + " »", s.author.isEmpty() ? "" : " de " + s.author));
            for (String w : r.warnings) log.accept("attention : " + w);
        }
        return r;
    }

    private static String year() { return String.valueOf(java.time.Year.now().getValue()); }
    private static long be32(byte[] d, int p) { return (d[p] & 255L) << 24 | (d[p + 1] & 255L) << 16 | (d[p + 2] & 255L) << 8 | (d[p + 3] & 255L); }
    private static int be16(byte[] d, int p) { return (d[p] & 255) << 8 | (d[p + 1] & 255); }

    // ============================================================ LHA -lh5-
    /** Decompression d'une archive LHA d'un seul fichier (methodes -lh0- et -lh5-, en-tetes de niveau 0, 1 et 2). */
    static final class Lha {
        private static final int DICBIT = 13, NC = 255 + 256 + 2 - 3, NP = DICBIT + 1, NT = 19, TBIT = 5, CBIT = 9, PBIT = 4, NPT = 0x80;
        private final byte[] in;
        private int pos, end;
        private int bitbuf, subbitbuf, bitcount;
        private final int[] cLen = new int[NC], ptLen = new int[NPT];
        private final int[] cTable = new int[4096], ptTable = new int[256];
        private final int[] left = new int[2 * NC - 1], right = new int[2 * NC - 1];
        private int blocksize;

        private Lha(byte[] in, int pos, int end) { this.in = in; this.pos = pos; this.end = end; }

        static byte[] unpack(byte[] a) throws IOException {
            int hs = a[0] & 255;
            String method = new String(a, 2, 5, StandardCharsets.ISO_8859_1);
            long packed = le32(a, 7), size = le32(a, 11);
            int level = a[20] & 255;
            int data;
            if (level == 0) data = 2 + hs;
            else if (level == 1) {
                data = 2 + hs;
                int ext = le16(a, hs);                            // taille du premier en-tete etendu (fin de l'en-tete de base)
                while (ext > 0) { packed -= ext; data += ext; ext = le16(a, data - 2); }
            } else if (level == 2) {
                data = le16(a, 0);
            } else throw new IOException("en-tete LHA de niveau " + level + " non pris en charge");
            if (size > 16 << 20) throw new IOException("fichier LHA trop gros");
            byte[] out = new byte[(int) size];
            if (method.equals("-lh0-")) { System.arraycopy(a, data, out, 0, out.length); return out; }
            if (!method.equals("-lh5-")) throw new IOException("compression LHA " + method + " non prise en charge (seule -lh5- l'est)");
            new Lha(a, data, (int) Math.min(a.length, data + packed)).decode(out);
            return out;
        }

        private void decode(byte[] out) throws IOException {
            initGetBits();
            blocksize = 0;
            int o = 0;
            while (o < out.length) {
                int c = decodeC();
                if (c < 256) out[o++] = (byte) c;
                else {
                    int len = c - 256 + 3;
                    int d = o - decodeP() - 1;
                    if (d < 0) throw new IOException("archive LHA abimee");
                    for (int i = 0; i < len && o < out.length; i++) out[o++] = out[d++];
                }
            }
        }

        private void fillBuf(int n) {
            bitbuf = (bitbuf << n) & 0xFFFF;
            while (n > bitcount) {
                bitbuf |= (subbitbuf << (n -= bitcount)) & 0xFFFF;
                subbitbuf = pos < end ? in[pos++] & 255 : 0;
                bitcount = 8;
            }
            bitbuf |= subbitbuf >>> (bitcount -= n);
            bitbuf &= 0xFFFF;
        }
        private int getBits(int n) { int x = bitbuf >>> (16 - n); fillBuf(n); return x; }
        private void initGetBits() { bitbuf = 0; subbitbuf = 0; bitcount = 0; fillBuf(16); }

        private void makeTable(int nchar, int[] bitlen, int tablebits, int[] table) throws IOException {
            int[] count = new int[17], weight = new int[17], start = new int[18];
            for (int i = 0; i < nchar; i++) count[bitlen[i]]++;
            start[1] = 0;
            for (int i = 1; i <= 16; i++) start[i + 1] = (start[i] + (count[i] << (16 - i))) & 0x1FFFF;
            if ((start[17] & 0xFFFF) != 0) throw new IOException("archive LHA abimee (table)");
            int jutbits = 16 - tablebits;
            for (int i = 1; i <= tablebits; i++) { start[i] >>>= jutbits; weight[i] = 1 << (tablebits - i); }
            for (int i = tablebits + 1; i <= 16; i++) weight[i] = 1 << (16 - i);
            int i = start[tablebits + 1] >>> jutbits;
            while (i < (1 << tablebits)) table[i++] = 0;
            int avail = nchar, mask = 1 << (15 - tablebits);
            for (int ch = 0; ch < nchar; ch++) {
                int len = bitlen[ch];
                if (len == 0) continue;
                int nextcode = start[len] + weight[len];
                if (len <= tablebits) {
                    for (int j = start[len]; j < nextcode; j++) table[j] = ch;
                } else {
                    int kk = start[len];
                    int[] arr = table; int idx = kk >>> jutbits;
                    int n = len - tablebits;
                    while (n != 0) {
                        if (arr[idx] == 0) { right[avail] = left[avail] = 0; arr[idx] = avail++; }
                        int node = arr[idx];
                        if ((kk & mask) != 0) { arr = right; } else { arr = left; }
                        idx = node;
                        kk <<= 1;
                        n--;
                    }
                    arr[idx] = ch;
                }
                start[len] = nextcode;
            }
        }

        private void readPtLen(int nn, int nbit, int iSpecial) throws IOException {
            int n = getBits(nbit);
            if (n == 0) {
                int c = getBits(nbit);
                Arrays.fill(ptLen, 0, nn, 0);
                Arrays.fill(ptTable, c);
                return;
            }
            int i = 0;
            while (i < n) {
                int c = bitbuf >>> 13;
                if (c == 7) { int mask = 1 << 12; while ((mask & bitbuf) != 0) { mask >>>= 1; c++; } }
                fillBuf(c < 7 ? 3 : c - 3);
                ptLen[i++] = c;
                if (i == iSpecial) { c = getBits(2); while (--c >= 0) ptLen[i++] = 0; }
            }
            while (i < nn) ptLen[i++] = 0;
            makeTable(nn, ptLen, 8, ptTable);
        }

        private void readCLen() throws IOException {
            int n = getBits(CBIT);
            if (n == 0) {
                int c = getBits(CBIT);
                Arrays.fill(cLen, 0);
                Arrays.fill(cTable, c);
                return;
            }
            int i = 0;
            while (i < n) {
                int c = ptTable[bitbuf >>> 8];
                if (c >= NT) {
                    int mask = 1 << 7;
                    do { c = (bitbuf & mask) != 0 ? right[c] : left[c]; mask >>>= 1; } while (c >= NT);
                }
                fillBuf(ptLen[c]);
                if (c <= 2) {
                    if (c == 0) c = 1;
                    else if (c == 1) c = getBits(4) + 3;
                    else c = getBits(CBIT) + 20;
                    while (--c >= 0) cLen[i++] = 0;
                } else cLen[i++] = c - 2;
            }
            while (i < NC) cLen[i++] = 0;
            makeTable(NC, cLen, 12, cTable);
        }

        private int decodeC() throws IOException {
            if (blocksize == 0) {
                blocksize = getBits(16);
                readPtLen(NT, TBIT, 3);
                readCLen();
                readPtLen(NP, PBIT, -1);
            }
            blocksize--;
            int j = cTable[bitbuf >>> 4];
            if (j >= NC) {
                int mask = 1 << 3;
                do { j = (bitbuf & mask) != 0 ? right[j] : left[j]; mask >>>= 1; } while (j >= NC);
            }
            fillBuf(cLen[j]);
            return j;
        }

        private int decodeP() {
            int j = ptTable[bitbuf >>> 8];
            if (j >= NP) {
                int mask = 1 << 7;
                do { j = (bitbuf & mask) != 0 ? right[j] : left[j]; mask >>>= 1; } while (j >= NP);
            }
            fillBuf(ptLen[j]);
            if (j != 0) j = (1 << (j - 1)) + getBits(j - 1);
            return j;
        }

        private static long le32(byte[] d, int p) { return (d[p] & 255L) | (d[p + 1] & 255L) << 8 | (d[p + 2] & 255L) << 16 | (d[p + 3] & 255L) << 24; }
        private static int le16(byte[] d, int p) { return (d[p] & 255) | (d[p + 1] & 255) << 8; }
    }
}
