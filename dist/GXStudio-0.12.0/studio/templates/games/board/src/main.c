/*============================================================================
 *  {{NAME}} - modele "ecran fixe / plateau" de GX Studio (C + API gdk)
 *
 *  Un plateau de 10 x 12 cases (tuiles de 16 x 16 pixels). Bobi se deplace
 *  case par case : il ramasse toutes les gemmes, pousse les caisses, evite
 *  les gardes, puis sort par la porte, qui s'ouvre quand la derniere gemme est
 *  prise. Les murs sont les tuiles solides (attribut 1). Tout se place dans
 *  l'editeur de scene (assets/scenes/plateau1.scn), case par case.
 *
 *  Commandes : joystick (une case par appui, ou en continu).
 *==========================================================================*/
#include "gdk.h"

#define CELL_W 64                       /* une case : 64 pixels mode 2 x 16 lignes */
#define CELL_H 16
#define SLIDE  4                        /* images pour passer d'une case a l'autre */

static gdk_actor_t *bobi, *door;
static uint16_t score;
static uint8_t lives, gems_left, won;

static void hud(void)
{
    static char l[5];
    uint8_t i;
    gdk_hud_num(0, score, 7);
    for (i = 0; i < 4; i++) l[i] = i < lives ? '*' : ' ';
    l[4] = 0;
    gdk_hud_text(1, l, 9);
}

/* acteur (hors 'except') sur la case cx, cy, ou 0 */
static gdk_actor_t *actor_on(int8_t cx, int8_t cy, gdk_actor_t *except)
{
    uint8_t i;
    gdk_actor_t *a = gdk_act;
    for (i = 0; i < GDK_ACTORS; i++, a++) {
        if (!a->on || a == except) continue;
        /* case de depart ou d'arrivee d'un acteur qui glisse */
        if ((int8_t)(a->x / CELL_W) == cx && (int8_t)(a->y / CELL_H) == cy) return a;
        if ((int8_t)a->a == cx && (int8_t)a->b == cy) return a;
    }
    return 0;
}

static uint8_t wall(int8_t cx, int8_t cy)
{
    return gdk_solid(cx * CELL_W + 32, cy * CELL_H + 8);
}

/* commence un glissement vers la case voisine (dx, dy) ; a->a, a->b = case d'arrivee */
static void slide(gdk_actor_t *a, int8_t dx, int8_t dy)
{
    a->vx = dx * (CELL_W / SLIDE);
    a->vy = dy * (CELL_H / SLIDE);
    a->a = (uint8_t)(a->x / CELL_W + dx);
    a->b = (uint8_t)(a->y / CELL_H + dy);
    a->t = SLIDE;
}

static uint8_t sliding(gdk_actor_t *a) { return a->t != 0 && (a->vx || a->vy); }

static void slide_step(gdk_actor_t *a)
{
    if (!sliding(a)) return;
    a->x += a->vx;
    a->y += a->vy;
    if (--a->t == 0) { a->vx = a->vy = 0; a->a = a->b = 0xFF; }
}

static void lose_life(void)
{
    const gdk_obj_t *o = gdk_find(K_JOUEUR);
    GX_SOUND(SON_BOOM);
    if (lives) lives--;
    hud();
    bobi->x = o->x;
    bobi->y = o->y;
    bobi->t = 0;
    bobi->vx = bobi->vy = 0;
    bobi->flags = GDK_BLINK;
    bobi->hp = 60;                       /* invulnerable un moment */
}

static void bobi_update(void)
{
    int8_t dx = 0, dy = 0, cx, cy;
    gdk_actor_t *o;
    if (bobi->hp && --bobi->hp == 0) bobi->flags = 0;
    if (sliding(bobi)) { slide_step(bobi); return; }
    if (joy & JOY_LEFT) dx = -1;
    else if (joy & JOY_RIGHT) dx = 1;
    else if (joy & JOY_UP) dy = -1;
    else if (joy & JOY_DOWN) dy = 1;
    if (!dx && !dy) return;
    cx = (int8_t)(bobi->x / CELL_W) + dx;
    cy = (int8_t)(bobi->y / CELL_H) + dy;
    if (wall(cx, cy)) return;
    o = actor_on(cx, cy, bobi);
    if (o) {
        if (o->kind == K_CAISSE) {                   /* pousser la caisse */
            if (wall(cx + dx, cy + dy) || actor_on(cx + dx, cy + dy, 0)) return;
            slide(o, dx, dy);
            GX_SOUND(SON_TIR);
        } else if (o->kind == K_GEMME) {
            score += o->o->p[P_GEMME_POINTS];
            hud();
            GX_SOUND(SON_BONUS);
            o->on = 0;
            if (--gems_left == 0) door->frame = F_PORTE_OUVERTE;
        } else if (o->kind == K_PORTE) {
            if (gems_left) return;
            won = 1;
        } else if (o->kind == K_GARDE) {
            if (!bobi->hp) lose_life();
            return;
        }
    }
    slide(bobi, dx, dy);
    bobi->frame = (bobi->frame == F_BOBI0) ? F_BOBI1 : F_BOBI0;
}

