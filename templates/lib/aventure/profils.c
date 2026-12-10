/*============================================================================
 * (c) 2026 ALONSO Stéphane [Fanou]
 * Moteur d'aventure isométrique de GX Studio - lib/aventure/profils.c : joueurs, difficulté, scores (PicoGX)
 *
 * La sauvegarde (256 octets) est lue au démarrage et écrite après chaque
 * partie sur la carte SD de la PicoGX (src/sauve.asm). Sans PicoGX, le jeu
 * marche avec des profils vides et les scores « d'usine ».
 *   4 profils : nom (8 lettres), record, difficultés gagnées, parties jouées
 *   10 meilleurs scores : nom, score, difficulté, gagnée ou non
 * Écrans (mode 1, manette seule) : Qui joue ?, saisie du nom, difficulté,
 * tableau des scores.
 *==========================================================================*/
#include "jeu.h"

typedef struct {
    uint8_t utilise;
    char nom[8];              /* lettres A-Z, '-' et espaces */
    uint16_t record;
    uint8_t victoires;        /* bit 0 Facile, bit 1 Normal, bit 2 Difficile */
    uint8_t parties;
    uint8_t libre[3];
} profil_t;                   /* 16 octets */

typedef struct {
    char nom[8];
    uint16_t score;
    uint8_t diff;             /* 0 Facile, 1 Normal, 2 Difficile */
    uint8_t gagne;
} ligne_t;                    /* 12 octets */

typedef struct {
    char magic[4];            /* "MAL1" */
    uint8_t version, dernier, diff, libre;
    profil_t prof[4];
    ligne_t sc[10];
    uint8_t vide[62];
    uint16_t somme;           /* calculée par sauve.asm */
} sauve_t;                    /* 256 octets */

extern uint8_t save_ram[256];
#define SV ((sauve_t *)save_ram)

uint8_t joueur;               /* profil choisi (0-3) */
uint8_t difficulte;           /* 0 Facile, 1 Normal, 2 Difficile */

static char buf[44];

/* les scores « d'usine » : dix détectives célèbres */
static const char defaut_noms[10][8] = {
    "POIROT  ", "MAIGRET ", "HOLMES  ", "LUPIN   ", "MARPLE  ",
    "COLOMBO ", "DUPIN   ", "CLOUSEAU", "NESTOR  ", "WATSON  "
};

static void copie(char *d, const char *s, uint8_t n)
{
    while (n--) *d++ = *s++;
}

static void sauve_defaut(void)
{
    uint8_t i;
    for (i = 0; i < 255; i++) save_ram[i] = 0;
    save_ram[255] = 0;
    copie(SV->magic, "MAL1", 4);
    SV->version = 1;
    SV->diff = 1;
    for (i = 0; i < 10; i++) {
        copie(SV->sc[i].nom, defaut_noms[i], 8);
        SV->sc[i].score = 5000 - i * 500;
        SV->sc[i].diff = 1;
        SV->sc[i].gagne = 1;
    }
}

void profils_init(void)
{
    if (!sauve_lire())
        sauve_defaut();
    joueur = SV->dernier & 3;
    difficulte = SV->diff > 2 ? 1 : SV->diff;
}

/* --------------------------------------------------------------- outils */
static void attendre_relache(void)
{
    do { gx_wait_frame(); gx_read_joy(); } while (joy);
}

static void nombre(char *d, uint16_t n, uint8_t chiffres)
{
    while (chiffres--) {
        d[chiffres] = '0' + n % 10;
        n /= 10;
    }
}

static void ecran_texte(uint8_t titre)
{
    gx_spr_hide_all();
    gx_spr_update();
    ecran_remplit(0, 200, 0);
    gx_raster_start(raster_texte);
    pan_texte_t(0, 10, E_OR, titre);
    ecran_remplit(24, 1, 0xF0);
}

/* ---------------------------------------------------------- Qui joue ? */
#define QJ_Y0 40             /* première ligne du menu, 16 lignes d'écart */

