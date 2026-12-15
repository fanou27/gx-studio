;=============================================================================
; lib/combat/combat_c.asm - liaison C <-> overscan et grands sprites
; (GX Studio 0.14.0)   (c) 2026 ALONSO Stephane [Fanou]
; Convention de lib/c/gx_c.asm (__sdcccall(0) : parametres sur la pile).
;=============================================================================
_ovs_init:
        GX_ENTER
        call ovs_init
        GX_LEAVE

_ovs_show:
        GX_ENTER
        ld a,(ix+4)
        call ovs_show
        GX_LEAVE

_ovs_clear:
        GX_ENTER
        call ovs_clear
        GX_LEAVE

_gs_init:
        GX_ENTER
        call gs_init
        GX_LEAVE

_gs_set:                                ; (slot, table, image, x, y)
        GX_ENTER
        ld l,(ix+9)
        ld h,(ix+10)
        ld (gs_ay),hl
        ld l,(ix+5)
        ld h,(ix+6)
        ld c,(ix+7)
        ld b,(ix+8)
        ld a,(ix+4)
        call gs_set
        GX_LEAVE

_gs_hide:
        GX_ENTER
        ld a,(ix+4)
        call gs_hide
        GX_LEAVE

_gs_render:                             ; -> 1 si quelque chose a ete redessine (0.14.1)
        GX_ENTER
        ld a,(gs_chg0)
        ld hl,gs_chg1
        or (hl)
        push af
        call gs_render
        pop af
        ld l,a
        GX_LEAVE
