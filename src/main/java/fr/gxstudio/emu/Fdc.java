/*
 * GX Studio - emulateur CPC integre : controleur de disquettes uPD765A.
 * Portage Java de src/fdc.cpp de Caprice32 ((c) 1997-2003 Ulrich Doewich, GPL v2).
 * Les commandes s'executent instantanement ; le transfert de donnees se fait octet par octet
 * au rythme des lectures du Z80, avec le delai de debordement (overrun) de Caprice32.
 */
package fr.gxstudio.emu;

final class Fdc {
    static final int CMD_PHASE = 0, EXEC_PHASE = 1, RESULT_PHASE = 2;
    static final int FDC_TO_CPU = 0, CPU_TO_FDC = 1;
    static final int SKIP_flag = 1, SEEKDRVA_flag = 2, SEEKDRVB_flag = 4, RNDDE_flag = 8, OVERRUN_flag = 16,
            SCAN_flag = 32, SCANFAILED_flag = 64, STATUSDRVA_flag = 128, STATUSDRVB_flag = 256;
    static final int CMD_CODE = 0, CMD_UNIT = 1, CMD_C = 2, CMD_H = 3, CMD_R = 4, CMD_N = 5, CMD_EOT = 6, CMD_GPL = 7,
            CMD_DTL = 8, CMD_STP = 8;
    static final int RES_ST0 = 0, RES_ST1 = 1, RES_ST2 = 2, RES_C = 3, RES_H = 4, RES_R = 5, RES_N = 6;
    static final int OVERRUN_TIMEOUT = 128 * 4, INITIAL_TIMEOUT = OVERRUN_TIMEOUT * 80;
    static final int MAX_TRACKSIZE = 6144 - 154;

    private final Cpc cpc;
    final Disk driveA = new Disk(), driveB = new Disk();
    private Disk activeDrive = driveA;
    private Disk.Track activeTrack;
    private int readStatusDelay;

    int timeout, motor, led, flags, phase, byteCount, bufferCount, cmdLength, resLength, cmdDirection;
    private int cmdHandler;
    private byte[] buffer; private int bufferPtr, bufferEnd;
    final int[] command = new int[12];
    final int[] result = new int[8];
    private final byte[] gpBuffer = new byte[128 * 1024];

    // code, longueur commande, longueur resultat, sens, traitement
    private static final int[][] CMD_TABLE = {
        {0x03, 3, 0, FDC_TO_CPU, 0}, {0x04, 2, 1, FDC_TO_CPU, 1}, {0x07, 2, 0, FDC_TO_CPU, 2}, {0x08, 1, 2, FDC_TO_CPU, 3},
        {0x0f, 3, 0, FDC_TO_CPU, 4}, {0x42, 9, 7, FDC_TO_CPU, 5}, {0x45, 9, 7, CPU_TO_FDC, 6}, {0x46, 9, 7, FDC_TO_CPU, 7},
        {0x49, 9, 7, CPU_TO_FDC, 6}, {0x4a, 2, 7, FDC_TO_CPU, 8}, {0x4c, 9, 7, FDC_TO_CPU, 7}, {0x4d, 6, 7, CPU_TO_FDC, 9},
        {0x51, 9, 7, CPU_TO_FDC, 10}, {0x59, 9, 7, CPU_TO_FDC, 10}, {0x5d, 9, 7, CPU_TO_FDC, 10}};

    Fdc(Cpc cpc) { this.cpc = cpc; }

    void reset() {
        timeout = motor = led = flags = byteCount = bufferCount = cmdLength = resLength = cmdDirection = cmdHandler = 0;
        java.util.Arrays.fill(command, 0); java.util.Arrays.fill(result, 0);
        buffer = null; bufferPtr = bufferEnd = 0;
        phase = CMD_PHASE;
        flags = STATUSDRVA_flag | STATUSDRVB_flag;
    }

    /** port &FA7E */
    void motor(int on) {
        motor = on;
        flags |= STATUSDRVA_flag | STATUSDRVB_flag;
    }

    /** partie FDC de z80_wait_states */
    void cycles(int c) {
        if (phase == EXEC_PHASE) {
            timeout -= c;
            if (timeout <= 0) {
                flags |= OVERRUN_flag;
                if (cmdDirection == FDC_TO_CPU) readData();
                else writeData(0xff);
            }
        }
    }

