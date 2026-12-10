/*============================================================================
 *  {{NAME}} - modele "shoot'em up vertical" de GX Studio (C + API gdk)
 *
 *  La camera monte du bas de la carte vers le haut. Chaque objet place dans
 *  la scene (assets/scenes/niveau1.scn, editeur de scene) apparait quand la
 *  camera arrive a sa hauteur. Le boss, tout en haut, arrete la camera.
 *  Defilement : lib/common/scroll8.asm (au pixel pres grace a l'ASIC).
 *
 *  Commandes : joystick, TIR 1 = tirer.
 *==========================================================================*/
#include "gdk.h"

#define A_SHOT   100
#define A_BULLET 101
#define A_BOOM   102
#define VIEW_H   192                    /* lignes visibles (scroll8 : 24 rangees) */

static gdk_actor_t *ship;
static uint16_t score;
static uint8_t lives, boss_on, dbl, fire_t, safe, dead;

static const int8_t sine[32] = {
    0, 6, 12, 17, 22, 26, 29, 31, 32, 31, 29, 26, 22, 17, 12, 6,
    0, -6, -12, -17, -22, -26, -29, -31, -32, -31, -29, -26, -22, -17, -12, -6
};

static void hud(void)
{
    static char l[5];
    uint8_t i;
    gdk_hud_num(0, score, 7);
    for (i = 0; i < 4; i++) l[i] = i < lives ? '*' : ' ';
    l[4] = 0;
    gdk_hud_text(1, l, 9);
}

static void add_score(uint16_t s) { score += s; gdk_hud_num(0, score, 7); }

static void boom(int16_t x, int16_t y)
{
    gdk_actor_new(A_BOOM, x, y, F_BOUM0);
    GX_SOUND(SON_BOOM);
}

static void shoot(int16_t x, int16_t y, int8_t vx)
{
    gdk_actor_t *s = gdk_actor_new(A_SHOT, x, y, F_TIR);
    if (!s) return;
    s->vx = vx;
    s->vy = -10;
    s->w = 16;
}

/* balle vers le vaisseau (direction approchee) */
static void bullet(int16_t x, int16_t y)
{
    gdk_actor_t *b;
    int16_t dx = ship->x - x;
    b = gdk_actor_new(A_BULLET, x, y, F_BALLE);
    if (!b) return;
    b->vy = 4;
    b->vx = dx > 120 ? 6 : (dx < -120 ? -6 : (dx > 30 ? 3 : (dx < -30 ? -3 : 0)));
    b->w = 16;
    b->h = 8;
}

static void spawn(const gdk_obj_t *o)
{
    gdk_actor_t *a;
    switch (o->kind) {
    case K_DRONE:
        a = gdk_actor_from(o, F_DRONE0);
        if (a) { a->hp = (uint8_t)o->p[P_DRONE_VIE]; a->vy = 2; }
        break;
    case K_TOURELLE:
        a = gdk_actor_from(o, F_TOURELLE);
        if (a) a->hp = (uint8_t)o->p[P_TOURELLE_VIE];
        break;
    case K_BONUS:
        gdk_actor_from(o, F_BONUS);
        break;
    case K_BOSS:
        a = gdk_actor_from(o, F_BOSS0);
        if (a) {
            a->hp = (uint8_t)o->p[P_BOSS_VIE];
            a->zoom = ZOOM_X4Y4;
            a->w = 56; a->h = 56;
            a->vx = 3;
            boss_on = 1;
        }
        break;
    }
}

static void lose_life(void)
{
    if (safe || dead) return;
    boom(ship->x, ship->y);
    ship->flags = GDK_HIDE;
    dead = 80;
    dbl = 0;
}

static void ship_update(void)
{
    if (dead) {
        if (--dead == 0) {
            if (lives) lives--;
            hud();
            ship->flags = GDK_BLINK;
            safe = 100;
        }
        return;
    }
    if (safe && --safe == 0) ship->flags = 0;
    if (!boss_on) ship->y -= 1;                      /* le vaisseau suit la camera */
    if ((joy & JOY_LEFT) && ship->x > 8) ship->x -= 6;
    if ((joy & JOY_RIGHT) && ship->x < 568) ship->x += 6;
    if ((joy & JOY_UP) && ship->y > gdk_camy + 8) ship->y -= 3;
    if ((joy & JOY_DOWN) && ship->y < gdk_camy + VIEW_H - 32) ship->y += 3;
    if (fire_t) fire_t--;
    if ((joy & JOY_FIRE1) && !fire_t) {
        shoot(ship->x + 24, ship->y - 8, 0);
        if (dbl) { shoot(ship->x + 4, ship->y, -3); shoot(ship->x + 44, ship->y, 3); }
        GX_SOUND(SON_TIR);
        fire_t = 8;
    }
    ship->frame = (frame_count & 4) ? F_VAISSEAU1 : F_VAISSEAU0;
    if (gdk_solid(ship->x + 32, ship->y + 6) || gdk_solid(ship->x + 32, ship->y + 26)) lose_life();
}

static uint8_t hit_by_shots(gdk_actor_t *e)
{
    uint8_t i, n = 0;
    gdk_actor_t *s = gdk_act;
    for (i = 0; i < GDK_ACTORS; i++, s++)
        if (s->on && s->kind == A_SHOT && gdk_overlap(s, e)) { s->on = 0; n++; }
    return n;
}

