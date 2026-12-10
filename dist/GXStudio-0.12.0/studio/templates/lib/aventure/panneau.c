/*============================================================================
 * (c) 2026 ALONSO Stéphane [Fanou]
 * Moteur d'aventure isométrique de GX Studio - lib/aventure/panneau.c : le panneau du bas (mode 1, 40 colonnes)
 *
 *   ligne 146 : nom de la salle (or), indices trouvés (rouge), heure (or)
 *   lignes 159 et 172 : message (crème), deux lignes de 40 colonnes
 *   ligne 187 : inventaire « Main: ...  Sac: ... »
 * Le texte est écrit par pan_texte (assembleur) : chaînes UTF-8 avec accents.
 * Les textes fixes sont dans une page à eux : pan_texte_t / pan_message_t.
 * Caractères spéciaux de la police : ¤ = loupe (indices), § = sablier (heure).
 *==========================================================================*/
#include "jeu.h"

static char tampon[8];

/* panneau vide, avec son trait doré en haut */
void pan_efface(void)
{
    ecran_remplit(PAN_HAUT, 56, 0);
    ecran_remplit(PAN_HAUT + 1, 1, 0xF0);  /* encre 1 (or) ; pas la ligne 144, qui change d encres */
}

void pan_nom(void)
{
    ecran_remplit(PAN_NOM, 12, 0);
    pan_texte_t(0, PAN_NOM, E_OR, T_SALLE_NOM_0 + salle);
    pan_indices();
    pan_heure();
}

void pan_indices(void)
{
    tampon[0] = (char)0xC2;                /* ¤ en UTF-8 : la loupe */
    tampon[1] = (char)0xA4;
    tampon[2] = '0' + indices;
    tampon[3] = '/';
    tampon[4] = '0' + NB_INDICES;       /* nombre d'indices de l'enquête (8 au plus) */
    tampon[5] = 0;
    pan_texte(27, PAN_NOM, E_ROUGE, tampon);
}

/* heure affichée : 23:MM, puis 00:00 à minuit */
void pan_heure(void)
{
    pan_heure_a(34, PAN_NOM);
}

void pan_heure_a(uint8_t col, uint8_t ligne)
{
    uint8_t h = 23, m = minutes;
    if (m >= 60) { h = 0; m = 0; }
    tampon[0] = (char)0xC2;                /* § en UTF-8 : le sablier */
    tampon[1] = (char)0xA7;
    tampon[2] = '0' + h / 10;
    tampon[3] = '0' + h % 10;
    tampon[4] = ':';
    tampon[5] = '0' + m / 10;
    tampon[6] = '0' + m % 10;
    tampon[7] = 0;
    pan_texte(col, ligne, (minutes >= 55) ? E_ROUGE : E_OR, tampon);
}

void pan_message(const char *s)
{
    ecran_remplit(PAN_MSG, 26, 0);
    pan_texte(0, PAN_MSG, E_CREME, s);
}

/* message tiré de la page des textes (numéro T_... de src/data/textes.h ou src/data/salles_gen.h) */
void pan_message_t(uint16_t numero)
{
    ecran_remplit(PAN_MSG, 26, 0);
    pan_texte_t(0, PAN_MSG, E_CREME, numero);
}

/* « Vous prenez : Lampe torche » */
void pan_message_obj(const char *debut, uint8_t o)
{
    static char msg[48];
    uint8_t i = 0;
    const char *p;
    for (p = debut; *p; p++) msg[i++] = *p;
    texte_copie(msg + i, obj_nom[o], 47 - i);
    pan_message(msg);
}

/* inventaire : icône et nom de l'objet en main, icônes du sac (sprites) */
void pan_inventaire(void)
{
    ecran_remplit(PAN_INV, 12, 0);
    pan_texte(0, PAN_INV, E_OR, "Main:");
    pan_texte_t(8, PAN_INV, E_CREME, obj_nom[inv[0]]);
    pan_texte(22, PAN_INV, E_OR, "Sac:");
    if (!inv[1])
        pan_texte(27, PAN_INV, E_CREME, "-");
    inventaire_icones();
}
