/*============================================================================
 * lib/gdk/gdk.h - GX Studio : API des modeles de jeux (CPC+ / GX4000, en C)
 *
 * Trois couches, comme le reste de GX Studio 0.6 :
 *   1. cette API : des appels prets a l'emploi (scenes, acteurs, camera,
 *      collisions avec le decor, panneau en sprites, boite de texte) ;
 *   2. les modeles (Nouveau projet > modele) : un jeu de depart pour un genre,
 *      ecrit uniquement avec cette API et gx.h ;
 *   3. l'editeur de scene : on place les objets et les zones sur la carte,
 *      le studio en fait les donnees (SCN_NOM) que l'API lit.
 *
 * Coordonnees : x en pixels "mode 2" (0-639 a l'ecran, 4 par pixel mode 0),
 * y en lignes, dans le monde (la carte entiere). Ecran = monde - camera.
 * (c) 2026 ALONSO Stephane [Fanou]
 *==========================================================================*/
#ifndef GDK_H
#define GDK_H
#include "gx.h"
#if !ASIC
#error "lib/gdk : CPC+ et GX4000 seulement (sprites materiels)"
#endif

/*---- scenes (generees par le studio depuis assets/scenes/NOM.scn) -----------*/
typedef struct {                /* objet place dans l'editeur (13 octets) */
    uint8_t  kind;              /* K_NOM (objets.txt) */
    int16_t  x, y;              /* position dans le monde */
    uint16_t p[4];              /* proprietes : P_NOM_PROP, choix NOM_PROP_CHOIX, texte */
} gdk_obj_t;

typedef struct {                /* zone (rectangle) placee dans l'editeur (17 octets) */
    uint8_t  kind;              /* Z_NOM */
    int16_t  x, y;
    uint16_t w, h;
    uint16_t p[4];
} gdk_zone_t;

typedef struct {
    uint8_t type;               /* SCENE_SHMUP_H, SCENE_SHMUP_V, SCENE_PLATFORM, SCENE_BOARD, SCENE_ADVENTURE */
    uint8_t nobj, nzone;
    uint8_t map_w, map_h;       /* carte en cases */
    uint8_t tile_wb, tile_h;    /* tuile : octets de large, lignes de haut */
    uint8_t pad;
    const uint8_t *map, *tiles, *tflags;
    const gdk_obj_t  *obj;      /* tries par x (shmup horizontal), par y decroissant (vertical) */
    const gdk_zone_t *zone;
} gdk_scene_t;

#define GDK_SCENE(label) ((const gdk_scene_t *)(label))
#define GDK_TEXT(v)      ((const char *)(v))       /* propriete texte -> chaine */

extern const gdk_scene_t *gdk_scn;      /* scene en cours */
extern uint16_t gdk_world_w, gdk_world_h;   /* taille du monde (pixels mode 2, lignes) */
void gdk_scene_set(const gdk_scene_t *s);   /* choisit la scene, remet le defilement des objets a zero */

/* Objets qui apparaissent au fil du defilement : renvoie le prochain objet dont
 * la position est atteinte (x <= pos en horizontal, y >= pos en vertical), ou 0.
 * A appeler en boucle tant qu'il renvoie un objet. Autres types : tous les objets. */
const gdk_obj_t *gdk_spawn(int16_t pos);
/* premiere zone du type kind (0 = toutes) qui contient le point, ou 0 */
const gdk_zone_t *gdk_zone_at(int16_t x, int16_t y, uint8_t kind);
/* premier objet du type kind (ex. le depart du joueur), ou 0 */
const gdk_obj_t *gdk_find(uint8_t kind);
/* Grands niveaux (plateforme) : on ne fait vivre que les objets proches de
 * l'ecran. gdk_wake renvoie un objet endormi a moins de margin de l'ecran
 * (et le marque actif), ou 0 ; il en examine 16 par appel. Le jeu rendort un
 * objet qui s'eloigne (gdk_sleep) ou le retire pour de bon (gdk_done). */
const gdk_obj_t *gdk_wake(int16_t margin);
void gdk_sleep(const gdk_obj_t *o);
void gdk_done(const gdk_obj_t *o);

