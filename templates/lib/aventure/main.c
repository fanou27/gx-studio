/*============================================================================
 * (c) 2026 ALONSO Stéphane [Fanou]
 * Moteur d'aventure isométrique de GX Studio - lib/aventure/main.c : le déroulement du jeu
 *
 * Titre -> Qui joue ? -> difficulté -> introduction -> partie -> VICTOIRE ou MINUIT
 * -> tableau des scores -> titre.
 * Ce fichier ne connaît aucune énigme : le titre, l'introduction, les fins, la durée et les
 * points viennent de assets/enigmes/enquete.txt ([jeu], [fins]), lu par GenEnigmes ;
 * les salles de assets/salles (GenSalles). Les règles sont jouées par aventure.c.
 * Commandes en partie :
 *   Tir 1 : prendre / poser        Tir 2 (relâché) : lire, examiner, utiliser
 *   Tir 1 + Tir 2 : objet suivant  Tir 2 maintenu 1 s : carnet d'enquête
 * (Premier jeu fait avec ce moteur : Meurtre au Louvre, décembre 2026.)
 *==========================================================================*/
#include "jeu.h"

uint8_t salle;
uint8_t minutes;
uint8_t indices;
uint16_t images_par_minute;
static uint16_t compte_images;
static uint8_t msg_ferme;

/* attend que les boutons soient relâchés, puis un nouvel appui sur Tir */
static void attendre_tir(void)
{
    do { gx_wait_frame(); gx_read_joy(); } while (joy & JOY_FIRE);
    do { gx_wait_frame(); gx_read_joy(); } while (!(joy_new & JOY_FIRE));
}

/* ------------------------------------------------------------ écran titre */
static void titre(void)
{
    gx_spr_hide_all();
    gx_spr_update();
    gx_raster_start(raster_titre);
    titre_dessine();
    musique_titre();
    attendre_tir();
}

/* ---------------------------------------------------------- introduction */
/* page 1 : le titre et l'introduction de l'enquête ([jeu] titre, intro) ; page 2 : les commandes */

static void introduction(void)
{
    uint8_t p;
    for (p = 0; p < 2; p++) {
        ecran_remplit(0, 200, 0);
        gx_raster_start(raster_texte);
        pan_texte_t(0, 8, E_OR, p ? T_COMMENT_JOUER : TX_TITRE);
        ecran_remplit(22, 1, 0xF0);
        pan_texte_t(0, 30, E_CREME, p ? T_INTRO_1 : TX_INTRO);
        pan_texte_t(9, 186, E_ROUGE, T_APPUYEZ_SUR_TIR);
        attendre_tir();
    }
}

/* ----------------------------------------------------- entrée dans une salle */
static uint8_t vues[(NB_SALLES_MAX + 7) / 8];   /* salles visitées (bit par salle) pour le score */

void entrer(uint8_t n, uint8_t x, uint8_t y)
{
#if NB_ETAGES
    uint8_t i;
#endif
    vues[n >> 3] |= 1 << (n & 7);
#if NB_ETAGES
    if (n == SALLE_MC)                   /* on monte dans la cabine : à quel étage est-on ? */
        for (i = 0; i < NB_ETAGES; i++)
            if (etage_salle[i] == salle)
                mc_niveau = i;
#endif
    salle = n;
    clara_cache();
    gx_spr_update();
    objets_cache();
    gx_spr_update();
    salle_dessine(n);
    appliquer_palette();
    musique_tempo();
    clara_init(x, y);
    pan_nom();
    msg_ferme = 0;
    if (salle_sombre())
        pan_message_t(TX_NOIR);
    else
        pan_message_t(T_SALLE_TEXTE_0 + n);
    objets_affiche();
    decor_affiche();
}

/* après avoir pris, posé ou changé d'objet : la lampe éclaire-t-elle ? les trompettes UV ? */
void apres_objet(void)
{
    appliquer_palette();
    decor_affiche();
}

