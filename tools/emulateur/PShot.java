package fr.gxstudio.emu;
import java.nio.file.*; import java.awt.image.BufferedImage;
/** N instructions (cartouche ou disquette, touches) puis l'ecran tel quel en PNG (comme GX_SHOT). */
public class PShot {
  public static void main(String[] a) throws Exception {
    boolean cart = a[3].toLowerCase().endsWith(".cpr");
    Cpc cpc = new Cpc(cart ? Cpc.Model.CPC6128PLUS : Cpc.Model.CPC6128, 128);
    Path roms = Paths.get(a[0]);
    if (cart) cpc.loadCartridge(Cpc.read(Paths.get(a[3])));
    else { cpc.loadSystemRom(Cpc.read(roms.resolve("cpc6128.rom"))); cpc.loadExpansionRom(7, Cpc.read(roms.resolve("amsdos.rom"))); }
    cpc.reset();
    if (!cart) cpc.fdc.driveA.load(Paths.get(a[3]));
    long n = Long.parseLong(a[1]);
    java.util.TreeMap<Long, java.util.List<int[]>> keys = new java.util.TreeMap<>();
    if (!a[2].isEmpty()) for (String k : a[2].split(",")) { String[] f = k.split(":");
      keys.computeIfAbsent(Long.parseLong(f[0]), x -> new java.util.ArrayList<>()).add(new int[]{Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3])}); }
    for (long i = 0; i < n; i++) {
      java.util.List<int[]> ks = keys.get(i); if (ks != null) for (int[] k : ks) cpc.key(k[0], k[1], k[2] != 0);
      cpc.z80.step();
      if (cpc.crtc.vduFrameCompleted != 0) { cpc.crtc.vduFrameCompleted = 0; cpc.frameDone(); }
    }
    int w = Cpc.screenWidth(), h = Cpc.screenHeight();
    BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    img.setRGB(0, 0, w, h, cpc.screen(), 0, w);
    javax.imageio.ImageIO.write(img, "png", Paths.get(a[4]).toFile());
  }
}