/*---- decor ------------------------------------------------------------------*/
uint8_t gdk_tile_at(int16_t wx, int16_t wy);   /* numero de tuile au point (0 hors carte) */
uint8_t gdk_solid(int16_t wx, int16_t wy);     /* bit 0 des attributs de la tuile (1 hors carte) */
uint8_t gdk_flags_at(int16_t wx, int16_t wy);  /* attributs de la tuile (bit 0 solide, bit 1 danger...) */
void gdk_map_draw(void);                        /* ecran fixe : dessine toute la carte (40 x 25 caracteres au plus) */
void gdk_map_set_tile(uint8_t cx, uint8_t cy, uint8_t tile);  /* ecran fixe : change une case et la redessine */

/*---- camera et defilement ---------------------------------------------------
 * Horizontal (shoot'em up) : lib/gdk/gdk_hscroll.asm (lib/common/scroll.asm)
 * 8 directions (plateforme, vertical) : lib/gdk/gdk_scroll8.asm (scroll8.asm)
 * Le modele inclut un des deux dans main.asm. */
extern int16_t gdk_camx, gdk_camy;  /* camera demandee */
extern uint8_t spr_have[16];        /* (bibliotheque) images chargees dans l'ASIC */
void gdk_scroll_init(void) GXAPI;   /* carte de la scene, dessinee depuis (gdk_camx, gdk_camy) */
void gdk_scroll_to(void) GXAPI;     /* demande la camera (gdk_camx, gdk_camy), bornee a la carte */
void gdk_scroll_apply(void) GXAPI;  /* juste apres gx_wait_frame() */
void gdk_screen_plain(void) GXAPI;  /* ecran normal, sans defilement, efface (titre, ecran fixe) */
int16_t gdk_view_x(void) GXAPI;     /* camera reellement affichee (sprites) */
int16_t gdk_view_y(void) GXAPI;

/*---- acteurs (objets qui bougent, avec un sprite materiel chacun) ---------*/
#define GDK_ACTORS 12               /* sprites 0 a 11 ; 12 libre ; 13-15 : panneau */
#define GDK_HIDE   0x80             /* flags : invisible */
#define GDK_BLINK  0x40             /*         clignote */
typedef struct {
    uint8_t  on, kind;              /* kind : K_NOM, ou un numero du jeu */
    int16_t  x, y;                  /* monde */
    int8_t   vx, vy;
    uint8_t  hp, t;                 /* points de vie, compteur libre */
    uint8_t  frame, zoom, flags;    /* image F_NOM, ZOOM_X4Y2..., GDK_HIDE / GDK_BLINK */
    uint8_t  w, h;                  /* boite de collision (pixels mode 2, lignes) */
    uint8_t  a, b;                  /* libres pour le jeu */
    const gdk_obj_t *o;             /* objet de la scene d'origine (ou 0) */
} gdk_actor_t;
extern gdk_actor_t gdk_act[GDK_ACTORS];
gdk_actor_t *gdk_actor_new(uint8_t kind, int16_t x, int16_t y, uint8_t frame);  /* 0 si plus de place */
gdk_actor_t *gdk_actor_from(const gdk_obj_t *o, uint8_t frame);
void gdk_actors_clear(void);
void gdk_actors_draw(void);         /* place les sprites 0-11 (position - camera affichee) */
uint8_t gdk_overlap(const gdk_actor_t *a, const gdk_actor_t *b);
uint8_t gdk_offscreen(const gdk_actor_t *a, int16_t margin);   /* loin de l'ecran */
int8_t gdk_toward(int16_t from, int16_t to, int8_t speed);       /* pas vers une cible */

/*---- panneau : 3 sprites materiels (13, 14, 15) de 4 caracteres ----------
 * Le texte est dessine directement dans la memoire des sprites de l'ASIC :
 * aucun ecran partage, il reste fixe quel que soit le defilement. */
void gdk_hud_text(uint8_t n, const char *s4, uint8_t color);   /* n = 0, 1, 2 ; couleur des sprites 1-15 */
void gdk_hud_num(uint8_t n, uint16_t v, uint8_t color);        /* nombre sur 4 chiffres */
void gdk_hud_show(uint8_t n, int16_t x, int16_t y);            /* place (pixels mode 2, ligne) ; x >= 32 : le defilement elargit le bord gauche */

/*---- texte sur l'ecran fixe (aventure, plateau) ---------------------------*/
void gdk_textbox(uint8_t line, uint8_t lines, const char *s, uint8_t ink);  /* efface et ecrit, 20 colonnes, coupe aux mots, rangees de 9 lignes */

/*---- divers -----------------------------------------------------------------*/
uint8_t gdk_rand(void);
#endif
