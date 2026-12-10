//-----------------------------------------------------------------------------
// {{NAME}} - projet CPCteleraNext cree par GX Studio
// Cible : {{TARGET}} (cartouche .cpr)
//
// Point de depart : l'ecran de presentation de GX Studio, puis un vaisseau en
// sprite materiel (ASIC) deplace a la manette (ou aux fleches du clavier sur
// CPC+). Feu 1 : change la couleur du bord. Le petit dessin en haut de l'ecran
// est lu dans la banque 1 de la cartouche (cfg/cartridge.mk, menu Projet >
// Banques de la cartouche) : c'est l'exemple de cpct_mkproject --cartridge.
//
// Bibliotheque : CPCteleraNext (Arnaud Bouche, d'apres CPCtelera de Francisco
// Gallego), licence LGPL v3. Documentation : $CPCT_PATH/docs, exemples :
// examples/games/asteroidCartridge (sprites materiels, banques, musique AT3).
//-----------------------------------------------------------------------------
#include <cpctelera.h>
#include "gxstudio/gx_splash.h"
#include "banks.h"          // CART_<FICHIER>_BANK / _OFS / _SIZE, ecrit a la compilation (cfg/cartridge.mk)
#include "g_palette.h"      // palette produite par cfg/image_conversion.mk

#define SPR_VAISSEAU 0                  // numero du sprite materiel (0-15)
#define SPR_ZOOM_X   2                  // zoom 2 : pixels du mode 1
#define SPR_W        (16 * SPR_ZOOM_X)  // largeur a l'ecran (unites : pixels du mode 2)
#define SPR_H        16

// Encres des sprites materiels (&0GRB) : la premiere est le bord, puis les encres 1 a 15
static const u16 palette_sprites[16] = {
    0x000, 0x00F, 0x0FF, 0x0F0, 0xFF0, 0xF00, 0xF60, 0xFFF,
    0x888, 0x444, 0x06F, 0xF0F, 0x6F6, 0xF66, 0x66F, 0xFF6 };

static u8 vaisseau[256];                // 16 x 16 pixels, un octet par pixel (encre 0-15, 0 = transparent)

// Dessine le vaisseau dans le tableau (une fleche vers la droite)
static void dessine_vaisseau(void) {
    u8 x, y, c;
    for (y = 0; y < 16; y++) {
        u8 dy = y < 8 ? 7 - y : y - 8;  // distance au milieu (0-7)
        for (x = 0; x < 16; x++) {
            c = 0;
            if (x < 16 - 2 * dy)        c = 4 + (dy >> 1);          // corps
            if (x < 3 && dy < 3)        c = 5;                      // reacteur
            if (x > 8 && x < 12 && dy == 0) c = 7;                  // cockpit
            vaisseau[y * 16 + x] = c;
        }
    }
}

// Copie un fichier d'une banque de la cartouche, vue par la ROM haute (&C000-&FFFF)
static void lit_banque(u8 banque, u16 ofs, void* dst, u16 taille) {
    cpct_cartSetUpperRomBank(banque);
    cpct_enableUpperROM();
    cpct_memcpy(dst, (void*)(0xC000 + ofs), taille);
    cpct_disableUpperROM();
}

static void dessine_decor(void) {
    u8 i;
    for (i = 0; i < 4; i++) {           // quatre bandes horizontales
        u8* p = cpct_getScreenPtr(CPCT_VMEM_START, 0, 40 + i * 40);
        cpct_drawSolidBox(p,      cpct_px2byteM1(1, 1, 1, 1), 40, 8);
        cpct_drawSolidBox(p + 40, cpct_px2byteM1(2, 2, 2, 2), 40, 8);
    }
}

void main(void) {
    i16 x = 100, y = 92;
    u8  bord = 0, feu = 0;
    u8  dessin[CART_SPRITE_SIZE];

    gx_splash();                        // ecran de presentation de GX Studio (3 s)

    cpct_asicUnlock();                  // deja fait par cart/cpct_cart_crt0.s : sans risque
    cpct_asicPageConnect();             // registres de l'ASIC visibles en &4000-&7FFF
    cpct_disableFirmware();             // vecteur d'interruption en RAM (EI : RET)
    cpct_setVideoMode(1);
    cpct_setPalette(g_palette, 4);
    cpct_setBorder(g_palette[0]);
    dessine_decor();
    lit_banque(CART_SPRITE_BANK, CART_SPRITE_OFS, dessin, CART_SPRITE_SIZE);
    cpct_drawSprite(dessin, cpct_getScreenPtr(CPCT_VMEM_START, 38, 8), 4, 16);

    dessine_vaisseau();
    cpct_asicCopySpriteData(SPR_VAISSEAU, vaisseau);
    cpct_asicSetSpritePalette(palette_sprites, 16);
    cpct_asicSetSpriteZoom(SPR_VAISSEAU, SPR_ZOOM_X, 1);

    while (1) {
        cpct_waitVSYNC();
        cpct_asicSetSpritePosition(SPR_VAISSEAU, x, y);

        cpct_scanKeyboard_f();
        if ((cpct_isKeyPressed(Joy0_Left)  || cpct_isKeyPressed(Key_CursorLeft))  && x > 0)          x -= 4;
        if ((cpct_isKeyPressed(Joy0_Right) || cpct_isKeyPressed(Key_CursorRight)) && x < 640 - SPR_W) x += 4;
        if ((cpct_isKeyPressed(Joy0_Up)    || cpct_isKeyPressed(Key_CursorUp))    && y > 0)          y -= 2;
        if ((cpct_isKeyPressed(Joy0_Down)  || cpct_isKeyPressed(Key_CursorDown))  && y < 200 - SPR_H) y += 2;

        if (cpct_isKeyPressed(Joy0_Fire1) || cpct_isKeyPressed(Key_Space)) {
            if (!feu) {                 // un appui = une couleur
                bord = (bord + 1) & 7;
                cpct_asicSetBorder(cpct_asicColor(bord & 1 ? 15 : 0, bord & 2 ? 15 : 0, bord & 4 ? 15 : 0));
            }
            feu = 1;
        } else feu = 0;
    }
}
