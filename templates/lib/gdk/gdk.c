/*============================================================================
 * lib/gdk/gdk.c - GX Studio : API des modeles de jeux (voir gdk.h)
 * (c) 2026 ALONSO Stephane [Fanou]
 *==========================================================================*/
#include "gdk.h"

const gdk_scene_t *gdk_scn;
int16_t gdk_camx, gdk_camy;
int16_t gdk_shown;                      /* camera affichee (gdk_hscroll.asm) */
uint16_t gdk_world_w, gdk_world_h;
static uint8_t next_obj, wake_i;
static uint8_t obj_state[256];          /* 0 endormi, 1 actif, 2 termine */
static uint8_t tw_shift, th_shift;      /* largeur d'une tuile = 1 << tw_shift pixels mode 2 */

static uint8_t log2_8(uint8_t v)
{
    uint8_t s = 0;
    while (v > 1) { v >>= 1; s++; }
    return s;
}

void gdk_scene_set(const gdk_scene_t *s)
{
    uint8_t i = 0;
    gdk_scn = s;
    next_obj = 0;
    wake_i = 0;
    do obj_state[i] = 0; while (++i);
    tw_shift = log2_8(s->tile_wb) + 3;                  /* 1 octet = 8 pixels mode 2 */
    th_shift = log2_8(s->tile_h);
    gdk_world_w = (uint16_t)s->map_w << tw_shift;
    gdk_world_h = (uint16_t)s->map_h << th_shift;
}

const gdk_obj_t *gdk_spawn(int16_t pos)
{
    const gdk_obj_t *o;
    if (next_obj >= gdk_scn->nobj) return 0;
    o = &gdk_scn->obj[next_obj];
    if (gdk_scn->type == SCENE_SHMUP_H) { if (o->x > pos) return 0; }
    else if (gdk_scn->type == SCENE_SHMUP_V) { if (o->y < pos) return 0; }
    next_obj++;
    return o;
}

const gdk_zone_t *gdk_zone_at(int16_t x, int16_t y, uint8_t kind)
{
    uint8_t i;
    const gdk_zone_t *z = gdk_scn->zone;
    for (i = 0; i < gdk_scn->nzone; i++, z++) {
        if (kind && z->kind != kind) continue;
        if (x >= z->x && y >= z->y && x < z->x + (int16_t)z->w && y < z->y + (int16_t)z->h) return z;
    }
    return 0;
}

const gdk_obj_t *gdk_find(uint8_t kind)
{
    uint8_t i;
    const gdk_obj_t *o = gdk_scn->obj;
    for (i = 0; i < gdk_scn->nobj; i++, o++) if (o->kind == kind) return o;
    return 0;
}

const gdk_obj_t *gdk_wake(int16_t margin)
{
    uint8_t n = 16;
    const gdk_obj_t *o;
    if (!gdk_scn->nobj) return 0;
    while (n--) {
        if (wake_i >= gdk_scn->nobj) wake_i = 0;
        o = &gdk_scn->obj[wake_i];
        if (!obj_state[wake_i] &&
            o->x > gdk_camx - 64 - margin && o->x < gdk_camx + 640 + margin &&
            o->y > gdk_camy - 32 - margin && o->y < gdk_camy + 200 + margin) {
            obj_state[wake_i++] = 1;
            return o;
        }
        wake_i++;
    }
    return 0;
}

void gdk_sleep(const gdk_obj_t *o) { obj_state[(uint8_t)(o - gdk_scn->obj)] = 0; }
void gdk_done(const gdk_obj_t *o) { obj_state[(uint8_t)(o - gdk_scn->obj)] = 2; }

/*---- decor ------------------------------------------------------------------*/
uint8_t gdk_tile_at(int16_t wx, int16_t wy)
{
    uint8_t cx, cy;
    if (wx < 0 || wy < 0 || !gdk_scn->map) return 0;
    cx = (uint8_t)((uint16_t)wx >> tw_shift);
    cy = (uint8_t)((uint16_t)wy >> th_shift);
    if (cx >= gdk_scn->map_w || cy >= gdk_scn->map_h) return 0;
    return gdk_scn->map[(uint16_t)cy * gdk_scn->map_w + cx];
}

