/*
 * GX Studio - emulateur CPC integre : desassembleur Z80.
 * Meme table (z80_opcodes.txt) et meme ecriture que disassemble_one de Caprice32
 * (src/z80_disassembly.cpp, GPL v2) : "call $1234", "jr $05  ; $4012"... ce que lisent le
 * panneau de debogage et l'analyse des plantages. Les instructions DD CB / FD CB (deplacement
 * avant l'opcode) sont decodees correctement.
 */
package fr.gxstudio.emu;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntUnaryOperator;

public final class Disassembler {
    /** Une instruction : adresse, longueur, texte. */
    public record Line(int address, int size, String text) { }

    private static final Map<Long, String> OPS = new HashMap<>();
    static {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Disassembler.class.getResourceAsStream("z80_opcodes.txt"), StandardCharsets.ISO_8859_1))) {
            String l;
            while ((l = r.readLine()) != null) {
                int c = l.indexOf(':');
                if (c < 0) continue;
                OPS.put(Long.decode(l.substring(0, c).trim()), l.substring(c + 1));
            }
        } catch (Exception e) {
            throw new IllegalStateException("z80_opcodes.txt introuvable", e);
        }
    }

    private Disassembler() { }

    private static String h4(int v) { return String.format("$%04x", v & 0xFFFF); }
    private static String h2(int v) { return String.format("$%02x", v & 0xFF); }

    /** Desassemble l'instruction en adr ; mem donne l'octet a une adresse. */
    public static Line one(int adr, IntUnaryOperator mem) {
        adr &= 0xFFFF;
        int b0 = mem.applyAsInt(adr) & 0xFF;
        // DD CB d op / FD CB d op
        if ((b0 == 0xDD || b0 == 0xFD) && (mem.applyAsInt(adr + 1 & 0xFFFF) & 0xFF) == 0xCB) {
            int d = mem.applyAsInt(adr + 2 & 0xFFFF) & 0xFF;
            int op = mem.applyAsInt(adr + 3 & 0xFFFF) & 0xFF;
            String t = OPS.get((long) ((b0 << 16) | 0xCB00 | op));
            if (t != null) return new Line(adr, 4, t.replaceFirst("\\*", h2(d).replace("$", "\\$")));
        }
        long opcode = 0;
        int pos = adr;
        for (int read = 0; read < 3; read++) {
            opcode = (opcode << 8) + (mem.applyAsInt(pos & 0xFFFF) & 0xFF);
            pos++;
            String ins = OPS.get(opcode);
            if (ins == null) continue;
            if (ins.contains("**")) {
                int lo = mem.applyAsInt(pos++ & 0xFFFF) & 0xFF;
                int hi = mem.applyAsInt(pos++ & 0xFFFF) & 0xFF;
                ins = ins.replaceFirst("\\*\\*", "\\" + h4(lo | (hi << 8)));
            }
            while (ins.indexOf('*') >= 0) {
                int op = mem.applyAsInt(pos++ & 0xFFFF) & 0xFF;
                ins = ins.replaceFirst("\\*", "\\" + h2(op));
                if (ins.startsWith("jr") || ins.startsWith("djnz")) ins += "  ; " + h4(pos + (byte) op);
            }
            return new Line(adr, pos - adr, ins);
        }
        return new Line(adr, 1, "db $" + Integer.toHexString(b0));
    }
}