    // ------------------------------------------------------------------ macros
    private void loadResultWithStatus() {
        result[RES_ST0] |= 0x40;
        result[RES_ST1] |= 0x80;
        if (command[CMD_CODE] != 0x42) {
            if ((result[RES_ST1] & 0x7f) != 0 || (result[RES_ST2] & 0x7f) != 0) {
                result[RES_ST1] &= 0x7f;
                if ((result[RES_ST1] & 0x20) != 0 || (result[RES_ST2] & 0x20) != 0) {
                    result[RES_ST2] &= 0xbf;
                } else if ((result[RES_ST2] & 0x40) != 0) {
                    result[RES_ST0] &= 0x3f;
                    result[RES_ST1] &= 0x7f;
                }
            }
        }
    }
    private void loadResultWithChrn() {
        result[RES_C] = command[CMD_C];
        result[RES_H] = command[CMD_H];
        result[RES_R] = command[CMD_R];
        result[RES_N] = command[CMD_N];
    }
    private void checkUnit() { activeDrive = (command[CMD_UNIT] & 1) == 0 ? driveA : driveB; }
    private int initStatusRegs() {
        java.util.Arrays.fill(result, 0);
        int val = command[CMD_UNIT] & 7;
        if (activeDrive.tracks == 0 || motor == 0) val |= 0x48;
        result[RES_ST0] = val;
        return val & 8;
    }
    private Disk.Sector findSector() {
        Disk.Sector sector = null;
        int loopCount = 0;
        int idx = activeDrive.currentSector;
        do {
            if (idx < Disk.DSK_SECTORMAX && Disk.chrnEquals(activeTrack.sector[idx].CHRN, command, CMD_C)) {
                sector = activeTrack.sector[idx];
                if ((sector.flags[0] & 0x20) != 0 || (sector.flags[1] & 0x20) != 0) {
                    if (activeDrive.randomDEs != 0) flags |= RNDDE_flag;
                }
                result[RES_ST2] &= ~(0x02 | 0x10);
                break;
            }
            int cylinder = idx < Disk.DSK_SECTORMAX ? activeTrack.sector[idx].CHRN[0] & 0xFF : 0;
            if (cylinder == 0xff) result[RES_ST2] |= 0x02;
            else if (cylinder != command[CMD_C]) result[RES_ST2] |= 0x10;
            idx++;
            if (idx >= activeTrack.sectors) { idx = 0; loopCount++; }
        } while (loopCount < 2);
        if ((result[RES_ST2] & 0x02) != 0) result[RES_ST2] &= ~0x10;
        activeDrive.currentSector = idx;
        return sector;
    }
    private int sectorSizeFromCommand() {
        if (command[CMD_N] == 0) return Math.min(command[CMD_DTL], 0x80);
        return 128 << command[CMD_N];
    }

    private void cmdWrite() {
        Disk.Sector sector = findSector();
        if (sector != null) {
            sector.flags[0] = 0;
            sector.flags[1] = (byte) (command[CMD_CODE] == 0x45 ? 0 : 0x40);
            bufferCount = sectorSizeFromCommand();
            buffer = sector.data; bufferPtr = sector.dataOff;
            bufferEnd = activeTrack.size;
            timeout = INITIAL_TIMEOUT;
            readStatusDelay = 1;
        } else {
            result[RES_ST0] |= 0x40;
            result[RES_ST1] |= 0x04;
            loadResultWithChrn();
            phase = RESULT_PHASE;
        }
    }

    private void cmdRead() {
        while (true) {
            Disk.Sector sector = findSector();
            if (sector != null) {
                result[RES_ST1] = sector.flags[0] & 0x25;
                result[RES_ST2] = sector.flags[1] & 0x61;
                if (command[CMD_CODE] == 0x4c) result[RES_ST2] ^= 0x40;
                if ((flags & SKIP_flag) != 0 && (result[RES_ST2] &= 0x40) != 0) {
                    if (command[CMD_R] != command[CMD_EOT]) {
                        command[CMD_R] = (command[CMD_R] + 1) & 0xFF;
                        continue;
                    } else {
                        loadResultWithStatus();
                        loadResultWithChrn();
                        phase = RESULT_PHASE;
                    }
                } else {
                    if ((result[RES_ST2] &= 0x40) != 0) command[CMD_EOT] = command[CMD_R];
                    bufferCount = sectorSizeFromCommand();
                    buffer = sector.data; bufferPtr = sector.dataForRead();
                    bufferEnd = activeTrack.size;
                    timeout = INITIAL_TIMEOUT;
                    readStatusDelay = 1;
                }
            } else {
                result[RES_ST0] |= 0x40;
                result[RES_ST1] |= 0x04;
                loadResultWithChrn();
                phase = RESULT_PHASE;
            }
            return;
        }
    }