uint8_t gdk_flags_at(int16_t wx, int16_t wy)
{
    if (wx < 0 || wy < 0 || (uint16_t)wx >= gdk_world_w || (uint16_t)wy >= gdk_world_h) return 1;
    return gdk_scn->tflags[gdk_tile_at(wx, wy)];
}

uint8_t gdk_solid(int16_t wx, int16_t wy)
{
    if (wx < 0 || wy < 0 || (uint16_t)wx >= gdk_world_w || (uint16_t)wy >= gdk_world_h) return 1;
    return gdk_scn->tflags[gdk_tile_at(wx, wy)] & 1;
}

void gdk_map_draw(void)
{
    uint8_t cols = gdk_scn->map_w, rows = gdk_scn->map_h;
    if (!gdk_scn->map) return;
    if ((uint16_t)cols * gdk_scn->tile_wb > 80) cols = 80 / gdk_scn->tile_wb;
    if ((uint16_t)rows * gdk_scn->tile_h > 200) rows = 200 / gdk_scn->tile_h;
    gx_tiles_use(gdk_scn->tiles, gdk_scn->tile_wb, gdk_scn->tile_h);
    gx_map_origin(0, 0);
    gx_map_draw(gdk_scn->map, gdk_scn->map_w, cols, rows);
}

void gdk_map_set_tile(uint8_t cx, uint8_t cy, uint8_t tile)
{
    /* la carte est en cartouche (lecture seule) : on ne change que l'ecran */
    gx_tile_draw(tile, cx * gdk_scn->tile_wb, cy * gdk_scn->tile_h);
}

/*---- acteurs ----------------------------------------------------------------*/
gdk_actor_t gdk_act[GDK_ACTORS];

void gdk_actors_clear(void)
{
    uint8_t i;
    for (i = 0; i < GDK_ACTORS; i++) {
        gdk_act[i].on = 0;
        gx_spr_hide(i);
    }
}

gdk_actor_t *gdk_actor_new(uint8_t kind, int16_t x, int16_t y, uint8_t frame)
{
    uint8_t i;
    gdk_actor_t *a = gdk_act;
    for (i = 0; i < GDK_ACTORS; i++, a++) {
        if (a->on) continue;
        a->on = 1;
        a->kind = kind;
        a->x = x;
        a->y = y;
        a->vx = a->vy = 0;
        a->hp = 1;
        a->t = 0;
        a->frame = frame;
        a->zoom = ZOOM_X4Y2;
        a->flags = 0;
        a->w = 48;
        a->h = 24;
        a->a = a->b = 0;
        a->o = 0;
        return a;
    }
    return 0;
}

gdk_actor_t *gdk_actor_from(const gdk_obj_t *o, uint8_t frame)
{
    gdk_actor_t *a = gdk_actor_new(o->kind, o->x, o->y, frame);
    if (a) a->o = o;
    return a;
}

void gdk_actors_draw(void)
{
    uint8_t i;
    int16_t vx = gdk_view_x(), vy = gdk_view_y();
    gdk_actor_t *a = gdk_act;
    for (i = 0; i < GDK_ACTORS; i++, a++) {
        if (!a->on || (a->flags & GDK_HIDE) || ((a->flags & GDK_BLINK) && (frame_count & 4))) {
            gx_spr_hide(i);
            continue;
        }
        gx_spr_set(i, a->x - vx, a->y - vy, a->frame, a->zoom);
    }
}

uint8_t gdk_overlap(const gdk_actor_t *a, const gdk_actor_t *b)
{
    /* boites centrees sur les sprites (64 x 32 en zoom x4 / x2) */
    int16_t d = a->x - b->x;
    if (d < 0) d = -d;
    if (d >= ((a->w + b->w) >> 1)) return 0;
    d = a->y - b->y;
    if (d < 0) d = -d;
    return d < ((a->h + b->h) >> 1);
}

uint8_t gdk_offscreen(const gdk_actor_t *a, int16_t margin)
{
    int16_t sx = a->x - gdk_camx, sy = a->y - gdk_camy;
    return sx < -64 - margin || sx > 640 + margin || sy < -32 - margin || sy > 200 + margin;
}

