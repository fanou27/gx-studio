/*============================================================================
 * (c) 2026 ALONSO Stéphane [Fanou]
 * Moteur d'aventure isométrique de GX Studio - lib/aventure/sons.c : musiques et bruitages
 *
 * Les sons sont des fichiers texte (dossier assets/sons, fichiers .snd) que le studio compile en
 * listes DMA de l'ASIC : le son joue tout seul, sans le Z80.
 *   canal 0 : la musique (voies A et B du PSG)
 *             titre.snd : « Promenade » (Moussorgski) ; theme.snd : « Minuit au musée »
 *   canal 0 : aussi les fins : cloche.snd (les douze coups), victoire.snd (fanfare)
 *   canal 1 : les bruitages (voie C)
 *   canal 2 : psg.snd, réglage du mélangeur au démarrage
 * Ici, les sons de l'interface (prendre, poser, clavier, fins). Ceux de l'enquête
 * (« alors = son NOM » dans assets/enigmes/enquete.txt) passent par son_joue(n) et la
 * table sons_t de src/data/enigmes_gen.c. Le tempo de la musique : lib/aventure/aventure.c.
 *==========================================================================*/
#include "jeu.h"

void son_init(void)       { GX_SOUND(PSG); }
void son_joue(uint8_t n)  { gx_sound(sons_t[n].ch, sons_t[n].ofs, sons_t[n].speed); }
void musique_titre(void)  { GX_SOUND(TITRE); }
void musique_theme(void)  { GX_SOUND(THEME); }
void musique_stop(void)   { gx_sound_stop_all(); GX_SOUND(PSG); }
void son_prendre(void)    { GX_SOUND(PRENDRE); }
void son_poser(void)      { GX_SOUND(POSER); }
void son_indice(void)     { GX_SOUND(INDICE); }
void son_ferme(void)      { GX_SOUND(FERME); }
void son_bip(void)        { GX_SOUND(BIP); }
void son_explosion(void)  { GX_SOUND(EXPLOSION); }
void son_cloche(void)     { gx_sound_stop(0); GX_SOUND(CLOCHE); }
void musique_victoire(void) { gx_sound_stop(0); GX_SOUND(VICTOIRE); }