    private void cmdReadtrk() {
        Disk.Sector sector = activeTrack.sector[activeDrive.currentSector];
        if (!Disk.chrnEquals(sector.CHRN, command, CMD_C)) result[RES_ST1] |= 0x04;
        result[RES_ST2] &= 0xbf;
        result[RES_ST1] |= sector.flags[0] & 0x25;
        result[RES_ST2] |= sector.flags[1] & 0x61;
        bufferCount = sectorSizeFromCommand();
        buffer = sector.data; bufferPtr = sector.dataForRead();
        bufferEnd = activeTrack.size;
        timeout = INITIAL_TIMEOUT;
        readStatusDelay = 1;
    }

    private void cmdScan() {
        while (true) {
            Disk.Sector sector = findSector();
            if (sector != null) {
                result[RES_ST1] = sector.flags[0] & 0x25;
                result[RES_ST2] = sector.flags[1] & 0x61;
                if ((flags & SKIP_flag) != 0 && (result[RES_ST2] &= 0x40) != 0) {
                    if (command[CMD_R] != command[CMD_EOT]) {
                        command[CMD_R] = (command[CMD_R] + command[CMD_STP]) & 0xFF;
                        continue;
                    } else {
                        loadResultWithStatus();
                        loadResultWithChrn();
                        phase = RESULT_PHASE;
                    }
                } else {
                    if ((result[RES_ST2] &= 0x40) != 0) command[CMD_EOT] = command[CMD_R];
                    bufferCount = 128 << command[CMD_N];
                    buffer = sector.data; bufferPtr = sector.dataForRead();
                    bufferEnd = activeTrack.size;
                    flags &= ~SCANFAILED_flag;
                    result[RES_ST2] |= 0x08;
                    timeout = INITIAL_TIMEOUT;
                    readStatusDelay = 1;
                }
            } else {
                result[RES_ST0] |= 0x40;
                result[RES_ST1] |= 0x04;
                loadResultWithChrn();
                phase = RESULT_PHASE;
            }
            return;
        }
    }