/* tout l'écran de jeu redessiné (après le carnet d'enquête) */
static void redessiner(void)
{
    ecran_remplit(0, 200, 0);
    salle_dessine(salle);
    appliquer_palette();
    pan_efface();
    pan_nom();
    pan_message_t(T_SALLE_TEXTE_0 + salle);
    pan_inventaire();
    gx_raster_start(raster_jeu);
    objets_affiche();
    decor_affiche();
}

/* ----------------------------------------------------------------- horloge */
uint8_t horloge(void)
{
    if (++compte_images < images_par_minute)
        return 0;
    compte_images = 0;
    minutes++;
    pan_heure();
    aventure_minute();                     /* règles « heure », tempo de la musique */
    return minutes >= DUREE;
}

/* ------------------------------------------------------------------ score */
static uint16_t score;
static char ligne[44];

static uint8_t bits(uint8_t v)
{
    uint8_t n = 0;
    while (v) { n += v & 1; v >>= 1; }
    return n;
}

/* indices + drapeaux de l'enquête + salles visitées ([jeu] points)
   + en cas de victoire, des points par seconde de jeu qui restait */
static void calculer_score(uint8_t victoire)
{
    uint16_t sec;
    uint8_t i, v = 0;
    for (i = 0; i < sizeof(vues); i++)
        v += bits(vues[i]);
    score = indices * PTS_INDICE + drapeaux_score() * PTS_DRAPEAU + v * PTS_SALLE;
    if (victoire && minutes < DUREE) {
        sec = (DUREE - minutes) * 60 - compte_images / (images_par_minute / 60);
        score += sec * PTS_SECONDE;
    }
    if (difficulte == 2)
        score += score / 2;                 /* Difficile : x 1,5 */
}

static void ecrire_nombre(char *d, uint16_t n, uint8_t chiffres)
{
    while (chiffres--) {
        d[chiffres] = '0' + n % 10;
        n /= 10;
    }
}

static void afficher_score(uint8_t y)
{
    uint8_t i;
    const char *t = "Score : ";
    for (i = 0; t[i]; i++) ligne[i] = t[i];
    ecrire_nombre(ligne + i, score, 5);
    ligne[i + 5] = 0;
    pan_texte(14, y, E_OR, ligne);
}

/* ------------------------------------------------------------------- fins */
/* minuit : les douze coups sur la salle où l'on se trouve, puis l'explosion */
static void minuit(void)
{
    uint8_t k;
    calculer_score(0);
    pan_message_t(TX_MINUIT_MESSAGE);
    son_cloche();
    for (k = 0; k < 6; k++)
        gx_wait_frames(60);
    gx_spr_hide_all();
    gx_spr_update();
    son_explosion();
    gx_raster_start(raster_texte);
    ecran_remplit(0, 200, 0xFF);           /* le flash de l'explosion (encre 3, rouge) */
    gx_wait_frames(12);
    ecran_remplit(0, 200, 0);
    pan_texte_t(COL_MINUIT_TITRE, 50, E_ROUGE, TX_MINUIT_TITRE);
    for (k = 0; k < NB_MINUIT; k++)
        pan_texte_t(col_minuit[k], 80 + k * 20, E_CREME, tx_minuit[k]);
    afficher_score(140);
    gx_wait_frames(100);
    attendre_tir();
    musique_stop();
    tableau_scores(enregistrer_score(score, 0));
}

