;=============================================================================
; lib/gdk/gdk_core.asm - GX Studio : partie assembleur de l'API des modeles
; (c) 2026 ALONSO Stephane [Fanou]
; A inclure dans main.asm (page 0) apres lib/c/gx_c.asm, avec UN des deux
; fichiers de defilement : gdk_hscroll.asm (horizontal) ou gdk_scroll8.asm
; (8 directions), ou gdk_noscroll.asm (ecran fixe).
;=============================================================================
_spr_have       equ spr_have            ; images chargees dans l'ASIC (panneau : gdk_hud_text)

; offsets dans gdk_scene_t (gdk.h)
SC_MAPW         equ 3
SC_MAPH         equ 4
SC_TWB          equ 5
SC_TH           equ 6
SC_MAP          equ 8
SC_TILES        equ 10

; gdk_tiles_scene : HL = gdk_scn -> tiles_use (tuiles de la scene) ; IY garde
;   sortie : HL = carte, D = largeur, E = hauteur (cases)
gdk_tiles_scene:
        ld hl,(_gdk_scn)
        push hl
        ld de,SC_TILES
        add hl,de
        ld e,(hl)
        inc hl
        ld d,(hl)
        pop hl
        push hl
        push de
        ld de,SC_TWB
        add hl,de
        ld b,(hl)
        inc hl
        ld c,(hl)
        pop hl                          ; HL = tuiles
        call tiles_use
        pop hl
        push hl
        ld de,SC_MAPW
        add hl,de
        ld d,(hl)
        inc hl
        ld e,(hl)
        pop hl
        push de
        ld de,SC_MAP
        add hl,de
        ld a,(hl)
        inc hl
        ld h,(hl)
        ld l,a
        pop de
        ret

; void gdk_screen_plain(void) : ecran normal (titre, ecran fixe) : debut d'ecran
;   en &C000, pas de decalage fin ni d'ecran partage, ecran efface
_gdk_screen_plain:
        GX_ENTER
        xor a
        ld (ASIC_SPLT),a
        ld (ASIC_SSCR),a
        ld bc,CRTC_SEL+12
        out (c),c
        ld a,#30
        inc b
        out (c),a
        dec b
        inc c
        out (c),c
        inc b
        xor a
        out (c),a
        call clear_screen
        GX_LEAVE