    // ------------------------------------------------------------------ ports
    void writeData(int val) {
        val &= 0xFF;
        switch (phase) {
            case CMD_PHASE:
                if (byteCount != 0) {
                    command[byteCount++] = val;
                    if (byteCount == cmdLength) {
                        byteCount = 0;
                        phase = EXEC_PHASE;
                        runHandler();
                    }
                } else {
                    if ((val & 0x20) != 0) {
                        flags |= SKIP_flag;
                        val &= ~0x20;
                    } else {
                        flags &= ~SKIP_flag;
                    }
                    int idx;
                    for (idx = 0; idx < CMD_TABLE.length; idx++) if (CMD_TABLE[idx][0] == val) break;
                    if (idx != CMD_TABLE.length) {
                        cmdLength = CMD_TABLE[idx][1];
                        resLength = CMD_TABLE[idx][2];
                        cmdDirection = CMD_TABLE[idx][3];
                        cmdHandler = CMD_TABLE[idx][4];
                        command[byteCount++] = val;
                        if (byteCount == cmdLength) {
                            byteCount = 0;
                            phase = EXEC_PHASE;
                            runHandler();
                        }
                    } else {
                        result[0] = 0x80;
                        resLength = 1;
                        phase = RESULT_PHASE;
                    }
                }
                break;
            case EXEC_PHASE:
                if (cmdDirection == CPU_TO_FDC) {
                    timeout = OVERRUN_TIMEOUT;
                    if ((flags & SCAN_flag) != 0) {
                        if (val != 0xff) {
                            int b = bufferPtr < buffer.length ? buffer[bufferPtr] & 0xFF : 0;
                            switch (command[CMD_CODE] & 0x1f) {
                                case 0x51 & 0x1f:
                                    if (val != b) { result[RES_ST2] &= 0xf7; flags |= SCANFAILED_flag; }
                                    break;
                                case 0x59 & 0x1f:
                                    if (val != b) result[RES_ST2] &= 0xf7;
                                    if (val > b) flags |= SCANFAILED_flag;
                                    break;
                                case 0x5d & 0x1f:
                                    if (val != b) result[RES_ST2] &= 0xf7;
                                    if (val < b) flags |= SCANFAILED_flag;
                                    break;
                                default: break;
                            }
                        }
                        bufferPtr++;
                    } else {
                        if (bufferPtr < buffer.length) buffer[bufferPtr] = (byte) val;
                        bufferPtr++;
                    }
                    if (bufferPtr > bufferEnd) bufferPtr = 0;
                    if (--bufferCount == 0) {
                        if ((flags & SCAN_flag) != 0) {
                            if ((flags & SCANFAILED_flag) != 0 && command[CMD_R] != command[CMD_EOT]) {
                                command[CMD_R] = (command[CMD_R] + command[CMD_STP]) & 0xFF;
                                cmdScan();
                            } else {
                                if ((flags & SCANFAILED_flag) != 0) result[RES_ST2] |= 0x04;
                                loadResultWithChrn();
                                phase = RESULT_PHASE;
                            }
                        } else if (command[CMD_CODE] == 0x4d) {
                            int sectorSize = 128 << command[CMD_C];
                            if (((sectorSize + 62 + command[CMD_R]) * command[CMD_H]) > MAX_TRACKSIZE) {
                                activeTrack.sectors = 0;
                            } else {
                                int trackSize = sectorSize * command[CMD_H];
                                activeTrack.sectors = command[CMD_H];
                                activeTrack.data = new byte[trackSize];
                                activeTrack.size = trackSize;
                                int dp = 0, p = 0;
                                for (int s = 0; s < command[CMD_H]; s++) {
                                    Disk.Sector se = activeTrack.sector[s];
                                    System.arraycopy(gpBuffer, p, se.CHRN, 0, 4);
                                    se.flags[0] = 0; se.flags[1] = 0;
                                    se.data = activeTrack.data; se.dataOff = dp;
                                    se.setSizes(sectorSize, sectorSize);
                                    dp += sectorSize; p += 4;
                                }
                                java.util.Arrays.fill(activeTrack.data, (byte) command[CMD_N]);
                            }
                            int p = (command[CMD_H] - 1) * 4;
                            for (int i = 0; i < 4; i++) result[RES_C + i] = p >= 0 ? gpBuffer[p + i] & 0xFF : 0;
                            result[RES_N] = command[CMD_C];
                            activeDrive.altered = true;
                            phase = RESULT_PHASE;
                        } else if (command[CMD_R] != command[CMD_EOT]) {
                            command[CMD_R] = (command[CMD_R] + 1) & 0xFF;
                            cmdWrite();
                        } else {
                            activeDrive.altered = true;
                            result[RES_ST0] |= 0x40;
                            result[RES_ST1] |= 0x80;
                            loadResultWithChrn();
                            phase = RESULT_PHASE;
                        }
                    }
                }
                break;
            default:
                break;
        }
    }

    int readStatus() {
        int val = 0x80;
        if (phase == EXEC_PHASE) {
            if (readStatusDelay != 0) {
                val = 0x10;
                readStatusDelay--;
            } else {
                val |= 0x30;
            }
            if (cmdDirection == FDC_TO_CPU) val |= 0x40;
        } else if (phase == RESULT_PHASE) {
            val |= 0x50;
        } else {
            if (byteCount != 0) val |= 0x10;
        }
        return val;
    }

