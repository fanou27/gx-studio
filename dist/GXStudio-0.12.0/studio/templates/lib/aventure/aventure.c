/*============================================================================
 * (c) 2026 ALONSO Stéphane [Fanou]
 * Moteur d'aventure isométrique de GX Studio - lib/aventure/aventure.c : le moteur d'aventure (enquête, pièges, décors)
 *
 * Ce fichier ne connaît AUCUNE énigme : tout vient des tables produites par
 * lib/aventure/outils/GenEnigmes.java à partir de assets/enigmes/enquete.txt (src/data/enigmes_gen.c).
 * Changer l'enquête = changer le fichier texte, pas ce code.
 *
 * Une règle : QUAND (événement) + SI (conditions) + ALORS (actions).
 *   quand tir2      Tir 2 relâché dans la zone : la PREMIÈRE règle qui convient agit,
 *                   sinon un cartel de salles.txt, sinon « rien d'intéressant ».
 *   quand sortie    Clara pousse une porte : TOUTES les règles qui conviennent agissent ;
 *                   l'action « bloque » l'empêche de passer.
 *   quand position  à chaque image où Clara est dans la zone : la première qui convient.
 *   quand periode   toutes les N images passées dans la salle.
 *   quand heure     à la minute MM (n'importe quelle salle).
 * Conditions et actions sont des listes d'octets terminées par 0 :
 *   condition = code, argument (code pair = « non ... »)
 *   action    = code, puis 0 à 4 octets selon l'action (voir agir()).
 * Coût : quelques règles par salle, lues seulement dans la salle courante (table
 * enigmes[salle]) ; à chaque image, seules les règles « position » et « periode ».
 *==========================================================================*/
#include "jeu.h"

#define SPR_DEC 8              /* sprites 8 à 10 : les décors animés */

uint8_t indices_vus;           /* bit i : indice i trouvé */
uint8_t drap[4];               /* les drapeaux de l'enquête (32 au plus) */
uint8_t clign_t;               /* phase du « clignotant » : vrai de 0 à CLIGN_ON-1 */
uint8_t clign_on = 1;
uint8_t fumee;                 /* images d'écran noir restantes (action « noir ») */
uint8_t fin;                   /* FIN_VICTOIRE ou FIN_MINUIT */
uint8_t mc_niveau;             /* étage du monte-charge (indice dans etage_salle) */
static uint8_t anim, periode_t, bloque, change;
static uint16_t pal_tmp[16];

#define DRAP(f)  (drap[(f) >> 3] & (1 << ((f) & 7)))

/* ----------------------------------------------------------- conditions */
static uint8_t vrai(const uint8_t *c)
{
    uint8_t op, a, v, non;
    while ((op = *c++) != 0) {
        a = *c++;
        non = !(op & 1);                       /* les codes pairs : « non ... » */
        switch (op - non) {
        case C_DRAP:   v = DRAP(a) != 0; break;
        case C_IND:    v = (indices_vus & (1 << a)) != 0; break;
        case C_MAIN:   v = obj_en_main() == a; break;
        case C_POSS:   v = obj_possede(a); break;
        case C_CLIGN:  v = clign_on; break;
        default:       v = (joy & a) != 0; break;      /* C_POUSSE */
        }
        if (v == non)
            return 0;
    }
    return 1;
}

static uint8_t dans(const regle_t *r)
{
    return cx >= r->x0 && cx <= r->x1 && cy >= r->y0 && cy <= r->y1;
}

/* --------------------------------------------------------------- actions */
void penalite(uint8_t m)
{
    minutes += m;
    if (minutes > DUREE)
        minutes = DUREE;
    pan_heure();
}

static void indice(uint8_t i)
{
    if (!(indices_vus & (1 << i))) {
        indices_vus |= 1 << i;
        indices++;
        pan_indices();
        son_indice();
    }
    pan_message_t(ind_court[i]);
}

/* le monte-charge : étage suivant, ou au hasard (jamais le même) */
static void etage(uint8_t hasard)
{
#if NB_ETAGES
    uint8_t dest;
    if (!hasard)
        dest = mc_niveau == NB_ETAGES - 1 ? 0 : mc_niveau + 1;
    else {
        dest = mc_niveau;
        while (dest == mc_niveau)
            dest = gx_rand() % NB_ETAGES;
    }
    mc_niveau = dest;
    pan_message_t(tx_etage[dest]);
#else
    (void)hasard;
#endif
}

