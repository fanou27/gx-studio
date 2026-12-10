/*============================================================================
 *  {{NAME}} - modele "aventure point & click" de GX Studio (C + API gdk)
 *
 *  Chaque piece est une scene (assets/scenes/salle1.scn, salle2.scn...) : un
 *  decor en tuiles et, places dans l'editeur de scene :
 *    - des zones "marche" : la ou Lea peut marcher (walk boxes) ;
 *    - des zones "regard" : ce qu'on peut regarder (nom + texte) ;
 *    - des zones "sortie" : vers une autre scene (@scene), avec un objet
 *      eventuellement necessaire (besoin) ;
 *    - des objets "chose" : ce qu'on peut prendre (nom + texte).
 *  Le bas de l'ecran (lignes 160 a 199) sert aux textes.
 *
 *  Commandes : joystick = curseur ; TIR 1 = aller / regarder / prendre /
 *  sortir ; TIR 2 = choisir un objet de l'inventaire.
 *==========================================================================*/
#include "gdk.h"

#define TEXT_Y   164                    /* zone de texte */
#define CURSOR   12                     /* sprite du curseur */
#define INV_MAX  8
#define TAKEN_MAX 16

static gdk_actor_t *lea;
static int16_t cur_x, cur_y, tgt_x, tgt_y;
static uint8_t walking, face_left;
static const gdk_obj_t *act_obj;        /* action a faire en arrivant */
static const gdk_zone_t *act_zone;
static const char *inv[INV_MAX];
static uint8_t inv_n, inv_sel;
static const gdk_obj_t *taken[TAKEN_MAX];
static uint8_t taken_n;

static uint8_t same(const char *a, const char *b)
{
    while (*a && *a == *b) { a++; b++; }
    return *a == *b;
}

static uint8_t has(const char *name)
{
    uint8_t i;
    if (!name || !*name) return 1;
    for (i = 0; i < inv_n; i++) if (same(inv[i], name)) return 1;
    return 0;
}

static uint8_t was_taken(const gdk_obj_t *o)
{
    uint8_t i;
    for (i = 0; i < taken_n; i++) if (taken[i] == o) return 1;
    return 0;
}

static void say(const char *s) { gdk_textbox(TEXT_Y, 4, s, 15); }

/* les pieds de Lea (milieu bas du sprite) sont-ils dans une zone de marche ? */
static uint8_t walkable(int16_t x, int16_t y)
{
    return gdk_zone_at(x + 32, y + 30, Z_MARCHE) != 0;
}

/* entre dans une scene ; x, y : position de Lea (ou celle de l'objet joueur) */
static void enter(const gdk_scene_t *s, int16_t x, int16_t y)
{
    uint8_t i;
    const gdk_obj_t *o;
    gdk_actor_t *a;
    gdk_scene_set(s);
    gdk_actors_clear();
    gdk_screen_plain();
    gdk_map_draw();
    lea = gdk_actor_new(K_JOUEUR, x, y, F_LEA0);
    for (i = 0; i < gdk_scn->nobj; i++) {
        o = &gdk_scn->obj[i];
        if (o->kind == K_JOUEUR) {
            if (x < 0) { lea->x = o->x; lea->y = o->y; }
        } else if (o->kind == K_CHOSE && !was_taken(o)) {
            a = gdk_actor_from(o, (uint8_t)o->p[P_CHOSE_IMAGE] == CHOSE_IMAGE_LIVRE ? F_LIVRE : F_CLE);
            if (a) { a->w = 48; a->h = 24; }
        }
    }
    walking = 0;
    act_obj = 0;
    act_zone = 0;
    say("");
}

static void go(int16_t x, int16_t y)
{
    tgt_x = x - 32;                     /* x, y : point vise par les pieds */
    tgt_y = y - 30;
    walking = 1;
}

/* arrivee : faire l'action demandee */
static void arrived(void)
{
    gdk_actor_t *a;
    uint8_t i;
    walking = 0;
    if (act_obj) {
        for (i = 0, a = gdk_act; i < GDK_ACTORS; i++, a++)
            if (a->on && a->o == act_obj) a->on = 0;
        if (inv_n < INV_MAX) inv[inv_n++] = GDK_TEXT(act_obj->p[P_CHOSE_NOM]);
        if (taken_n < TAKEN_MAX) taken[taken_n++] = act_obj;
        inv_sel = inv_n - 1;
        say(GDK_TEXT(act_obj->p[P_CHOSE_TEXTE]));
        GX_SOUND(SON_BONUS);
        act_obj = 0;
    } else if (act_zone) {
        const gdk_zone_t *z = act_zone;
        act_zone = 0;
        if (z->kind == Z_REGARD) say(GDK_TEXT(z->p[P_REGARD_TEXTE]));
        else if (z->kind == Z_SORTIE) {
            if (!has(GDK_TEXT(z->p[P_SORTIE_BESOIN]))) { say("C'EST FERME. IL MANQUE QUELQUE CHOSE..."); return; }
            if (z->p[P_SORTIE_SCENE]) enter(GDK_SCENE(z->p[P_SORTIE_SCENE]), (int16_t)z->p[P_SORTIE_X], (int16_t)z->p[P_SORTIE_Y]);
        }
    }
}