static void enemy_hit(gdk_actor_t *a, uint8_t dmg, uint16_t pts)
{
    if (dmg < a->hp) { a->hp -= dmg; return; }
    boom(a->x, a->y);
    add_score(pts);
    a->on = 0;
}

static uint8_t actors_update(void)
{
    uint8_t i, n, won = 0;
    gdk_actor_t *a = gdk_act;
    for (i = 0; i < GDK_ACTORS; i++, a++) {
        if (!a->on || a == ship) continue;
        a->t++;
        switch (a->kind) {
        case A_SHOT:
            a->x += a->vx;
            a->y += a->vy;
            if (a->y < gdk_camy - 32 || gdk_solid(a->x + 32, a->y)) a->on = 0;
            continue;
        case A_BULLET:
            a->x += a->vx;
            a->y += a->vy;
            if (a->y > gdk_camy + VIEW_H || a->x < -16 || a->x > 640) { a->on = 0; continue; }
            if (gdk_overlap(a, ship)) { a->on = 0; lose_life(); }
            continue;
        case A_BOOM:
            a->frame = a->t < 6 ? F_BOUM0 : F_BOUM1;
            if (a->t > 12) a->on = 0;
            continue;
        case K_DRONE:
            a->y += a->vy;
            switch (a->o->p[P_DRONE_TRAJET]) {
            case DRONE_TRAJET_ZIGZAG: a->x = a->o->x + sine[(a->t >> 1) & 31] * 4; break;
            case DRONE_TRAJET_PLONGE:                    /* plonge vers le vaisseau */
                if (a->t > 30) { a->vy = 5; a->x += gdk_toward(a->x, ship->x, 3); }
                break;
            default: if ((a->t & 63) == 40) bullet(a->x, a->y + 16); break;
            }
            a->frame = (a->t & 4) ? F_DRONE1 : F_DRONE0;
            if ((n = hit_by_shots(a))) enemy_hit(a, n, a->o->p[P_DRONE_POINTS]);
            break;
        case K_TOURELLE:
            if ((uint8_t)(a->t % (uint8_t)a->o->p[P_TOURELLE_CADENCE]) == 0) bullet(a->x, a->y + 16);
            if ((n = hit_by_shots(a))) enemy_hit(a, n, a->o->p[P_TOURELLE_POINTS]);
            break;
        case K_BONUS:
            if (gdk_overlap(a, ship) && !dead) {
                switch (a->o->p[P_BONUS_GENRE]) {
                case BONUS_GENRE_DOUBLE: dbl = 1; break;
                case BONUS_GENRE_VIE: if (lives < 4) lives++; hud(); break;
                default: add_score(50); break;
                }
                GX_SOUND(SON_BONUS);
                a->on = 0;
                continue;
            }
            break;
        case K_BOSS:
            a->x += a->vx;
            if (a->x < 16 || a->x > 560) a->vx = -a->vx;
            if ((a->t & 31) == 0) bullet(a->x + 24, a->y + 56);
            a->frame = (a->t & 8) ? F_BOSS1 : F_BOSS0;
            if ((n = hit_by_shots(a))) {
                a->flags = GDK_BLINK;
                if (n >= a->hp) { enemy_hit(a, n, a->o->p[P_BOSS_POINTS]); won = 1; continue; }
                a->hp -= n;
            } else if ((a->t & 7) == 0) a->flags = 0;
            break;
        }
        if (a->on && gdk_overlap(a, ship) && a->kind != K_BONUS) lose_life();
        if (a->on && a->y > gdk_camy + VIEW_H + 16) a->on = 0;   /* sorti par le bas */
    }
    return won;
}

static void message(const char *s)
{
    gdk_hud_text(2, s, 1);
    gdk_hud_show(2, 256, 90);
}

static void play(void)
{
    const gdk_obj_t *o;
    uint8_t won;
    score = 0;
    lives = 3;
    for (;;) {
        gdk_scene_set(GDK_SCENE(SCN_NIVEAU1));
        gdk_actors_clear();
        gx_spr_hide(15);
        gdk_camx = 0;
        gdk_camy = gdk_world_h - VIEW_H;               /* en bas de la carte */
        gdk_scroll_init();
        o = gdk_find(K_JOUEUR);
        ship = gdk_actor_new(K_JOUEUR, o ? o->x : 288, o ? o->y : gdk_camy + 150, F_VAISSEAU0);
        ship->w = 40; ship->h = 24;
        boss_on = dbl = fire_t = dead = 0;
        safe = 60;
        ship->flags = GDK_BLINK;
        hud();
        gdk_hud_show(0, 32, 2);
        gdk_hud_show(1, 568, 2);
        GX_SOUND(MUSIQUE);
        won = 0;
        while (!won) {
            gx_wait_frame();
            gdk_scroll_apply();
            gx_spr_update();
            gx_read_joy();
            if (!boss_on && gdk_camy > 0) gdk_camy--;
            gdk_scroll_to();
            while ((o = gdk_spawn(gdk_camy - 32))) if (o->kind != K_JOUEUR) spawn(o);
            ship_update();
            won = actors_update();
            gdk_actors_draw();
            if (dead == 1 && lives == 0) {
                message("FINI");
                gx_wait_frames(150);
                return;
            }
        }
        message("BIEN");
        gx_wait_frames(150);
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
