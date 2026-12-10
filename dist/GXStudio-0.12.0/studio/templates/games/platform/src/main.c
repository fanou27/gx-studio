/*============================================================================
 *  {{NAME}} - modele "plateforme" de GX Studio (C + API gdk)
 *
 *  Pixo, un petit explorateur, traverse le niveau (assets/scenes/niveau1.scn)
 *  jusqu'au drapeau. Gravite, sauts, collisions avec les tuiles (attribut 1 =
 *  solide, 2 = danger : piques), ennemis qui patrouillent (on les ecrase en
 *  leur sautant dessus), pieces a ramasser. La camera suit Pixo dans les 8
 *  directions (lib/common/scroll8.asm). Seuls les objets proches de l'ecran
 *  vivent (gdk_wake) : le niveau peut en contenir des centaines.
 *
 *  Commandes : gauche / droite, TIR 1 ou haut = sauter.
 *==========================================================================*/
#include "gdk.h"

#define A_BOOM   100
#define GRAVITY  1
#define JUMP     (-11)
#define WALK     6                      /* pixels mode 2 par image */

static gdk_actor_t *hero;
static uint16_t score;
static uint8_t lives, dead, safe, ground, face_left, finished;

static void hud(void)
{
    static char l[5];
    uint8_t i;
    gdk_hud_num(0, score, 7);
    for (i = 0; i < 4; i++) l[i] = i < lives ? '*' : ' ';
    l[4] = 0;
    gdk_hud_text(1, l, 9);
}

/* collisions du heros : boite de 40 x 30 dans le sprite de 64 x 32 */
#define HX0 12
#define HX1 52
#define HY0 2
#define HY1 31

static uint8_t solid_rect(int16_t x, int16_t y)
{
    return gdk_solid(x + HX0, y + HY0) | gdk_solid(x + HX1, y + HY0) |
           gdk_solid(x + HX0, y + HY1) | gdk_solid(x + HX1, y + HY1) |
           gdk_solid(x + HX0, y + 16) | gdk_solid(x + HX1, y + 16);
}

static void lose_life(void)
{
    if (dead || safe) return;
    gdk_actor_new(A_BOOM, hero->x, hero->y, F_BOUM0);
    GX_SOUND(SON_BOOM);
    hero->flags = GDK_HIDE;
    dead = 70;
}

static void hero_update(void)
{
    int8_t step;
    if (dead) {
        if (--dead == 0) {
            const gdk_obj_t *o = gdk_find(K_JOUEUR);
            if (lives) lives--;
            hud();
            hero->x = o ? o->x : 64;            /* retour au depart */
            hero->y = o ? o->y : 100;
            hero->vy = 0;
            hero->flags = GDK_BLINK;
            safe = 90;
        }
        return;
    }
    if (safe && --safe == 0) hero->flags = 0;
    /* horizontal */
    step = 0;
    if (joy & JOY_LEFT) { step = -WALK; face_left = 1; }
    if (joy & JOY_RIGHT) { step = WALK; face_left = 0; }
    if (step && !solid_rect(hero->x + step, hero->y)) hero->x += step;
    /* saut */
    if ((joy_new & (JOY_FIRE1 | JOY_UP)) && ground) {
        hero->vy = JUMP;
        GX_SOUND(SON_SAUT);
    }
    /* gravite : on avance ligne par ligne pour ne pas traverser le sol */
    if (hero->vy < 8) hero->vy += GRAVITY;
    ground = 0;
    if (hero->vy > 0) {
        for (step = hero->vy; step; step--) {
            if (solid_rect(hero->x, hero->y + 1)) { hero->vy = 0; ground = 1; break; }
            hero->y++;
        }
    } else {
        for (step = -hero->vy; step; step--) {
            if (solid_rect(hero->x, hero->y - 1)) { hero->vy = 0; break; }
            hero->y--;
        }
    }
    /* piques, chute dans un trou */
    if ((gdk_flags_at(hero->x + 32, hero->y + HY1 + 1) & 2) || (gdk_flags_at(hero->x + 32, hero->y + 16) & 2) ||
        hero->y > (int16_t)gdk_world_h - 40)
        lose_life();
    /* image */
    if (!ground) hero->frame = face_left ? F_PIXO_SAUT_G : F_PIXO_SAUT;
    else if (joy & (JOY_LEFT | JOY_RIGHT)) hero->frame = face_left ? ((frame_count & 4) ? F_PIXO_G1 : F_PIXO_G0)
                                                                   : ((frame_count & 4) ? F_PIXO1 : F_PIXO0);
    else hero->frame = face_left ? F_PIXO_G0 : F_PIXO0;
}

