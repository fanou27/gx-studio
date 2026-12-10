/*============================================================================
 *  {{NAME}} - modele "shoot'em up horizontal" de GX Studio (C + API gdk)
 *
 *  Le niveau est la scene assets/scenes/niveau1.scn : on la modifie dans
 *  l'editeur de scene (double-clic). Chaque objet place sur la carte apparait
 *  quand la camera arrive a sa position : les ennemis places a droite
 *  arrivent plus tard. Les types d'objets et leurs proprietes sont dans
 *  assets/scenes/objets.txt (K_CHASSEUR, P_CHASSEUR_VIE...).
 *
 *  Commandes : joystick, TIR 1 = tirer.
 *  A modifier a volonte : ce n'est pas un jeu fini, c'est un point de depart.
 *==========================================================================*/
#include "gdk.h"

/* acteurs crees par le jeu (les autres ont le numero de leur type K_...) */
#define A_SHOT   100
#define A_BULLET 101
#define A_BOOM   102

#define CAM_SPEED 2                     /* pixels mode 2 par image */

static gdk_actor_t *ship;
static uint16_t score;                  /* en dizaines de points */
static uint8_t lives, boss_on, dbl, fire_t, safe, dead;

static const int8_t sine[32] = {
    0, 3, 6, 8, 11, 13, 14, 15, 16, 15, 14, 13, 11, 8, 6, 3,
    0, -3, -6, -8, -11, -13, -14, -15, -16, -15, -14, -13, -11, -8, -6, -3
};

static void hud(void)
{
    static char l[5];
    uint8_t i;
    gdk_hud_num(0, score, 7);                       /* score (x 10) */
    for (i = 0; i < 4; i++) l[i] = i < lives ? '*' : ' ';
    l[4] = 0;
    gdk_hud_text(1, l, 9);                          /* vies */
}

static void add_score(uint16_t s)
{
    score += s;
    gdk_hud_num(0, score, 7);
}

static void boom(int16_t x, int16_t y)
{
    gdk_actor_t *b = gdk_actor_new(A_BOOM, x, y, F_BOUM0);
    if (b) b->t = 0;
    GX_SOUND(SON_BOOM);
}

static void shoot(int16_t x, int16_t y, int8_t vy)
{
    gdk_actor_t *s = gdk_actor_new(A_SHOT, x, y, F_TIR);
    if (!s) return;
    s->vx = 16;
    s->vy = vy;
    s->h = 12;
}

/* balle ennemie visee vers le vaisseau (pente approchee, sans division) */
static void bullet(int16_t x, int16_t y)
{
    gdk_actor_t *b;
    int16_t dy = ship->y - y;
    b = gdk_actor_new(A_BULLET, x, y, F_BALLE);
    if (!b) return;
    b->vx = -8;
    b->vy = dy > 40 ? 2 : (dy < -40 ? -2 : (dy > 10 ? 1 : (dy < -10 ? -1 : 0)));
    b->w = 16;
    b->h = 8;
}