static void qj_ligne(uint8_t i)
{
    const profil_t *p = &SV->prof[i];
    uint8_t k;
    ecran_remplit(QJ_Y0 + i * 16, 12, 0);
    buf[0] = '1' + i; buf[1] = '.'; buf[2] = ' ';
    if (i == 4) {
        pan_texte_t(4, QJ_Y0 + i * 16, E_CREME, T_MENU_SCORES);
        return;
    }
    if (!p->utilise) {
        buf[3] = 0;
        pan_texte(4, QJ_Y0 + i * 16, E_CREME, buf);
        pan_texte_t(7, QJ_Y0 + i * 16, E_ROUGE, T_MENU_PLACE_LIBRE);
        return;
    }
    copie(buf + 3, p->nom, 8);
    buf[11] = ' '; buf[12] = ' ';
    nombre(buf + 13, p->record, 5);
    buf[18] = ' '; buf[19] = ' ';
    for (k = 0; k < 3; k++)                  /* F N D : difficultés gagnées */
        buf[20 + k] = (p->victoires & (1 << k)) ? "FND"[k] : '.';
    buf[23] = 0;
    pan_texte(4, QJ_Y0 + i * 16, E_OR, buf);
}

static void qj_curseur(uint8_t sel)
{
    uint8_t i;
    for (i = 0; i < 5; i++)
        pan_car(1, QJ_Y0 + i * 16, E_ROUGE, i == sel ? '>' : ' ');
}

/* saisie du nom : Haut / Bas changent la lettre, Gauche / Droite la place,
   Tir 1 valide ; maintenir Haut ou Bas fait défiler les lettres */
static const char lettres[] = " ABCDEFGHIJKLMNOPQRSTUVWXYZ-";
#define NB_LETTRES 28

static uint8_t idx_lettre(char c)
{
    uint8_t i;
    for (i = 0; i < NB_LETTRES; i++)
        if (lettres[i] == c) return i;
    return 0;
}

static void saisie_nom(uint8_t slot)
{
    char nom[8];
    uint8_t pos = 0, i, l;
    int8_t tempo = 0;
    profil_t *p = &SV->prof[slot];
    for (i = 0; i < 8; i++) nom[i] = ' ';
    nom[0] = 'A';
    ecran_texte(T_MENU_VOTRE_NOM);
    pan_texte_t(0, 150, E_CREME, T_MENU_AIDE_NOM);
    attendre_relache();
    for (;;) {
        for (i = 0; i < 8; i++)
            pan_car(16 + i, 80, i == pos ? E_ROUGE : E_OR, nom[i] == ' ' && i == pos ? '_' : nom[i]);
        for (;;) {
            gx_wait_frame();
            gx_read_joy();
            if (joy & (JOY_UP | JOY_DOWN)) {
                if ((joy_new & (JOY_UP | JOY_DOWN)) || ++tempo >= 6) {
                    tempo = (joy_new & (JOY_UP | JOY_DOWN)) ? -12 : 0;   /* 1er délai plus long */
                    l = idx_lettre(nom[pos]);
                    l = (joy & JOY_UP) ? (l + 1) % NB_LETTRES : (l + NB_LETTRES - 1) % NB_LETTRES;
                    nom[pos] = lettres[l];
                    son_bip();
                    break;
                }
            } else
                tempo = 0;
            if ((joy_new & JOY_RIGHT) && pos < 7) { pos++; if (nom[pos] == ' ') nom[pos] = nom[pos - 1] == ' ' ? ' ' : 'A'; break; }
            if ((joy_new & JOY_LEFT) && pos > 0)  { pos--; break; }
            if (joy_new & JOY_FIRE1) {
                if (nom[0] == ' ') continue;
                p->utilise = 1;
                copie(p->nom, nom, 8);
                p->record = 0;
                p->victoires = 0;
                p->parties = 0;
                son_indice();
                return;
            }
        }
    }
}

