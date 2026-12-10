;=============================================================================
; (c) 2026 ALONSO Stephane [Fanou]
; Moteur d'aventure isometrique de GX Studio - lib/aventure/moteur.asm : le moteur d'affichage en assembleur
;
; Ce qui doit etre rapide ou toucher au materiel :
;   - les tables raster de l'ecran partage (salle en mode 0, lignes 0-143 ;
;     panneau de texte en mode 1, lignes 144-199) : entrees de type 5 de la
;     bibliotheque (GX Studio 0.11.3), mode + encres a la ligne voulue ;
;   - la decompression d'un decor (salle ou ecran titre) directement dans
;     l'ecran (format unpack_lines, repris des Reliques de Ramses II) ;
;   - l'ecriture du texte du panneau en mode 1 avec la police 8 x 12
;     (accents francais : les chaines du C sont en UTF-8, decodees ici).
; Chaque routine appelee par le C est precedee d'un "_" et lit ses parametres
; sur la pile (__sdcccall(0), voir lib/c/gx_c.asm : GX_ENTER / GX_LEAVE).
; Tout est en page 0 : la routine qui ouvre une page de decor en &C000
; remet ensuite la page par defaut (PAGE_DATA).
;=============================================================================

;---------------------------------------------------------- tables raster ---
; type 5 : bloc [&80 + mode, nombre d'encres, encres &0GRB...]
; Le gestionnaire d'interruption met un peu plus d'une ligne a programmer la
; ligne suivante : deux entrees doivent etre espacees d'au moins 2 lignes,
; sinon la seconde est ratee et tombe a l'image suivante (une image sur deux
; fausse : panneau affiche en mode 0).
; Le changement de mode se voit environ 3 lignes apres la ligne demandee
; (mesure dans l'emulateur) : on demande 142 pour un panneau net en 145.
; ecran partage : ligne 142 -> panneau (mode 1, 4 encres) ;
;                 ligne 199 -> salle (mode 0, 16 encres de la salle, en RAM) ;
;                 la derniere ligne du panneau (199) reste vide.
_raster_jeu:
        db 142
        db 5 : dw pal_panneau : db 199
        db 5 : dw pal_salle : db 201
        db 2 : dw 0 : db ARM_LINE
        db 3 : dw 0 : db 0
; ecran titre : tout en mode 0 (palette du titre)
_raster_titre:
        db 198
        db 5 : dw pal_titre : db 201
        db 2 : dw 0 : db ARM_LINE
        db 3 : dw 0 : db 0
; ecran de texte : tout en mode 1 (encres du panneau)
_raster_texte:
        db 198
        db 5 : dw pal_panneau : db 201
        db 2 : dw 0 : db ARM_LINE
        db 3 : dw 0 : db 0

;-------------------------------------------------------- decompression ---
; unpack_lines : HL = donnees, B = nombre de lignes, C = premiere ligne
;   chaque ligne de 80 octets est codee en XOR avec la precedente (linebuf),
;   jetons 0-127 : n+1 litteraux ; 128-255 : (n-126) fois l'octet suivant.
;   La page de cartouche des donnees doit etre ouverte en &C000 : on lit la
;   ROM et on ecrit l'ecran (la RAM sous la ROM).
unpack_lines:
        push bc
        push hl
        ld hl,linebuf
        ld b,80
ul_z:   ld (hl),0
        inc hl
        djnz ul_z
        pop hl
        pop bc
ul_line:
        push bc
        ld de,linebuf
        ld c,80                         ; octets restant sur la ligne
ul_tok: ld a,(hl)
        inc hl
        bit 7,a
        jr nz,ul_run
        inc a
        ld b,a                          ; litteraux
ul_lit: ld a,(de)
        xor (hl)
        ld (de),a
        inc hl
        inc de
        dec c
        djnz ul_lit
        jr ul_next
ul_run: sub 126
        ld b,a
        ld a,(hl)
        inc hl
        push hl
        ld l,a
ul_r:   ld a,(de)
        xor l
        ld (de),a
        inc de
        dec c
        djnz ul_r
        pop hl
ul_next:
        ld a,c
        or a
        jr nz,ul_tok
        pop bc                          ; ligne terminee -> ecran
        push bc
        push hl
        ld a,c
        add a,a
        ld e,a
        ld a,0
        adc a,0
        ld d,a
        ld hl,line_addr
        add hl,de
        ld e,(hl)
        inc hl
        ld d,(hl)
        ld hl,linebuf
        ld bc,80
        ldir
        pop hl
        pop bc
        inc c
        djnz ul_line
        ret

; salle_dessine(n) : decor de la salle n dans les lignes 0-143
_salle_dessine:
        GX_ENTER
        ld a,(ix+4)
        ld l,a
        add a,a
        add a,l                         ; 3 octets par salle
        ld e,a
        ld d,0
        ld hl,img_salles
        add hl,de
        ld a,(hl)                       ; page
        or a
        jr z,sd_fin                     ; salle pas encore construite
        inc hl
        ld e,(hl)
        inc hl
        ld d,(hl)
        push de
        call select_page
        pop hl
        ld b,144
        ld c,0
        call unpack_lines
        ld a,PAGE_DATA
        call select_page
sd_fin: GX_LEAVE

; titre_dessine() : ecran titre (200 lignes, mode 0)
_titre_dessine:
        GX_ENTER
        ld a,PAGE_TITRE
        call select_page
        ld hl,IMG_TITRE
        ld b,200
        ld c,0
        call unpack_lines
        ld a,PAGE_DATA
        call select_page
        GX_LEAVE

; salle_palette(pal) : recopie les 16 encres (&0GRB) de la salle dans le bloc
;   lu par l'interruption de la ligne 200 (prise en compte a l'image suivante)
_salle_palette:
        GX_ENTER
        ld l,(ix+4)
        ld h,(ix+5)
        ld de,pal_salle
        di
        ld a,#80                        ; mode 0, ROM basse et haute actives
        ld (de),a
        inc de
        ld a,16                         ; 16 encres
        ld (de),a
        inc de
        ld bc,32
        ldir
        ei
        GX_LEAVE