/* victoire (action « victoire » d'une règle) */
static void victoire(void)
{
    uint8_t i, m = minutes;
    calculer_score(1);
    gx_spr_hide_all();
    gx_spr_update();
    musique_victoire();
    ecran_remplit(0, 200, 0);
    gx_raster_start(raster_texte);
    pan_texte_t(15, 24, E_OR, T_VICTOIRE);
    ecran_remplit(38, 1, 0xF0);
    /* « La bombe est désamorcée à 23:47. » ([fins] victoire_heure + minutes) */
    {
        texte_copie(ligne, TX_VICTOIRE_HEURE, 36);
        for (i = 0; ligne[i]; i++) ;
        ecrire_nombre(ligne + i, m, 2);
        ligne[i + 2] = '.';
        ligne[i + 3] = 0;
    }
    pan_texte(2, 54, E_CREME, ligne);
    for (i = 0; i < NB_VICTOIRE; i++)
        pan_texte_t(2, 72 + i * 13, E_CREME, tx_victoire[i]);
    pan_texte_t(2, 122, E_ROUGE, TX_VICTOIRE_FIN);
    afficher_score(150);
    pan_texte_t(12, 186, E_OR, T_APPUYEZ_SUR_TIR);
    gx_wait_frames(100);
    attendre_tir();
    musique_stop();
    tableau_scores(enregistrer_score(score, 1));
}

/* ------------------------------------------------------------------- partie */
static void partie(void)
{
    uint8_t s, tenue = 0, saute2 = 0, avant2 = 0;
    const sortie_t *so;

    minutes = 0;
    indices = 0;
    aventure_init();
    for (s = 0; s < sizeof(vues); s++)
        vues[s] = 0;
    objets_init();
    musique_jeu();
    compte_images = 0;
    images_par_minute = images_par_minute_t[difficulte];      /* [jeu] images_par_minute */

    ecran_remplit(0, 200, 0);
    entrer(DEPART_SALLE, DEPART_X, DEPART_Y);
    pan_efface();
    pan_nom();
    pan_message_t(T_SALLE_TEXTE_0 + salle);
    pan_inventaire();
    gx_raster_start(raster_jeu);

    for (;;) {
        gx_wait_frame();
        gx_read_joy();

        /* --- les boutons : Tir 1 à l'appui, Tir 2 au relâché (sauf s'il a été
               maintenu pour le carnet ou combiné avec Tir 1) --- */
        if (joy_new & JOY_FIRE1) {
            if (joy & JOY_FIRE2) {
                obj_tourner();
                pan_inventaire();
                apres_objet();
                saute2 = 1;
            } else
                obj_prendre_poser();
        }
        if (joy & JOY_FIRE2) {
            if ((joy_new & JOY_FIRE2) && (joy & JOY_FIRE1) && !(joy_new & JOY_FIRE1)) {
                /* (si les deux sont pressés dans la même image, Tir 1 a déjà tourné) */
                obj_tourner();
                pan_inventaire();
                apres_objet();
                saute2 = 1;
            }
            if (++tenue == 40 && !saute2) {
                carnet();
                redessiner();
                saute2 = 1;
            }
        } else {
            if (avant2 && !saute2)
                action_tir2();
            tenue = 0;
            saute2 = 0;
        }
        avant2 = (joy & JOY_FIRE2) != 0;

        s = clara_bouge();
        if (s) {
            so = &salles[salle]->sorties[s - 1];
            if (verrou(so->cote, so->cas)) {
                if (!msg_ferme) {
                    son_ferme();
                    msg_ferme = 1;
                }
            } else if (so->vers == VERS_MC) {
#if NB_ETAGES
                entrer(etage_salle[mc_niveau], MC_ARRIVEE_X, MC_ARRIVEE_Y);
#endif
                continue;
            } else if (so->vers && salles[so->vers]) {
                entrer(so->vers, so->ax, so->ay);
                continue;
            }
        } else
            msg_ferme = 0;
        aventure_image();                      /* pièges, périodes, clignotant */
        clara_affiche();
        decor_anime();
        gx_spr_update();
        if (fin == FIN_VICTOIRE) {
            victoire();
            return;
        }
        if (horloge() || minutes >= DUREE || fin == FIN_MINUIT) {
            minuit();
            return;
        }
    }
}

void main(void)
{
    gx_init();
    son_init();
    gx_sprite_palette(pal_sprites);
    profils_init();                        /* sauvegarde PicoGX, ou valeurs par défaut */
    for (;;) {
        titre();
        qui_joue();
        choix_difficulte();
        introduction();
        partie();
    }
}