static void lea_update(void)
{
    int8_t dx, dy;
    if (!walking) { lea->frame = face_left ? F_LEA_G0 : F_LEA0; return; }
    dx = gdk_toward(lea->x, tgt_x, 4);
    dy = gdk_toward(lea->y, tgt_y, 2);
    if (!dx && !dy) { arrived(); return; }
    if (dx < 0) face_left = 1;
    if (dx > 0) face_left = 0;
    if (walkable(lea->x + dx, lea->y + dy)) { lea->x += dx; lea->y += dy; }
    else if (dx && walkable(lea->x + dx, lea->y)) lea->x += dx;
    else if (dy && walkable(lea->x, lea->y + dy)) lea->y += dy;
    else { arrived(); return; }                     /* bloque : on fait l'action d'ici */
    lea->frame = face_left ? ((frame_count & 8) ? F_LEA_G1 : F_LEA_G0) : ((frame_count & 8) ? F_LEA1 : F_LEA0);
}

/* clic (TIR 1) au point du curseur */
static void click(void)
{
    uint8_t i;
    gdk_actor_t *a;
    const gdk_zone_t *z;
    int16_t px = cur_x + 8, py = cur_y + 2;          /* pointe du curseur */
    for (i = 0, a = gdk_act; i < GDK_ACTORS; i++, a++) {
        if (!a->on || a->kind != K_CHOSE) continue;
        if (px >= a->x && px < a->x + 64 && py >= a->y && py < a->y + 32) {
            act_obj = a->o;
            act_zone = 0;
            go(a->x + 32, a->y + 30);
            return;
        }
    }
    z = gdk_zone_at(px, py, 0);
    if (z && z->kind != Z_MARCHE) {
        act_zone = z;
        act_obj = 0;
        if (z->kind == Z_REGARD) say(GDK_TEXT(z->p[P_REGARD_NOM]));
        go(z->x + (int16_t)(z->w >> 1), z->y + (int16_t)z->h);
        return;
    }
    act_obj = 0;
    act_zone = 0;
    if (gdk_zone_at(px, py, Z_MARCHE)) go(px, py);
}

static void show_inventory(void)
{
    static char buf[24];
    const char *n;
    uint8_t i = 0;
    if (!inv_n) { say("LES POCHES SONT VIDES."); return; }
    inv_sel = (inv_sel + 1) % inv_n;
    n = "OBJET : ";
    while (*n) buf[i++] = *n++;
    n = inv[inv_sel];
    while (*n && i < 22) buf[i++] = *n++;
    buf[i] = 0;
    say(buf);
}

static void play(void)
{
    inv_n = inv_sel = taken_n = 0;
    cur_x = 288; cur_y = 80;
    enter(GDK_SCENE(SCN_SALLE1), -1, 0);
    say("BIENVENUE ! DEPLACE LE CURSEUR ET APPUIE SUR TIR.");
    GX_SOUND(MUSIQUE);
    for (;;) {
        gx_wait_frame();
        gx_spr_update();
        gx_read_joy();
        if ((joy & JOY_LEFT) && cur_x > 0) cur_x -= 6;
        if ((joy & JOY_RIGHT) && cur_x < 600) cur_x += 6;
        if ((joy & JOY_UP) && cur_y > 0) cur_y -= 3;
        if ((joy & JOY_DOWN) && cur_y < 156) cur_y += 3;
        if (joy_new & JOY_FIRE1) click();
        if (joy_new & JOY_FIRE2) show_inventory();
        lea_update();
        gdk_actors_draw();
        gx_spr_set(CURSOR, cur_x, cur_y, F_CURSEUR, ZOOM_X4Y2);
    }
}

void main(void)
{
    gx_init();
    gx_palette(pal_screen);
    gx_sprite_palette(pal_sprites);
    gdk_screen_plain();
    gx_spr_hide_all();
    gx_spr_update();
    gx_ink(15);
    gx_text(2, 70, "{{NAME_UPPER}}");
    gx_ink(11);
    gx_text(2, 110, "APPUIE SUR TIR");
    do { gx_wait_frame(); gx_read_joy(); gdk_rand(); } while (!(joy_new & JOY_FIRE));
    play();
}
