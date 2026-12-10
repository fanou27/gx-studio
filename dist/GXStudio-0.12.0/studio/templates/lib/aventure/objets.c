/*============================================================================
 * (c) 2026 ALONSO Stéphane [Fanou]
 * Moteur d'aventure isométrique de GX Studio - lib/aventure/objets.c : les objets, l'inventaire, Tir 1
 *
 * Chaque objet a une salle et une position (1/8 de case) :
 *   salle 1-28 : posé au sol dans cette salle (sprite 1 à 7 quand on y est)
 *   EN_POCHE   : dans l'inventaire de Clara
 *   0          : pas (encore) là : caché (badge, clé...) ou utilisé (extincteur)
 * Inventaire : 4 places, inv[0] = l'objet en main, inv[1..3] = le sac.
 *   Tir 1 : prend l'objet aux pieds de Clara (il va en main, l'ancien passe dans
 *           le sac) ; sinon pose l'objet en main.  Sac plein : on échange.
 *   Tir 1 + Tir 2 : fait tourner l'inventaire (l'objet suivant passe en main).
 * Le panneau montre l'icône et le nom de l'objet en main, les icônes du sac
 * (sprites 12 à 15, posés sur le panneau).
 *==========================================================================*/
#include "jeu.h"

#define SPR_OBJ0   1          /* sprites 1 à 7 : objets au sol */
#define SPR_OBJN   7
#define SPR_ICO    12         /* sprites 12 à 15 : icônes de l'inventaire */
#define PRES       5          /* distance pour prendre (1/8 de case) */

uint8_t obj_salle[NB_OBJ];
uint8_t obj_x[NB_OBJ], obj_y[NB_OBJ];
uint8_t inv[4];

/* salle, x, y de départ (obj_depart), images (obj_img) et noms (obj_nom) des objets :
   src/data/enigmes_gen.c, tirés de la section [objets] de assets/enigmes/enquete.txt */

void objets_init(void)
{
    uint8_t i;
    for (i = 0; i < NB_OBJ; i++) {
        obj_salle[i] = obj_depart[i][0];
        obj_x[i] = obj_depart[i][1];
        obj_y[i] = obj_depart[i][2];
    }
    for (i = 0; i < 4; i++)
        inv[i] = 0;
}

uint8_t obj_possede(uint8_t o)
{
    return obj_salle[o] == EN_POCHE;
}

uint8_t obj_en_main(void)
{
    return inv[0];
}

/* l'objet apparaît aux pieds de Clara (badge sous le socle, clé dans la poche...) */
void obj_apparait(uint8_t o)
{
    obj_salle[o] = salle;
    obj_x[o] = cx;
    obj_y[o] = cy + 2 > 61 ? 61 : cy + 2;
}

/* l'objet est utilisé et disparaît (extincteur vide, fusible posé...) */
void obj_consomme(uint8_t o)
{
    uint8_t i;
    obj_salle[o] = 0;
    for (i = 0; i < 4; i++)
        if (inv[i] == o)
            inv[i] = 0;
    /* on resserre l'inventaire : la main se remplit avec le sac */
    if (!inv[0])
        obj_tourner();
}

/* l'objet au sol le plus proche des pieds de Clara, ou 0 */
static uint8_t obj_aux_pieds(void)
{
    uint8_t i, dx, dy;
    for (i = 1; i < NB_OBJ; i++) {
        if (obj_salle[i] != salle)
            continue;
        dx = obj_x[i] > cx ? obj_x[i] - cx : cx - obj_x[i];
        dy = obj_y[i] > cy ? obj_y[i] - cy : cy - obj_y[i];
        if (dx <= PRES && dy <= PRES)
            return i;
    }
    return 0;
}

static void poser(uint8_t o)
{
    obj_salle[o] = salle;
    obj_x[o] = cx;
    obj_y[o] = cy;
}

/* le sac sans trou : objets en tête, places vides au bout */
static void tasser(void)
{
    uint8_t i, j = 1;
    for (i = 1; i < 4; i++)
        if (inv[i])
            inv[j++] = inv[i];
    while (j < 4)
        inv[j++] = 0;
}

/* Tir 1 : prendre ou poser */
void obj_prendre_poser(void)
{
    uint8_t o = obj_aux_pieds(), t;
    if (o) {
        if (inv[0] && inv[1] && inv[2] && inv[3]) {   /* plein : on échange avec la main */
            poser(inv[0]);
        } else if (inv[0]) {                            /* la main passe en tête du sac */
            t = inv[0];
            tasser();
            inv[3] = inv[2]; inv[2] = inv[1]; inv[1] = t;
        }
        inv[0] = o;
        obj_salle[o] = EN_POCHE;
        son_prendre();
        pan_message_obj("Vous prenez : ", o);
    } else if (inv[0]) {
        o = inv[0];
        poser(o);
        inv[0] = 0;
        obj_tourner();
        son_poser();
        pan_message_obj("Vous posez : ", o);
    } else
        return;
    objets_affiche();
    pan_inventaire();
    apres_objet();                                      /* lampe prise ou posée : palette */
}

/* Tir 1 + Tir 2 : l'objet en main passe au bout du sac, le premier du sac en main */
void obj_tourner(void)
{
    uint8_t t = inv[0];
    inv[0] = inv[1];
    inv[1] = inv[2];
    inv[2] = inv[3];
    inv[3] = t;
    if (!inv[0] && (inv[1] | inv[2] | inv[3])) {        /* main vide : on prend le suivant */
        t = inv[0];
        inv[0] = inv[1]; inv[1] = inv[2]; inv[2] = inv[3]; inv[3] = t;
        if (!inv[0]) { inv[0] = inv[1]; inv[1] = inv[2]; inv[2] = 0; }
    }
    tasser();
}

/* sprites des objets au sol dans la salle courante (zoom x2 / x1) */
void objets_affiche(void)
{
    uint8_t i, n = SPR_OBJ0;
    int16_t sx, sy;
    for (i = 1; i < NB_OBJ && n <= SPR_OBJN; i++) {
        if (obj_salle[i] != salle)
            continue;
        sx = 80 + (((int16_t)obj_x[i] - (int16_t)obj_y[i]) * 3) / 4;
        sy = 64 + (((int16_t)obj_x[i] + (int16_t)obj_y[i]) >> 1);
        gx_spr_set(n++, (sx - 4) * 4, sy - 13, obj_img[i], ZOOM_X2Y1);
    }
    while (n <= SPR_OBJN)
        gx_spr_hide(n++);
}

/* icônes de l'inventaire sur le panneau (ligne PAN_INV) */
void inventaire_icones(void)
{
    static const int16_t xs[4] = { 6 * 16, 27 * 16, 30 * 16, 33 * 16 };   /* colonnes 6, 27, 30, 33 */
    uint8_t i;
    for (i = 0; i < 4; i++) {
        if (inv[i])
            gx_spr_set(SPR_ICO + i, xs[i], PAN_INV - 3, obj_img[inv[i]], ZOOM_X2Y1);
        else
            gx_spr_hide(SPR_ICO + i);
    }
}

void objets_cache(void)
{
    uint8_t n;
    for (n = SPR_OBJ0; n <= SPR_OBJN; n++)
        gx_spr_hide(n);
}