/* exécute une liste d'actions ; renvoie 0 si elle s'arrête (code faux) */
static uint8_t agir(const uint8_t *a)
{
    uint8_t op, x;
    while ((op = *a++) != 0) {
        switch (op) {
        case A_MSG:       pan_message_t(a[0] | (a[1] << 8)); a += 2; break;
        case A_INDICE:    indice(*a++); break;
        case A_DRAP:      x = *a++; drap[x >> 3] |= 1 << (x & 7); change = 1; break;
        case A_EFFACE:    x = *a++; drap[x >> 3] &= ~(1 << (x & 7)); change = 1; break;
        case A_APPARAIT:  obj_apparait(*a++); objets_affiche(); change = 1; break;
        case A_CONSOMME:  obj_consomme(*a++); pan_inventaire(); change = 1; break;
        case A_SON:       son_joue(*a++); break;
        case A_PENALITE:  penalite(*a++); break;
        case A_VA:        entrer(a[0], a[1], a[2]); a += 3; break;
        case A_PLACE:     if (a[0] != 255) cx = a[0];
                          if (a[1] != 255) cy = a[1];
                          a += 2; break;
        case A_BLOQUE:    bloque = 1; break;
        case A_NOIR:      fumee = *a++; apres_objet(); break;
        case A_ATTENTE:   gx_wait_frames(*a++); break;
        case A_ETAGE:     etage(*a++); break;
        case A_CODE:      if (!code_saisie(a)) return 0;
                          a += 4; break;
        case A_VICTOIRE:  fin = FIN_VICTOIRE; break;
        case A_DEFAITE:   fin = FIN_MINUIT; break;
        }
    }
    return 1;
}

/* une règle qui convient : ses actions, puis les décors si l'état a changé */
static void lancer(const regle_t *r)
{
    change = 0;
    agir(r->alors);
    if (change)
        decor_affiche();
}

/* ----------------------------------------------------------------- Tir 2 */
/* les cartels de la salle (lignes « info » de assets/salles/salles.txt) */
static uint8_t cartel_ici(void)
{
    const salle_t *sa = salles[salle];
    const info_t *in = sa->infos;
    uint8_t i;
    for (i = 0; i < sa->ninfos; i++, in++)
        if (cx >= in->x0 && cx <= in->x1 && cy >= in->y0 && cy <= in->y1) {
            pan_message_t(in->texte);
            return 1;
        }
    return 0;
}

void action_tir2(void)
{
    const enigme_salle_t *e = enigmes[salle];
    const regle_t *r;
    uint8_t i, m;
    if (e)
        for (i = e->nregles, r = e->regles; i; i--, r++)
            if (r->quand == Q_TIR2 && dans(r) && vrai(r->si)) {
                lancer(r);
                return;
            }
    if (cartel_ici())
        return;
    m = obj_en_main();
    if (m)
        pan_message_obj("Rien à faire ici avec : ", m);
    else
        pan_message_t(TX_RIEN);
}

/* ------------------------------------------------------------- les portes */
/* renvoie 1 si la sortie (côté c, case k) de la salle courante est bloquée */
uint8_t verrou(uint8_t c, uint8_t k)
{
    const enigme_salle_t *e = enigmes[salle];
    const regle_t *r;
    uint8_t i;
    bloque = 0;
    if (e)
        for (i = e->nregles, r = e->regles; i; i--, r++)
            if (r->quand == Q_SORTIE && r->x0 == c && r->y0 == k && vrai(r->si))
                lancer(r);
    return bloque;
}

/* cases bloquées en plus de celles de salles.txt (feu, personnage, bombe...) */
uint8_t obstacle(uint8_t x, uint8_t y)
{
    const enigme_salle_t *e = enigmes[salle];
    const obst_t *o;
    uint8_t i;
    if (!e)
        return 0;
    x >>= 3; y >>= 3;
    for (i = e->nobst, o = e->obst; i; i--, o++)
        if (x >= o->x0 && x <= o->x1 && y >= o->y0 && y <= o->y1 && vrai(o->si))
            return 1;
    return 0;
}

/* ------------------------------------------------------- à chaque image */
void aventure_image(void)
{
    const enigme_salle_t *e;
    const regle_t *r;
    uint8_t i, on, s, p, pmax = 0;

    /* le clignotant tourne tout le temps ; les encres ne changent que dans la salle */
    if (++clign_t >= CLIGN_TOUR)
        clign_t = 0;
    on = clign_t < CLIGN_ON;
    if (on != clign_on) {
        clign_on = on;
        if (enigmes[salle] && enigmes[salle]->nencres)
            apres_objet();
    }
    if (fumee && --fumee == 0)
        apres_objet();

    e = enigmes[salle];
    if (!e)
        return;
    /* les pièges : la première règle « position » qui convient */
    for (i = e->nregles, r = e->regles; i; i--, r++)
        if (r->quand == Q_POSITION && dans(r) && vrai(r->si)) {
            s = salle;
            lancer(r);
            if (salle != s)
                return;                        /* (« va » a changé de salle) */
            break;
        }
    /* les règles « periode » de la salle partagent un compteur, qui repart à zéro à la
       plus grande période */
    p = periode_t + 1;
    for (i = e->nregles, r = e->regles; i; i--, r++)
        if (r->quand == Q_PERIODE) {
            if (r->x0 > pmax)
                pmax = r->x0;
            if (p % r->x0 == 0 && vrai(r->si))
                lancer(r);
        }
    if (pmax)
        periode_t = p >= pmax ? 0 : p;
}