/* un objet de la scene arrive a l'ecran */
static void spawn(const gdk_obj_t *o)
{
    gdk_actor_t *a;
    switch (o->kind) {
    case K_CHASSEUR:
        a = gdk_actor_from(o, F_CHASSEUR0);
        if (a) { a->hp = (uint8_t)o->p[P_CHASSEUR_VIE]; a->vx = -4; }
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
            a->zoom = ZOOM_X4Y4;             /* 64 x 64 pixels */
            a->w = 56; a->h = 56;
            a->vy = 1;
            boss_on = 1;                     /* la camera s'arrete */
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
    if (!boss_on) ship->x += CAM_SPEED;              /* le vaisseau suit la camera */
    if ((joy & JOY_LEFT) && ship->x > gdk_camx + 8) ship->x -= 6;
    if ((joy & JOY_RIGHT) && ship->x < gdk_camx + 560) ship->x += 6;
    if ((joy & JOY_UP) && ship->y > 8) ship->y -= 3;
    if ((joy & JOY_DOWN) && ship->y < 166) ship->y += 3;
    if (fire_t) fire_t--;
    if ((joy & JOY_FIRE1) && !fire_t) {
        shoot(ship->x + 48, ship->y + 10, 0);
        if (dbl) { shoot(ship->x + 32, ship->y + 2, -2); shoot(ship->x + 32, ship->y + 18, 2); }
        GX_SOUND(SON_TIR);
        fire_t = 8;
    }
    ship->frame = (frame_count & 4) ? F_VAISSEAU1 : F_VAISSEAU0;
    if (gdk_solid(ship->x + 48, ship->y + 16) || gdk_solid(ship->x + 16, ship->y + 16)) lose_life();
}

/* le tir touche-t-il un acteur ? (boite de l'acteur, tous les tirs) */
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
            if (a->x > gdk_camx + 660 || gdk_solid(a->x + 32, a->y + 4)) a->on = 0;
            continue;
        case A_BULLET:
            a->x += a->vx;
            a->y += a->vy;
            if (a->x < gdk_camx - 64 || a->y < 0 || a->y > 200) { a->on = 0; continue; }
            if (gdk_overlap(a, ship)) { a->on = 0; lose_life(); }
            continue;
        case A_BOOM:
            a->frame = a->t < 6 ? F_BOUM0 : F_BOUM1;
            if (a->t > 12) a->on = 0;
            continue;
        case K_CHASSEUR:
            a->x += a->vx;
            if (a->o->p[P_CHASSEUR_TRAJET] == CHASSEUR_TRAJET_SINUS) a->y = a->o->y + sine[(a->t >> 1) & 31];
            if (a->o->p[P_CHASSEUR_TRAJET] == CHASSEUR_TRAJET_VISE && (a->t & 63) == 32) bullet(a->x, a->y + 8);
            a->frame = (a->t & 4) ? F_CHASSEUR1 : F_CHASSEUR0;
            if ((n = hit_by_shots(a))) enemy_hit(a, n, a->o->p[P_CHASSEUR_POINTS]);
            break;
        case K_TOURELLE:
            if ((uint8_t)(a->t % (uint8_t)a->o->p[P_TOURELLE_CADENCE]) == 0) bullet(a->x, a->y + 8);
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
            a->y += a->vy;
            if (a->y < 8 || a->y > 130) a->vy = -a->vy;
            if ((a->t & 31) == 0) bullet(a->x, a->y + 24);
            a->frame = (a->t & 8) ? F_BOSS1 : F_BOSS0;
            if ((n = hit_by_shots(a))) {
                a->flags = GDK_BLINK;
                if (n >= a->hp) { enemy_hit(a, n, a->o->p[P_BOSS_POINTS]); won = 1; continue; }
                a->hp -= n;
            } else if ((a->t & 7) == 0) a->flags = 0;
            break;
        }
        if (a->on && gdk_overlap(a, ship) && a->kind != K_BONUS) lose_life();
        if (a->on && a->x < gdk_camx - 80) a->on = 0;     /* sorti par la gauche */
    }
    return won;
}

static void message(const char *s)
{
    gx_ink(15);
    gx_text(4, 96, s);
}

/* une partie ; renvoie quand elle est perdue */
static void play(void)
{
    const gdk_obj_t *o;
    uint8_t won;
    score = 0;
    lives = 3;
    for (;;) {
        gdk_scene_set(GDK_SCENE(SCN_NIVEAU1));
        gdk_actors_clear();
        gdk_camx = gdk_camy = 0;
        gdk_scroll_init();
        o = gdk_find(K_JOUEUR);
        ship = gdk_actor_new(K_JOUEUR, o ? o->x : 64, o ? o->y : 90, F_VAISSEAU0);
        ship->w = 40; ship->h = 16;
        boss_on = dbl = fire_t = dead = 0;
        safe = 60;
        ship->flags = GDK_BLINK;
        hud();
        gdk_hud_show(0, 32, 2);
        gdk_hud_show(1, 560, 2);
        GX_SOUND(MUSIQUE);
        won = 0;
        while (!won) {
            gx_wait_frame();
            gdk_scroll_apply();
            gx_spr_update();
            gx_read_joy();
            if (!boss_on) gdk_camx += CAM_SPEED;
            gdk_scroll_to();
            while ((o = gdk_spawn(gdk_camx + 640))) if (o->kind != K_JOUEUR) spawn(o);
            ship_update();
            won = actors_update();
            gdk_actors_draw();
            if (dead == 1 && lives == 0) {
                message("PARTIE PERDUE");
                gx_wait_frames(150);
                return;
            }
        }
        message("BRAVO !");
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
