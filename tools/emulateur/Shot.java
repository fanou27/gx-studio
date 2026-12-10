package fr.gxstudio.emu;

import java.awt.image.BufferedImage;
import java.nio.file.*;

/** Fait tourner la machine N images (avec touches) et enregistre l'ecran en PNG. */
public class Shot {
    public static void main(String[] a) throws Exception {
        Path roms = Paths.get(a[0]);
        Cpc cpc = new Cpc(Cpc.Model.CPC6128, 128);
        cpc.loadSystemRom(Cpc.read(roms.resolve("cpc6128.rom")));
        cpc.loadExpansionRom(7, Cpc.read(roms.resolve("amsdos.rom")));
        cpc.reset();
        long instrs = Long.parseLong(a[1]);
        java.util.TreeMap<Long, java.util.List<int[]>> keys = new java.util.TreeMap<>();
        if (!a[2].isEmpty()) for (String k : a[2].split(",")) {
            String[] f = k.split(":");
            keys.computeIfAbsent(Long.parseLong(f[0]), x -> new java.util.ArrayList<>())
                .add(new int[]{Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3])});
        }
        if (a.length > 4 && !a[4].isEmpty()) cpc.fdc.driveA.load(Paths.get(a[4]));
        long t0 = System.nanoTime();
        for (long n = 0; n < instrs; n++) {
            java.util.List<int[]> ks = keys.get(n);
            if (ks != null) for (int[] k : ks) cpc.key(k[0], k[1], k[2] != 0);
            cpc.z80.step();
            if (cpc.crtc.vduFrameCompleted != 0) { cpc.crtc.vduFrameCompleted = 0; cpc.frameDone(); }
        }
        double s = (System.nanoTime() - t0) / 1e9;
        System.out.printf("%d instructions, %.2f s de CPC en %.2f s (%.0f%% du temps reel)%n", instrs, cpc.cycleCount / 4e6, s, cpc.cycleCount / 4e6 / s * 100);
        int w = Cpc.screenWidth(), h = Cpc.screenHeight();
        BufferedImage img = new BufferedImage(w, h * 2, BufferedImage.TYPE_INT_RGB);
        int[] px = cpc.screen();
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { img.setRGB(x, 2 * y, px[y * w + x]); img.setRGB(x, 2 * y + 1, px[y * w + x]); }
        javax.imageio.ImageIO.write(img, "png", Paths.get(a[3]).toFile());
    }
}
