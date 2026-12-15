/*============================================================================
 * lib/combat/combat.h - overscan et grands sprites (GX Studio 0.14.3)
 * (c) 2026 ALONSO Stéphane [Fanou]
 *
 * Écran overscan : 192 x 272 points en mode 0, sans bordure (overscan.asm).
 * Grands sprites : images de assets/grands_sprites/NOM/ dessinées par le
 * Z80 sur le décor overscan, avec effacement depuis la cartouche
 * (grands_sprites.asm). Deux emplacements (0 et 1) ; le 1 passe devant.
 * Données générées (build/gen.h) : OVS_NOM (image overscan), GS_NOM (table
 * des images), GSF_NOM_IMAGE (numéro d'une image), GS_NOM_N. Avec miroir.txt
 * dans le dossier des images (0.14.1), l'image i retournée est i + GS_NOM_N.
 * 0.14.3 : GS_MIROIR + numéro d'image la dessine retournée à l'exécution,
 * sans la ranger deux fois dans la cartouche (plus besoin de miroir.txt).
 *==========================================================================*/
#ifndef COMBAT_H
#define COMBAT_H
#include "gx.h"

#define OVS_LARGEUR 192          /* points (mode 0) */
#define OVS_HAUTEUR 272          /* lignes */
#define OVS_OCTETS  96           /* octets par ligne : colonnes des grands sprites */
#define GS_MIROIR   0x80         /* (0.14.3) + numéro d'image : image retournée (tournée vers la gauche) */

void ovs_init(void) GXAPI;       /* passe l'écran en overscan (mettre la palette au noir avant) */
void ovs_show(uint8_t image) GXAPI;  /* OVS_NOM -> écran ; devient le décor des grands sprites */
void ovs_clear(void) GXAPI;

void gs_init(void) GXAPI;        /* emplacements vides */
/* image (GSF_NOM_...) de la table GS_NOM, ancrage (milieu bas de l'image) en
 * colonne x (octet 0-95, 2 points) et ligne y (0-271). Dessinée au prochain
 * gs_render. Le jeu garde l'image entière dans l'écran. */
void gs_set(uint8_t slot, const void *table, uint8_t frame, uint8_t x, uint16_t y) GXAPI;
void gs_hide(uint8_t slot) GXAPI;
uint8_t gs_render(void) GXAPI;   /* efface les anciennes images, dessine les nouvelles ; 0 si rien n'a
                                    changé (0.14.1 : un emplacement inchangé n'est pas redessiné) */
#endif
