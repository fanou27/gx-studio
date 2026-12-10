//-----------------------------------------------------------------------------
// {{NAME}} - projet CPCteleraNext cree par GX Studio
// Cible : {{TARGET}} (disquette .dsk)
//
// Point de depart : l'ecran de presentation de GX Studio, puis un carre deplace
// aux fleches du clavier ou a la manette (sprite logiciel : on efface, on
// redessine). Espace ou feu : change la couleur du carre.
//
// Bibliotheque : CPCteleraNext (Arnaud Bouche, d'apres CPCtelera de Francisco
// Gallego), licence LGPL v3. Documentation : $CPCT_PATH/docs, exemples :
// examples/ (easy, medium, advanced, games).
//-----------------------------------------------------------------------------
#include <cpctelera.h>
#include "gxstudio/gx_splash.h"

#define W 4                             // largeur du carre en octets (mode 1 : 4 pixels par octet)
#define H 16                            // hauteur en lignes

static const u8 palette_ecran[4] = { 0x14, 0x04, 0x0A, 0x0B };   // noir, bleu, jaune, blanc

void main(void) {
    u8  x = 38, y = 92, ox, oy, encre = 3, feu = 0;
    u8* p;
    u8  pal[4];

    gx_splash();                        // ecran de presentation de GX Studio (3 s)

    cpct_disableFirmware();             // le firmware ne doit plus toucher aux encres ni au mode
    cpct_setVideoMode(1);
    cpct_memcpy(pal, palette_ecran, 4);  // (pas de const -> non-const : copie dans un tableau local)
    cpct_setPalette(pal, 4);
    cpct_setBorder(0x14);
    cpct_setDrawCharM1(2, 0);
    cpct_drawStringM1("GX Studio + CPCteleraNext", cpct_getScreenPtr(CPCT_VMEM_START, 15, 8));

    while (1) {
        ox = x; oy = y;
        cpct_scanKeyboard_f();
        if ((cpct_isKeyPressed(Key_CursorLeft)  || cpct_isKeyPressed(Joy0_Left))  && x > 0)        x--;
        if ((cpct_isKeyPressed(Key_CursorRight) || cpct_isKeyPressed(Joy0_Right)) && x < 80 - W)   x++;
        if ((cpct_isKeyPressed(Key_CursorUp)    || cpct_isKeyPressed(Joy0_Up))    && y > 24)       y -= 2;
        if ((cpct_isKeyPressed(Key_CursorDown)  || cpct_isKeyPressed(Joy0_Down))  && y < 200 - H)  y += 2;
        if (cpct_isKeyPressed(Key_Space) || cpct_isKeyPressed(Joy0_Fire1)) {
            if (!feu) encre = encre == 3 ? 1 : encre + 1;
            feu = 1;
        } else feu = 0;

        cpct_waitVSYNC();
        p = cpct_getScreenPtr(CPCT_VMEM_START, ox, oy);
        cpct_drawSolidBox(p, 0, W, H);                                          // efface
        p = cpct_getScreenPtr(CPCT_VMEM_START, x, y);
        cpct_drawSolidBox(p, cpct_px2byteM1(encre, encre, encre, encre), W, H); // dessine
    }
}
