/*
 * GX Studio - emulateur CPC integre : ASIC du CPC+ / GX4000.
 * Portage Java de src/asic.cpp de Caprice32 (GPL v2) avec les modifications GX Studio
 * (registres dans la page de l'ASIC meme fermee, DCSR, compteur de REPEAT, encre ecrite par le
 * Gate Array, sprites memorises a chaque ligne pour le multiplexage, sprites sous l'ecran) :
 * verrou, sprites materiels, palette 12 bits, interruption programmable (PRI), ecran partage,
 * defilement fin, 3 canaux DMA vers le PSG, vecteurs d'interruption.
 */
package fr.gxstudio.emu;

final class Asic {
    private final Cpc cpc;
    static final int NB_DMA_CHANNELS = 3;

    boolean locked = true;
    int lockSeqPos;
    boolean extend_border;
    int hscroll, vscroll;
    /** sprites[id][x][y] : 0 transparent, sinon 16 + encre (17 a 31) */
    final int[][][] sprites = new int[16][16][16];
    final int[] spritesX = new int[16], spritesY = new int[16], spritesMagX = new int[16], spritesMagY = new int[16];
    boolean raster_int_pending;
    int interrupt_vector = 1;

    static final class Dma {
        int sourceAddress, loopAddress, prescaler, pauseTicks, tickCycles, loops;
        boolean enabled, intPending;
        void reset() { sourceAddress = loopAddress = prescaler = pauseTicks = tickCycles = loops = 0; enabled = intPending = false; }
    }
    final Dma[] dma = {new Dma(), new Dma(), new Dma()};

    // couleurs ASIC (r, g, b de 0 a 15/16) ; set : couleur ASIC en vigueur pour cette encre
    private final double[] colR = new double[32], colG = new double[32], colB = new double[32];
    private final boolean[] colSet = new boolean[32];

    Asic(Cpc cpc) { this.cpc = cpc; }

    private int regPage(int addr) { return cpc.mem[cpc.REGPAGE + (addr & 0x3fff)] & 0xFF; }
    private void setRegPage(int addr, int v) { cpc.mem[cpc.REGPAGE + (addr & 0x3fff)] = (byte) v; }

    void reset() {
        locked = true;
        lockSeqPos = 0;
        extend_border = false;
        hscroll = 0;
        vscroll = 0;
        for (int i = 0; i < 16; i++) {
            spritesX[i] = spritesY[i] = spritesMagX[i] = spritesMagY[i] = 0;
            for (int j = 0; j < 16; j++) java.util.Arrays.fill(sprites[i][j], 0);
        }
        raster_int_pending = false;
        interrupt_vector = 1;
        for (Dma d : dma) d.reset();
    }

    /** encre ecrite par le Gate Array : la couleur ASIC memorisee ne compte plus (GX Studio) */
    void gaInkWritten(int pen) { if (pen >= 0 && pen < 32) colSet[pen] = false; }

    private static final int[] LOCK_SEQ = {0x00, 0x00, 0xff, 0x77, 0xb3, 0x51, 0xa8, 0xd4, 0x62, 0x39, 0x9c, 0x46, 0x2b, 0x15, 0x8a, 0xcd};

    void pokeLockSequence(int val) {
        int len = LOCK_SEQ.length;
        if (lockSeqPos == 0) {
            if (val > 0) lockSeqPos = 1;
        } else {
            if (lockSeqPos < len) {
                if (val == LOCK_SEQ[lockSeqPos]) {
                    lockSeqPos++;
                } else {
                    lockSeqPos++;
                    if (lockSeqPos == len) locked = true;
                    lockSeqPos = val == 0 ? 2 : 1;
                }
            } else {
                if (lockSeqPos == len) {
                    locked = false;
                    lockSeqPos = val == 0 ? 0 : 1;
                }
            }
        }
    }

    private static int decodeMagnification(int val) {
        int mag = val & 0x3;
        return mag == 3 ? 4 : mag;
    }

