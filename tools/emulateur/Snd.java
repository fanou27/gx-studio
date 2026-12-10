package fr.gxstudio.emu;
import java.io.*; import java.nio.file.*;
/** N instructions (touches, disquette) ; echantillons du PSG dans un fichier (comme GX_AUDIO). */
public class Snd {
  public static void main(String[] a) throws Exception {
    Path roms = Paths.get(a[0]);
    Cpc cpc = new Cpc(Cpc.Model.CPC6128, 128);
    cpc.loadSystemRom(Cpc.read(roms.resolve("cpc6128.rom")));
    cpc.loadExpansionRom(7, Cpc.read(roms.resolve("amsdos.rom")));
    cpc.reset();
    long n = Long.parseLong(a[1]);
    java.util.TreeMap<Long, java.util.List<int[]>> keys = new java.util.TreeMap<>();
    if (!a[2].isEmpty()) for (String k : a[2].split(",")) { String[] f = k.split(":");
      keys.computeIfAbsent(Long.parseLong(f[0]), x -> new java.util.ArrayList<>()).add(new int[]{Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3])}); }
    if (a.length > 4) cpc.fdc.driveA.load(Paths.get(a[4]));
    DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(a[3])));
    cpc.psg.sink = (l, r) -> { try { o.writeShort(Short.reverseBytes(l)); o.writeShort(Short.reverseBytes(r)); } catch (IOException e) { throw new UncheckedIOException(e); } };
    for (long i = 0; i < n; i++) {
      java.util.List<int[]> ks = keys.get(i); if (ks != null) for (int[] k : ks) cpc.key(k[0], k[1], k[2] != 0);
      cpc.z80.step();
      if (cpc.crtc.vduFrameCompleted != 0) { cpc.crtc.vduFrameCompleted = 0; cpc.frameDone(); }
    }
    o.close();
  }
}
