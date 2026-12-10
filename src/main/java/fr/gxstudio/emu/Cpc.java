/*
 * GX Studio - emulateur CPC integre : la machine (memoire, Gate Array, PPI, ports d'entree-sortie).
 * Portage Java des parties correspondantes de src/cap32.cpp de Caprice32
 * ((c) 1997-2004 Ulrich Doewich, GPL v2) : ga_init_banking, ga_memory_manager, z80_IN_handler,
 * z80_OUT_handler, emulator_init, emulator_reset.
 */
package fr.gxstudio.emu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Un CPC 6128, 6128+ ou GX4000 complet. Un objet par machine ; pas de variables globales. */
public final class Cpc implements Z80.Bus {

    public enum Model { CPC464, CPC664, CPC6128, CPC6128PLUS }

    // ------------------------------------------------------------------ configuration
    final Model model;
    final boolean plus;
    final int ramSize;                 // en Ko
    int jumpers = 30;                  // Amstrad, 50 Hz
    boolean printer = false;

    // ------------------------------------------------------------------ memoire : un seul tableau
    // [RAM ramSize Ko][ROM basse 16K][ROM haute 16K][16 ROM d'extension][page des registres ASIC][32 pages de cartouche]
    final byte[] mem;
    final int ROMLO, ROMHI, EXPROM, REGPAGE, CART;
    final boolean[] expRomPresent = new boolean[256];
    final boolean[] cartPagePresent = new boolean[32];
    final int[][] membankConfig = new int[8][4];
    final int[] bankRead = new int[4], bankWrite = new int[4];
    int pbROMlo, pbROMhi, pbExpansionROM;
    static final int NO_WRITE = -1;

    // ------------------------------------------------------------------ Gate Array
    int gaHsCount, gaROMconfig, gaLowerROMbank, gaRAMbank, gaRAMconfig, gaUpperROM;
    boolean gaRegisterPageOn;
    int gaRequestedScrMode, gaScrMode, gaPen, gaSlCount, gaIntDelay;
    final int[] gaInkValues = new int[17];
    /** couleurs ARGB des encres 0-15, du bord (16), de la synchro (17) et des sprites (16-31 sur CPC+) */
    final int[] gaPalette = new int[34];
    final int[] colours = new int[32];

    // ------------------------------------------------------------------ PPI, clavier, imprimante
    int ppiControl, ppiPortA, ppiPortB, ppiPortC;
    int keyboardLine;
    final int[] keyboardMatrix = new int[16];
    int tapeMotor, bTapeLevel, printerPort = 0xff;

    // ------------------------------------------------------------------ composants
    public final Z80 z80;
    final Crtc crtc;
    final Psg psg;
    final Asic asic;
    final Fdc fdc;

    public Cpc(Model model, int ramSize) {
        this.model = model;
        this.plus = model == Model.CPC6128PLUS;
        this.ramSize = model == Model.CPC464 || model == Model.CPC664 ? 64 : ramSize;
        int ram = this.ramSize * 1024;
        ROMLO = ram; ROMHI = ROMLO + 16384; EXPROM = ROMHI + 16384;
        REGPAGE = EXPROM + 16 * 16384; CART = REGPAGE + 16384;
        mem = new byte[CART + 32 * 16384];
        pbROMlo = ROMLO; pbROMhi = pbExpansionROM = ROMHI;
        z80 = new Z80(this);
        crtc = new Crtc(this);
        psg = new Psg(this);
        asic = new Asic(this);
        fdc = new Fdc(this);
        setPalette();
        gaInitBanking();
    }

