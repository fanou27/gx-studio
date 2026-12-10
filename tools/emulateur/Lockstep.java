package fr.gxstudio.emu;

import java.io.*;
import java.nio.file.*;

/** Compare l'emulateur Java a une trace de Caprice32 (GX_TRACE) instruction par instruction. */
public class Lockstep {
    public static void main(String[] a) throws Exception {
        Path roms = Paths.get(a[0]);
        DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(a[1]), 1 << 20));
        long max = a.length > 2 ? Long.parseLong(a[2]) : Long.MAX_VALUE;
        boolean cart = a.length > 4 && a[4].toLowerCase().endsWith(".cpr");
        Cpc cpc = new Cpc(cart ? Cpc.Model.CPC6128PLUS : Cpc.Model.CPC6128, 128);
        if (cart) cpc.loadCartridge(Cpc.read(Paths.get(a[4])));
        else {
            cpc.loadSystemRom(Cpc.read(roms.resolve("cpc6128.rom")));
            cpc.loadExpansionRom(7, Cpc.read(roms.resolve("amsdos.rom")));
        }
        cpc.reset();
        java.util.TreeMap<Long, java.util.List<int[]>> keys = new java.util.TreeMap<>();
        if (a.length > 3 && !a[3].isEmpty()) for (String k : a[3].split(",")) {
            String[] f = k.split(":");
            keys.computeIfAbsent(Long.parseLong(f[0]), x -> new java.util.ArrayList<>())
                .add(new int[]{Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3])});
        }
        if (a.length > 4 && !cart) cpc.fdc.driveA.load(Paths.get(a[4]));
        Z80 z = cpc.z80;
        byte[] rec = new byte[24];
        int[] prev = null;
        long n = 0;
        String[] names = {"PC", "AF", "BC", "DE", "HL", "IX", "IY", "SP", "CC/LC", "RC/GAsl", "IFF/R", "EI/hs"};
        long t0 = System.nanoTime();
        while (n < max) {
            try { in.readFully(rec); } catch (EOFException e) { break; }
            int[] r = new int[12];
            for (int i = 0; i < 12; i++) r[i] = (rec[2 * i] & 0xFF) | ((rec[2 * i + 1] & 0xFF) << 8);
            Crtc c = cpc.crtc;
            int[] j = {z.PC, z.AF(), z.BC(), z.DE(), z.HL(), z.IX, z.IY, z.SP,
                    (c.char_count & 0xFF) | ((c.line_count & 0xFF) << 8),
                    (c.raster_count & 0xFF) | ((cpc.gaSlCount & 0xFF) << 8),
                    (z.IFF1 | (z.int_pending << 1) | (z.IM << 2) | (z.HALT << 4) | (z.R << 8)) & 0xFFFF,
                    (z.EI_issued | (cpc.gaHsCount << 8)) & 0xFFFF};
            boolean ok = true;
            for (int i = 0; i < 12; i++) if (r[i] != j[i]) ok = false;
            if (!ok) {
                System.out.println("ECART a l'instruction " + n);
                if (prev != null) { System.out.print("precedente C  :"); for (int v : prev) System.out.printf(" %04X", v); System.out.println(); }
                System.out.print("Caprice32     :"); for (int v : r) System.out.printf(" %04X", v); System.out.println();
                System.out.print("Java          :"); for (int v : j) System.out.printf(" %04X", v); System.out.println();
                for (int i = 0; i < 12; i++) if (r[i] != j[i]) System.out.printf("  %s : C=%04X Java=%04X%n", names[i], r[i], j[i]);
                System.exit(1);
            }
            prev = r;
            java.util.List<int[]> ks = keys.get(n);
            if (ks != null) for (int[] k : ks) cpc.key(k[0], k[1], k[2] != 0);
            z.step();
            if (cpc.crtc.vduFrameCompleted != 0) { cpc.crtc.vduFrameCompleted = 0; cpc.frameDone(); }
            n++;
        }
        System.out.printf("OK : %d instructions identiques (%.1f s)%n", n, (System.nanoTime() - t0) / 1e9);
    }
}