    int readData() {
        int val = 0xff;
        switch (phase) {
            case EXEC_PHASE:
                if (cmdDirection == FDC_TO_CPU) {
                    timeout = OVERRUN_TIMEOUT;
                    val = bufferPtr < buffer.length ? buffer[bufferPtr] & 0xFF : 0xFF;
                    bufferPtr++;
                    if (bufferPtr >= bufferEnd) bufferPtr = 0;
                    if (--bufferCount == 0) {
                        activeDrive.currentSector++;
                        if ((flags & OVERRUN_flag) != 0) {
                            flags &= ~OVERRUN_flag;
                            result[RES_ST0] |= 0x40;
                            result[RES_ST1] |= 0x10;
                            loadResultWithChrn();
                            phase = RESULT_PHASE;
                        } else {
                            if (command[CMD_CODE] == 0x42) {
                                command[CMD_EOT] = (command[CMD_EOT] - 1) & 0xFF;
                                if (command[CMD_EOT] != 0) {
                                    if (activeDrive.currentSector >= activeTrack.sectors) activeDrive.currentSector = 0;
                                    command[CMD_R] = (command[CMD_R] + 1) & 0xFF;
                                    cmdReadtrk();
                                } else {
                                    loadResultWithStatus();
                                    loadResultWithChrn();
                                    phase = RESULT_PHASE;
                                }
                            } else {
                                if (!((result[RES_ST1] & 0x31) != 0 || (result[RES_ST2] & 0x21) != 0)) {
                                    if (command[CMD_R] != command[CMD_EOT]) {
                                        command[CMD_R] = (command[CMD_R] + 1) & 0xFF;
                                        cmdRead();
                                    } else {
                                        loadResultWithStatus();
                                        loadResultWithChrn();
                                        phase = RESULT_PHASE;
                                    }
                                } else {
                                    loadResultWithStatus();
                                    loadResultWithChrn();
                                    phase = RESULT_PHASE;
                                }
                            }
                        }
                    }
                }
                break;
            case RESULT_PHASE:
                val = result[byteCount++] & 0xFF;
                if (byteCount == resLength) {
                    flags &= ~SCAN_flag;
                    byteCount = 0;
                    phase = CMD_PHASE;
                    led = 0;
                }
                break;
            default:
                break;
        }
        return val;
    }

    // ------------------------------------------------------------------ commandes
    private void runHandler() {
        switch (cmdHandler) {
            case 0: phase = CMD_PHASE; break;                         // specify
            case 1: drvstat(); break;
            case 2: command[CMD_C] = 0; seek(); break;                // recalibrate
            case 3: intstat(); break;
            case 4: seek(); break;
            case 5: readtrk(); break;
            case 6: write(); break;
            case 7: read(); break;
            case 8: readID(); break;
            case 9: writeID(); break;
            case 10: scan(); break;
            default: break;
        }
    }

    private void drvstat() {
        checkUnit();
        int val = command[CMD_UNIT] & 7;
        if (activeDrive.writeProtected != 0 || activeDrive.tracks == 0) val |= 0x48;
        if (activeDrive.tracks != 0 && motor != 0) val |= 0x20;
        if (activeDrive.currentTrack == 0) val |= 0x10;
        result[RES_ST0] = val;
        phase = RESULT_PHASE;
    }

    private void intstat() {
        int val = result[RES_ST0] & 0xf8;
        if ((flags & SEEKDRVA_flag) != 0) {
            val |= 0x20;
            flags &= ~(SEEKDRVA_flag | STATUSDRVA_flag);
            result[RES_ST0] = val;
            result[RES_ST1] = driveA.currentTrack;
        } else if ((flags & SEEKDRVB_flag) != 0) {
            val |= 0x21;
            flags &= ~(SEEKDRVB_flag | STATUSDRVB_flag);
            result[RES_ST0] = val;
            result[RES_ST1] = driveB.currentTrack;
        } else if ((flags & STATUSDRVA_flag) != 0) {
            val = 0xc0;
            if (driveA.tracks == 0 || motor == 0) val |= 0x08;
            flags &= ~STATUSDRVA_flag;
            result[RES_ST0] = val;
            result[RES_ST1] = driveA.currentTrack;
        } else if ((flags & STATUSDRVB_flag) != 0) {
            val = 0xc1;
            if (driveB.tracks == 0 || motor == 0) val |= 0x08;
            flags &= ~STATUSDRVB_flag;
            result[RES_ST0] = val;
            result[RES_ST1] = driveB.currentTrack;
        } else {
            val = 0x80;
            result[RES_ST0] = val;
            resLength = 1;
        }
        phase = RESULT_PHASE;
    }