; ecran_remplit(premiere, nombre, octet) : remplit des lignes d'ecran entieres
;   (0 = effacer ; en mode 1, #F0 = trait de l'encre 1, #0F = encre 2...)
;   Ecriture seule : la lecture en &C000-&FFFF donne la ROM de la cartouche.
_ecran_remplit:
        GX_ENTER
        ld c,(ix+4)
        ld b,(ix+5)
er_l:   push bc
        ld a,c
        add a,a
        ld e,a
        ld a,0
        adc a,0
        ld d,a
        ld hl,line_addr
        add hl,de
        ld e,(hl)
        inc hl
        ld d,(hl)
        ex de,hl                        ; HL = debut de la ligne
        ld a,(ix+6)
        ld b,80                         ; (pas de LDIR : en lecture, &C000 montre
er_o:   ld (hl),a                       ;  la page de cartouche, pas l'ecran)
        inc hl
        djnz er_o
        pop bc
        inc c
        djnz er_l
        GX_LEAVE

;---------------------------------------------------------------- texte ---
; pan_texte(col, ligne, encre, chaine) : ecrit une chaine UTF-8 en mode 1
;   col 0-39, ligne = ligne d'ecran du haut des caracteres, encre 0-3.
;   '\n' : ligne suivante (13 lignes plus bas), meme colonne de depart.
;   Les caracteres inconnus s'affichent comme des espaces.
_pan_texte:
        GX_ENTER
        call pt_init
        ld l,(ix+7)
        ld h,(ix+8)
        call pt_chaine
        GX_LEAVE

; pan_texte_t(col, ligne, encre, numero) : un texte de la page des textes
;   (src/data/textes.asm, numeros dans src/data/textes.h ; a partir de 256 :
;   noms, messages et cartels des salles, src/data/salles_textes.asm, numeros
;   dans src/data/salles_gen.h, produits par outils/GenSalles.java). La page est ouverte
;   en &C000 le temps d'ecrire (l'ecran, lui, est ecrit dans la RAM sous la
;   ROM), puis la page du C (PAGE_DATA) est remise.
_pan_texte_t:
        GX_ENTER
        call pt_init
        ld l,(ix+7)                     ; numero du texte (16 bits)
        ld h,(ix+8)
        call texte_adresse
        call pt_chaine
        ld a,PAGE_DATA
        call select_page
        GX_LEAVE

; texte_adresse : HL = numero -> ouvre la page des textes, HL = adresse de la chaine
;   0-255 : textes du jeu (src/data/textes.asm, TEXTES_TAB) ;
;   256 et plus : noms, messages et cartels des salles (src/data/salles_textes.asm)
texte_adresse:
        ld a,PAGE_TEXTES
        call select_page
        ld de,TEXTES_TAB                ; 0-255 : textes du jeu (outils/textes_jeu.py)
        ld a,h
        or a
        jr z,ta_tab
        ld de,SALLES_TXT                ; 256-511 : textes des salles (GenSalles)
        dec h
        jr z,ta_tab
        ld de,ENIG_TXT                  ; 512 et plus : textes de l'enquete (GenEnigmes)
        dec h
ta_tab: add hl,hl
        add hl,de
        ld a,(hl)
        inc hl
        ld h,(hl)
        ld l,a
        ret

; texte_copie(dest, numero, max) : recopie un texte de la page des textes dans la RAM
; (dest, max octets zero compris), pour que le C l'assemble avec d'autres morceaux.
_texte_copie:
        GX_ENTER
        ld l,(ix+6)
        ld h,(ix+7)
        call texte_adresse
        ld e,(ix+4)
        ld d,(ix+5)
        ld b,(ix+8)
        dec b
tcp_l:   ld a,(hl)
        or a
        jr z,tcp_fin
        ld (de),a
        inc hl
        inc de
        djnz tcp_l
tcp_fin: xor a
        ld (de),a
        ld a,PAGE_DATA
        call select_page
        GX_LEAVE

; position et encre du texte (parametres col, ligne, encre du C)
pt_init:
        ld a,(ix+4)
        ld (txt_x),a
        ld (txt_x0),a
        ld a,(ix+5)
        ld (txt_y),a
        ld a,(ix+6)
        jp txt_encre

; pt_chaine : ecrit la chaine UTF-8 pointee par HL (jusqu'au 0)
pt_chaine:
pt_l:   ld a,(hl)
        or a
        ret z
        inc hl
        cp 10
        jr nz,pt_c
        ld a,(txt_x0)
        ld (txt_x),a
        ld a,(txt_y)
        add a,13
        ld (txt_y),a
        jr pt_l
pt_c:   cp #80
        jr c,pt_asc
        ; octet de tete UTF-8 (A) et octet suivant (HL) -> code de la police
        ld c,a
        ld b,(hl)
        inc hl
        push hl
        ld hl,utf8_tab
pt_u:   ld a,(hl)
        or a
        jr z,pt_inc                     ; inconnu : espace
        cp c
        jr nz,pt_u2
        inc hl
        ld a,(hl)
        cp b
        jr nz,pt_u3
        inc hl
        ld a,(hl)
        jr pt_ok
pt_u2:  inc hl
pt_u3:  inc hl
        inc hl
        jr pt_u
pt_inc: ld a,32
pt_ok:  pop hl
pt_asc: push hl
        call txt_car
        pop hl
        jr pt_l

; pan_car(col, ligne, encre, code) : un seul caractere (code de la police)
_pan_car:
        GX_ENTER
        ld a,(ix+4)
        ld (txt_x),a
        ld a,(ix+5)
        ld (txt_y),a
        ld a,(ix+6)
        call txt_encre
        ld a,(ix+7)
        call txt_car
        GX_LEAVE

; txt_encre : A = encre 0-3 -> txt_inkp pointe sur sa table de 16 octets
;   (motif de 4 points -> octet du mode 1 : bit 0 de l'encre dans les bits
;   7-4, bit 1 dans les bits 3-0)
txt_encre:
        add a,a
        add a,a
        add a,a
        add a,a
        ld l,a
        ld h,0
        ld de,ink_tab
        add hl,de
        ld (txt_inkp),hl
        ret

; txt_car : A = code (32 et plus), dessine en (txt_x, txt_y) et avance
txt_car:
        sub 32
        ld l,a
        ld h,0
        add hl,hl
        add hl,hl
        ld e,l
        ld d,h
        add hl,hl
        add hl,de                       ; x 12
        ld de,PFONT
        add hl,de
        ld a,(txt_y)
        add a,a
        ld e,a
        ld a,0
        adc a,0
        ld d,a
        push hl
        ld hl,line_addr
        add hl,de
        ex de,hl                        ; DE = adresses des lignes
        pop hl
        ld b,12
tc_l:   push bc
        ld a,(de)
        ld c,a
        inc de
        ld a,(de)
        ld b,a
        inc de
        push de
        ld a,(txt_x)
        add a,a
        add a,c
        ld c,a
        ld a,b
        adc a,0
        ld b,a                          ; BC = adresse a l'ecran
        ld a,(hl)
        inc hl
        push hl
        ld e,a
        rrca
        rrca
        rrca
        rrca
        and 15
        ld hl,(txt_inkp)
        add a,l
        ld l,a
        ld a,h
        adc a,0
        ld h,a
        ld a,(hl)
        ld (bc),a
        inc bc
        ld a,e
        and 15
        ld hl,(txt_inkp)
        add a,l
        ld l,a
        ld a,h
        adc a,0
        ld h,a
        ld a,(hl)
        ld (bc),a
        pop hl
        pop de
        pop bc
        djnz tc_l
        ld hl,txt_x
        inc (hl)
        ret

        ; (la police lib/aventure/police.asm et la table des images des salles
        ;  src/data/images_salles.asm sont incluses par src/main.asm, juste apres ce fichier)
pal_panneau:                            ; les 4 encres du panneau (mode 1) : nuit, or, creme, rouge
        db #81,4
        dw #0114,#0CF3,#0EFB,#03F2
