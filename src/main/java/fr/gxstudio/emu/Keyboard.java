/*
 * GX Studio - emulateur CPC integre : clavier du CPC (matrice 10 lignes x 8 bits).
 * Codes : ligne, bit (voir la matrice du CPC sur cpcwiki.eu). Ligne 9 = manette 1.
 */
package fr.gxstudio.emu;

import java.util.HashMap;
import java.util.Map;

public final class Keyboard {
    private Keyboard() { }

    public static final int[] SHIFT = {2, 5}, CONTROL = {2, 7}, RETURN = {2, 2}, ENTER = {0, 6}, ESC = {8, 2}, DEL = {9, 7},
            CLR = {2, 0}, COPY = {1, 1}, TAB = {8, 4}, CAPS = {8, 6}, SPACE = {5, 7},
            CUR_UP = {0, 0}, CUR_RIGHT = {0, 1}, CUR_DOWN = {0, 2}, CUR_LEFT = {1, 0},
            JOY_UP = {9, 0}, JOY_DOWN = {9, 1}, JOY_LEFT = {9, 2}, JOY_RIGHT = {9, 3}, JOY_FIRE1 = {9, 4}, JOY_FIRE2 = {9, 5};   // comme Caprice32 (CPC_J0_FIRE1 = 0x94)
    /** touches de fonction f0 a f9 du pave numerique */
    public static final int[][] FKEYS = {{1, 7}, {1, 5}, {1, 6}, {0, 5}, {2, 4}, {1, 4}, {0, 4}, {1, 2}, {1, 3}, {0, 3}};

    private static final Map<Character, int[]> CHARS = new HashMap<>();
    static {
        String[] rows = {null, null, null, "^-@P;:/.", "09OILKM,", "87UYHJN ", "65RTGFBV", "43EWSDCX", "12\0Q\0A\0Z"};
        for (int l = 3; l <= 8; l++)
            for (int b = 0; b < 8; b++) {
                char c = rows[l].charAt(b);
                if (c != 0) CHARS.put(c, new int[]{l, b, 0});
            }
        CHARS.put('[', new int[]{2, 1, 0});
        CHARS.put(']', new int[]{2, 3, 0});
        CHARS.put('\\', new int[]{2, 6, 0});
        CHARS.put('\n', new int[]{2, 2, 0});
        String shifted = "!1\"2#3$4%5&6'7(8)9_0=-|@+;*:?/>.<,{[}]`\\";
        for (int i = 0; i < shifted.length(); i += 2) {
            int[] k = CHARS.get(shifted.charAt(i + 1));
            CHARS.put(shifted.charAt(i), new int[]{k[0], k[1], 1});
        }
    }

    /** {ligne, bit, maj} pour taper le caractere (lettres en majuscule ou minuscule), ou null. */
    public static int[] forChar(char ch) {
        return CHARS.get(Character.toUpperCase(ch));
    }
}