    // ------------------------------------------------------------------ ROM
    /** ROM systeme (OS + BASIC, 32 Ko) d'un CPC 464/664/6128. */
    public void loadSystemRom(byte[] rom) {
        System.arraycopy(rom, 0, mem, ROMLO, 32768);
        pbROMlo = ROMLO;
    }
    /** ROM d'extension (AMSDOS en 7...) ; en-tete AMSDOS de 128 octets retire comme Caprice32. */
    public void loadExpansionRom(int slot, byte[] data) {
        int off = 0;
        int checksum = 0;
        for (int n = 0; n < 0x43 && n < data.length; n++) checksum += data[n] & 0xFF;
        if (data.length > 0x44 && (checksum & 0xFFFF) == (((data[0x43] & 0xFF) << 8) + (data[0x44] & 0xFF))) off = 128;
        Arrays.fill(mem, EXPROM + slot * 16384, EXPROM + (slot + 1) * 16384, (byte) 0);
        System.arraycopy(data, off, mem, EXPROM + slot * 16384, Math.min(16384, data.length - off));
        expRomPresent[slot] = true;
    }
    /**
     * Cartouche .cpr (CPC+ / GX4000), comme cpr_load de Caprice32 : morceaux RIFF "cbNN" de
     * 16 Ko au plus, ranges dans l'ordre ; le reste des 32 pages est mis a zero.
     */
    public void loadCartridge(byte[] f) throws IOException {
        if (f.length < 12 || f[0] != 'R' || f[1] != 'I' || f[2] != 'F' || f[3] != 'F')
            throw new IOException("ce fichier n'est pas une cartouche .cpr (RIFF)");
        if (f[8] != 'A' || f[9] != 'M' || f[10] != 'S' || f[11] != '!')
            throw new IOException("ce fichier RIFF n'est pas une cartouche CPC (AMS!)");
        Arrays.fill(mem, CART, CART + 32 * 16384, (byte) 0);
        long totalSize = le32(f, 4);
        long offset = 12;
        int pos = 12;
        int cartOffset = 0;
        while (offset < totalSize) {
            if (pos + 8 > f.length) throw new IOException("cartouche tronquee (en-tete de morceau)");
            long chunkSize = le32(f, pos + 4);
            pos += 8;
            offset += 8;
            int kept = (int) Math.min(chunkSize, 16384);
            if (kept % 2 != 0) kept++;
            if (kept > 0) {
                if (pos + kept > f.length) throw new IOException("cartouche tronquee (donnees)");
                if (cartOffset >= 32 * 16384) throw new IOException("cartouche de plus de 512 Ko");
                System.arraycopy(f, pos, mem, CART + cartOffset, Math.min(kept, 16384));
                pos += kept;
                if (kept >= 16384 && kept < chunkSize) pos += (int) (chunkSize - kept);
                cartOffset += 16384;
                offset += chunkSize;
            }
        }
        pbROMlo = CART;
    }
    private static long le32(byte[] b, int o) {
        return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8) | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
    }

    public static byte[] read(Path p) throws IOException { return Files.readAllBytes(p); }

    // ------------------------------------------------------------------ palette
    static final double[][] COLOURS_RGB = {
        {0.5, 0.5, 0.5}, {0.5, 0.5, 0.5}, {0.0, 1.0, 0.5}, {1.0, 1.0, 0.5},
        {0.0, 0.0, 0.5}, {1.0, 0.0, 0.5}, {0.0, 0.5, 0.5}, {1.0, 0.5, 0.5},
        {1.0, 0.0, 0.5}, {1.0, 1.0, 0.5}, {1.0, 1.0, 0.0}, {1.0, 1.0, 1.0},
        {1.0, 0.0, 0.0}, {1.0, 0.0, 1.0}, {1.0, 0.5, 0.0}, {1.0, 0.5, 1.0},
        {0.0, 0.0, 0.5}, {0.0, 1.0, 0.5}, {0.0, 1.0, 0.0}, {0.0, 1.0, 1.0},
        {0.0, 0.0, 0.0}, {0.0, 0.0, 1.0}, {0.0, 0.5, 0.0}, {0.0, 0.5, 1.0},
        {0.5, 0.0, 0.5}, {0.5, 1.0, 0.5}, {0.5, 1.0, 0.0}, {0.5, 1.0, 1.0},
        {0.5, 0.0, 0.0}, {0.5, 0.0, 1.0}, {0.5, 0.5, 0.0}, {0.5, 0.5, 1.0}};
    int scrIntensity = 10;
    static int rgb(int r, int g, int b) { return 0xFF000000 | (r << 16) | (g << 8) | b; }
    void setPalette() {
        for (int n = 0; n < 32; n++) {
            int r = Math.min(255, (int) (COLOURS_RGB[n][0] * (scrIntensity / 10.0) * 255));
            int g = Math.min(255, (int) (COLOURS_RGB[n][1] * (scrIntensity / 10.0) * 255));
            int b = Math.min(255, (int) (COLOURS_RGB[n][2] * (scrIntensity / 10.0) * 255));
            colours[n] = rgb(r, g, b);
        }
        for (int n = 0; n < 17; n++) gaPalette[n] = colours[gaInkValues[n]];
    }

    // ------------------------------------------------------------------ banques (ga_init_banking / ga_memory_manager)
    void gaInitBanking() {
        int romb0 = 0, romb1 = 16384, romb2 = 2 * 16384, romb3 = 3 * 16384;
        int bank = (gaRAMbank + 1) * 65536;
        int romb4 = bank, romb5 = bank + 16384, romb6 = bank + 2 * 16384, romb7 = bank + 3 * 16384;
        int[][] c = membankConfig;
        c[0] = new int[]{romb0, romb1, romb2, romb3};
        c[1] = new int[]{romb0, romb1, romb2, romb7};
        c[2] = new int[]{romb4, romb5, romb6, romb7};
        c[3] = new int[]{romb0, romb3, romb2, romb7};
        c[4] = new int[]{romb0, romb4, romb2, romb3};
        c[5] = new int[]{romb0, romb5, romb2, romb3};
        c[6] = new int[]{romb0, romb6, romb2, romb3};
        c[7] = new int[]{romb0, romb7, romb2, romb3};
    }

    void gaMemoryManager() {
        int memBank;
        if (ramSize == 64) {
            memBank = 0;
            gaRAMconfig = 0;
        } else {
            memBank = (gaRAMconfig >> 3) & 7;
            if (((memBank + 2) * 64) > ramSize) memBank = 0;
        }
        if (memBank != gaRAMbank) {
            gaRAMbank = memBank;
            gaInitBanking();
        }
        for (int n = 0; n < 4; n++) {
            bankRead[n] = membankConfig[gaRAMconfig & 7][n];
            bankWrite[n] = membankConfig[gaRAMconfig & 7][n];
        }
        if ((gaROMconfig & 0x04) == 0) bankRead[gaLowerROMbank] = pbROMlo;
        if (plus && gaRegisterPageOn) {
            bankRead[1] = REGPAGE;
            bankWrite[1] = REGPAGE;
        }
        if ((gaROMconfig & 0x08) == 0) bankRead[3] = pbExpansionROM;
    }

    // ------------------------------------------------------------------ Z80.Bus : memoire
    @Override public int read(int addr) {
        if (watchRead != null && watchRead[addr]) watchHit(addr, false);
        if (gaRegisterPageOn && (addr & 0xC000) == 0x4000 && asicHole(addr)) return peek(z80.PC - 1);   // bus flottant
        int base = bankRead[addr >> 14];
        if (plus && base >= CART) {
            int r = pgxRead(base, addr & 0x3fff);
            if (r >= 0) return r;
        }
        return mem[base + (addr & 0x3fff)] & 0xFF;
    }

    // ------------------------------------------------------------------ sauvegarde PicoGX (firmware 1.0.5+)
    // Sequence de lectures consecutives dans la page 0 de la cartouche : &133C, &25C4, puis &0005 (lire),
    // &0006 (ecrire) ou &0007 (fin). En ecriture, chaque lecture de la page 0 ajoute l'octet bas de son
    // adresse a la sauvegarde ; en lecture, la page 0 rend la sauvegarde (16 Ko). Fichier : <cartouche>.sav
    public final byte[] pgxSave = new byte[16384];
    public java.io.File pgxFile;
    /** prevenu a chaque sauvegarde ecrite (message dans la console du studio) */
    public java.util.function.Consumer<java.io.File> pgxListener;
    int pgxSeq, pgxMode, pgxPtr;
    public int pgxWrites;

    public void pgxLoad(java.io.File f) {
        pgxFile = f;
        java.util.Arrays.fill(pgxSave, (byte) 0);
        try {
            if (f != null && f.exists()) {
                byte[] d = java.nio.file.Files.readAllBytes(f.toPath());
                System.arraycopy(d, 0, pgxSave, 0, Math.min(d.length, pgxSave.length));
            }
        } catch (IOException e) { /* sauvegarde illisible : vide */ }
    }

    private int pgxRead(int base, int off) {
        if (base != CART) { pgxSeq = 0; return -1; }      // une autre page casse la sequence
        if (pgxSeq == 2 && off >= 5 && off <= 7) {
            pgxSeq = 0;
            if (off == 5) pgxMode = 5;
            else if (off == 6) { pgxMode = 6; pgxPtr = 0; }
            else {
                if (pgxMode == 6) {
                    pgxWrites++;
                    if (pgxFile != null) {
                        try {
                            java.io.File d = pgxFile.getAbsoluteFile().getParentFile();
                            if (d != null) d.mkdirs();
                            java.nio.file.Files.write(pgxFile.toPath(), pgxSave);
                            if (pgxListener != null) pgxListener.accept(pgxFile);
                        } catch (IOException e) { /* disque plein ou protege : la sauvegarde reste en memoire */ }
                    }
                }
                pgxMode = 0;
            }
            return mem[base + off] & 0xFF;
        }
        pgxSeq = off == 0x133C ? 1 : (pgxSeq == 1 && off == 0x25C4) ? 2 : 0;
        if (pgxMode == 6) {
            if (pgxPtr < pgxSave.length) pgxSave[pgxPtr++] = (byte) off;
            return mem[base + off] & 0xFF;
        }
        if (pgxMode == 5) return pgxSave[off] & 0xFF;
        return -1;
    }
    /** adresses de la page de l'ASIC sans registre : la lecture rend l'octet present sur le bus (Caprice32 2026-10) */
    private static boolean asicHole(int a) {
        return (a >= 0x5000 && a < 0x6000) || (a >= 0x6080 && a < 0x6400) || (a >= 0x6440 && a < 0x6808)
                || (a >= 0x6810 && a < 0x6C00) || a >= 0x6C10;
    }
    @Override public void write(int addr, int val) {
        if (watchWrite != null && watchWrite[addr]) watchHit(addr, true);
        if (gaRegisterPageOn) {
            if (!asic.registerPageWrite(addr, val)) return;
        }
        mem[bankWrite[addr >> 14] + (addr & 0x3fff)] = (byte) val;
    }
    /** lecture sans effet (debogueur) */
    public int peek(int addr) { return mem[bankRead[(addr & 0xFFFF) >> 14] + (addr & 0x3fff)] & 0xFF; }
    /** ecriture directe en RAM visible (debogueur, chargement) */
    public void poke(int addr, int val) { mem[bankWrite[(addr & 0xFFFF) >> 14] + (addr & 0x3fff)] = (byte) val; }

    // points d'observation (debogueur)
    boolean[] watchRead, watchWrite;
    boolean watchpointReached;
    int watchAddr; boolean watchIsWrite;
    private void watchHit(int addr, boolean w) { watchpointReached = true; watchAddr = addr; watchIsWrite = w; }

    @Override public void waitStates(int cycles) {
        crtc.cycle(cycles >> 2);
        psg.cycles(cycles);
        fdc.cycles(cycles);
        cycleCount += cycles;
    }
    long cycleCount;

    @Override public int interruptVector() { return asic.getInterruptVector(); }
    @Override public void interruptAccepted() { gaSlCount &= 0x1f; }

    // ------------------------------------------------------------------ Z80.Bus : IN (z80_IN_handler)
    @Override public int in(int port) {
        int hi = port >> 8, lo = port & 0xFF;
        // sans circuit : &FF sur CPC (resistances de rappel), le dernier octet lu sur CPC+ (bus flottant)
        int ret = plus ? peek(z80.PC - 1) : 0xff;
        if ((hi & 0x40) == 0) {                                  // CRTC
            if ((hi & 3) == 3) {
                if (crtc.reg_select > 11 && crtc.reg_select < 18) ret = crtc.registers[crtc.reg_select];
                else ret = 0;
            }
        } else if ((hi & 0x08) == 0) {                           // PPI
            switch (hi & 3) {
                case 0:
                    if ((ppiControl & 0x10) != 0) {
                        if ((psg.control & 0xc0) == 0x40) {
                            if (psg.regSelect < 16) {
                                if (psg.regSelect == 14) {
                                    if ((psg.reg[7] & 0x40) == 0) ret = keyboardMatrix[keyboardLine & 0x0f];
                                    else ret = psg.reg[14] & keyboardMatrix[keyboardLine & 0x0f];
                                } else if (psg.regSelect == 15) {
                                    if ((psg.reg[7] & 0x80) != 0) ret = psg.reg[15];
                                } else {
                                    ret = psg.reg[psg.regSelect];
                                }
                            }
                        }
                    } else {
                        ret = ppiPortA;
                    }
                    break;
                case 1:
                    if (model.ordinal() > 2 || (ppiControl & 2) != 0) {
                        ret = bTapeLevel | (printer ? 0 : 0x40) | (jumpers & 0x7f) | (crtc.flag_invsync != 0 ? 1 : 0);
                    } else {
                        ret = ppiPortB;
                    }
                    break;
                case 2: {
                    int direction = ppiControl & 9;
                    ret = ppiPortC;
                    if (direction != 0) {
                        if ((direction & 8) != 0) {
                            ret &= 0x0f;
                            int val = ppiPortC & 0xc0;
                            if (val == 0xc0) val = 0x80;
                            ret |= val | 0x20;
                            if (tapeMotor != 0) ret |= 0x10;
                        }
                        if ((direction & 1) == 0) ret |= 0x0f;
                    }
                    break;
                }
                default:
                    break;
            }
        } else if ((hi & 0x04) == 0) {                           // peripheriques externes
            if (hi == 0xfb && (lo & 0x80) == 0) {
                if ((lo & 0x01) == 0) ret = fdc.readStatus();
                else ret = fdc.readData();
            }
        }
        // le Gate Array ne regarde ni /RD ni /WR : un IN sur son port ecrit l'octet du bus (Caprice32 2026-10)
        if ((hi & 0xc0) == 0x40) gateArrayWrite(ret & 0xFF);
        return ret & 0xFF;
    }

    // ------------------------------------------------------------------ Z80.Bus : OUT (z80_OUT_handler)
    @Override public void out(int port, int val) {
        int hi = port >> 8, lo = port & 0xFF;
        if ((hi & 0xc0) == 0x40) gateArrayWrite(val);           // Gate Array
        if ((hi & 0x80) == 0 && (val & 0xc0) == 0xc0) {          // configuration memoire
            gaRAMconfig = val;
            gaMemoryManager();
        }
        if ((hi & 0x40) == 0) {                                  // CRTC
            int crtcPort = hi & 3;
            if (crtcPort == 0) {
                if (model.ordinal() > 2) asic.pokeLockSequence(val);
                crtc.reg_select = val;
            } else if (crtcPort == 1) {
                if (crtc.reg_select < 16) crtcWrite(crtc.reg_select, val);
            }
        }
        if ((hi & 0x20) == 0) {                                  // selection de ROM
            if (model.ordinal() <= 2) {
                gaUpperROM = val;
                pbExpansionROM = expRomPresent[val] ? EXPROM + val * 16384 : pbROMhi;
                if (val >= 16) pbExpansionROM = pbROMhi;
            } else {
                int page = 1;
                if (val == 7) page = 3;
                else if (val >= 128) page = val & 31;
                gaUpperROM = page;
                pbExpansionROM = CART + page * 16384;
            }
            if ((gaROMconfig & 0x08) == 0) bankRead[3] = pbExpansionROM;
        }
        if ((hi & 0x10) == 0) {                                  // imprimante
            printerPort = val ^ 0x80;
        }
        if ((hi & 0x08) == 0) {                                  // PPI
            switch (hi & 3) {
                case 0:
                    ppiPortA = val;
                    if ((ppiControl & 0x10) == 0) psgWrite(val);
                    break;
                case 1:
                    ppiPortB = val;
                    break;
                case 2:
                    ppiPortC = val;
                    if ((ppiControl & 1) == 0) keyboardLine = val;
                    if ((ppiControl & 8) == 0) {
                        tapeMotor = val & 0x10;
                        psg.control = val;
                        psgWrite(ppiPortA);
                    }
                    break;
                case 3:
                    if ((val & 0x80) != 0) {
                        ppiControl = val;
                        ppiPortA = 0; ppiPortB = 0; ppiPortC = 0;
                    } else {
                        int bit = (val >> 1) & 7;
                        if ((val & 1) != 0) ppiPortC |= 1 << bit;
                        else ppiPortC &= ~(1 << bit);
                        if ((ppiControl & 1) == 0) keyboardLine = ppiPortC;
                        if ((ppiControl & 8) == 0) {
                            tapeMotor = ppiPortC & 0x10;
                            psg.control = ppiPortC;
                            psgWrite(ppiPortA);
                        }
                    }
                    break;
                default:
                    break;
            }
        }
        if (hi == 0xfa && (lo & 0x80) == 0) {                    // moteur des lecteurs
            fdc.motor(val & 0x01);
        } else if (hi == 0xfb && (lo & 0x80) == 0) {             // FDC : donnee
            fdc.writeData(val);
        }
    }

    /** ecriture dans le Gate Array (OUT, et aussi IN : voir in()) */
    private void gateArrayWrite(int val) {
        switch (val >> 6) {
            case 0:
                gaPen = (val & 0x10) != 0 ? 0x10 : val & 0x0f;
                break;
            case 1: {
                int colour = val & 0x1f;
                gaInkValues[gaPen] = colour;
                gaPalette[gaPen] = colours[colour];
                asic.gaInkWritten(gaPen);
                if (plus) {                                      // GA -> ASIC (Caprice32 2026-10)
                    mem[REGPAGE + 0x2400 + gaPen * 2] = (byte) ((asicNibble(COLOURS_RGB[colour][0]) << 4) | asicNibble(COLOURS_RGB[colour][2]));
                    mem[REGPAGE + 0x2400 + gaPen * 2 + 1] = (byte) asicNibble(COLOURS_RGB[colour][1]);
                }
                if (gaPen < 2) {
                    int c0 = colours[gaInkValues[0]], c1 = colours[gaInkValues[1]];
                    gaPalette[33] = rgb((((c0 >> 16) & 255) + ((c1 >> 16) & 255)) >> 1,
                            (((c0 >> 8) & 255) + ((c1 >> 8) & 255)) >> 1, ((c0 & 255) + (c1 & 255)) >> 1);
                }
                break;
            }
            case 2:
                if (!asic.locked && (val & 0x20) != 0) {
                    int membank = (val >> 3) & 3;
                    if (membank == 3) { gaRegisterPageOn = true; membank = 0; }
                    else gaRegisterPageOn = false;
                    int page = val & 0x7;
                    gaLowerROMbank = membank;
                    pbROMlo = CART + page * 16384;
                    gaMemoryManager();
                } else {
                    gaROMconfig = val;
                    gaRequestedScrMode = val & 0x03;
                    gaMemoryManager();
                    if ((val & 0x10) != 0) {
                        z80.int_pending = 0;
                        gaSlCount = 0;
                    }
                }
                break;
            default:
                break;
        }
    }

    private static int asicNibble(double c) { return c == 0.0 ? 0x0 : c == 1.0 ? 0xF : 0x6; }

    private void psgWrite(int psgData) {
        int control = psg.control & 0xc0;
        if (control == 0xc0) psg.regSelect = psgData & 0xFF;
        else if (control == 0x80) { if (psg.regSelect < 16) psg.setRegister(psg.regSelect, psgData & 0xFF); }
    }

    private void crtcWrite(int reg, int val) {
        Crtc c = crtc;
        switch (reg) {
            case 0: c.registers[0] = val; break;
            case 1: c.registers[1] = val; c.updateSkew(); break;
            case 2: c.registers[2] = val; break;
            case 3: c.registers[3] = val; c.hsw = val & 0x0f; c.vsw = val >> 4; break;
            case 4:
                c.registers[4] = val & 0x7f;
                if (c.charInstMR == Crtc.CHAR2) {
                    if (c.line_count == c.registers[4]) {
                        if (c.raster_count == c.registers[9]) c.flag_startvta = 1;
                    }
                }
                break;
            case 5: c.registers[5] = val & 0x1f; break;
            case 6:
                c.registers[6] = val & 0x7f;
                if (c.line_count == c.registers[6]) c.NewDISPTIMG = 0;
                break;
            case 7: {
                c.registers[7] = val & 0x7f;
                int temp = 0;
                if (c.line_count == c.registers[7]) {
                    temp++;
                    if (c.r7match != temp) {
                        c.r7match = temp;
                        if (c.char_count >= 2) {
                            c.flag_resvsync = 0;
                            if (c.flag_invsync == 0) {
                                c.vsw_count = 0;
                                c.flag_invsync = 1;
                                c.monVSYNC = 26;
                                gaHsCount = 2;
                            }
                        }
                    }
                } else {
                    c.r7match = 0;
                }
                break;
            }
            case 8: c.registers[8] = val; c.updateSkew(); break;
            case 9: {
                c.registers[9] = val & 0x1f;
                int temp = 0;
                if (c.raster_count == c.registers[9]) {
                    temp = 1;
                    c.flag_resscan = 1;
                }
                if (c.r9match != temp) {
                    c.r9match = temp;
                    if (temp != 0) c.charInstMR = Crtc.CHAR1;
                }
                if (c.raster_count == c.registers[9]) {
                    if (c.char_count == c.registers[1]) c.next_addr = c.addr + c.char_count;
                    if (c.char_count == c.registers[0]) c.flag_reschar = 1;
                    if (c.flag_startvta == 0) c.flag_resscan = 1;
                } else {
                    if (c.flag_invta == 0) c.flag_resscan = 0;
                }
                break;
            }
            case 10: c.registers[10] = val & 0x7f; break;
            case 11: c.registers[11] = val & 0x1f; break;
            case 12:
                c.registers[12] = val & 0x3f;
                c.requested_addr = c.registers[13] + (c.registers[12] << 8);
                break;
            case 13:
                c.registers[13] = val;
                c.requested_addr = c.registers[13] + (c.registers[12] << 8);
                break;
            case 14: c.registers[14] = val & 0x3f; break;
            case 15: c.registers[15] = val; break;
            default: break;
        }
    }

    // ------------------------------------------------------------------ reset (emulator_reset)
    public void reset() {
        if (plus) {
            pbROMlo = CART;
            pbROMhi = pbExpansionROM = CART + 16384;     // page 1 en ROM haute au demarrage (Caprice32 2026-10)
            bTapeLevel = 0x80;                           // pas de cassette : bit 7 du port B a 1
        }
        asic.reset();
        setPalette();
        z80.reset();
        Arrays.fill(keyboardMatrix, 0xff);
        tapeMotor = 0;
        printerPort = 0xff;
        crtc.vduScrln = 0; crtc.vduScanline = 0; crtc.vduFlagDrawing = 1; crtc.vduFrameCompleted = 0;
        crtc.reset();
        gaHsCount = 0; gaROMconfig = 0; gaLowerROMbank = 0; gaRAMbank = 0; gaRAMconfig = 0; gaUpperROM = 0;
        gaRegisterPageOn = false; gaPen = 0; gaSlCount = 0; gaIntDelay = 0;
        Arrays.fill(gaInkValues, 0);
        Arrays.fill(gaPalette, 0);
        gaScrMode = gaRequestedScrMode = 1;
        crtc.ModeMap = Crtc.MODE_MAPS[0];
        gaInitBanking();
        ppiPortA = ppiPortB = ppiPortC = 0;
        ppiControl = 0x9b;                               // tous les ports en entree au demarrage (Caprice32 2026-10)
        psg.control = 0;
        psg.reset();
        fdc.reset();
        Arrays.fill(mem, 0, ramSize * 1024, (byte) 0);
        for (int n = 0; n < 4; n++) {
            bankRead[n] = membankConfig[0][n];
            bankWrite[n] = membankConfig[0][n];
        }
        bankRead[0] = pbROMlo;
        bankRead[3] = pbROMhi;
        cycleCount = 0;
    }

    // ------------------------------------------------------------------ execution
    /** Execute jusqu'a la fin de l'image en cours (EC_FRAME_COMPLETE). */
    public void runFrame() {
        crtc.vduFrameCompleted = 0;
        while (crtc.vduFrameCompleted == 0) z80.step();
        frameDone();
    }
    /** apres une image : position de rendu recalculee comme le fait la boucle principale de Caprice32 */
    void frameDone() {
        int offset = crtc.scrPos - crtc.scrBase;
        crtc.scrBase = crtc.vduScrln > 0 ? crtc.vduScrln * Crtc.SCR_W : 0;
        crtc.scrPos = crtc.scrBase + offset;
    }

    // ------------------------------------------------------------------ acces publics
    /** image : SCR_W x SCR_H points ARGB, une ligne par ligne du moniteur */
    public int[] screen() { return crtc.screen; }
    public static int screenWidth() { return Crtc.SCR_W; }
    public static int screenHeight() { return Crtc.SCR_H; }
    /** touche du clavier CPC (ligne*16 + bit, codes de Caprice32) */
    public void key(int line, int bit, boolean down) {
        if (down) keyboardMatrix[line] &= ~(1 << bit);
        else keyboardMatrix[line] |= 1 << bit;
    }
}
