; (c) 2026 ALONSO Stephane [Fanou]
;=============================================================================
; lib/common/scroll.asm - defilement horizontal d'une carte plus large que
; l'ecran (GX Studio) : CPC, CPC+, GX4000
;
; Principe : l'ecran n'est jamais redessine en entier. On deplace l'adresse de
; debut d'ecran du CRTC (registres 12/13) d'un "caractere" (2 octets = 8 pixels
; mode 1 = 4 pixels mode 0) et on dessine seulement la colonne qui apparait.
; Sur CPC+/GX4000, le soft-scroll de l'ASIC (&6804) decale en plus l'image de
; 0 a 15 pixels mode 2 : le defilement est fluide, au pixel pres. Le bord
; gauche est alors elargi d'un caractere (bit 7) pour cacher la colonne qui
; se dessine.
;
; La colonne qui apparait n'est PAS dessinee par scroll_to : elle est mise en
; attente et dessinee par scroll_apply, juste apres le changement de R12/R13,
; pendant le bord bas. Dessinee plus tot (pendant l'affichage), elle se
; trouvait a l'adresse du DEBUT de la rangee suivante de l'image en cours et
; apparaissait un instant au bord gauche (le bord elargi du CPC+ ne la cache
; pas entierement quand le decalage fin est grand ; sur CPC, rien ne la cache).
;
; La memoire ecran devient "circulaire" (chaque bloc de 2 Ko boucle sur
; lui-meme) : pour dessiner a l'ecran pendant un defilement, utiliser scr_xy
; (adresse d'un octet) et non line_addr directement.
;
; Requis : lib/common/tiles.asm (tiles_use deja appele), line_addr,
;          variable scroll_vars (16 octets). Tuiles de 8 pixels de large
;          en mode 1 (1 caractere) ou 8/16 pixels en mode 0 (2/4 caracteres),
;          de 8 ou 16 lignes de haut.
; Coordonnees : camera et sprites en pixels "mode 2" (16 par caractere).
;=============================================================================
scr_off   equ scroll_vars               ; debut d'ecran (caracteres, 0-1023)
scr_off2  equ scroll_vars+2             ; le meme en octets (0-2047)
scr_char  equ scroll_vars+4             ; caractere de la carte en haut a gauche
scr_map   equ scroll_vars+6             ; carte (MAP_NOM)
scr_mapw  equ scroll_vars+8             ; largeur de la carte (cases)
scr_rows  equ scroll_vars+9             ; rangees de tuiles dessinees
scr_shift equ scroll_vars+10            ; decalage fin (CPC+ : 0-15 pixels mode 2)
scr_cw    equ scroll_vars+11            ; caracteres par tuile
scr_max   equ scroll_vars+12            ; dernier caractere de depart possible
scr_tmp   equ scroll_vars+14
scr_pend  equ scroll_vars+15            ; colonne en attente : 0 aucune, 1 a droite, 2 a gauche
                                        ;   (scr_tmp+1 : scroll_column le preserve)

SCR_COLS  equ 40                        ; largeur de l'ecran en caracteres

; scroll_init : HL = carte (MAP_NOM), D = largeur (cases), E = rangees a afficher
;   dessine le debut de la carte (camera en 0) ; tiles_use doit avoir ete appele
scroll_init:
        ld (scr_map),hl
        ld a,d
        ld (scr_mapw),a
        ld a,e
        ld (scr_rows),a
        ld a,(tl_w)                     ; caracteres par tuile = largeur / 2
        srl a
        jr nz,sci_cw
        inc a
sci_cw:  ld (scr_cw),a
        ld b,a                          ; dernier depart = largeur x cw - 40
        ld hl,0
        ld a,(scr_mapw)
        ld e,a
        ld d,0
sci_m:   add hl,de
        djnz sci_m
        ld de,SCR_COLS
        or a
        sbc hl,de
        jr nc,sci_mx
        ld hl,0                         ; carte plus etroite que l'ecran
sci_mx:  ld (scr_max),hl
        ld hl,0
        ld (scr_off),hl
        ld (scr_off2),hl
        ld (scr_char),hl
        xor a
        ld (scr_shift),a
        ld b,0                          ; dessine les 40 colonnes
sci_c:   push bc
        ld a,b
        ld l,b
        ld h,0
        call scroll_column
        pop bc
        inc b
        ld a,b
        cp SCR_COLS
        jr nz,sci_c
        xor a                           ; rien en attente
        ld (scr_pend),a
        jp scroll_apply

; scroll_to : HL = position de la camera (pixels mode 2) -> avance d'une colonne
;   au plus par appel (appeler a chaque image). La nouvelle colonne est
;   dessinee par le scroll_apply suivant.
scroll_to:
        bit 7,h                         ; bornes : 0 .. scr_max x 16
        jr z,sct_p
        ld hl,0
sct_p:   push hl
        ld hl,(scr_max)
        add hl,hl
        add hl,hl
        add hl,hl
        add hl,hl
        ex de,hl                        ; DE = maximum
        pop hl
        push hl
        or a
        sbc hl,de
        pop hl
        jr c,sct_in
        ex de,hl
sct_in:
        if ASIC
        ld de,15                        ; CPC+ : caractere = (X + 15) / 16, decalage fin
        add hl,de
        endif
        push hl
        srl h
        rr l
        srl h
        rr l
        srl h
        rr l
        srl h
        rr l                            ; HL = caractere vise
        if ASIC
        pop de
        ld a,e
        and 15
        cpl
        and 15                          ; decalage = 15 - ((X+15) mod 16)
        ld (scr_shift),a
        else
        pop de
        endif
        ld de,(scr_char)
        or a
        sbc hl,de
        ret z                           ; deja en place
        jr c,scroll_left
; scroll_right : un caractere vers la droite (nouvelle colonne a droite)
scroll_right:
        ld hl,(scr_char)
        ld de,(scr_max)
        or a
        sbc hl,de
        ret nc
        call scroll_flush               ; (une colonne deja en attente : dessinee maintenant)
        ld hl,(scr_char)
        inc hl
        ld (scr_char),hl
        ld hl,(scr_off)
        inc hl
        call scroll_set
        ld a,1                          ; a dessiner par scroll_apply : position 39
        ld (scr_pend),a
        ret
; scroll_left : un caractere vers la gauche
scroll_left:
        ld hl,(scr_char)
        ld a,h
        or l
        ret z
        call scroll_flush
        ld hl,(scr_char)
        dec hl
        ld (scr_char),hl
        ld hl,(scr_off)
        dec hl
        call scroll_set
        ld a,2                          ; a dessiner par scroll_apply : position 0
        ld (scr_pend),a
        ret

; scroll_flush : dessine la colonne en attente (avec le debut d'ecran courant)
scroll_flush:
        ld a,(scr_pend)
        or a
        ret z
        ld hl,(scr_char)
        dec a
        ld a,0
        ld (scr_pend),a                 ; (LD ne change pas les indicateurs)
        jr nz,scroll_column             ; 2 : a gauche, caractere scr_char en position 0
        ld de,SCR_COLS-1                ; 1 : a droite, caractere scr_char + 39
        add hl,de
        ld a,SCR_COLS-1
        jr scroll_column
scroll_set:
        ld a,h
        and 3
        ld h,a
        ld (scr_off),hl
        add hl,hl
        ld (scr_off2),hl
        ret

; scroll_apply : envoie le debut d'ecran au CRTC (et le decalage fin sur CPC+),
;   puis dessine la colonne en attente. A appeler juste apres wait_frame (et,
;   sur CPC, apres avoir efface les sprites logiciels).
scroll_apply:
        ld hl,(scr_off)
        ld bc,CRTC_SEL+12
        out (c),c
        ld a,h
        or #30                          ; ecran en &C000
        inc b
        out (c),a
        dec b
        inc c
        out (c),c
        inc b
        out (c),l
        if ASIC
        ld a,(scr_shift)
        or #80                          ; bord gauche elargi : cache la colonne en cours
        ld (ASIC_SSCR),a
        endif
        jp scroll_flush                 ; R12/R13 ne comptent qu'a l'image suivante :
                                        ;   on dessine pendant le bord bas

; scroll_column : HL = caractere de la carte, A = position a l'ecran (0-40)
;   (scr_pend, IX et IY sont preserves)
scroll_column:
        ld e,a
        ld a,(scr_pend)
        push af
        push ix
        push iy
        ld a,e
        call scc_go
        pop iy
        pop ix
        pop af
        ld (scr_pend),a
        ret
scc_go: add a,a
        ld (scr_tmp),a                  ; colonne ecran en octets
        ld a,(scr_cw)                   ; tuile = HL / cw, octet dans la tuile = reste x 2
        ld b,a                          ;   (cw = 1, 2 ou 4 : un masque et des decalages)
        dec a
        and l
        add a,a
        ld (scr_tmp+1),a                ; octet dans la tuile
scc_d:  srl b
        jr z,scc_dd
        srl h
        rr l
        jr scc_d
scc_dd: ex de,hl                        ; DE = numero de la case dans la rangee
        ld hl,(scr_map)
        add hl,de                       ; HL = case de la rangee 0
        ld c,0                          ; C = ligne ecran
        ld a,(hl)                       ; IXL = derniere tuile calculee (IY = ses
        inc a                           ;   graphismes) : ici, une autre que la 1re
        ld ixl,a
        ld a,(scr_rows)
scc_r:  push af                         ; rangees de tuiles restantes
        push hl                         ; case de la carte
        ld a,(hl)
        cp ixl                          ; meme tuile que la rangee precedente (ciel,
        jr nz,scc_g                     ;   sol...) : pas de multiplication
        push iy
        pop hl
        jr scc_h
scc_g:  ld ixl,a
        call sc_gfx                     ; HL = graphismes de la tuile (+ octet)
        push hl
        pop iy
scc_h:
        ld a,(tl_h)                     ; rangees de caracteres (8 lignes) par tuile
        rrca
        rrca
        rrca
        and 31
scc_c:  push af
        push hl                         ; adresse ecran de la ligne C (une fois par
        ld a,(scr_tmp)                  ;   rangee : le debut d'ecran fait tourner
        ld b,a                          ;   les blocs de 2 Ko)
        call scr_xy
        ex de,hl                        ; DE = ecran
        pop hl                          ; HL = graphismes
        ld a,(tl_w)
        dec a
        ld b,a                          ; B = largeur de la tuile - 1
        repeat 8                        ; 8 lignes deroulees (22 NOP chacune)
        ld a,(hl)                       ; 2 octets = un caractere (jamais coupe :
        ld (de),a                       ;   adresse paire, INC E suffit)
        inc hl
        inc e
        ld a,(hl)
        ld (de),a
        dec e
        ld a,l                          ; ligne suivante de la tuile
        add a,b
        ld l,a
        adc a,h
        sub l
        ld h,a
        ld a,d                          ; ligne suivante de l'ecran : + &800
        add a,8
        ld d,a
        rend
        ld a,c
        add a,8
        ld c,a
        pop af
        dec a
        jp nz,scc_c
        pop hl                          ; rangee suivante de la carte
        ld a,(scr_mapw)
        add a,l
        ld l,a
        adc a,h
        sub l
        ld h,a
        pop af
        dec a
        jp nz,scc_r
        ret

; sc_gfx : A = tuile -> HL = tl_gfx + tuile x taille + octet de la colonne
sc_gfx:
        push bc
        ld hl,0
        ld de,(tl_size)
        ld b,8
scg_m:   add hl,hl
        rla
        jr nc,scg_n
        add hl,de
scg_n:   djnz scg_m
        ld de,(tl_gfx)
        add hl,de
        ld a,(scr_tmp+1)
        ld e,a
        ld d,0
        add hl,de
        pop bc
        ret

; scr_xy : B = colonne (octets, 0-81), C = ligne -> HL = adresse ecran,
;   en tenant compte du defilement (memoire circulaire par bloc de 2 Ko)
scr_xy:
        push de
        ld l,c
        ld h,0
        add hl,hl
        ld de,line_addr
        add hl,de
        ld e,(hl)
        inc hl
        ld d,(hl)                       ; DE = adresse de la ligne sans defilement
        ld hl,(scr_off2)
        ld a,b
        add a,l
        ld l,a
        adc a,h
        sub l
        ld h,a
        add hl,de
        ld a,h                          ; garde le bloc (bits 11-15) de la ligne
        and 7
        ld h,a
        ld a,d
        and #F8
        or h
        ld h,a
        pop de
        ret
