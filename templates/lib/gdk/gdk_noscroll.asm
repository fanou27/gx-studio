;=============================================================================
; lib/gdk/gdk_noscroll.asm - GX Studio : ecran fixe (plateau, aventure) pour
; l'API des modeles : pas de defilement, camera en (0, 0).
; (c) 2026 ALONSO Stephane [Fanou]
;=============================================================================
_gdk_scroll_init:
        ret
_gdk_scroll_to:
        ret
_gdk_scroll_apply:
        ret
_gdk_view_x:
_gdk_view_y:
        ld hl,0
        ret