/* à chaque minute : les règles « heure », le tempo de la musique */
void aventure_minute(void)
{
    const regle_t *r = regles_heure;
    uint8_t i;
    for (i = nb_regles_heure; i; i--, r++)
        if (r->x0 == minutes && vrai(r->si))
            lancer(r);
    musique_tempo();
}

/* le tempo du thème : urgence, sinon celui de la salle, sinon le tempo normal */
static uint8_t tempo_actuel;
void musique_jeu(void)    { musique_theme(); tempo_actuel = TEMPO_NORMAL; }
void musique_tempo(void)
{
    uint8_t t = TEMPO_NORMAL;
    if (minutes >= TEMPO_URG_MIN)
        t = TEMPO_URG;
    else if (enigmes[salle] && enigmes[salle]->tempo)
        t = enigmes[salle]->tempo;
    if (t != tempo_actuel) {
        tempo_actuel = t;
        gx_sound_tempo(t);
    }
}

/* ------------------------------------------------------------- les décors */
void decor_affiche(void)
{
    const enigme_salle_t *e = enigmes[salle];
    const decor_t *d;
    uint8_t n = SPR_DEC, i, f = (anim >> 3) & 1;
    if (e)
        for (i = e->ndecors, d = e->decors; i && n < SPR_DEC + 3; i--, d++)
            if (vrai(d->si))
                gx_spr_set(n++, d->x * 4, d->y, f ? d->img1 : d->img0, d->zoom);
    while (n < SPR_DEC + 3)
        gx_spr_hide(n++);
}

/* appelé à chaque image : les décors à deux images alternent toutes les 8 images */
void decor_anime(void)
{
    anim++;
    if ((anim & 7) == 0 && enigmes[salle] && enigmes[salle]->anime)
        decor_affiche();
}

/* ------------------------------------------------------------- la palette */
/* dans le noir sans la lampe : couleurs divisées par 4 ; action « noir » : tout noir ;
   puis les encres qui changent (règles [encre]) */
void appliquer_palette(void)
{
    const salle_t *sa = salles[salle];
    const enigme_salle_t *e = enigmes[salle];
    const encre_t *en;
    uint8_t i, sombre = sa->noir && !(OBJ_LAMPE && obj_possede(OBJ_LAMPE));
    uint16_t c;
    for (i = 0; i < 16; i++) {
        c = sa->palette[i];
        if (fumee)
            c = 0;
        else if (sombre)
            c = (c >> 2) & 0x0333;             /* G, R, B divisés par 4 */
        pal_tmp[i] = c;
    }
    if (e && !fumee)
        for (i = e->nencres, en = e->encres; i; i--, en++)
            if (vrai(en->si))
                pal_tmp[en->encre] = en->couleur;
    salle_palette(pal_tmp);
}

uint8_t salle_sombre(void)
{
    return salles[salle]->noir && !(OBJ_LAMPE && obj_possede(OBJ_LAMPE));
}

/* ------------------------------------------------------- carnet d'enquête */
/* Tir 2 maintenu : écran du carnet (mode 1), Haut / Bas pour choisir un
   indice trouvé, Tir 1 pour reprendre. Le temps est arrêté. */