    /** asic_dma_cycle : une instruction par canal actif, a chaque ligne (debut de la HSYNC) */
    // ---- DCSR (Caprice32 d'octobre 2026, tests « Arnold Acid ») : l'ASIC ne decode que les bits hauts
    // en lecture du bloc DMA : lire n'importe quelle adresse de &6C00 a &6C0F rend le DCSR.
    int readDcsr() { return regPage(0x6C0F); }
    int computeDcsr() {
        int dcsr = readDcsr();
        for (int c = 0; c < NB_DMA_CHANNELS; c++) {
            if (dma[c].enabled) dcsr |= 0x1 << c; else dcsr &= ~(0x1 << c);
            if (dma[c].intPending) dcsr |= 0x40 >> c; else dcsr &= ~(0x40 >> c);
        }
        return dcsr & 0xFF;
    }
    void updateDcsr(int v) { for (int a = 0x6C00; a <= 0x6C0F; a++) setRegPage(a, v & 0xFF); }

    void dmaCycle() {
        int dcsr = readDcsr();
        boolean dcsrChanged = false;
        for (int c = 0; c < NB_DMA_CHANNELS; c++) {
            Dma ch = dma[c];
            if (!ch.enabled) continue;
            if (ch.pauseTicks > 0) {
                if (ch.tickCycles < ch.prescaler) { ch.tickCycles = (ch.tickCycles + 1) & 0xFF; continue; }
                ch.tickCycles = 0;
                ch.pauseTicks--;
                // fin de la pause : l'instruction suivante s'execute sur cette ligne, donc PAUSE n dure
                // n x (prescaler + 1) lignes en tout (Caprice32 attendait une ligne de plus : Sonic GX
                // enchaine PAUSE 7 / INT pour une coupure d'ecran toutes les 8 lignes).
                if (ch.pauseTicks > 0) continue;
            }
            int bank = (ch.sourceAddress & 0xC000) >> 14;
            int addr = ch.sourceAddress & 0x3FFF;
            int base = cpc.membankConfig[cpc.gaRAMconfig & 7][bank];
            int instruction = (cpc.mem[base + addr] & 0xFF) | ((cpc.mem[base + addr + 1] & 0xFF) << 8);
            int opcode = (instruction & 0x7000) >> 12;
            if (opcode == 0) {
                int r = (instruction & 0x0F00) >> 8;
                cpc.psg.setRegister(r, instruction & 0xFF);
            } else {
                if ((opcode & 0x01) != 0) {
                    ch.pauseTicks = instruction & 0x0FFF;
                    ch.tickCycles = 0;
                }
                if ((opcode & 0x02) != 0) {
                    ch.loops = instruction & 0x0FFF;
                    ch.loopAddress = ch.sourceAddress;
                }
                if ((opcode & 0x04) != 0) {
                    if ((instruction & 0x0001) != 0) {
                        if (ch.loops > 0) {
                            ch.loops--;
                            ch.sourceAddress = ch.loopAddress;
                        }
                    }
                    if ((instruction & 0x0010) != 0) {
                        ch.intPending = true;
                        cpc.z80.int_pending = 1;
                    }
                    if ((instruction & 0x0020) != 0) {
                        ch.enabled = false;
                        dcsr &= ~(0x1 << c);
                        dcsrChanged = true;
                    }
                }
            }
            ch.sourceAddress += 2;
            if (ch.enabled) { dcsr |= 0x1 << c; dcsrChanged = true; }
            else { dcsr &= ~(0x1 << c); dcsrChanged = true; }
            if (ch.intPending) { dcsr |= 0x40 >> c; dcsrChanged = true; }
        }
        if (dcsrChanged) updateDcsr(dcsr);
    }

