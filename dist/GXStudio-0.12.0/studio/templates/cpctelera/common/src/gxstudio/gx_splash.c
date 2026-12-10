//-----------------------------------------------------------------------------
// gx_splash.c - ecran de presentation de GX Studio (projets CPCteleraNext)
// (c) 2026 ALONSO Stephane [Fanou]
//
// Meme ecran que le splash des projets GX Studio en assembleur
// (lib/common/splash.asm) : les donnees (gx_splash_data.c, ou assets/gx_splash.bin
// dans une banque de cartouche) sont l'ecran complet, compacte, produit par
// tools/mksplash_c.py. Le C ne fait que le decompacter
// vers la memoire video : il n'y relit jamais rien (en cartouche, la ROM haute
// peut recouvrir &C000 en lecture ; les ecritures, elles, vont toujours en RAM).
//-----------------------------------------------------------------------------
#include "gx_splash.h"

#define GX_SPLASH_FRAMES 150            // 3 secondes (50 images par seconde)

// Attention : en cartouche, les variables globales ne sont PAS initialisees au demarrage
// (pas de gsinit) : seules les constantes (const, en ROM/code) ont leur valeur. Les palettes
// sont donc preparees a l'execution, dans un tableau local.
static u8 gx_iff;                       // interruptions actives a l'entree ? (ecrit avant d'etre lu)

// coupe les interruptions et note si elles etaient actives (LD A,I : P/V = IFF2)
static void gx_di(void) __naked {
    __asm
        ld   a, i
        di
        ld   a, #0
        jp   po, 00001$
        inc  a
00001$:
        ld   (_gx_iff), a
        ret
    __endasm;
}

// les remet si elles l'etaient
static void gx_ei(void) __naked {
    __asm
        ld   a, (_gx_iff)
        or   a
        ret  z
        ei
        ret
    __endasm;
}

// ligne y de l'ecran (&C000, 80 octets par ligne)
static u8* gx_line(u8 y) {
    return (u8*)(0xC000 + (u16)(y & 7) * 0x800 + (u16)(y >> 3) * 80);
}

void gx_splash(void) {
#ifdef GX_SPLASH_IN_BANK
    // l'ecran compacte est lu dans la banque, vue en &C000 par la ROM haute ; il est
    // ecrit dans l'ecran, aussi en &C000 mais en RAM (les ecritures vont toujours en RAM)
    const u8* src = (const u8*)(0xC000 + CART_GX_SPLASH_OFS);
#else
    const u8* src = gx_splash_rle;
#endif
    u8* dst;
    u8  y = 0, x = 0, n, b = 0, rep;
    u8  pal[16];
    u16 t;

    gx_di();
    cpct_memset(pal, 0x14, 16);                 // 16 encres noires (couleur materielle 0x14)
    cpct_setPalette(pal, 16);                   // ecran noir pendant le dessin
    cpct_setBorder(0x14);
    cpct_setVideoMemoryPage(cpct_pageC0);       // ecran en &C000, sans decalage
    cpct_setVideoMode(0);
    cpct_memset((void*)0xC000, 0, 0x4000);

#ifdef GX_SPLASH_IN_BANK
    cpct_cartSetUpperRomBank(CART_GX_SPLASH_BANK);
    cpct_enableUpperROM();
#endif
    // decompactage, ligne apres ligne :
    // n < 0x80 : n+1 octets copies ; n >= 0x80 : (n & 0x7F) + 2 fois l'octet suivant
    dst = gx_line(0);
    while (y < 200) {
        n = *src++;
        rep = n & 0x80;
        if (rep) { n = (n & 0x7F) + 2; b = *src++; }
        else       n = n + 1;
        do {
            *dst++ = rep ? b : *src++;
            if (++x == 80) {
                x = 0;
                if (++y == 200) break;
                dst = gx_line(y);
            }
        } while (--n);
    }

#ifdef GX_SPLASH_IN_BANK
    cpct_disableUpperROM();
#endif
    cpct_memcpy(pal, gx_splash_palette, 16);
    cpct_setPalette(pal, 16);
    for (t = 0; t < GX_SPLASH_FRAMES; t++)
        cpct_waitVSYNCStart();

    cpct_memset(pal, 0x14, 16);                 // rend un ecran noir et vide
    cpct_setPalette(pal, 16);
    cpct_memset((void*)0xC000, 0, 0x4000);
    gx_ei();
}