void carnet(void)
{
    uint8_t sel = 0, i, y, chg = 1;
    gx_spr_hide_all();
    gx_spr_update();
    ecran_remplit(0, 200, 0);
    gx_raster_start(raster_texte);
    pan_texte_t(0, 2, E_OR, T_CARNET_D_ENQUETE);
    pan_texte_t(19, 2, E_CREME, T_HAUT_BAS_TIR_1);
    ecran_remplit(15, 1, 0xF0);
    for (i = 0; i < 8 && !(indices_vus & (1 << i)); i++);
    sel = i < 8 ? i : 0;
    for (;;) {
        if (chg) {
            chg = 0;
            for (i = 0; i < 8; i++) {
                y = 18 + i * 12;
                ecran_remplit(y, 12, 0);
                if (indices_vus & (1 << i)) {
                    pan_texte(0, y, E_ROUGE, i == sel ? ">" : " ");
                    pan_texte_t(2, y, i == sel ? E_OR : E_CREME, ind_titre[i]);
                } else if (i < NB_INDICES)
                    pan_texte(2, y, E_CREME, ". . .");
            }
            ecran_remplit(116, 1, 0xF0);
            ecran_remplit(118, 82, 0);                     /* 6 lignes de 40 colonnes */
            if (indices_vus & (1 << sel))
                pan_texte_t(0, 119, E_CREME, ind_long[sel]);
            else
                pan_texte_t(0, 119, E_CREME, T_AUCUN_INDICE_POUR_L);
        }
        gx_wait_frame();
        gx_read_joy();
        if (joy_new & JOY_FIRE1)
            break;
        if (joy_new & (JOY_UP | JOY_DOWN)) {
            i = sel;
            do {
                i = (joy_new & JOY_UP) ? (i + 7) & 7 : (i + 1) & 7;
            } while (i != sel && !(indices_vus & (1 << i)));
            if (i != sel) { sel = i; chg = 1; }
        }
    }
    while (joy & JOY_FIRE) { gx_wait_frame(); gx_read_joy(); }
}

/* ------------------------------------------------------- le clavier à code */
static uint8_t chiffre[4];

/* le panneau du clavier, une fois ; ensuite seuls les chiffres sont redessinés
   (redessiner les deux lignes prend plusieurs images : un appui bref serait perdu) */
static void code_cadre(void)
{
    ecran_remplit(PAN_MSG, 26, 0);
    pan_texte_t(0, PAN_MSG, E_CREME, TX_CODE_TITRE);
    pan_texte_t(0, PAN_MSG + 13, E_CREME, T_GAUCHE_DROITE_HAUT_BAS);
}

static void code_affiche(uint8_t pos)
{
    uint8_t i;
    for (i = 0; i < 4; i++)
        pan_car(30 + i * 2, PAN_MSG, i == pos ? E_ROUGE : E_OR, '0' + chiffre[i]);
}

/* saisie d'un code à 4 chiffres (bon : les 4 octets de la règle). Renvoie 1 si c'est le
   bon. Tir 2 : renoncer ; code faux : pénalité, on peut réessayer. */
uint8_t code_saisie(const uint8_t *bon)
{
    uint8_t pos = 0, i;
    for (i = 0; i < 4; i++)
        chiffre[i] = 0;
    code_cadre();
    code_affiche(pos);
    do { gx_wait_frame(); gx_read_joy(); } while (joy & JOY_FIRE);
    for (;;) {
        gx_wait_frame();
        gx_read_joy();
        if (horloge() || minutes >= DUREE)
            return 0;
        if (joy_new & JOY_LEFT)  { pos = (pos + 3) & 3; son_bip(); code_affiche(pos); }
        if (joy_new & JOY_RIGHT) { pos = (pos + 1) & 3; son_bip(); code_affiche(pos); }
        if (joy_new & JOY_UP)    { chiffre[pos] = chiffre[pos] == 9 ? 0 : chiffre[pos] + 1; son_bip(); code_affiche(pos); }
        if (joy_new & JOY_DOWN)  { chiffre[pos] = chiffre[pos] == 0 ? 9 : chiffre[pos] - 1; son_bip(); code_affiche(pos); }
        if (joy_new & JOY_FIRE2) {
            pan_message_t(TX_CODE_RENONCE);
            return 0;
        }
        if (joy_new & JOY_FIRE1) {
            if (chiffre[0] == bon[0] && chiffre[1] == bon[1] && chiffre[2] == bon[2] && chiffre[3] == bon[3])
                return 1;
            son_ferme();
            penalite(CODE_PENALITE);
            pan_message_t(TX_CODE_FAUX);
            gx_wait_frames(60);
            if (minutes >= DUREE)
                return 0;
            code_cadre();
            code_affiche(pos);
        }
    }
}

/* ------------------------------------------------------- nouvelle partie */
void aventure_init(void)
{
    uint8_t i;
    indices_vus = 0;
    for (i = 0; i < 4; i++)
        drap[i] = 0;
    fin = 0;
    fumee = 0;
    clign_t = 0;
    clign_on = 1;
    periode_t = 0;
    mc_niveau = ETAGE_DEPART;
}

/* score : drapeaux qui comptent (ceux qui ne sont pas « sans score ») */
uint8_t drapeaux_score(void)
{
    uint8_t i, v, n = 0;
    for (i = 0; i < 4; i++)
        for (v = drap[i] & drap_score[i]; v; v >>= 1)
            n += v & 1;
    return n;
}
