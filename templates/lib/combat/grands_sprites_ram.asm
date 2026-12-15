;=============================================================================
; lib/combat/grands_sprites_ram.asm - la boucle de dessin des grands sprites et
; le relais des interruptions, recopies en RAM par gs_init (GX Studio 0.14.3)
; (c) 2026 ALONSO Stephane [Fanou]
; A inclure dans une page de la cartouche visible en &C000 quand gs_init est
; appele (en general PAGE_DATA, ou est le C), ou en page 0. Les macros GSM_...
; sont dans grands_sprites.asm (a inclure avant).
;=============================================================================
; recopie par gs_init ; ici, pas d'appel a la page 0 (elle n'est pas en &0000)
gsr_rom:
        org GS_RAM,$
; gx: code-ram GS_RAM 2048
gr_ram:                                 ; A = RMR2 du decor (#A8 + page) : la page 0 quitte &0000
        di
        ld (gs_rmr2),a
        ld b,GA/256
        out (c),a
        ei
gr_ligne:
        ld l,(iy+0)                     ; adresse de la ligne
        ld h,(iy+1)
        inc iy
        inc iy
        ld (gs_lad),hl
        GSM_LIGNE 0
        GSM_LIGNE 1
        ld a,(gs_chg0)                  ; a refaire : ce qui a change...
        ld (gs_act0),a
        ld b,a
        ld a,(gs_chg1)
        ld (gs_act1),a
        cp b
        jp z,gr_ok
        or a                            ; ...et l'autre s'il est chevauche
        jp z,gr_f01
        GSM_FORCE 1,0
        jp gr_ok
gr_f01: GSM_FORCE 0,1
gr_ok:  GSM_EFFACE 0
        GSM_EFFACE 1
        GSM_DESSINE 0
        GSM_DESSINE 1
        ld a,(gs_bas)                   ; passage dans la moitie basse : page du decor suivante
        or a
        jr z,gr_suite
        dec a
        ld (gs_bas),a
        jr nz,gr_suite
        di
        ld a,(gs_rmr2)
        inc a
        ld (gs_rmr2),a
        ld b,GA/256
        out (c),a
        ei
gr_suite:
        ld de,4                         ; etendues de la ligne suivante
        add ix,de
        ld hl,(gs_n)
        dec hl
        ld (gs_n),hl
        ld a,h
        or l
        jp nz,gr_ligne
        di
        ld a,GS_RMR2_NORMAL             ; la page 0 et l'ASIC reviennent avant le retour
        ld (gs_rmr2),a
        ld bc,GA+GS_RMR2_NORMAL
        out (c),c
        ei
        ret

; gd_traits : HL -> traits d'une ligne (dans la ROM haute), DE = ecran du premier octet
gd_traits:
gt_l:   ld a,(hl)                       ; saut (255 = fin de la ligne)
        inc hl
        inc a
        ret z
        dec a
        add a,e
        ld e,a
        jr nc,gt_n
        inc d
gt_n:   ld a,(hl)                       ; bit 7 : octet a moitie transparent ; n
        inc hl
        add a,a
        jr nc,gt_f
        ex af,af'
        ld a,d                          ; (decor AND masque) OR points
        and #3F
        or #40
        ld b,a
        ld c,e
        ld a,(bc)
        and (hl)
        inc hl
        or (hl)
        inc hl
        ld (de),a
        inc de
        ex af,af'
gt_f:   rrca                            ; A = octets pleins
        or a
        jr z,gt_l
        ld c,a
        ld b,0
        ldir
        jr gt_l

; (0.14.3) gd_mtraits : comme gd_traits, retournee : DE = ecran du DERNIER octet de la ligne,
; on ecrit de droite a gauche et chaque octet passe par GS_MIRT (points echanges)
gd_mtraits:
gm_l:   ld a,(hl)                       ; saut (255 = fin de la ligne)
        inc hl
        inc a
        ret z
        dec a
        jr z,gm_n
        ld c,a                          ; DE -= saut
        ld a,e
        sub c
        ld e,a
        jr nc,gm_n
        dec d
gm_n:   ld a,(hl)
        inc hl
        add a,a
        jr nc,gm_f
        ex af,af'
        ld b,GS_MIRT/256                ; masque et points retournes
        ld c,(hl)
        ld a,(bc)
        ld (gm_m+1),a
        inc hl
        ld c,(hl)
        ld a,(bc)
        ld (gm_p+1),a
        inc hl
        ld a,d                          ; (decor AND masque) OR points
        and #3F
        or #40
        ld b,a
        ld c,e
        ld a,(bc)
gm_m:   and 0
gm_p:   or 0
        ld (de),a
        dec de
        ex af,af'
gm_f:   rrca                            ; A = octets pleins (GS_MBLK au plus)
        or a
        jr z,gm_l
        ld c,a                          ; saut dans le bloc deroule : gm_bfin - 5 x A
        add a,a
        add a,a
        add a,c
        ld c,a
        ld a,gm_bfin&255
        sub c
        ld (gm_jp+1),a
        ld a,gm_bfin/256
        sbc a,0
        ld (gm_jp+2),a
        ld b,GS_MIRT/256
gm_jp:  jp 0
        repeat GS_MBLK
        ld c,(hl)
        inc hl
        ld a,(bc)
        ld (de),a
        dec de
        rend
gm_bfin:
        jp gm_l

; gs_chev : chevauchement de [E, E+D) et [B, B+A) -> retenue si oui
gs_chev:
        or a
        ret z                           ; largeur nulle : non (retenue a 0)
        add a,b                         ; A = fin du second
        dec a
        cp e                            ; fin2 - 1 < E : non
        ccf
        ret nc
        ld a,e
        add a,d
        dec a                           ; fin du premier - 1
        cp b                            ; < B : non
        ccf
        ret
; adresse de chaque ligne de l'ecran, comme ovs_ligne (overscan.asm), mais en RAM
gs_lignes:
gsl_r=0
        repeat 34
gsl_ra=0
        repeat 8
        if gsl_r<21
        dw #C020+gsl_r*96+gsl_ra*#800
        else
        dw (gsl_r-21)*96+gsl_ra*#800
        endif
gsl_ra=gsl_ra+1
        rend
gsl_r=gsl_r+1
        rend
gsr_fin:
        assert gsr_fin<=GS_MIRT         ; la boucle de dessin deborde sur la table GS_MIRT (fin de GS_RAM)
        org $

; relais des interruptions (mode 2) : la page 0 et l'ASIC le temps du gestionnaire raster,
; puis la configuration du dessin en cours (gs_rmr2)
gs_relais_rom:
        org GS_RELAIS_ADR,$
; gx: code-ram GS_RELAIS_ADR 32
gs_relais:
        push af
        push bc
        ld bc,GA+GS_RMR2_NORMAL
        out (c),c
        pop bc
        pop af
        call irq_handler                ; (finit par EI : rien ne tombe avant 2 lignes)
        push af
        push bc
        ld a,(gs_rmr2)
        ld b,GA/256
        out (c),a
        pop bc
        pop af
        ret
gs_relais_fin:
        org $
