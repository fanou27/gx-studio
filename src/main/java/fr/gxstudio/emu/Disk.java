/*
 * GX Studio - emulateur CPC integre : lecteur de disquette et image .dsk (normale et etendue).
 * Portage de disk.h / dsk_load / dsk_save de Caprice32 (src/slotshandler.cpp, GPL v2).
 */
package fr.gxstudio.emu;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Un lecteur (A ou B) et la disquette qu'il contient. */
public final class Disk {
    static final int DSK_TRACKMAX = 102, DSK_SIDEMAX = 2, DSK_SECTORMAX = 29;

    static final class Sector {
        final byte[] CHRN = new byte[4];
        final byte[] flags = new byte[4];
        byte[] data; int dataOff;          // donnees dans le tableau de la piste
        int size, totalSize, weakVersions = 1, weakReadVersion;
        void setSizes(int size, int total) {
            this.size = size; this.totalSize = total; weakReadVersion = 0; weakVersions = 1;
            if (size > 0 && size <= total) weakVersions = total / size;
        }
        int dataForRead() {
            weakReadVersion = (weakReadVersion + 1) % weakVersions;
            return dataOff + weakReadVersion * size;
        }
    }
    static final class Track {
        int sectors, size;
        byte[] data;
        final Sector[] sector = new Sector[DSK_SECTORMAX];
        Track() { for (int i = 0; i < DSK_SECTORMAX; i++) sector[i] = new Sector(); }
    }

    int tracks, currentTrack, sides, currentSide, currentSector;
    boolean altered;
    int writeProtected, randomDEs, flipped;
    final Track[][] track = new Track[DSK_TRACKMAX][DSK_SIDEMAX];
    /** fichier d'origine (null : pas de disquette) */
    Path file;

    public Disk() { clearTracks(); }

    private void clearTracks() {
        for (int t = 0; t < DSK_TRACKMAX; t++) for (int s = 0; s < DSK_SIDEMAX; s++) track[t][s] = new Track();
    }

    public boolean inserted() { return tracks != 0; }
    public Path file() { return file; }
    public boolean altered() { return altered; }

    /** dsk_eject : la tete reste sur sa piste */
    public void eject() {
        int t = currentTrack;
        tracks = 0; currentTrack = t; sides = 0; currentSide = 0; currentSector = 0;
        altered = false; writeProtected = 0; randomDEs = 0; flipped = 0; file = null;
        clearTracks();
    }

    public void load(Path p) throws IOException {
        load(Files.readAllBytes(p));
        file = p;
    }

    private static boolean starts(byte[] b, int off, String s) {
        for (int i = 0; i < s.length(); i++) if (off + i >= b.length || b[off + i] != (byte) s.charAt(i)) return false;
        return true;
    }

    /** dsk_load */
    public void load(byte[] f) throws IOException {
        eject();
        int pos = 0x100;
        if (f.length < 0x100) throw new IOException("image .dsk trop courte");
        if (starts(f, 0, "MV - CPC")) {
            tracks = Math.min(f[0x30] & 0xFF, DSK_TRACKMAX);
            sides = f[0x31] & 0xFF;
            if (sides > DSK_SIDEMAX) { eject(); throw new IOException("image .dsk : " + sides + " faces"); }
            int trackSize = ((f[0x32] & 0xFF) + ((f[0x33] & 0xFF) << 8)) - 0x100;
            sides--;
            for (int t = 0; t < tracks; t++) {
                for (int s = 0; s <= sides; s++) {
                    if (pos + 0x100 > f.length || !starts(f, pos, "Track-Info")) { eject(); throw new IOException("piste " + t + " face " + s + " illisible"); }
                    int hp = pos;
                    int sectorSize = 0x80 << (f[hp + 0x14] & 0xFF);
                    int n = f[hp + 0x15] & 0xFF;
                    if (n > DSK_SECTORMAX) { eject(); throw new IOException("piste de " + n + " secteurs"); }
                    Track tr = track[t][s];
                    tr.sectors = n; tr.size = trackSize; tr.data = new byte[Math.max(0, trackSize)];
                    int dp = 0, sp = hp + 0x18;
                    for (int sec = 0; sec < n; sec++) {
                        Sector se = tr.sector[sec];
                        System.arraycopy(f, sp, se.CHRN, 0, 4);
                        System.arraycopy(f, sp + 4, se.flags, 0, 2);
                        se.setSizes(sectorSize, sectorSize);
                        se.data = tr.data; se.dataOff = dp;
                        dp += sectorSize; sp += 8;
                    }
                    pos += 0x100;
                    if (trackSize > 0) {
                        if (pos + trackSize > f.length) { eject(); throw new IOException("donnees de la piste " + t + " manquantes"); }
                        System.arraycopy(f, pos, tr.data, 0, trackSize);
                        pos += trackSize;
                    }
                }
            }
            altered = false;
        } else if (starts(f, 0, "EXTENDED")) {
            tracks = Math.min(f[0x30] & 0xFF, DSK_TRACKMAX);
            randomDEs = f[0x31] & 0x80;
            sides = f[0x31] & 3;
            if (sides > DSK_SIDEMAX) { eject(); throw new IOException("image .dsk : " + sides + " faces"); }
            int tst = 0x34;
            sides--;
            for (int t = 0; t < tracks; t++) {
                for (int s = 0; s <= sides; s++) {
                    int trackSize = (f[tst++] & 0xFF) << 8;
                    Track tr = track[t][s];
                    if (trackSize != 0) {
                        trackSize -= 0x100;
                        if (pos + 0x100 > f.length || !starts(f, pos, "Track-Info")) { eject(); throw new IOException("piste " + t + " face " + s + " illisible"); }
                        int hp = pos;
                        int n = f[hp + 0x15] & 0xFF;
                        if (n > DSK_SECTORMAX) { eject(); throw new IOException("piste de " + n + " secteurs"); }
                        tr.sectors = n; tr.size = trackSize; tr.data = new byte[trackSize];
                        int dp = 0, sp = hp + 0x18;
                        for (int sec = 0; sec < n; sec++) {
                            Sector se = tr.sector[sec];
                            System.arraycopy(f, sp, se.CHRN, 0, 4);
                            System.arraycopy(f, sp + 4, se.flags, 0, 2);
                            int realSize = 0x80 << (f[sp + 3] & 0xFF);
                            int sectorSize = (f[sp + 6] & 0xFF) + ((f[sp + 7] & 0xFF) << 8);
                            se.setSizes(realSize, sectorSize);
                            se.data = tr.data; se.dataOff = dp;
                            dp += sectorSize; sp += 8;
                        }
                        pos += 0x100;
                        if (trackSize > 0) {
                            if (pos + trackSize > f.length) { eject(); throw new IOException("donnees de la piste " + t + " manquantes"); }
                            System.arraycopy(f, pos, tr.data, 0, trackSize);
                            pos += trackSize;
                        }
                    } else {
                        track[t][s] = new Track();
                    }
                }
            }
            altered = false;
        } else {
            eject();
            throw new IOException("ce fichier n'est pas une image .dsk");
        }
    }

