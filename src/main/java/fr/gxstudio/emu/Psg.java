/*
 * GX Studio - emulateur CPC integre : AY-3-8912 (PSG), registres et synthese du son.
 * Portage Java de src/psg.cpp de Caprice32 (GPL v2), lui-meme tire de l'AY Emulator de
 * Sergey Vladimirovich Bulba (2.7 beta 3) : memes compteurs, memes enveloppes, memes niveaux
 * (table d'amplitude de Hacker KAY), meme melange stereo A gauche / B centre / C droite.
 * Les echantillons (16 bits, stereo) sont identiques a ceux de Caprice32 (verifie un par un).
 */
package fr.gxstudio.emu;

final class Psg {
    private final Cpc cpc;
    int control, regSelect;
    /** registres 0-15, comme RegisterAY.Index */
    final int[] reg = new int[16];

    // ---- reglages (Caprice32 : [sound])
    int sampleRate = 44100;
    boolean stereo = true;           // 16 bits stereo seulement dans le studio
    int volume = 80;                 // 0-100
    boolean enabled = true;

    // ---- etat de la synthese
    private int amplitudeEnv;
    private boolean firstPeriod;
    private int envType;
    private boolean tonEnA, tonEnB, tonEnC, noiseEnA, noiseEnB, noiseEnC;
    private boolean envEnA, envEnB, envEnC;          // vrai = amplitude fixe (Envelope_EnX de Caprice32)
    private int tonCntA, tonCntB, tonCntC, noiseCnt; // partie haute des compteurs (Hi)
    private int noiseSeed = 0xffff;
    private long envCounter;                         // Envelope_Counter.Re ; Hi = >>> 32
    private int tonA, tonB, tonC;
    private int leftChan, rightChan;
    private final int[] levelAL = new int[32], levelAR = new int[32], levelBL = new int[32], levelBR = new int[32],
            levelCL = new int[32], levelCR = new int[32];
    private int levelTape;
    private long loopCount, loopCountInit;           // 32.32
    private long cycleCount, cycleCountInit;         // 32.32 (PSG.cycle_count / CPC.snd_cycle_count_init)

    private static final int[] AMPLITUDES_AY = {0, 836, 1212, 1773, 2619, 3875, 5397, 8823, 10392, 16706, 23339, 29292,
            36969, 46421, 55195, 65535};
    private static final int INDEX_AL = 255, INDEX_AR = 13, INDEX_BL = 170, INDEX_BR = 170, INDEX_CL = 13, INDEX_CR = 255;
    private static final int PRE_AMP_MAX = 100, TAPE_VOLUME = 32;

    /** sortie : un echantillon stereo (gauche, droite) */
    interface Sink { void sample(short left, short right); }
    Sink sink;

    Psg(Cpc cpc) { this.cpc = cpc; init(); }

    /** InitAY : niveaux, compteurs, puis ResetAYChipEmulation */
    void init() {
        calculateLevelTables();
        cycleCountInit = (long) Math.rint(4000000.0 / sampleRate * 4294967296.0);
        loopCountInit = (long) Math.rint(1000000.0 / 4000000.0 / 8.0 * cycleCountInit);
        loopCount = loopCountInit;
        reset();
    }

    /** ResetAYChipEmulation */
    void reset() {
        tonCntA = tonCntB = tonCntC = noiseCnt = 0;
        envCounter = 0;
        tonA = tonB = tonC = 0;
        leftChan = rightChan = 0;
        noiseSeed = 0xffff;
    }

