/*============================================================================
 * (c) 2026 ALONSO Stéphane [Fanou]
 * Moteur d'aventure isométrique de GX Studio - lib/aventure/clara.c : Clara, ses déplacements et les sorties
 *
 * La salle est une grille de 8 x 8 cases vue en isométrique. La position de
 * Clara (cx, cy) se compte en 1/8 de case : 0 à 63 sur chaque axe.
 *   Haut   = nord  (y diminue, vers le haut à droite de l'écran)
 *   Droite = est   (x augmente, vers le bas à droite)
 *   Bas    = sud   (y augmente, vers le bas à gauche)
 *   Gauche = ouest (x diminue, vers le haut à gauche)
 * Projection (comme le générateur des décors) :
 *   écran x = 80 + (x - y) * 3/4      écran y = 64 + (x + y) / 2   (pieds)
 * Clara est le sprite matériel 0, zoom x4 / x2 (16 points de mode 0 sur 32 lignes).
 *==========================================================================*/
#include "jeu.h"

#define SPR_CLARA 0
#define BORD_MIN  2
#define BORD_MAX  61

uint8_t cx, cy;
static uint8_t dos, gauche, pas_cpt, pas_img, bouge;

void clara_init(uint8_t x, uint8_t y)
{
    cx = x;
    cy = y;
    pas_cpt = 0;
    pas_img = 0;
}

/* case occupée par un décor (présentoir, socle, banquette...) ? */
static uint8_t occupe(uint8_t x, uint8_t y)
{
    return (salles[salle]->obstacles[y >> 3] & (1 << (x >> 3))) || obstacle(x, y);
}

/* sortie du côté c à la case k : son numéro + 1, ou 0 s'il n'y en a pas */
static uint8_t sortie(uint8_t c, uint8_t k)
{
    const salle_t *s = salles[salle];
    uint8_t i;
    for (i = 0; i < s->nsorties; i++)
        if (s->sorties[i].cote == c && s->sorties[i].cas == k)
            return i + 1;
    return 0;
}

/* Déplace Clara selon la manette. Renvoie la sortie franchie + 1 (0 sinon). */
uint8_t clara_bouge(void)
{
    int8_t dx = 0, dy = 0;
    uint8_t nx, ny, s;

    if (joy & JOY_UP)    dy = -1;
    if (joy & JOY_DOWN)  dy = 1;
    if (joy & JOY_LEFT)  dx = -1;
    if (joy & JOY_RIGHT) dx = 1;
    bouge = (dx | dy) != 0;
    if (!bouge)
        return 0;

    /* orientation du sprite : de dos si elle s'éloigne (nord ou ouest),
       tournée vers la gauche de l'écran si elle y va */
    if ((dx < 0 || dy < 0) && !(dx > 0 || dy > 0)) dos = 1;
    else if ((dx > 0 || dy > 0) && !(dx < 0 || dy < 0)) dos = 0;
    if (dx - dy > 0) gauche = 0;
    else if (dx - dy < 0) gauche = 1;
    if (++pas_cpt >= 8) { pas_cpt = 0; pas_img ^= 1; }

    /* axe x */
    if (dx) {
        nx = cx + dx;
        if (cx == BORD_MIN && dx < 0) {
            if ((s = sortie('O', cy >> 3)) != 0) return s;
        } else if (cx == BORD_MAX && dx > 0) {
            if ((s = sortie('E', cy >> 3)) != 0) return s;
        } else if (!occupe(nx, cy))
            cx = nx;
    }
    /* axe y */
    if (dy) {
        ny = cy + dy;
        if (cy == BORD_MIN && dy < 0) {
            if ((s = sortie('N', cx >> 3)) != 0) return s;
        } else if (cy == BORD_MAX && dy > 0) {
            if ((s = sortie('S', cx >> 3)) != 0) return s;
        } else if (!occupe(cx, ny))
            cy = ny;
    }
    return 0;
}

void clara_affiche(void)
{
    int16_t sx = 80 + (((int16_t)cx - (int16_t)cy) * 3) / 4;
    int16_t sy = 64 + (((int16_t)cx + (int16_t)cy) >> 1);
    uint8_t img = F_CLARA_DOS_D0 + (dos ? 0 : 4) + (gauche ? 2 : 0) + (bouge ? pas_img : 0);
    gx_spr_set(SPR_CLARA, (sx - 8) * 4, sy - 30, img, ZOOM_X4Y2);
}

void clara_cache(void)
{
    gx_spr_hide(SPR_CLARA);
}
