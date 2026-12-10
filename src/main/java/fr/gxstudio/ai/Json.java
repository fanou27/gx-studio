package fr.gxstudio.ai;

/**
 * Lecture et ecriture JSON limitees a ce dont les clients d'IA ont besoin (aucune dependance).
 *
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
final class Json {
    private Json() { }

    /** Ecrit une chaine Java sous forme de chaine JSON, guillemets compris. */
    static String quote(String s) {
        StringBuilder b = new StringBuilder(s.length() + 16).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
        }
        return b.append('"').toString();
    }

    /**
     * Cherche, a partir de from, la premiere cle "key" dont la valeur est une chaine,
     * et renvoie cette chaine decodee ; null si absente.
     */
    static String string(String json, String key, int from) {
        int[] end = new int[1];
        return string(json, key, from, end);
    }

    /** Comme string(), et range dans end[0] la position qui suit la valeur lue. */
    static String string(String json, String key, int from, int[] end) {
        String pat = "\"" + key + "\"";
        int i = from;
        while ((i = json.indexOf(pat, i)) >= 0) {
            int j = i + pat.length();
            while (j < json.length() && Character.isWhitespace(json.charAt(j))) j++;
            if (j < json.length() && json.charAt(j) == ':') {
                j++;
                while (j < json.length() && Character.isWhitespace(json.charAt(j))) j++;
                if (j < json.length() && json.charAt(j) == '"') return decode(json, j + 1, end);
            }
            i += pat.length();
        }
        return null;
    }

    /** Toutes les valeurs chaine de la cle, dans l'ordre. */
    static java.util.List<String> strings(String json, String key) {
        java.util.List<String> out = new java.util.ArrayList<>();
        int[] end = {0};
        String v;
        while ((v = string(json, key, end[0], end)) != null) out.add(v);
        return out;
    }

    private static String decode(String json, int start, int[] end) {
        StringBuilder b = new StringBuilder();
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') { end[0] = i + 1; return b.toString(); }
            if (c != '\\' || i + 1 >= json.length()) { b.append(c); continue; }
            char e = json.charAt(++i);
            switch (e) {
                case 'n' -> b.append('\n');
                case 't' -> b.append('\t');
                case 'r' -> b.append('\r');
                case 'b' -> b.append('\b');
                case 'f' -> b.append('\f');
                case 'u' -> {
                    if (i + 4 < json.length()) { b.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16)); i += 4; }
                }
                default -> b.append(e);   // \" \\ \/
            }
        }
        end[0] = json.length();
        return b.toString();
    }
}