static void wake_objects(void)
{
    const gdk_obj_t *o;
    gdk_actor_t *a;
    while ((o = gdk_wake(64))) {
        switch (o->kind) {
        case K_BOULON:
            a = gdk_actor_from(o, F_BOULON0);
            if (a) { a->vx = -(int8_t)o->p[P_BOULON_VITESSE]; a->w = 44; a->h = 24; }
            else gdk_sleep(o);
            break;
        case K_PIECE:
            a = gdk_actor_from(o, F_PIECE0);
            if (a) { a->w = 32; a->h = 24; }
            else gdk_sleep(o);
            break;
        case K_DRAPEAU:
            a = gdk_actor_from(o, F_DRAPEAU);
            if (!a) gdk_sleep(o);
            break;
        default:
            gdk_done(o);                    /* (le depart du joueur) */
            break;
        }
    }
}

static void actors_update(void)
{
    uint8_t i;
    gdk_actor_t *a = gdk_act;
    for (i = 0; i < GDK_ACTORS; i++, a++) {
        if (!a->on || a == hero) continue;
        a->t++;
        if (a->kind == A_BOOM) {
            a->frame = a->t < 6 ? F_BOUM0 : F_BOUM1;
            if (a->t > 12) a->on = 0;
            continue;
        }
        if (gdk_offscreen(a, 160)) {        /* trop loin : on l'endort */
            gdk_sleep(a->o);
            a->on = 0;
            continue;
        }
        switch (a->kind) {
        case K_BOULON:
            /* demi-tour contre un mur, au bord du vide, ou au bout de sa ronde */
            if (gdk_solid(a->x + 32 + a->vx * 4, a->y + 16) || !gdk_solid(a->x + 32 + a->vx * 5, a->y + 34) ||
                a->x < a->o->x - (int16_t)a->o->p[P_BOULON_RONDE] || a->x > a->o->x + (int16_t)a->o->p[P_BOULON_RONDE])
                a->vx = -a->vx;
            a->x += a->vx;
            a->frame = (a->t & 8) ? F_BOULON1 : F_BOULON0;
            if (!dead && gdk_overlap(a, hero)) {
                if (hero->vy > 0 && hero->y + 20 < a->y) {      /* ecrase par le dessus */
                    gdk_actor_new(A_BOOM, a->x, a->y, F_BOUM0);
                    GX_SOUND(SON_BOOM);
                    gdk_done(a->o);
                    a->on = 0;
                    hero->vy = -7;
                    score += a->o->p[P_BOULON_POINTS];
                    hud();
                } else lose_life();
            }
            break;
        case K_PIECE:
            a->frame = (a->t & 8) ? F_PIECE1 : F_PIECE0;
            if (!dead && gdk_overlap(a, hero)) {
                GX_SOUND(SON_BONUS);
                score += a->o->p[P_PIECE_POINTS];
                hud();
                gdk_done(a->o);
                a->on = 0;
            }
            break;
        case K_DRAPEAU:
            if (!dead && gdk_overlap(a, hero)) finished = 1;
            break;
        }
    }
}

static void play(void)
{
    const gdk_obj_t *o;
    score = 0;
    lives = 3;
    for (;;) {
        gdk_scene_set(GDK_SCENE(SCN_NIVEAU1));
        gdk_actors_clear();
        gx_spr_hide(15);
        o = gdk_find(K_JOUEUR);
        hero = gdk_actor_new(K_JOUEUR, o ? o->x : 64, o ? o->y : 100, F_PIXO0);
        hero->w = 40; hero->h = 30;
        gdk_camx = hero->x - 288;
        gdk_camy = hero->y - 100;
        gdk_scroll_init();
        dead = finished = face_left = 0;
        safe = 30;
        hud();
        gdk_hud_show(0, 32, 2);
        gdk_hud_show(1, 560, 2);
        GX_SOUND(MUSIQUE);
        while (!finished) {
            gx_wait_frame();
            gdk_scroll_apply();
            gx_spr_update();
            gx_read_joy();
            hero_update();
            gdk_camx = hero->x - 288;               /* la camera suit le heros */
            gdk_camy = hero->y - 100;
            gdk_scroll_to();
            wake_objects();
            actors_update();
            gdk_actors_draw();
            if (dead == 1 && lives == 0) {
                gdk_hud_text(2, "FINI", 1);
                gdk_hud_show(2, 256, 90);
                gx_wait_frames(150);
                return;
            }
        }
        gdk_hud_text(2, "BIEN", 1);
        gdk_hud_show(2, 256, 90);
        GX_SOUND(SON_BONUS);
        gx_wait_frames(150);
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