/* « Qui joue ? » : renvoie quand un joueur est choisi (variable joueur) */
void qui_joue(void)
{
    uint8_t sel = joueur, i, efface = 0, change = 1;
    for (;;) {
        if (change) {
            ecran_texte(T_MENU_QUI_JOUE);
            pan_texte_t(4, 28, E_CREME, T_MENU_COLONNES);
            for (i = 0; i < 5; i++) qj_ligne(i);
            pan_texte_t(0, 150, E_CREME, T_MENU_AIDE_QJ);
            qj_curseur(sel);
            change = 0;
            attendre_relache();
        }
        gx_wait_frame();
        gx_read_joy();
        if (joy_new & JOY_UP)   { sel = sel ? sel - 1 : 4; qj_curseur(sel); efface = 0; }
        if (joy_new & JOY_DOWN) { sel = sel == 4 ? 0 : sel + 1; qj_curseur(sel); efface = 0; }
        if (joy_new & JOY_FIRE1) {
            if (sel == 4) { tableau_scores(0xFF); change = 1; continue; }
            if (!SV->prof[sel].utilise)
                saisie_nom(sel);
            joueur = sel;
            SV->dernier = sel;
            return;
        }
        if ((joy_new & JOY_FIRE2) && sel < 4 && SV->prof[sel].utilise) {
            if (!efface) {                       /* premier appui : on demande confirmation */
                efface = 1;
                ecran_remplit(170, 12, 0);
                pan_texte_t(0, 170, E_ROUGE, T_MENU_CONFIRME_EFFACE);
            } else {
                SV->prof[sel].utilise = 0;
                sauve_ecrire();
                son_poser();
                change = 1;
                efface = 0;
            }
        }
    }
}

/* ------------------------------------------------------------ difficulté */
void choix_difficulte(void)
{
    uint8_t i, sel = difficulte;
    ecran_texte(T_MENU_DIFFICULTE);
    for (i = 0; i < 3; i++)
        pan_texte_t(4, 50 + i * 30, E_OR, T_DIFF_NOM_0 + i);
    for (i = 0; i < 3; i++)
        pan_texte_t(6, 63 + i * 30, E_CREME, T_DIFF_AIDE_0 + i);
    pan_texte_t(0, 160, E_CREME, T_MENU_AIDE_DIFF);
    attendre_relache();
    for (;;) {
        for (i = 0; i < 3; i++)
            pan_car(1, 50 + i * 30, E_ROUGE, i == sel ? '>' : ' ');
        do {
            gx_wait_frame();
            gx_read_joy();
        } while (!joy_new);
        if (joy_new & JOY_UP)   sel = sel ? sel - 1 : 2;
        if (joy_new & JOY_DOWN) sel = sel == 2 ? 0 : sel + 1;
        if (joy_new & JOY_FIRE1) {
            difficulte = sel;
            SV->diff = sel;
            return;
        }
    }
}

/* ------------------------------------------------------- tableau des scores */
/* nouveau : rang à mettre en valeur (0-9), 0xFF pour aucun */
void tableau_scores(uint8_t nouveau)
{
    uint8_t i, y;
    const ligne_t *l;
    ecran_texte(T_MENU_TABLEAU);
    for (i = 0; i < 10; i++) {
        l = &SV->sc[i];
        y = 34 + i * 14;
        nombre(buf, i + 1, 2);
        buf[2] = '.'; buf[3] = ' ';
        copie(buf + 4, l->nom, 8);
        buf[12] = ' '; buf[13] = ' ';
        nombre(buf + 14, l->score, 5);
        buf[19] = ' '; buf[20] = ' ';
        buf[21] = l->gagne ? '+' : ' ';
        buf[22] = 0;
        pan_texte(2, y, i == nouveau ? E_ROUGE : E_OR, buf);
        pan_texte_t(26, y, i == nouveau ? E_ROUGE : E_CREME, T_DIFF_NOM_0 + l->diff);
    }
    pan_texte_t(0, 178, E_CREME, T_MENU_AIDE_TABLEAU);
    gx_wait_frames(30);
    attendre_relache();
    do { gx_wait_frame(); gx_read_joy(); } while (!(joy_new & JOY_FIRE));
}

/* fin de partie : met à jour le profil et le tableau, écrit la sauvegarde.
   Renvoie le rang obtenu dans le tableau (0-9) ou 0xFF. */
uint8_t enregistrer_score(uint16_t score, uint8_t gagne)
{
    profil_t *p = &SV->prof[joueur];
    uint8_t i, rang = 0xFF;
    if (p->parties < 255) p->parties++;
    if (score > p->record) p->record = score;
    if (gagne) p->victoires |= 1 << difficulte;
    for (i = 0; i < 10; i++)
        if (score > SV->sc[i].score) { rang = i; break; }
    if (rang != 0xFF) {
        for (i = 9; i > rang; i--)
            SV->sc[i] = SV->sc[i - 1];
        copie(SV->sc[rang].nom, p->nom, 8);
        SV->sc[rang].score = score;
        SV->sc[rang].diff = difficulte;
        SV->sc[rang].gagne = gagne;
    }
    sauve_ecrire();
    return rang;
}
