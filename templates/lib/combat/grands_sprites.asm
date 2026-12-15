;=============================================================================
; lib/combat/grands_sprites.asm - grands sprites logiciels sur ecran overscan
; (GX Studio 0.14.1)   (c) 2026 ALONSO Stephane [Fanou]
;
; Pour les personnages trop grands pour les sprites materiels (un combattant
; de 64 x 104 points en demanderait plus de vingt). Les images sont celles
; de assets/grands_sprites/NOM/*.png, compressees "en traits" par le studio
; (format : voir gen/GrandSprite.java) et rangees dans les pages de la
; cartouche ; table GS_NOM (5 octets par image : page relative, adresse,
; taille), numeros GSF_NOM_IMAGE ; avec miroir.txt, l'image i retournee est
; l'image i + GS_NOM_N.
;
; Principe, a chaque appel de gs_render, pour chaque ligne touchee, de haut
; en bas :
;   - on efface ce que l'emplacement avait dessine sur cette ligne en
;     recopiant le decor propre, lu dans la cartouche : la fenetre ROM haute
;     montre la page du decor, ou le decor de l'octet d'ecran A se trouve en
;     A OR &C000 (voir overscan.asm) ; un simple LDIR suffit ;
;   - on dessine la nouvelle ligne : octets pleins par LDIR, octets a moitie
;     transparents par (decor AND masque) OR points.
; Effacer puis redessiner ligne par ligne laisse tres peu de temps au
; faisceau pour montrer un sprite a moitie efface : pas besoin d'un second
; ecran (il n'y a pas la place en overscan). L'emplacement 1 passe devant
; le 0.
;
; 0.14.1 : un emplacement dont l'image, la colonne et la ligne n'ont pas
; change n'est pas redessine, sauf sur les lignes ou l'autre emplacement
; (qui a change) le chevauche ; chaque image commence par la table de ses
; lignes (faite par le studio) : on va droit a la ligne voulue.
;
; Les images sont recopiees en RAM par gs_set (la fenetre ROM ne peut pas
; montrer a la fois l'image et le decor) ; si l'image ne change pas, la
; copie est evitee. L'appelant garde le sprite dans l'ecran (aucun
; decoupage aux bords).
;
; Requis : overscan.asm, les variables de lib/combat/variables.asm.
; Le code est ecrit deux fois (macros GSM_..., k = 0 ou 1) : chaque
; emplacement a ses variables a des adresses fixes, plus rapides a lire
; qu'a travers IX.
;=============================================================================
GS_NB           equ 2                   ; emplacements

; ------------------------------------------------------------------ macros
macro GSM_SET k
        ld a,(gs_on{k})                 ; change si l'emplacement etait vide...
        xor 1
        ld d,a
        ld a,(gs_chg{k})
        or d
        ld (gs_chg{k}),a
        ld a,1
        ld (gs_on{k}),a
        ld a,(gs_fx{k})                 ; ...ou si la colonne change
        cp b
        jr z,@fx
        ld a,b
        ld (gs_fx{k}),a
        ld a,1
        ld (gs_chg{k}),a
@fx:    ld a,(gs_key{k}+2)              ; meme image que dans le tampon ?
        cp c
        jr nz,@copie
        ld de,(gs_key{k})
        ld a,l
        cp e
        jr nz,@copie
        ld a,h
        cp d
        jr z,@lue
@copie: ld a,1
        ld (gs_chg{k}),a
        ld (gs_key{k}),hl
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
        call gs_copie
        call ovs_rom_back
        ld a,(gs_buf{k}+1)              ; nl
        ld (gs_nl{k}),a
@lue:   ld a,(gs_buf{k})                ; haut = ancrage + dy (signe)
        ld hl,(gs_ay)
        ld e,a
        rla
        sbc a,a
        ld d,a
        add hl,de
        ld de,(gs_top{k})
        ld (gs_top{k}),hl
        or a
        sbc hl,de
        ret z
        ld a,1
        ld (gs_chg{k}),a
        ret
mend

; lignes [gs_ymin, gs_ymax) : anciennes et nouvelles lignes de l'emplacement k s'il a change
macro GSM_BORNES k
        ld a,(gs_chg{k})
        or a
        jr z,@fin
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

; ancienne etendue (ce qui est dessine sur la ligne gs_y) : gs_oc, gs_ow ; pour un emplacement
; qui a change, sa nouvelle ligne : gs_lp, colonne gs_nc, largeur gs_nw (0 si rien), par les
; compteurs prepares par GSM_PREP
macro GSM_LIGNE k
        ld hl,(gs_e{k})
        ld a,(hl)
        ld (gs_oc{k}),a
        inc hl
        ld a,(hl)
        ld (gs_ow{k}),a
        inc hl
        ld (gs_e{k}),hl
        ld a,(gs_chg{k})
        or a
        jr z,@fin
        ld a,(gs_skip{k})
        or a
        jr z,@d
        dec a
        ld (gs_skip{k}),a
        jr @rien
@d:     ld a,(gs_cnt{k})
        or a
        jr z,@rien
        dec a
        ld (gs_cnt{k}),a
        ld hl,(gs_tp{k})                ; table des lignes de l'image
        ld e,(hl)
        inc hl
        ld d,(hl)
        inc hl
        ld (gs_tp{k}),hl
        ld hl,gs_buf{k}
        add hl,de
        ld (gs_lp{k}),hl
        ld a,(hl)                       ; largeur
        ld (gs_nw{k}),a
        or a
        jr z,@fin
        inc hl
        ld a,(gs_fx{k})
        add a,(hl)                      ; + x0 (decale de 128)
        sub 128
        ld (gs_nc{k}),a
        jr @fin
@rien:  xor a
        ld (gs_nw{k}),a
@fin:
mend

; ligne gs_y d'un emplacement qui n'a pas change mais qu'il faut refaire (chevauche) : acces direct
macro GSM_LIGNE_IDX k
        xor a
        ld (gs_nw{k}),a
        ld a,(gs_on{k})
        or a
        jr z,@fin
        ld hl,(gs_y)
        ld de,(gs_top{k})
        or a
        sbc hl,de                       ; indice de la ligne dans l'image
        jr c,@fin
        ld a,h
        or a
        jr nz,@fin
        ld a,(gs_nl{k})
        cp l
        jr c,@fin
        jr z,@fin
        add hl,hl
        ld de,gs_buf{k}+2
        add hl,de
        ld e,(hl)
        inc hl
        ld d,(hl)
        ld hl,gs_buf{k}
        add hl,de
        ld (gs_lp{k}),hl
        ld a,(hl)
        ld (gs_nw{k}),a
        or a
        jr z,@fin
        inc hl
        ld a,(gs_fx{k})
        add a,(hl)
        sub 128
        ld (gs_nc{k}),a
@fin:
mend

; emplacement u inchange, c change : u est redessine sur cette ligne si c le chevauche
macro GSM_FORCE c,u
        ld a,(gs_ow{u})
        or a
        jr z,@fin
        ld d,a
        ld a,(gs_oc{u})
        ld e,a
        ld a,(gs_oc{c})
        ld b,a
        ld a,(gs_ow{c})
        call gs_chev
        jr c,@oui
        ld a,(gs_nc{c})
        ld b,a
        ld a,(gs_nw{c})
        call gs_chev
        jr nc,@fin
@oui:   ld a,1
        ld (gs_act{u}),a
        GSM_LIGNE_IDX {u}
@fin:
mend

; efface l'ancienne etendue de la ligne (si l'emplacement est a refaire)
macro GSM_EFFACE k
        ld a,(gs_act{k})
        or a
        jr z,@fin
        ld a,(gs_ow{k})
        or a
        jr z,@fin
        ld c,a
        ld hl,(gs_e{k})
        dec hl
        ld (hl),0
        ld a,(gs_oc{k})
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

; dessine la nouvelle ligne (si l'emplacement est a refaire)
macro GSM_DESSINE k
        ld a,(gs_act{k})
        or a
        jr z,@fin
        ld a,(gs_nw{k})
        or a
        jr z,@fin
        ld hl,(gs_e{k})                 ; etendue (a effacer la prochaine fois)
        dec hl
        ld (hl),a
        dec hl
        ld a,(gs_nc{k})
        ld (hl),a
        ld hl,(gs_lad)
        add a,l
        ld e,a
        adc a,h
        sub e
        ld d,a                          ; DE = ecran
        ld hl,(gs_lp{k})
        inc hl
        inc hl
        call gd_traits
@fin:
mend

; les nouvelles lignes deviennent les anciennes
macro GSM_GARDE k
        ld a,(gs_chg{k})
        or a
        jr z,@fin
        xor a
        ld (gs_chg{k}),a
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
@fin:
mend

; pointeur d'etendues sur la premiere ligne ; pour un emplacement qui a change : lignes a
; sauter avant l'image, lignes de l'image a dessiner, pointeur dans la table des lignes
macro GSM_PREP k
        ld hl,(gs_ymin)
        add hl,hl
        ld de,gs_ext{k}
        add hl,de
        ld (gs_e{k}),hl
        xor a
        ld (gs_skip{k}),a
        ld (gs_cnt{k}),a
        ld a,(gs_chg{k})
        or a
        jr z,@fin
        ld a,(gs_on{k})
        or a
        jr z,@fin
        ld hl,(gs_top{k})
        ld de,(gs_ymin)
        or a
        sbc hl,de                       ; haut - ymin (>= 0 : l'emplacement a change, ymin <= haut)
        ld a,l
        ld (gs_skip{k}),a
        ld a,(gs_nl{k})
        ld (gs_cnt{k}),a
        ld hl,gs_buf{k}+2
        ld (gs_tp{k}),hl
@fin:
mend

; ------------------------------------------------------------------ routines
; gs_init : emplacements vides, etendues a zero
gs_init:
        xor a
        ld (gs_on0),a
        ld (gs_on1),a
        ld (gs_chg0),a
        ld (gs_chg1),a
        ld (gs_fx0),a
        ld (gs_fx1),a
        ld hl,0
        ld (gs_otop0),hl
        ld (gs_obot0),hl
        ld (gs_otop1),hl
        ld (gs_obot1),hl
        ld (gs_top0),hl
        ld (gs_top1),hl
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
        ld a,(gs_on0)                   ; change s'il etait affiche
        ld hl,gs_chg0
        or (hl)
        ld (hl),a
        xor a
        ld (gs_on0),a
        ret
gh_1:   ld a,(gs_on1)
        ld hl,gs_chg1
        or (hl)
        ld (hl),a
        xor a
        ld (gs_on1),a
        ret

; gs_copie : BC octets (BC > 0) de HL vers DE, par LDI deroules (16 T par octet au lieu de 21)
gs_copie:
        ld a,c
        and 15
        jr z,gc_b
        push bc
        ld c,a
        ld b,0
        ldir                            ; le reste de la division par 16
        pop bc
        ld a,c
        and #F0
        ld c,a
        or b
        ret z
gc_b:   repeat 16
        ldi
        rend
        jp pe,gc_b
        ret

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

; gs_render : efface les anciennes images et dessine les nouvelles
gs_render:
        ld a,(gs_chg0)
        ld hl,gs_chg1
        or (hl)
        ret z                           ; rien n'a change
        ld hl,#FFFF
        ld (gs_ymin),hl
        inc hl
        ld (gs_ymax),hl
        GSM_BORNES 0
        GSM_BORNES 1
        ld hl,(gs_ymax)
        ld de,(gs_ymin)
        or a
        sbc hl,de                       ; HL = ymax - ymin
        jp c,gr_fini
        jp z,gr_fini
        ld (gs_n),hl
        GSM_PREP 0
        GSM_PREP 1
        ld hl,(gs_ymin)                 ; premiere ligne : son adresse, sa page de decor
        ld (gs_y),hl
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
        ld hl,(gs_y)
        inc hl
        ld (gs_y),hl
        ld hl,(gs_n)
        dec hl
        ld (gs_n),hl
        ld a,h
        or l
        jp nz,gr_ligne
gr_fini:
        GSM_GARDE 0
        GSM_GARDE 1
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
