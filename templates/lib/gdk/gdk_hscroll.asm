;=============================================================================
; lib/gdk/gdk_hscroll.asm - GX Studio : defilement horizontal pour l'API des
; modeles (lib/common/scroll.asm, ecran de 25 rangees). Camera : gdk_camx.
; (c) 2026 ALONSO Stephane [Fanou]
;=============================================================================
_gdk_scroll_init:
        GX_ENTER
        call gdk_tiles_scene
        ld e,25                         ; rangees affichees
        call scroll_init
        ld hl,0
        ld (_gdk_shown),hl
        GX_LEAVE

; gdk_scroll_to : camera X = gdk_camx, bornee a [0, monde - 640]
_gdk_scroll_to:
        GX_ENTER
        ld hl,(_gdk_camx)
        bit 7,h
        jr z,ghs_1
        ld hl,0
ghs_1:  ex de,hl
        ld hl,(_gdk_world_w)
        ld bc,640
        or a
        sbc hl,bc
        jr nc,ghs_2
        ld hl,0
ghs_2:  or a
        sbc hl,de
        jr nc,ghs_3
        add hl,de                       ; au-dela : le maximum
        ex de,hl
ghs_3:  ex de,hl
        ld (_gdk_camx),hl
        ld (_gdk_shown),hl
        call scroll_to
        GX_LEAVE

_gdk_scroll_apply:
        GX_ENTER
        call scroll_apply
        GX_LEAVE

_gdk_view_x:
        ld hl,(_gdk_shown)
        ret

_gdk_view_y:
        ld hl,0
        ret