    private void seek() {
        checkUnit();
        if (initStatusRegs() == 0) {
            activeDrive.currentTrack = command[CMD_C];
            if (activeDrive.currentTrack >= Disk.DSK_TRACKMAX) activeDrive.currentTrack = Disk.DSK_TRACKMAX - 1;
        }
        flags |= (command[CMD_UNIT] & 1) != 0 ? SEEKDRVB_flag : SEEKDRVA_flag;
        phase = CMD_PHASE;
    }

    private void selectTrack() {
        activeDrive.currentSide = (command[CMD_UNIT] & 4) >> 2;
        int side = activeDrive.sides != 0 ? activeDrive.currentSide : 0;
        if (activeDrive.flipped != 0) side = side != 0 ? 0 : 1;
        activeTrack = activeDrive.track[activeDrive.currentTrack][side];
    }

    private void readtrk() {
        led = 1;
        checkUnit();
        if (initStatusRegs() == 0) {
            selectTrack();
            if (activeTrack.sectors != 0) {
                command[CMD_R] = 1;
                activeDrive.currentSector = 0;
                cmdReadtrk();
            } else {
                result[RES_ST0] |= 0x40; result[RES_ST1] |= 0x01;
                loadResultWithChrn();
                phase = RESULT_PHASE;
            }
        } else {
            loadResultWithChrn();
            phase = RESULT_PHASE;
        }
    }

    private void write() {
        led = 1;
        checkUnit();
        if (initStatusRegs() == 0) {
            selectTrack();
            if (activeDrive.writeProtected != 0) {
                result[RES_ST0] |= 0x40; result[RES_ST1] |= 0x02;
                loadResultWithChrn();
                phase = RESULT_PHASE;
            } else if (activeTrack.sectors != 0) {
                activeDrive.altered = true;
                cmdWrite();
            } else {
                activeDrive.altered = true;
                result[RES_ST0] |= 0x40; result[RES_ST1] |= 0x01;
                loadResultWithChrn();
                phase = RESULT_PHASE;
            }
        } else {
            loadResultWithChrn();
            phase = RESULT_PHASE;
        }
    }

    private void read() {
        led = 1;
        checkUnit();
        if (initStatusRegs() == 0) {
            selectTrack();
            if (activeTrack.sectors != 0) {
                cmdRead();
            } else {
                result[RES_ST0] |= 0x40; result[RES_ST1] |= 0x01;
                loadResultWithChrn();
                phase = RESULT_PHASE;
            }
        } else {
            loadResultWithChrn();
            phase = RESULT_PHASE;
        }
    }

    private void readID() {
        led = 1;
        checkUnit();
        if (initStatusRegs() == 0) {
            selectTrack();
            if (activeTrack.sectors != 0) {
                int idx = activeDrive.currentSector;
                if (idx >= activeTrack.sectors) idx = 0;
                for (int i = 0; i < 4; i++) result[RES_C + i] = activeTrack.sector[idx].CHRN[i] & 0xFF;
                activeDrive.currentSector = idx + 1;
            } else {
                result[RES_ST0] |= 0x40; result[RES_ST1] |= 0x01;
                loadResultWithChrn();
            }
        }
        phase = RESULT_PHASE;
    }

    private void writeID() {
        led = 1;
        checkUnit();
        if (initStatusRegs() == 0) {
            selectTrack();
            if (activeDrive.writeProtected != 0) {
                result[RES_ST0] |= 0x40; result[RES_ST1] |= 0x02;
                loadResultWithChrn();
                phase = RESULT_PHASE;
            } else {
                activeDrive.altered = true;
                bufferCount = command[CMD_H] << 2;
                buffer = gpBuffer; bufferPtr = 0; bufferEnd = bufferCount;
                timeout = INITIAL_TIMEOUT;
                readStatusDelay = 1;
            }
        } else {
            loadResultWithChrn();
            phase = RESULT_PHASE;
        }
    }

    private void scan() {
        led = 1;
        checkUnit();
        if (initStatusRegs() == 0) {
            selectTrack();
            if (activeTrack.sectors != 0) {
                if (command[CMD_STP] > 2) command[CMD_STP] = 2;
                flags |= SCAN_flag;
                cmdScan();
            } else {
                result[RES_ST0] |= 0x40; result[RES_ST1] |= 0x01;
                loadResultWithChrn();
                phase = RESULT_PHASE;
            }
        } else {
            loadResultWithChrn();
            phase = RESULT_PHASE;
        }
    }
}