    /** dsk_save : toujours au format etendu */
    public byte[] save() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] h = new byte[0x100];
        byte[] id = "EXTENDED CPC DSK File\r\nDisk-Info\r\n".getBytes();
        System.arraycopy(id, 0, h, 0, id.length);
        byte[] cr = "GX Studio\0".getBytes();
        System.arraycopy(cr, 0, h, 0x22, cr.length);
        h[0x30] = (byte) tracks;
        h[0x31] = (byte) (sides + 1);
        int k = 0x34;
        for (int t = 0; t < tracks; t++) for (int s = 0; s <= sides; s++) {
            Track tr = track[t][s];
            int size = 0;
            if (tr.sectors != 0) {
                for (int i = 0; i < tr.sectors; i++) size += tr.sector[i].totalSize;
                size += 0x100;
            }
            h[k++] = (byte) ((size + 0xff) >> 8);
        }
        out.write(h, 0, 0x100);
        for (int t = 0; t < tracks; t++) for (int s = 0; s <= sides; s++) {
            Track tr = track[t][s];
            if (tr.sectors == 0) continue;
            byte[] th = new byte[0x100];
            byte[] tid = "Track-Info\r\n".getBytes();
            System.arraycopy(tid, 0, th, 0, tid.length);
            th[0x10] = (byte) t; th[0x11] = (byte) s;
            th[0x14] = tr.sectors > 0 ? tr.sector[0].CHRN[3] : 2;
            th[0x15] = (byte) tr.sectors; th[0x16] = 0x4e; th[0x17] = (byte) 0xe5;
            int sp = 0x18, size = 0;
            for (int i = 0; i < tr.sectors; i++) {
                Sector se = tr.sector[i];
                System.arraycopy(se.CHRN, 0, th, sp, 4);
                th[sp + 4] = se.flags[0]; th[sp + 5] = se.flags[1];
                th[sp + 6] = (byte) se.totalSize; th[sp + 7] = (byte) (se.totalSize >> 8);
                sp += 8; size += se.totalSize;
            }
            out.write(th, 0, 0x100);
            for (int i = 0; i < tr.sectors; i++) {
                Sector se = tr.sector[i];
                out.write(se.data, se.dataOff, se.totalSize);
            }
            int pad = ((size + 0xff) & ~0xff) - size;
            out.write(new byte[pad], 0, pad);
        }
        return out.toByteArray();
    }

    public void save(Path p) throws IOException {
        Files.write(p, save());
        altered = false;
    }

    @Override public String toString() { return file == null ? "(vide)" : file.getFileName().toString(); }
    static boolean chrnEquals(byte[] a, int[] cmd, int off) {
        for (int i = 0; i < 4; i++) if ((a[i] & 0xFF) != (cmd[off + i] & 0xFF)) return false;
        return true;
    }
    static int[] copy(int[] a) { return Arrays.copyOf(a, a.length); }
}
