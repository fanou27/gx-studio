/*============================================================================
 * (c) 2026 ALONSO Stéphane [Fanou]
 * Moteur d'aventure isométrique de GX Studio - lib/aventure/jeu.h : déclarations communes du jeu
 *
 * Les fonctions « moteur » sont écrites en assembleur (lib/aventure/moteur.asm) :
 * paramètres sur la pile (__sdcccall(0), macro GXAPI de gx.h).
 *==========================================================================*/
#ifndef JEU_H
#define JEU_H
#include "gx.h"
#include "data/salles_gen.h"
#include "textes.h"           /* textes de l'interface (lib/aventure) */
#include "data/enigmes_gen.h"     /* l'enquête : lib/aventure/outils/GenEnigmes.java */

/* ---- moteur d'affichage (lib/aventure/moteur.asm) ---- */
extern const uint8_t raster_jeu[];     /* salle mode 0 (lignes 0-143) + panneau mode 1 */
extern const uint8_t raster_titre[];   /* tout l'écran en mode 0, palette du titre */
extern const uint8_t raster_texte[];   /* tout l'écran en mode 1, encres du panneau */
void salle_dessine(uint8_t n) GXAPI;   /* décor de la salle n (lignes 0-143) */
void titre_dessine(void) GXAPI;        /* écran titre (200 lignes) */
void salle_palette(const uint16_t *pal) GXAPI;   /* 16 encres de la salle */
void ecran_remplit(uint8_t premiere, uint8_t nombre, uint8_t octet) GXAPI;
void pan_texte(uint8_t col, uint8_t ligne, uint8_t encre, const char *s) GXAPI;  /* UTF-8, mode 1 */
void pan_car(uint8_t col, uint8_t ligne, uint8_t encre, uint8_t code) GXAPI;
void pan_texte_t(uint8_t col, uint8_t ligne, uint8_t encre, uint16_t numero) GXAPI;  /* page des textes (256+ : salles) */
void texte_copie(char *dest, uint16_t numero, uint8_t max) GXAPI;  /* texte de la page des textes -> RAM */

/* ---- encres du panneau (mode 1) ---- */
#define E_FOND  0
#define E_OR    1
#define E_CREME 2
#define E_ROUGE 3

/* ---- lignes du panneau ---- */
#define PAN_HAUT   144     /* première ligne du panneau */
#define PAN_NOM    146     /* nom de la salle, indices, heure */
#define PAN_MSG    159     /* deux lignes de message (13 lignes d'écart) */
#define PAN_INV    187     /* inventaire */

/* ---- objets (src/objets.c) ; NB_OBJ, obj_nom, obj_img... : src/data/enigmes_gen.h ---- */
#define EN_POCHE      0xFF     /* obj_salle : dans l'inventaire */
extern uint8_t obj_salle[NB_OBJ], obj_x[NB_OBJ], obj_y[NB_OBJ];
extern uint8_t inv[4];         /* inv[0] = en main, inv[1..3] = le sac */
void objets_init(void);
uint8_t obj_possede(uint8_t o);
uint8_t obj_en_main(void);
void obj_apparait(uint8_t o);
void obj_consomme(uint8_t o);
void obj_prendre_poser(void);
void obj_tourner(void);
void objets_affiche(void);
void objets_cache(void);
void inventaire_icones(void);

/* ---- le moteur d'aventure (lib/aventure/aventure.c), piloté par assets/enigmes/enquete.txt ---- */
#define FIN_VICTOIRE  1
#define FIN_MINUIT    2
extern uint8_t indices_vus, drap[4], clign_t, clign_on, fumee, fin, mc_niveau;
void aventure_init(void);
void aventure_image(void);
void aventure_minute(void);
void action_tir2(void);
uint8_t verrou(uint8_t cote, uint8_t cas);
uint8_t obstacle(uint8_t x, uint8_t y);
void decor_affiche(void);
void decor_anime(void);
void appliquer_palette(void);
uint8_t salle_sombre(void);
void carnet(void);
uint8_t code_saisie(const uint8_t *bon);
void penalite(uint8_t m);
uint8_t drapeaux_score(void);

/* ---- sons (src/sons.c) : ceux de l'interface ; ceux de l'enquête : son_joue(n) ---- */
void son_init(void);
void son_joue(uint8_t n);
void musique_titre(void);
void musique_theme(void);
void musique_jeu(void);
void musique_tempo(void);
void musique_stop(void);
void son_prendre(void);
void son_poser(void);
void son_indice(void);
void son_ferme(void);
void son_bip(void);
void son_explosion(void);
void son_cloche(void);
void musique_victoire(void);

/* ---- joueurs, difficulté, scores, sauvegarde PicoGX (src/profils.c, src/sauve.asm) ---- */
extern uint8_t joueur, difficulte;
uint8_t sauve_lire(void) GXAPI;
void sauve_ecrire(void) GXAPI;
void profils_init(void);
void qui_joue(void);
void choix_difficulte(void);
void tableau_scores(uint8_t nouveau);
uint8_t enregistrer_score(uint16_t score, uint8_t gagne);

/* ---- src/main.c ---- */
void apres_objet(void);
void entrer(uint8_t n, uint8_t x, uint8_t y);
uint8_t horloge(void);

/* ---- l'état de la partie ---- */
extern uint8_t salle;          /* salle courante */
extern uint8_t cx, cy;         /* position de Clara en 1/8 de case (0-63) */
extern uint8_t minutes;        /* minutes écoulées depuis 23 h 00 */
extern uint16_t images_par_minute;
extern uint8_t indices;

/* ---- src/panneau.c ---- */
void pan_efface(void);
void pan_nom(void);
void pan_heure(void);
void pan_indices(void);
void pan_message(const char *s);
void pan_message_t(uint16_t numero);
void pan_inventaire(void);
void pan_message_obj(const char *debut, uint8_t o);
void pan_heure_a(uint8_t col, uint8_t ligne);

/* ---- src/clara.c ---- */
void clara_init(uint8_t x, uint8_t y);
uint8_t clara_bouge(void);     /* renvoie la sortie franchie + 1, ou 0 */
void clara_affiche(void);
void clara_cache(void);

#endif