    private void calculateLevelTables() {
        int indexA = INDEX_AL, indexB = INDEX_BL, indexC = INDEX_CL;
        int l = indexA + indexB + indexC;
        int r = INDEX_AR + INDEX_BR + INDEX_CR;
        if (stereo) { if (l < r) l = r; }
        else { l += r; indexA += INDEX_AR; indexB += INDEX_BR; indexC += INDEX_CR; }
        if (l == 0) l++;
        r = 32767;
        l = 255 * r / l;
        for (int i = 0; i < 16; i++) {
            int b;
            b = (int) Math.rint(indexA / 255.0 * AMPLITUDES_AY[i]); b = (int) Math.rint(b / 65535.0 * l); levelAL[i * 2] = b; levelAL[i * 2 + 1] = b;
            b = (int) Math.rint(INDEX_AR / 255.0 * AMPLITUDES_AY[i]); b = (int) Math.rint(b / 65535.0 * l); levelAR[i * 2] = b; levelAR[i * 2 + 1] = b;
            b = (int) Math.rint(indexB / 255.0 * AMPLITUDES_AY[i]); b = (int) Math.rint(b / 65535.0 * l); levelBL[i * 2] = b; levelBL[i * 2 + 1] = b;
            b = (int) Math.rint(INDEX_BR / 255.0 * AMPLITUDES_AY[i]); b = (int) Math.rint(b / 65535.0 * l); levelBR[i * 2] = b; levelBR[i * 2 + 1] = b;
            b = (int) Math.rint(indexC / 255.0 * AMPLITUDES_AY[i]); b = (int) Math.rint(b / 65535.0 * l); levelCL[i * 2] = b; levelCL[i * 2 + 1] = b;
            b = (int) Math.rint(INDEX_CR / 255.0 * AMPLITUDES_AY[i]); b = (int) Math.rint(b / 65535.0 * l); levelCR[i * 2] = b; levelCR[i * 2 + 1] = b;
        }
        double k = Math.exp(volume * Math.log(2) / PRE_AMP_MAX) - 1;
        for (int i = 0; i < 32; i++) {
            levelAL[i] = (int) Math.rint(levelAL[i] * k);
            levelAR[i] = (int) Math.rint(levelAR[i] * k);
            levelBL[i] = (int) Math.rint(levelBL[i] * k);
            levelBR[i] = (int) Math.rint(levelBR[i] * k);
            levelCL[i] = (int) Math.rint(levelCL[i] * k);
            levelCR[i] = (int) Math.rint(levelCR[i] * k);
        }
        levelTape = -(int) Math.rint((TAPE_VOLUME * 128) * k);
    }

    // ------------------------------------------------------------------ registres (SetAYRegister)
    void setRegister(int num, int value) {
        value &= 0xFF;
        switch (num) {
            case 13: setEnvelopeRegister(value & 15); break;
            case 1: case 3: case 5: reg[num] = value & 15; break;
            case 6: reg[6] = value & 31; break;
            case 7: setMixer(value & 63); break;
            case 8: reg[8] = value & 31; envEnA = (value & 16) == 0; break;
            case 9: reg[9] = value & 31; envEnB = (value & 16) == 0; break;
            case 10: reg[10] = value & 31; envEnC = (value & 16) == 0; break;
            case 0: case 2: case 4: case 11: case 12: reg[num] = value; break;
            default: break;
        }
    }
    private void setMixer(int v) {
        reg[7] = v;
        tonEnA = (v & 1) == 0; noiseEnA = (v & 8) == 0;
        tonEnB = (v & 2) == 0; noiseEnB = (v & 16) == 0;
        tonEnC = (v & 4) == 0; noiseEnC = (v & 32) == 0;
    }
    private void setEnvelopeRegister(int v) {
        envCounter &= 0xFFFFFFFFL;                 // Envelope_Counter.Hi = 0
        firstPeriod = true;
        amplitudeEnv = (v & 4) == 0 ? 32 : -1;
        reg[13] = v;
        envType = v;
    }

    private void caseEnvType() {
        switch (envType) {
            case 0: case 1: case 2: case 3: case 9:
                if (firstPeriod) { amplitudeEnv--; if (amplitudeEnv == 0) firstPeriod = false; }
                break;
            case 4: case 5: case 6: case 7: case 15:
                if (firstPeriod) { amplitudeEnv++; if (amplitudeEnv == 32) { firstPeriod = false; amplitudeEnv = 0; } }
                break;
            case 8: amplitudeEnv = (amplitudeEnv - 1) & 31; break;
            case 10:
                if (firstPeriod) { amplitudeEnv--; if (amplitudeEnv == -1) { firstPeriod = false; amplitudeEnv = 0; } }
                else { amplitudeEnv++; if (amplitudeEnv == 32) { firstPeriod = true; amplitudeEnv = 31; } }
                break;
            case 11:
                if (firstPeriod) { amplitudeEnv--; if (amplitudeEnv == -1) { firstPeriod = false; amplitudeEnv = 31; } }
                break;
            case 12: amplitudeEnv = (amplitudeEnv + 1) & 31; break;
            case 13:
                if (firstPeriod) { amplitudeEnv++; if (amplitudeEnv == 32) { firstPeriod = false; amplitudeEnv = 31; } }
                break;
            case 14:
                if (!firstPeriod) { amplitudeEnv--; if (amplitudeEnv == -1) { firstPeriod = true; amplitudeEnv = 0; } }
                else { amplitudeEnv++; if (amplitudeEnv == 32) { firstPeriod = false; amplitudeEnv = 31; } }
                break;
            default: break;
        }
    }

