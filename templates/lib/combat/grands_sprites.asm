;=============================================================================
; lib/combat/grands_sprites.asm - grands sprites logiciels sur ecran overscan
; (GX Studio 0.14.3)   (c) 2026 ALONSO Stephane [Fanou]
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
; en bas : on efface ce que l'emplacement avait dessine sur cette ligne en
; recopiant le decor propre, lu dans la cartouche, puis on dessine la
; nouvelle ligne (octets pleins par LDIR, octets a moitie transparents par
; (decor AND masque) OR points). Effacer puis redessiner ligne par ligne
; laisse tres peu de temps au faisceau pour montrer un sprite a moitie
; efface : pas besoin d'un second ecran (pas la place en overscan). Un
; emplacement qui n'a pas change n'est pas redessine, sauf la ou l'autre le
; chevauche ; l'emplacement 1 passe devant le 0.
;
; 0.14.2 : deux fenetres sur la cartouche en meme temps, plus de copie.
;   - Pendant le dessin, la ROM basse (registre RMR2 de l'ASIC) montre la
;     page du decor en &4000-&7FFF : le decor de l'octet d'ecran A est en
;     (A AND &3FFF) OR &4000. Les pages du decor doivent donc etre parmi les
;     pages 0 a 7 de la cartouche (les images overscan passent en premier).
;   - La ROM haute montre la page de l'image de chaque combattant : les
;     traits sont lus directement dans la cartouche, sans copie en RAM.
;   - La boucle de dessin tourne en RAM (GS_RAM : la page 0 n'est plus en
;     &0000 pendant ce temps) ; les interruptions passent en mode 2 (table
;     en GS_IM2 x 256, 257 octets) vers un relais en RAM qui remet la page 0
;     et les registres de l'ASIC le temps du gestionnaire raster.
; 0.14.3 : image retournee a l'execution. Le numero d'image + GS_MIROIR (&80)
;     dessine l'image tournee vers la gauche, sans la ranger une seconde fois dans
;     la cartouche (miroir.txt n'est plus utile) : les octets sont ecrits de droite
;     a gauche, chacun passe par une table qui echange ses deux points
;     (GS_MIRT, 256 octets en RAM, a la fin de la zone GS_RAM). L'octet x d'une
;     ligne (par rapport a l'ancrage) va en -x-1 : l'image retournee est celle
;     qu'on obtient en retournant le PNG si l'ancrage est au milieu.
; L'appelant garde le sprite dans l'ecran (aucun decoupage aux bords).
;
; Requis : overscan.asm, les variables de lib/combat/variables.asm,
;   GS_RAM (adresse en RAM pour la boucle de dessin, environ 1,5 Ko),
;   GS_IM2 (octet haut de la table des interruptions : 257 octets en
;   GS_IM2 x 256, relais en (GS_IM2+1) x 257, une trentaine d'octets).
; La boucle utilise IX et IY (le C compile par GX Studio laisse IY libre et
; les fonctions C de lib/combat sauvent IX).
; Le code est ecrit deux fois (macros GSM_..., k = 0 ou 1) : chaque
; emplacement a ses variables a des adresses fixes, plus rapides a lire
; qu'a travers IX.
;=============================================================================
GS_NB           equ 2                   ; emplacements
GS_RMR2_NORMAL  equ #B8                 ; page 0 en &0000, registres de l'ASIC en &4000
GS_RMR2_DECOR   equ #A8                 ; + page : page de la ROM basse en &4000 (pas d'ASIC)
GS_RELAIS_ADR   equ (GS_IM2+1)*257      ; adresse du relais des interruptions
GS_MIROIR       equ #80                 ; (0.14.3) + numero d'image : image retournee
GS_MIRT         equ (GS_RAM+#800-256)/256*256   ; table d'echange des deux points d'un octet
GS_MBLK         equ 51                  ; octets pleins d'un trait au plus (dessin retourne)

; ------------------------------------------------------------------ macros (ROM)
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
@fx:    ld a,(gs_key{k}+2)              ; meme image qu'avant ?
        cp c
        jr nz,@autre
        ld de,(gs_key{k})
        ld a,l
        cp e
        jr nz,@autre
        ld a,h
        cp d
        jr z,@lue
@autre: ld a,1
        ld (gs_chg{k}),a
        ld (gs_key{k}),hl
        ld a,c
        ld (gs_key{k}+2),a
        ld a,c                          ; (0.14.3) bit 7 : retournee
        and GS_MIROIR
        ld (gs_mir{k}),a
        res 7,c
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
        or #80
        ld (gs_pg{k}),a                 ; (pret pour OUT vers &DF00)
        ld e,(hl)
        inc hl
        ld d,(hl)
        ld (gs_im{k}),de                ; l'image, dans sa page (fenetre &C000)
        call ovs_rom
        ex de,hl
        ld e,(hl)                       ; dy (signe)
        inc hl
        ld a,(hl)                       ; nl
        ld (gs_nl{k}),a
        ld a,e
        ld (gs_dy{k}),a
        call ovs_rom_back
@lue:   ld a,(gs_dy{k})                 ; haut = ancrage + dy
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

; pour un emplacement qui a change : lignes a sauter avant l'image, lignes de l'image a
; dessiner, pointeur dans la table des lignes ; page, image et colonne ecrites dans la boucle
; en RAM (code qui se modifie : lu plus vite qu'une variable)
macro GSM_PREP k
        ld a,(gs_pg{k})
        ld (gsm_pl{k}+1),a
        ld (gsm_pd{k}+1),a
        ld hl,(gs_im{k})
        ld (gsm_im{k}+1),hl
        ld a,(gs_fx{k})
        sub 128
        ld (gsm_fx{k}+1),a
        ld a,(gs_mir{k})                ; (0.14.3) colonne de la ligne a l'endroit ou retournee
        or a
        ld hl,gd_traits
        ld bc,#0086                     ; add a,(hl) ; nop
        ld de,0                         ; nop : nop
        jr z,@m
        ld hl,gd_mtraits
        ld bc,#9096                     ; sub (hl) ; sub b
        ld de,#3D80                     ; add a,b : dec a
@m:     ld (gsm_ca{k}+1),hl
        ld a,c
        ld (gsm_o1{k}),a
        ld (gsm_p1{k}),a
        ld a,b
        ld (gsm_o2{k}),a
        ld (gsm_p2{k}),a
        ld (gsm_o3{k}),de
        ld (gsm_p3{k}),de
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
        ld hl,(gs_im{k})
        inc hl
        inc hl
        ld (gs_tp{k}),hl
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

; ------------------------------------------------------------------ macros (RAM)
; IX -> etendues dessinees de la ligne : (ix+0) colonne et (ix+1) largeur de l'emplacement 0,
; (ix+2), (ix+3) de l'emplacement 1.
; Nouvelle ligne d'un emplacement qui a change : gs_lp, colonne gs_nc, largeur gs_nw (0 si rien)
macro GSM_LIGNE k
        xor a
        ld (gs_nw{k}),a
        ld a,(gs_chg{k})
        or a
        jr z,@fin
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
gsm_pl{k}:
        ld a,0                          ; (page de l'image + &80, ecrite par GSM_PREP)
        ld bc,ROMSEL
        out (c),a
        ld hl,(gs_tp{k})                ; table des lignes de l'image
        ld e,(hl)
        inc hl
        ld d,(hl)
        inc hl
        ld (gs_tp{k}),hl
gsm_im{k}:
        ld hl,0                         ; (adresse de l'image)
        add hl,de
        ld (gs_lp{k}),hl
        ld a,(hl)                       ; largeur
        or a
        jr z,@fin
        ld (gs_nw{k}),a
        ld b,a
        inc hl
gsm_fx{k}:
        ld a,0                          ; (colonne de l'ancrage - 128)
gsm_o1{k}:
        add a,(hl)                      ; + x0 (decale de 128) ; retournee : - x0...
gsm_o2{k}:
        nop                             ; ... - largeur
        ld (gs_nc{k}),a
gsm_o3{k}:
        nop                             ; retournee : + largeur - 1 (on dessine de droite a gauche)
        nop
        ld (gs_nd{k}),a
@fin:
mend

; ligne en cours d'un emplacement qui n'a pas change mais qu'il faut refaire (chevauche)
macro GSM_LIGNE_IDX k
        xor a
        ld (gs_nw{k}),a
        ld a,(gs_on{k})
        or a
        jr z,@fin
        push iy                         ; ligne de l'ecran : IY pointe deja sur la suivante
        pop hl
        ld de,#10000-gs_lignes-2
        add hl,de
        srl h
        rr l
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
        ld a,(gs_pg{k})
        ld bc,ROMSEL
        out (c),a
        add hl,hl
        ld de,(gs_im{k})
        add hl,de
        inc hl
        inc hl
        ld e,(hl)
        inc hl
        ld d,(hl)
        ld hl,(gs_im{k})
        add hl,de
        ld (gs_lp{k}),hl
        ld a,(hl)
        or a
        jr z,@fin
        ld (gs_nw{k}),a
        ld b,a
        inc hl
        ld a,(gs_fx{k})
gsm_p1{k}:
        add a,(hl)
        sub 128
gsm_p2{k}:
        nop
        ld (gs_nc{k}),a
gsm_p3{k}:
        nop
        nop
        ld (gs_nd{k}),a
@fin:
mend

; emplacement u inchange, c change : u est redessine sur cette ligne si c le chevauche
macro GSM_FORCE c,u
        ld a,(ix+2*{u}+1)
        or a
        jr z,@fin
        ld d,a
        ld e,(ix+2*{u})
        ld b,(ix+2*{c})
        ld a,(ix+2*{c}+1)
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
        ld a,(ix+2*{k}+1)
        or a
        jr z,@fin
        ld c,a
        ld (ix+2*{k}+1),0
        ld a,(ix+2*{k})
        ld hl,(gs_lad)
        add a,l
        ld e,a
        adc a,h
        sub e
        ld d,a                          ; DE = ecran
        and #3F
        or #40
        ld h,a                          ; HL = decor (fenetre de la ROM basse en &4000)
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
        ld (ix+2*{k}+1),a               ; etendue (a effacer la prochaine fois)
        ld a,(gs_nc{k})
        ld (ix+2*{k}),a
        ld a,(gs_nd{k})                 ; (0.14.3) premier octet dessine
        ld hl,(gs_lad)
        add a,l
        ld e,a
        adc a,h
        sub e
        ld d,a                          ; DE = ecran
gsm_pd{k}:
        ld a,0                          ; (page de l'image)
        ld bc,ROMSEL
        out (c),a
        ld hl,(gs_lp{k})
        inc hl
        inc hl
gsm_ca{k}:
        call gd_traits                  ; (gd_mtraits si retournee)
@fin:
mend

; ------------------------------------------------------------------ routines (ROM)
; gs_init : emplacements vides, etendues a zero ; boucle de dessin en RAM, interruptions en mode 2
gs_init:
        di
        ld hl,gsr_rom                   ; la boucle de dessin en RAM
        ld de,GS_RAM
        ld bc,gsr_fin-GS_RAM
        ldir
        ld hl,GS_IM2*256                ; table des interruptions : 257 fois l'octet du relais
        ld (hl),GS_IM2+1
        ld de,GS_IM2*256+1
        ld bc,256
        ldir
        ld hl,GS_MIRT                   ; (0.14.3) table : les deux points de l'octet echanges
gi_mir: ld a,l
        and #AA
        rrca
        ld b,a
        ld a,l
        and #55
        rlca
        or b
        ld (hl),a
        inc l
        jr nz,gi_mir
        ld hl,gs_relais_rom             ; le relais
        ld de,GS_RELAIS_ADR
        ld bc,gs_relais_fin-GS_RELAIS_ADR
        ldir
        ld a,GS_RMR2_NORMAL
        ld (gs_rmr2),a
        ld a,GS_IM2
        ld i,a
        im 2
        ei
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
        ld (gs_key0+2),a                ; aucune image
        ld (gs_key1+2),a
        ld hl,gs_ext                    ; etendues : 272 x 4 octets a zero
        ld de,gs_ext+1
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
        ld hl,(gs_ymin)                 ; premiere ligne : son adresse (IY), ses etendues (IX)
        add hl,hl
        push hl
        ld de,gs_lignes                 ; (la copie en RAM : la page 0 n'est plus en &0000)
        add hl,de
        push hl
        pop iy
        pop hl
        add hl,hl
        ld de,gs_ext
        add hl,de
        push hl
        pop ix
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
gr_p:   ld b,a
        ld a,c
        ld (gs_bas),a
        ld a,b
        or GS_RMR2_DECOR                ; la page du decor en &4000 (ROM basse)
        call gr_ram                     ; (la boucle en RAM change la ROM basse et la remet)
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

