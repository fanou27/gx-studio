;=============================================================================
; lib/combat/grands_sprites.asm - grands sprites logiciels sur ecran overscan
; (GX Studio 0.14.0)   (c) 2026 ALONSO Stephane [Fanou]
;
; Pour les personnages trop grands pour les sprites materiels (un combattant
; de 64 x 104 points en demanderait plus de vingt). Les images sont celles
; de assets/grands_sprites/NOM/*.png, compressees "en traits" par le studio
; (format : voir gen/GrandSprite.java) et rangees dans les pages de la
; cartouche ; table GS_NOM (5 octets par image : page relative, adresse,
; taille), numeros GSF_NOM_IMAGE.
;
; Principe, a chaque appel de gs_render, pour chaque ligne touchee, de haut
; en bas :
;   - on efface ce que chaque emplacement avait dessine sur cette ligne en
;     recopiant le decor propre, lu dans la cartouche : la fenetre ROM haute
;     montre la page du decor, ou le decor de l'octet d'ecran A se trouve en
;     A OR &C000 (voir overscan.asm) ; un simple LDIR suffit ;
;   - on dessine les nouvelles images : octets pleins par LDIR, octets a
;     moitie transparents par (decor AND masque) OR points.
; Effacer puis redessiner ligne par ligne laisse tres peu de temps au
; faisceau pour montrer un sprite a moitie efface : pas besoin d'un second
; ecran (il n'y a pas la place en overscan). L'emplacement 1 passe devant
; le 0. Les images sont recopiees en RAM par gs_set (la fenetre ROM ne peut
; pas montrer a la fois l'image et le decor) ; si l'image ne change pas,
; la copie est evitee.
; L'appelant garde le sprite dans l'ecran (aucun decoupage aux bords).
;
; Requis : overscan.asm, les variables de lib/combat/variables.asm.
; Le code est ecrit deux fois (macros GS_..., k = 0 ou 1) : chaque
; emplacement a ses variables a des adresses fixes, plus rapides a lire
; qu'a travers IX.
;=============================================================================
GS_NB           equ 2                   ; emplacements

; ------------------------------------------------------------------ macros
macro GSM_SET k
        ld a,b
        ld (gs_fx{k}),a
        ld a,(gs_key{k}+2)              ; meme image que dans le tampon ?
        cp c
        jr nz,@copie
        ld de,(gs_key{k})
        ld a,l
        cp e
        jr nz,@copie
        ld a,h
        cp d
        jr z,@lue
@copie: ld (gs_key{k}),hl
        ld a,c
        ld (gs_key{k}+2),a
        ld b,0                          ; HL += 5 x image
        ld e,c
        ld d,b
        add hl,de
        add hl,de
        add hl,de
        add hl,de
        add hl,de
        ld a,(hl)                       ; page relative
        inc hl
        add a,COMBAT_PAGE
        call ovs_rom
        ld e,(hl)
        inc hl
        ld d,(hl)
        inc hl
        ld c,(hl)
        inc hl
        ld b,(hl)
        ex de,hl                        ; HL = image en ROM, BC = taille
        ld de,gs_buf{k}
        ldir
        call ovs_rom_back
@lue:   ld hl,gs_buf{k}+1
        ld a,(hl)                       ; nl
        inc hl
        ld (gs_ptr{k}),hl
        ld (gs_nl{k}),a
        ld a,(gs_buf{k})                ; dy (signe)
        ld hl,(gs_ay)                   ; haut = ancrage + dy
        ld e,a
        rla
        sbc a,a
        ld d,a
        add hl,de
        ld (gs_top{k}),hl
        ld a,1
        ld (gs_on{k}),a
        ret
mend

; lignes [gs_ymin, gs_ymax) : anciennes et nouvelles lignes de l'emplacement k
macro GS_BORNES k
        ld hl,(gs_otop{k})
        ld de,(gs_obot{k})
        call gb_ajoute
        ld a,(gs_on{k})
        or a
        jr z,@fin
        ld hl,(gs_top{k})
        ld a,(gs_nl{k})
        ld e,a
        ld d,0
        ex de,hl
        add hl,de
        ex de,hl
        call gb_ajoute
@fin:
mend

; pointeur d'etendues sur la premiere ligne ; lignes a sauter, lignes a dessiner
macro GS_PREP k
        ld hl,(gs_ymin)
        add hl,hl
        ld de,gs_ext{k}
        add hl,de
        ld (gs_e{k}),hl
        xor a
        ld (gs_cnt{k}),a
        ld a,(gs_on{k})
        or a
        jr z,@fin
        ld hl,(gs_top{k})
        ld de,(gs_ymin)
        or a
        sbc hl,de
        ld a,l
        ld (gs_skip{k}),a
        ld a,(gs_nl{k})
        ld (gs_cnt{k}),a
@fin:
mend

; efface la ligne : recopie le decor sur ce qui avait ete dessine
macro GS_EFFACE k
        ld hl,(gs_e{k})
        ld a,(hl)                       ; colonne
        inc hl
        ld c,(hl)                       ; largeur
        inc hl
        ld (gs_e{k}),hl
        inc c
        dec c
        jr z,@fin
        dec hl
        ld (hl),0
        ld hl,(gs_lad)
        add a,l
        ld e,a
        adc a,h
        sub e
        ld d,a                          ; DE = ecran
        or #C0
        ld h,a                          ; HL = decor (ecran OR &C000)
        ld l,e
        ld b,0
        ldir
@fin:
mend

; dessine la ligne de la nouvelle image
macro GS_DESSINE k
        ld a,(gs_skip{k})
        or a
        jr z,@d
        dec a
        ld (gs_skip{k}),a
        jr @fin
@d:     ld a,(gs_cnt{k})
        or a
        jr z,@fin
        dec a
        ld (gs_cnt{k}),a
        ld hl,(gs_ptr{k})
        ld a,(hl)                       ; largeur
        inc hl
        or a
        jr z,@st
        ld c,a
        ld a,(gs_fx{k})
        add a,(hl)                      ; + x0 (decale de 128)
        inc hl
        sub 128                         ; A = colonne de debut
        ex de,hl
        ld hl,(gs_e{k})                 ; etendue (a effacer la prochaine fois)
        dec hl
        ld (hl),c
        dec hl
        ld (hl),a
        ld hl,(gs_lad)
        add a,l
        ld l,a
        jr nc,@nc
        inc h
@nc:    ex de,hl                        ; HL = traits, DE = ecran
        call gd_traits
@st:    ld (gs_ptr{k}),hl
@fin:
mend

; les nouvelles lignes deviennent les anciennes
macro GS_GARDE k
        ld hl,0
        ld d,h
        ld e,l
        ld a,(gs_on{k})
        or a
        jr z,@v
        ld hl,(gs_top{k})
        ld a,(gs_nl{k})
        ld e,a
        ex de,hl
        add hl,de
        ex de,hl
@v:     ld (gs_otop{k}),hl
        ld (gs_obot{k}),de
mend

; ------------------------------------------------------------------ routines
; gs_init : emplacements vides, etendues a zero
gs_init:
        xor a
        ld (gs_on0),a
        ld (gs_on1),a
        ld hl,0
        ld (gs_otop0),hl
        ld (gs_obot0),hl
        ld (gs_otop1),hl
        ld (gs_obot1),hl
        dec a
        ld (gs_key0+2),a                ; aucune image en tampon
        ld (gs_key1+2),a
        ld hl,gs_ext0                   ; etendues : 2 x 272 x 2 octets a zero
        ld de,gs_ext0+1
        ld bc,OVS_LIGNES*4-1
        ld (hl),0
        ldir
        ret

; gs_set : A = emplacement, HL = table (GS_NOM), C = image (GSF_NOM_...),
;   B = colonne de l'ancrage (octet 0-95), (gs_ay) = ligne de l'ancrage (0-271)
gs_set:
        or a
        jp nz,gs_set1
        GSM_SET 0
gs_set1:
        GSM_SET 1

; gs_hide : A = emplacement (efface au prochain gs_render)
gs_hide:
        or a
        jr nz,gh_1
        ld (gs_on0),a
        ret
gh_1:   xor a
        ld (gs_on1),a
        ret

; gs_render : efface les anciennes images et dessine les nouvelles
gs_render:
        ld hl,#FFFF
        ld (gs_ymin),hl
        inc hl
        ld (gs_ymax),hl
        GS_BORNES 0
        GS_BORNES 1
        ld hl,(gs_ymax)
        ld de,(gs_ymin)
        or a
        sbc hl,de                       ; HL = ymax - ymin
        ret c
        ret z
        ld (gs_n),hl
        GS_PREP 0
        GS_PREP 1
        ld hl,(gs_ymin)                 ; premiere ligne : son adresse, sa page de decor
        add hl,hl
        ld de,ovs_ligne
        add hl,de
        ld (gs_lptr),hl
        ld hl,(gs_ymin)
        ld de,OVS_LIGNE_BAS
        or a
        sbc hl,de                       ; HL = ymin - 168
        ld a,(ovs_page)
        ld c,0
        jr c,gr_haut
        inc a                           ; dans la moitie basse : page du bas
        jr gr_p
gr_haut:
        ld b,a                          ; dans la moitie haute : 168 - ymin lignes avant le bas
        xor a
        sub l
        ld c,a
        ld a,b
gr_p:   push bc
        call ovs_rom
        pop bc
        ld a,c
        ld (gs_bas),a
gr_ligne:
        ld hl,(gs_lptr)                 ; adresse de la ligne
        ld e,(hl)
        inc hl
        ld d,(hl)
        inc hl
        ld (gs_lptr),hl
        ld (gs_lad),de
        GS_EFFACE 0
        GS_EFFACE 1
        GS_DESSINE 0
        GS_DESSINE 1
        ld a,(gs_bas)                   ; passage dans la moitie basse : page du bas
        or a
        jr z,gr_suite
        dec a
        ld (gs_bas),a
        jr nz,gr_suite
        ld a,(ovs_page)
        inc a
        call ovs_rom
gr_suite:
        ld hl,(gs_n)
        dec hl
        ld (gs_n),hl
        ld a,h
        or l
        jp nz,gr_ligne
        GS_GARDE 0
        GS_GARDE 1
        jp ovs_rom_back

; gb_ajoute : etend [gs_ymin, gs_ymax) a [HL, DE) (rien si vide)
gb_ajoute:
        push hl
        or a
        sbc hl,de
        pop hl
        ret nc
        push de
        ld de,(gs_ymin)
        push hl
        or a
        sbc hl,de
        pop hl
        jr nc,gb_1
        ld (gs_ymin),hl
gb_1:   pop hl                          ; HL = fin
        ld de,(gs_ymax)
        push hl
        or a
        sbc hl,de
        pop hl
        ret c
        ld (gs_ymax),hl
        ret

; gd_traits : HL -> traits d'une ligne, DE = ecran du premier octet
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
        or #C0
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
