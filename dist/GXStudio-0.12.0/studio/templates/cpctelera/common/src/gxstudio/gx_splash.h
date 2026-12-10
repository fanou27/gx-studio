//-----------------------------------------------------------------------------
// gx_splash.h - ecran de presentation de GX Studio (projets CPCteleraNext)
// (c) 2026 ALONSO Stephane [Fanou]
//
// gx_splash() affiche pendant 3 secondes le logo FANOU 1972 et le texte
// "Jeux developpe avec GXStudio By Fanou with CPCtelera" (mode 0, 16 encres), puis rend
// un ecran noir (palette noire, memoire video effacee). A appeler en tout
// premier dans main(), avant de choisir le mode et la palette du jeu.
//   - CPC (disquette) : les interruptions (firmware) sont coupees pendant
//     le splash, puis remises dans l'etat ou elles etaient ;
//   - CPC+ / GX4000 (cartouche) : rien de plus (pas de firmware).
// Ne touche ni a l'ASIC ni aux sprites materiels. Laisse le mode 0.
//-----------------------------------------------------------------------------
#ifndef GX_SPLASH_H
#define GX_SPLASH_H

#include <cpctelera.h>

// Cartouche (0.11.1) : si cfg/cartridge.mk range assets/gx_splash.bin dans une banque,
// src/banks.h le dit (CART_GX_SPLASH_BANK) et l'ecran est lu dans la banque, par la
// ROM haute : 5 Ko de moins dans le programme (qui doit tenir en RAM).
#if defined(__has_include)
#if __has_include("banks.h")
#include "banks.h"
#endif
#endif
#ifdef CART_GX_SPLASH_BANK
#define GX_SPLASH_IN_BANK
#endif

extern const u8 gx_splash_palette[16];
#ifndef GX_SPLASH_IN_BANK
extern const u8 gx_splash_rle[];
#endif

void gx_splash(void);

#endif
