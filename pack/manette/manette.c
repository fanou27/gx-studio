/*
 * GX Studio - manette.exe (Windows) : lit les manettes USB (winmm, joyGetPosEx) pour
 * l'emulateur integre, qui le lance et lit sa sortie. Une ligne par changement :
 *   NOM n texte      manette n branchee (0 = manette 1 du CPC, 1 = manette 2)
 *   ABSENT n         manette n debranchee
 *   J n bits         etat : bit 0 haut, 1 bas, 2 gauche, 3 droite, 4 tir 1, 5 tir 2
 * Croix ou stick gauche ; boutons 1 et 3 = tir 1, boutons 2 et 4 = tir 2.
 * Compilation (depuis Linux) : pack/manette/compiler-manette.sh
 * (c) 2026 ALONSO Stéphane [Fanou]
 */
#include <windows.h>
#include <mmsystem.h>
#include <stdio.h>

static int etat[2] = {-1, -1};
static int present[2];

static int lire(int n, int *bits) {
    JOYINFOEX ji;
    JOYCAPSA caps;
    ji.dwSize = sizeof(ji);
    ji.dwFlags = JOY_RETURNALL;
    if (joyGetPosEx(JOYSTICKID1 + n, &ji) != JOYERR_NOERROR) return 0;
    if (joyGetDevCapsA(JOYSTICKID1 + n, &caps, sizeof(caps)) != JOYERR_NOERROR) return 0;
    if (!present[n]) {
        present[n] = 1;
        printf("NOM %d %s\n", n, caps.szPname);
    }
    long cx = ((long) caps.wXmin + caps.wXmax) / 2, dx = ((long) caps.wXmax - caps.wXmin) / 4;
    long cy = ((long) caps.wYmin + caps.wYmax) / 2, dy = ((long) caps.wYmax - caps.wYmin) / 4;
    int b = 0;
    if ((long) ji.dwYpos < cy - dy) b |= 1;
    if ((long) ji.dwYpos > cy + dy) b |= 2;
    if ((long) ji.dwXpos < cx - dx) b |= 4;
    if ((long) ji.dwXpos > cx + dx) b |= 8;
    if ((caps.wCaps & JOYCAPS_HASPOV) && ji.dwPOV != JOY_POVCENTERED && ji.dwPOV <= 36000) {
        DWORD p = ji.dwPOV;                       /* centiemes de degre, 0 = haut */
        if (p >= 31500 || p <= 4500) b |= 1;
        if (p >= 13500 && p <= 22500) b |= 2;
        if (p >= 22500 && p <= 31500) b |= 4;
        if (p >= 4500 && p <= 13500) b |= 8;
    }
    if (ji.dwButtons & 0x5) b |= 16;
    if (ji.dwButtons & 0xA) b |= 32;
    *bits = b;
    return 1;
}

int main(void) {
    int tour = 0;
    printf("PRET %u\n", joyGetNumDevs());
    fflush(stdout);
    for (;;) {
        for (int n = 0; n < 2; n++) {
            int b;
            if (!present[n] && tour % 100 != 0) continue;    /* manette absente : on reessaie toutes les secondes */
            if (lire(n, &b)) {
                if (b != etat[n]) { etat[n] = b; printf("J %d %d\n", n, b); }
            } else if (present[n]) {
                present[n] = 0; etat[n] = -1;
                printf("ABSENT %d\n", n);
            }
        }
        if (fflush(stdout) != 0 || ferror(stdout)) return 0;   /* le studio est parti */
        tour++;
        Sleep(10);
    }
}
