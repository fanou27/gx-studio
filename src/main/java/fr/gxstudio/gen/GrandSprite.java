package fr.gxstudio.gen;

import fr.gxstudio.model.Palette;
import fr.gxstudio.model.Target;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

/*============================================================================
 * (c) 2026 ALONSO Stéphane [Fanou]
 * Grands sprites logiciels (GX Studio 0.14.0) : images en mode 0 de toutes
 * tailles, dessinées par le Z80 dans l'écran (lib/combat/grands_sprites.asm),
 * par exemple les combattants d'un jeu de combat (64 x 104 points et plus :
 * il faudrait plus de vingt sprites matériels pour un seul).
 *
 * Encre 0 = transparent. Point d'ancrage : milieu bas de l'image (entre les
 * pieds, au sol) ; le jeu place l'image par ce point.
 *
 * Format d'une image, compressé « en traits » (suites d'octets non vides) :
 *   db dy            ligne de la première ligne non vide, par rapport à l'ancrage (signé, <= 0)
 *   db nl            nombre de lignes
 *   dw ...           (0.14.1) nl mots : adresse de chaque ligne, par rapport au
 *                    début de l'image (accès direct à une ligne)
 *   puis pour chaque ligne :
 *     db l           largeur de la ligne en octets (0 : ligne vide, rien ne suit) ; c'est
 *                    aussi ce qu'il faudra effacer à l'image suivante
 *     db x0          premier octet de la ligne, par rapport à l'ancrage, + 128
 *     puis des traits, de gauche à droite :
 *       db saut      octets à sauter depuis la fin du trait précédent (0 pour le
 *                    premier) ; 255 = fin de la ligne
 *       db n         bit 7 : le trait commence par un octet à moitié transparent
 *                    (suivi de son masque, bits du décor à garder, puis de ses
 *                    points) ; bits 0-6 : nombre d'octets pleins qui suivent
 *       [db masque, points]
 *       ds n & 127   les octets pleins
 *   Un octet à moitié transparent au milieu ou à la fin d'une suite commence
 *   un nouveau trait (saut 0).
 *==========================================================================*/
public final class GrandSprite {
    private GrandSprite() { }

    public static final class Image {
        public final byte[] data;
        public final int largeurMax, hauteur;
        Image(byte[] d, int l, int h) { data = d; largeurMax = l; hauteur = h; }
    }

    /** Image retournée gauche-droite (même modèle de couleurs, encres gardées). */
    public static BufferedImage miroir(BufferedImage im) {
        int w = im.getWidth(), h = im.getHeight();
        BufferedImage r = new BufferedImage(im.getColorModel(), im.getColorModel().createCompatibleWritableRaster(w, h),
                im.isAlphaPremultiplied(), null);
        var src = im.getRaster();
        var dst = r.getRaster();
        Object px = null;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                px = src.getDataElements(x, y, px);
                dst.setDataElements(w - 1 - x, y, px);
            }
        return r;
    }

    private static int masque(int g, int d) {
        return (g == 0 ? AssetCompiler.mode0(15, 0) : 0) | (d == 0 ? AssetCompiler.mode0(15, 1) : 0);
    }

    private static int points(int g, int d) {
        return AssetCompiler.mode0(g, 0) | AssetCompiler.mode0(d, 1);
    }

    /** ax, ay : point d'ancrage (ax pair) ; -1 = milieu bas de l'image. */
    public static Image coder(BufferedImage im, Palette pal, Target t, int ax, int ay) {
        int[][] e = Overscan.encres(im, pal, t);
        int w = im.getWidth(), h = im.getHeight();
        if (ax < 0) ax = (w / 2) & ~1;
        if (ay < 0) ay = h - 1;
        if ((ax & 1) != 0) throw new IllegalArgumentException("l'ancrage doit être sur un point pair (début d'octet)");
        int nb = (w + 1) / 2, ab = ax / 2;
        int y0 = 0, y1 = h - 1;
        while (y0 <= y1 && vide(e[y0])) y0++;
        while (y1 >= y0 && vide(e[y1])) y1--;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (y0 > y1) { o.write(0); o.write(0); return new Image(o.toByteArray(), 0, 0); }
        int dy = y0 - ay;
        if (dy < -128 || y1 - y0 + 1 > 255) throw new IllegalArgumentException("image trop haute (255 lignes au plus, 128 au-dessus de l'ancrage)");
        o.write(dy & 0xFF);
        o.write(y1 - y0 + 1);
        int lmax = 0, nl = y1 - y0 + 1;
        int[] pos = new int[nl];
        for (int y = y0; y <= y1; y++) {
            pos[y - y0] = o.size();
            int[] g = new int[nb], d = new int[nb];
            int xmin = -1, xmax = -1;
            for (int b = 0; b < nb; b++) {
                g[b] = e[y][2 * b];
                d[b] = 2 * b + 1 < w ? e[y][2 * b + 1] : 0;
                if (g[b] != 0 || d[b] != 0) { if (xmin < 0) xmin = b; xmax = b; }
            }
            if (xmin < 0) { o.write(0); continue; }
            int x0 = xmin - ab + 128;
            if (x0 < 0 || x0 > 255 || xmax - xmin + 1 > 255)
                throw new IllegalArgumentException("image trop large (128 octets au plus de chaque côté de l'ancrage)");
            o.write(xmax - xmin + 1);
            o.write(x0);
            lmax = Math.max(lmax, xmax - xmin + 1);
            int fin = xmin;                      // fin du trait précédent
            int b = xmin;
            while (b <= xmax) {
                if (g[b] == 0 && d[b] == 0) { b++; continue; }
                o.write(b - fin);                // saut
                int nPos = o.size();
                o.write(0);
                int n = 0, flag = 0;
                if (g[b] == 0 || d[b] == 0) {    // octet à moitié transparent : en tête du trait
                    flag = 0x80;
                    o.write(masque(g[b], d[b]));
                    o.write(points(g[b], d[b]));
                    b++;
                }
                while (b <= xmax && g[b] != 0 && d[b] != 0 && n < 127 && !(flag == 0x80 && d[b - 1] == 0)) {
                    o.write(points(g[b], d[b]));
                    n++; b++;
                }
                if (n > 51)                      // 0.14.3 : bloc déroulé du dessin retourné (GS_MBLK)
                    throw new IllegalArgumentException("trait de plus de 51 octets pleins (102 points) sur une ligne : couper l'image");
                byte[] all = o.toByteArray();    // écrit n dans l'octet réservé
                all[nPos] = (byte) (flag | n);
                o.reset();
                o.writeBytes(all);
                fin = b;
            }
            o.write(255);
        }
        // 0.14.1 : table des lignes (adresse de chaque ligne par rapport au debut de l'image)
        byte[] b = o.toByteArray();
        ByteArrayOutputStream r = new ByteArrayOutputStream();
        r.write(b, 0, 2);
        for (int k = 0; k < nl; k++) {
            int a = pos[k] + 2 * nl;
            r.write(a & 0xFF);
            r.write(a >> 8);
        }
        r.write(b, 2, b.length - 2);
        return new Image(r.toByteArray(), lmax, nl);
    }

    private static boolean vide(int[] ligne) {
        for (int v : ligne) if (v != 0) return false;
        return true;
    }
}
