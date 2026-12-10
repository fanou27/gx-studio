/*
 * GX Studio - emulateur integre : catalogue d'une disquette .dsk (format DATA ou SYSTEM d'AMSDOS),
 * pour proposer RUN"NOM dans le menu de l'emulateur (F12).
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
package fr.gxstudio.emu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class DskCatalog {

    /** Un fichier du catalogue : nom AMSDOS ("JEU.BAS") et nom a taper apres RUN". */
    public record Entry(String name, String ext, boolean hidden) {
        public String full() { return ext.isEmpty() ? name : name + "." + ext; }
        public String runName() { return ext.isEmpty() ? name + "." : full(); }
    }

    private DskCatalog() { }

    public static List<Entry> read(Path dsk) throws IOException { return read(Files.readAllBytes(dsk)); }

    /** Fichiers de l'utilisateur 0, dans l'ordre du catalogue ; liste vide si la disquette n'a pas de catalogue AMSDOS. */
    public static List<Entry> read(byte[] f) {
        byte[] dir = directory(f);
        List<Entry> out = new ArrayList<>();
        if (dir == null) return out;
        Set<String> seen = new HashSet<>();
        for (int e = 0; e + 32 <= dir.length; e += 32) {
            if ((dir[e] & 0xFF) != 0) continue;                          // utilisateur 0 seulement (0xE5 = efface)
            StringBuilder n = new StringBuilder(), x = new StringBuilder();
            boolean ok = true;
            for (int i = 1; i <= 8; i++) { int c = dir[e + i] & 0x7F; if (c < 32) ok = false; n.append((char) c); }
            for (int i = 9; i <= 11; i++) { int c = dir[e + i] & 0x7F; if (c < 32) ok = false; x.append((char) c); }
            if (!ok) continue;
            String name = n.toString().trim(), ext = x.toString().trim();
            if (name.isEmpty()) continue;
            boolean hidden = (dir[e + 10] & 0x80) != 0;                   // attribut « systeme » : cache par CAT
            if (seen.add(name + "." + ext)) out.add(new Entry(name, ext, hidden));
        }
        return out;
    }

    /** Le fichier a lancer en priorite : un seul .BAS, sinon le premier .BAS, puis .BIN, puis sans extension. */
    public static Entry guess(List<Entry> l) {
        for (String want : new String[] {"BAS", "BIN", "", null})
            for (Entry e : l) if (!e.hidden() && (want == null || e.ext().equals(want))) return e;
        return l.isEmpty() ? null : l.get(0);
    }

    // ------------------------------------------------------------------ lecture du .dsk
    /** Les 4 secteurs du catalogue (2 Ko), piste 0 secteurs C1-C4 (DATA) ou piste 2 secteurs 41-44 (SYSTEM). */
    private static byte[] directory(byte[] f) {
        if (f.length < 256) return null;
        String head = new String(f, 0, 8, java.nio.charset.StandardCharsets.ISO_8859_1);
        boolean ext = head.startsWith("EXTENDED");
        if (!ext && !head.startsWith("MV - CPC")) return null;
        int tracks = f[0x30] & 0xFF, sides = Math.max(1, f[0x31] & 0xFF);
        int[] offset = new int[tracks * sides];
        int pos = 256;
        for (int t = 0; t < tracks * sides; t++) {
            int size = ext ? (f[0x34 + t] & 0xFF) * 256 : ((f[0x32] & 0xFF) | (f[0x33] & 0xFF) << 8);
            offset[t] = size == 0 ? -1 : pos;
            pos += size;
        }
        for (int[] fmt : new int[][] {{0, 0xC1}, {2, 0x41}}) {
            int t = fmt[0] * sides;
            if (t >= offset.length || offset[t] < 0) continue;
            byte[] d = new byte[2048];
            int found = 0;
            for (int s = 0; s < 4; s++) if (sector(f, offset[t], ext, fmt[1] + s, d, s * 512)) found++;
            if (found == 4) return d;
        }
        return null;
    }

    private static boolean sector(byte[] f, int track, boolean ext, int id, byte[] dst, int at) {
        if (track + 0x100 > f.length) return false;
        if (!new String(f, track, 10, java.nio.charset.StandardCharsets.ISO_8859_1).startsWith("Track-Info")) return false;
        int count = f[track + 0x15] & 0xFF, n = f[track + 0x14] & 0xFF;
        int data = track + 0x100;
        for (int s = 0; s < count && s < 29; s++) {
            int info = track + 0x18 + s * 8;
            int size = ext ? ((f[info + 6] & 0xFF) | (f[info + 7] & 0xFF) << 8) : 128 << Math.min(n, 6);
            if ((f[info + 2] & 0xFF) == id) {
                if (data + 512 > f.length || size < 512) return false;
                System.arraycopy(f, data, dst, at, 512);
                return true;
            }
            data += size;
        }
        return false;
    }
}