    // ------------------------------------------------------------------ synthese
    private void logicQ() {
        int tA = reg[0] | (reg[1] << 8), tB = reg[2] | (reg[3] << 8), tC = reg[4] | (reg[5] << 8);
        tonCntA = (tonCntA + 1) & 0xFFFF;
        if (tonCntA >= tA) { tonCntA = 0; tonA ^= 1; }
        tonCntB = (tonCntB + 1) & 0xFFFF;
        if (tonCntB >= tB) { tonCntB = 0; tonB ^= 1; }
        tonCntC = (tonCntC + 1) & 0xFFFF;
        if (tonCntC >= tC) { tonCntC = 0; tonC ^= 1; }
        noiseCnt = (noiseCnt + 1) & 0xFFFF;
        if ((noiseCnt & 1) == 0 && noiseCnt >= (reg[6] << 1)) {
            noiseCnt = 0;
            noiseSeed = (((((noiseSeed >>> 13) ^ (noiseSeed >>> 16)) & 1) ^ 1) | noiseSeed << 1) & 0x1ffff;
        }
        long hi = envCounter >>> 32;
        if (hi == 0) caseEnvType();
        hi = (hi + 1) & 0xFFFFFFFFL;
        int envelope = reg[11] | (reg[12] << 8);
        if (hi >= envelope) hi = 0;
        envCounter = (hi << 32) | (envCounter & 0xFFFFFFFFL);
    }

    private void mixerQ() {
        int levL = cpc.bTapeLevel != 0 ? levelTape : 0;
        int levR = levL;
        int noiseVal = (noiseSeed >>> 16) & 0xFFFF;     // Noise.Val (mot haut de Seed)
        int k;
        int tA = reg[0] | (reg[1] << 8), tB = reg[2] | (reg[3] << 8), tC = reg[4] | (reg[5] << 8);
        k = tonEnA ? ((!envEnA || tA > 4) ? tonA : 1) : 1;
        if (noiseEnA) k &= noiseVal;
        if (k != 0) {
            if (envEnA) { levL += levelAL[reg[8] * 2 + 1]; levR += levelAR[reg[8] * 2 + 1]; }
            else { levL += levelAL[amplitudeEnv]; levR += levelAR[amplitudeEnv]; }
        }
        k = tonEnB ? ((!envEnB || tB > 4) ? tonB : 1) : 1;
        if (noiseEnB) k &= noiseVal;
        if (k != 0) {
            if (envEnB) { levL += levelBL[reg[9] * 2 + 1]; levR += levelBR[reg[9] * 2 + 1]; }
            else { levL += levelBL[amplitudeEnv]; levR += levelBR[amplitudeEnv]; }
        }
        k = tonEnC ? ((!envEnC || tC > 4) ? tonC : 1) : 1;
        if (noiseEnC) k &= noiseVal;
        if (k != 0) {
            if (envEnC) { levL += levelCL[reg[10] * 2 + 1]; levR += levelCR[reg[10] * 2 + 1]; }
            else { levL += levelCL[amplitudeEnv]; levR += levelCR[amplitudeEnv]; }
        }
        leftChan += levL;
        rightChan += levR;
    }

    /** Synthesizer_Stereo16 : un echantillon */
    private void synthesizer() {
        int tick = 0;
        while ((loopCount >>> 32) != 0) {
            logicQ();
            mixerQ();
            tick++;
            loopCount -= 1L << 32;
        }
        loopCount += loopCountInit;
        short l = (short) (leftChan / tick), r = (short) (rightChan / tick);
        leftChan = 0;
        rightChan = 0;
        Sink s = sink;
        if (s != null) s.sample(l, r);
    }

    /** partie PSG de z80_wait_states */
    void cycles(int c) {
        if (!enabled) return;
        cycleCount += (long) c << 32;
        if ((cycleCount >>> 32) >= (cycleCountInit >>> 32)) {
            cycleCount -= cycleCountInit;
            synthesizer();
        }
    }
}