int8_t gdk_toward(int16_t from, int16_t to, int8_t speed)
{
    int16_t d = to - from;
    if (d > speed) return speed;
    if (d < -speed) return -speed;
    return (int8_t)d;
}

/*---- panneau en sprites -------------------------------------------------------
 * police 3 x 5 (originale), dans une case de 4 x 7 : 4 caracteres par sprite */
static const uint16_t font35[] = {       /* 15 bits : 5 rangees de 3, du haut */
    0x7B6F, 0x2C97, 0x73E7, 0x72CF, 0x5BC9, 0x79CF, 0x79EF, 0x7292, 0x7BEF, 0x7BCF,
    0x2BED, 0x6BAE, 0x3923, 0x6B6E, 0x79A7, 0x79A4, 0x396B, 0x5BED, 0x7497, 0x126A,
    0x5BAD, 0x4927, 0x5FED, 0x6B6D, 0x2B6A, 0x6BA4, 0x2B73, 0x6BAD, 0x388E, 0x7492,
    0x5B6F, 0x5B6A, 0x5BFD, 0x5AAD, 0x5A92, 0x72A7,
};

static uint16_t glyph(char c)
{
    if (c >= '0' && c <= '9') return font35[c - '0'];
    if (c >= 'A' && c <= 'Z') return font35[10 + c - 'A'];
    if (c == '-') return 0x01C0;
    if (c == ':') return 0x0410;
    if (c == '*') return 0x05D0;       /* petit losange : une vie */
    return 0;
}

void gdk_hud_text(uint8_t n, const char *s, uint8_t color)
{
    volatile uint8_t *spr = (volatile uint8_t *)(0x4000 + (uint16_t)(13 + n) * 256);
    uint8_t i, r, c, x;
    uint16_t g;
    i = 0;
    do spr[i] = 0; while (++i);
    for (i = 0; i < 4 && s[i]; i++) {
        g = glyph(s[i]);
        for (r = 0; r < 5; r++)
            for (c = 0; c < 3; c++)
                if (g & (0x4000 >> (r * 3 + c))) {
                    x = i * 4 + c;
                    spr[(r + 5) * 16 + x] = color;
                }
    }
    spr_want[13 + n] = 0xFE;           /* image dessinee a la main : la bibliotheque n'y touche pas */
    spr_have[13 + n] = 0xFE;
}

void gdk_hud_num(uint8_t n, uint16_t v, uint8_t color)
{
    static char b[5];
    int8_t i;
    for (i = 3; i >= 0; i--) { b[i] = '0' + (uint8_t)(v % 10); v /= 10; }
    b[4] = 0;
    gdk_hud_text(n, b, color);
}

void gdk_hud_show(uint8_t n, int16_t x, int16_t y)
{
    gx_spr_set(13 + n, x, y, 0xFE, ZOOM_X4Y2);
}

/*---- texte ------------------------------------------------------------------*/
void gdk_textbox(uint8_t line, uint8_t lines, const char *s, uint8_t ink)
{
    static char buf[21];
    uint8_t row = 0, n, w;
    const char *p;
    gx_clear_lines(line, line + lines * 9 > 200 ? 200 - line : lines * 9);
    gx_ink(ink);
    while (*s && row < lines) {
        n = 0;
        while (*s == ' ') s++;
        for (;;) {                                   /* un mot de plus tient-il ? */
            p = s;
            w = 0;
            while (p[w] && p[w] != ' ') w++;
            if (!w || n + (n ? 1 : 0) + w > 20) break;
            if (n) buf[n++] = ' ';
            while (w--) buf[n++] = *s++;
            while (*s == ' ' && s[1] == ' ') s++;
            if (*s == ' ') s++;
            if (n >= 20) break;
        }
        if (!n) {                                    /* mot de plus de 20 lettres */
            while (*s && n < 20) buf[n++] = *s++;
        }
        buf[n] = 0;
        gx_text(0, line + row * 9, buf);       /* une ligne vide entre deux rangees */
        row++;
    }
}

uint8_t gdk_rand(void)
{
    return gx_rand();
}