/* gardes : une case toutes les "lenteur" images, demi-tour devant un obstacle ;
 * leur sens (1 ou -1) est garde dans a->w (inutile ici pour les collisions) */
static void guards_update(void)
{
    uint8_t i;
    int8_t cx, cy, dx, dy, dir;
    gdk_actor_t *a = gdk_act, *o;
    for (i = 0; i < GDK_ACTORS; i++, a++) {
        if (!a->on) continue;
        if (a->kind == K_CAISSE) { slide_step(a); continue; }
        if (a->kind != K_GARDE) continue;
        a->frame = (frame_count & 16) ? F_GARDE1 : F_GARDE0;
        if (sliding(a)) { slide_step(a); continue; }
        if (++a->hp < (uint8_t)a->o->p[P_GARDE_LENTEUR]) continue;
        a->hp = 0;
        dir = (int8_t)a->w;
        dx = a->o->p[P_GARDE_SENS] == GARDE_SENS_HORIZONTAL ? dir : 0;
        dy = dx ? 0 : dir;
        cx = (int8_t)(a->x / CELL_W) + dx;
        cy = (int8_t)(a->y / CELL_H) + dy;
        o = actor_on(cx, cy, a);
        if (o == bobi) { if (!bobi->hp) lose_life(); continue; }
        if (wall(cx, cy) || o) a->w = (uint8_t)(-dir);
        else slide(a, dx, dy);
    }
}

static void play(void)
{
    uint8_t i;
    const gdk_obj_t *ob;
    gdk_actor_t *a;
    score = 0;
    lives = 3;
    for (;;) {
        gdk_scene_set(GDK_SCENE(SCN_PLATEAU1));
        gdk_actors_clear();
        gx_spr_hide(15);
        gdk_screen_plain();
        gdk_map_draw();
        gems_left = 0;
        won = 0;
        bobi = door = 0;
        for (i = 0; i < gdk_scn->nobj; i++) {
            ob = &gdk_scn->obj[i];
            switch (ob->kind) {
            case K_JOUEUR: a = bobi = gdk_actor_from(ob, F_BOBI0); break;
            case K_GEMME: a = gdk_actor_from(ob, F_GEMME); gems_left++; break;
            case K_CAISSE: a = gdk_actor_from(ob, F_CAISSE); break;
            case K_PORTE: a = door = gdk_actor_from(ob, F_PORTE); break;
            case K_GARDE: a = gdk_actor_from(ob, F_GARDE0); break;
            default: a = 0;
            }
            if (a) { a->zoom = ZOOM_X4Y1; a->a = a->b = 0xFF; a->t = 0; a->hp = 0; a->w = 1; }
        }
        if (!bobi || !door) return;          /* scene incomplete */
        if (!gems_left) door->frame = F_PORTE_OUVERTE;
        hud();
        gdk_hud_show(0, 32, -8);
        gdk_hud_show(1, 560, -8);
        GX_SOUND(MUSIQUE);
        while (!won) {
            gx_wait_frame();
            gx_spr_update();
            gx_read_joy();
            bobi_update();
            guards_update();
            gdk_actors_draw();
            if (lives == 0) {
                gdk_hud_text(2, "FINI", 1);
                gdk_hud_show(2, 256, 90);
                gx_wait_frames(150);
                return;
            }
        }
        gdk_hud_text(2, "BIEN", 1);
        gdk_hud_show(2, 256, 90);
        GX_SOUND(SON_BONUS);
        gx_wait_frames(120);
        gx_spr_hide(15);
    }
}

void main(void)
{
    gx_init();
    gx_palette(pal_screen);
    gx_sprite_palette(pal_sprites);
    for (;;) {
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
}
