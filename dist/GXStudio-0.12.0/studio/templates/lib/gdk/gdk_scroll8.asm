;=============================================================================
; lib/gdk/gdk_scroll8.asm - GX Studio : defilement dans les 8 directions pour
; l'API des modeles (lib/common/scroll8.asm, ecran de 24 rangees).
; Camera : gdk_camx, gdk_camy (bornees par scroll8 a la carte).
; (c) 2026 ALONSO Stephane [Fanou]
;=============================================================================
_gdk_scroll_init:
        GX_ENTER
        call gdk_tiles_scene
        call scroll8_init
        ld hl,(_gdk_camx)
        ld de,(_gdk_camy)
        call scroll8_jump               ; directement a la camera de depart
        GX_LEAVE

_gdk_scroll_to:
        GX_ENTER
        ld hl,(_gdk_camx)
        ld de,(_gdk_camy)
        call scroll8_to
        GX_LEAVE

_gdk_scroll_apply:
        GX_ENTER
        call scroll8_apply
        GX_LEAVE

_gdk_view_x:
        ld hl,(s8_camx)
        ret

_gdk_view_y:
        ld hl,(s8_camy)
        ret