    int getInterruptVector() {
        if (locked) return 0xff;
        boolean morePending = false;
        // ret < 0 : aucune source trouvee. Le canal DMA 2 donne le vecteur (iv & &F8) | 0, qui vaut 0
        // quand le programme a mis &00 dans &6805 : le tester par == 0 (comme Caprice32) le prenait pour
        // « pas de source » et rendait le vecteur raster (Sonic GX bloque des l'ecran titre).
        int ret = -1;
        if (raster_int_pending) {
            ret = (interrupt_vector & 0xF8) | 6;
            if ((interrupt_vector & 1) == 0) raster_int_pending = false;
        }
        int sourceId = 0;
        for (int c = NB_DMA_CHANNELS - 1; c >= 0; c--) {
            if (dma[c].intPending) {
                if (ret >= 0) {
                    morePending = true;
                } else {
                    ret = (interrupt_vector & 0xF8) | sourceId;
                    if ((interrupt_vector & 1) == 0) dma[c].intPending = false;
                }
            }
            sourceId += 2;
        }
        if (ret < 0) ret = (interrupt_vector & 0xF8) | 6;
        if (morePending) cpc.z80.int_pending = 1;
        updateDcsr(computeDcsr());
        return ret & 0xFF;
    }

    private void setPalette() {
        for (int colour = 0; colour < 32; colour++) {
            if (!colSet[colour]) continue;
            int r = Math.min(255, (int) (colR[colour] * (cpc.scrIntensity / 10.0) * 255));
            int g = Math.min(255, (int) (colG[colour] * (cpc.scrIntensity / 10.0) * 255));
            int b = Math.min(255, (int) (colB[colour] * (cpc.scrIntensity / 10.0) * 255));
            cpc.gaPalette[colour] = Cpc.rgb(r, g, b);
        }
    }

