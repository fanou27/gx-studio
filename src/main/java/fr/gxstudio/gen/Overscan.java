package fr.gxstudio.gen;

import fr.gxstudio.model.Palette;
import fr.gxstudio.model.Target;

import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;

/*============================================================================
 * (c) 2026 ALONSO Stéphane [Fanou]
 * Écran overscan du CPC+ / GX4000 (GX Studio 0.14.0) : 192 x 272 points en
 * mode 0, sans bordure, 96 octets par ligne, 34 rangées de 8 lignes.
 *
 * Réglage du CRTC (lib/combat/overscan.asm) : R1 = 48, R2 = 50, R6 = 34,
 * R7 = 35, R12 = &3C, R13 = &10. L'écran commence en &C020 et continue en
 * &0000 : les rangées 0 à 20 (lignes 0 à 167) sont dans &C000-&FFFF, les
 * rangées 21 à 33 (lignes 168 à 271) dans &0000-&3FFF. Ainsi :
 *   - les écritures vont toujours en RAM (même sous les ROM de la cartouche) ;
 *   - &4000-&7FFF reste aux registres de l'ASIC, &8000-&BFFF aux variables ;
 *   - une image overscan tient dans deux pages de cartouche de 16 Ko, qui
 *     sont la copie exacte des deux moitiés de l'écran : la page « haut »
 *     (lignes 0-167, telle qu'en &C000) et la page « bas » (lignes 168-271,
 *     telle qu'en &0000). Vue par la fenêtre ROM haute en &C000, la page
 *     contient le décor propre à l'adresse « écran OR &C000 » : c'est ce que
 *     lisent les grands sprites pour effacer et pour les points transparents.
 *==========================================================================*/
public final class Overscan {
    public static final int LARGEUR = 192, HAUTEUR = 272, OCTETS = 96;
    public static final int LIGNE_BAS = 168;            // première ligne de la moitié en &0000

    private Overscan() { }

    /** Adresse en mémoire de l'octet 0 de la ligne y (0-271). */
    public static int adresse(int y) {
        int rangee = y >> 3, ra = y & 7;
        if (y < LIGNE_BAS) return 0xC000 + 0x20 + rangee * OCTETS + ra * 0x800;
        return (rangee - 21) * OCTETS + ra * 0x800;
    }

    /** Encre (0-15) de chaque point : index de la PNG si elle a 16 couleurs indexées au plus, sinon couleur la plus proche. */
    public static int[][] encres(BufferedImage im, Palette pal, Target t) {
        int w = im.getWidth(), h = im.getHeight();
        int[][] e = new int[h][w];
        boolean index = im.getColorModel() instanceof IndexColorModel;
        var ras = im.getRaster();
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                if (index) {
                    int v = ras.getSample(x, y, 0);
                    if (v < 16) { e[y][x] = v; continue; }
                }
                int argb = im.getRGB(x, y);
                e[y][x] = (argb >>> 24) < 128 ? 0 : AssetCompiler.nearest(argb, pal, 16, t);
            }
        return e;
    }

    /**
     * Image overscan -> les deux pages de cartouche { haut, bas }. L'image fait
     * 192 x 272 points (ou 384 x 272 : un point sur deux est pris).
     */
    public static byte[][] pages(BufferedImage im, Palette pal, Target t) {
        if (im.getHeight() != HAUTEUR || (im.getWidth() != LARGEUR && im.getWidth() != 2 * LARGEUR))
            throw new IllegalArgumentException("une image overscan fait 192 x 272 points (mode 0) : "
                    + im.getWidth() + " x " + im.getHeight());
        int pas = im.getWidth() / LARGEUR;
        int[][] e = encres(im, pal, t);
        byte[] haut = new byte[16384], bas = new byte[16384];
        for (int y = 0; y < HAUTEUR; y++) {
            int a = adresse(y);
            byte[] page = y < LIGNE_BAS ? haut : bas;
            int base = a & 0x3FFF;
            for (int x = 0; x < LARGEUR; x++)
                page[base + x / 2] |= (byte) AssetCompiler.mode0(e[y][x * pas], x % 2);
        }
        return new byte[][] { haut, bas };
    }
}