    /** asic_register_page_write : true si l'octet doit aussi etre ecrit en memoire */
    boolean registerPageWrite(int addr, int val) {
        if (addr < 0x4000 || addr > 0x7FFF) return true;
        if (addr < 0x5000) {
            int id = (addr & 0xF00) >> 8, y = (addr & 0xF0) >> 4, x = addr & 0xF;
            int color = val & 0xF;
            setRegPage(addr, color);
            if (color > 0) color += 16;
            sprites[id][x][y] = color;
            return false;
        } else if (addr >= 0x6000 && addr < 0x6080) {
            int id = (addr - 0x6000) >> 3;
            int type = addr & 0x7;
            switch (type) {
                case 0: {
                    int x = (spritesX[id] & 0xFF00) | val;
                    x &= 0x03FF;
                    if (x > 767) x |= 0xFC00;
                    spritesX[id] = (short) x;
                    setRegPage(addr + 4, val);
                    break;
                }
                case 1: {
                    int x = (spritesX[id] & 0x00FF) | (val << 8);
                    x &= 0x03FF;
                    if (x > 767) x |= 0xFC00;
                    spritesX[id] = (short) x;
                    setRegPage(addr, (x >> 8) & 0xFF);      // poids fort signe, et son reflet 4 octets plus loin
                    setRegPage(addr + 4, (x >> 8) & 0xFF);
                    return false;
                }
                case 2: {
                    int y = (spritesY[id] & 0xFF00) | val;
                    y &= 0x01FF;
                    if (y > 255) y |= 0xFE00;
                    spritesY[id] = (short) y;
                    setRegPage(addr + 4, val);
                    break;
                }
                case 3: {
                    int y = (spritesY[id] & 0x00FF) | (val << 8);
                    y &= 0x01FF;
                    if (y > 255) y |= 0xFE00;
                    spritesY[id] = (short) y;
                    setRegPage(addr, (y >> 8) & 0xFF);      // poids fort signe ; le reflet garde l'octet ecrit
                    setRegPage(addr + 4, val);
                    return false;
                }
                case 4:
                    spritesMagX[id] = decodeMagnification(val >> 2);
                    spritesMagY[id] = decodeMagnification(val);
                    return false;
                default:
                    return false;          // octets 5 a 7 : non memorises
            }
        } else if (addr >= 0x6400 && addr < 0x6440) {
            int colour = (addr & 0x3F) >> 1;
            if ((addr % 2) == 1) {
                colG[colour] = (val & 0x0F) / 16.0;
                setRegPage(addr, val & 0x0F);
            } else {
                colR[colour] = ((val & 0xF0) >> 4) / 16.0;
                colB[colour] = (val & 0x0F) / 16.0;
                setRegPage(addr, val);
            }
            colSet[colour] = true;
            setPalette();
            return false;
        } else if (addr >= 0x6800 && addr < 0x6806) {
            Crtc c = cpc.crtc;
            switch (addr) {
                case 0x6800 -> c.interrupt_sl = val;
                case 0x6801 -> c.split_sl = val;
                case 0x6802 -> { c.split_addr &= 0x00FF; c.split_addr |= val << 8; }
                case 0x6803 -> { c.split_addr &= 0x3F00; c.split_addr |= val; }
                case 0x6804 -> {
                    hscroll = val & 0xf;
                    vscroll = (val >> 4) & 0x7;
                    extend_border = (val >> 7) != 0;
                    c.updateSkew();
                }
                case 0x6805 -> interrupt_vector = val & 0xF9;
                default -> { }
            }
        } else if (addr >= 0x6808 && addr < 0x6810) {
            // entrees analogiques : non gerees (comme Caprice32)
        } else if (addr >= 0x6C00 && addr < 0x6C0B) {
            int c = (addr & 0xc) >> 2;
            Dma ch = dma[c];
            switch (addr & 0x3) {
                case 0 -> { ch.sourceAddress &= 0xFF00; ch.sourceAddress |= val & 0xFE; }
                case 1 -> { ch.sourceAddress &= 0x00FF; ch.sourceAddress |= val << 8; }
                case 2 -> ch.prescaler = val;
                default -> { }
            }
        } else if (addr == 0x6C0F) {
            int dcsr = regPage(0x6C0F);
            for (int c = 0; c < NB_DMA_CHANNELS; c++) {
                dma[c].enabled = (val & (0x1 << c)) != 0;
                if (dma[c].enabled) dcsr |= 0x1 << c;
                else { dcsr &= ~(0x1 << c); dma[c].reset(); }
                if ((val & (0x40 >> c)) != 0) {
                    dma[c].intPending = false;
                    dcsr &= ~(0x40 >> c);
                }
            }
            updateDcsr(dcsr);
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ sprites (au fil du balayage)
    /**
     * Dessine les points des sprites qui tombent dans [x0, x1) de la ligne de l'ecran en cours (ligne L de
     * l'ASIC, comptee depuis le debut de la zone affichee), avec l'etat des registres a cet instant : un jeu
     * qui deplace ou redessine un sprite pendant le balayage (multiplexage, y compris plusieurs fois sur une
     * meme ligne) s'affiche comme sur la vraie machine. Le sprite 0 passe devant les autres.
     * origin : abscisse ou X = 0 (premier caractere affiche, avant le bord etendu qui cache le premier
     * caractere). Les sprites ne sortent pas de la largeur affichee (R1 caracteres).
     */
    void spriteSpan(int[] screen, int base, int x0, int x1, int L, int origin, int r1, int lineLimit) {
        if (L < 0 || L >= lineLimit || base < 0 || base + Crtc.SCR_W > screen.length) return;
        int clipL = Math.max(Math.max(x0, origin + (extend_border ? 16 : 0)), 0);
        int clipR = Math.min(Math.min(x1, origin + r1 * 16), Crtc.SCR_W);
        if (clipL >= clipR) return;
        int[] pal = cpc.gaPalette;
        for (int i = 15; i >= 0; i--) {                       // 15 d'abord : le sprite 0 finit devant
            int mx = spritesMagX[i], my = spritesMagY[i];
            if (mx == 0 || my == 0) continue;
            int sy = spritesY[i];
            if (L < sy || L >= sy + 16 * my) continue;
            int sx = origin + spritesX[i];
            int a = Math.max(clipL, sx), b = Math.min(clipR, sx + 16 * mx);
            if (a >= b) continue;
            int[][] spr = sprites[i];
            int row = (L - sy) / my;
            for (int x = a; x < b; x++) {
                int p = spr[(x - sx) / mx][row];
                if (p != 0) screen[base + x] = pal[p];
            }
        }
    }
}
