;=============================================================================
; lib/combat/overscan.asm - ecran overscan du CPC+ / GX4000 (GX Studio 0.14.0)
; (c) 2026 ALONSO Stephane [Fanou]
;
; 192 x 272 points en mode 0, sans bordure : 96 octets par ligne, 34 rangees
; de 8 lignes. L'ecran commence en &C020 et continue en &0000 :
;   lignes   0 a 167 (rangees 0-20)  : &C000-&FFFF
;   lignes 168 a 271 (rangees 21-33) : &0000-&3FFF
; Les ecritures vont toujours en RAM, meme sous les ROM de la cartouche :
; le programme reste en page 0 (&0000), l'ASIC en &4000, les variables en
; &8000-&BFFF, et la fenetre ROM haute (&C000) lit les pages de la cartouche.
;
; Une image overscan (assets/overscan/NOM.png, 192 x 272) occupe deux pages
; de la cartouche, copies exactes des deux moitiees de l'ecran : OVS_NOM (le
; haut, tel qu'en &C000) et OVS_NOM+1 (le bas, tel qu'en &0000), numeros
; relatifs a COMBAT_PAGE. Les grands sprites (grands_sprites.asm) relisent
; le decor propre dans ces pages pour effacer : voir ovs_page.
;
; Requis : COMBAT_PAGE (premiere page des images, defini par main.asm),
;          les variables de lib/combat/variables.asm, lib/plus (boot, hw.inc).
;=============================================================================
OVS_LIGNES      equ 272
OVS_OCTETS      equ 96
OVS_LIGNE_BAS   equ 168                 ; premiere ligne de la moitie en &0000

ovs_crtc:                               ; registre, valeur (le reste comme l'ecran standard)
        db 1,48                         ; 48 caracteres affiches (96 octets)
        db 2,50                         ; synchro horizontale : ecran centre
        db 6,34                         ; 34 rangees affichees (272 lignes)
        db 7,35                         ; synchro verticale juste apres
        db 12,#3C                       ; debut &C000 (MA13-12 = 11), 32 Ko (MA11-10 = 11)
        db 13,#10                       ; + 16 caracteres : la rangee 21 tombe pile en &0000
        db #FF

; ovs_init : passe l'ecran en overscan, mode 0 (garder la palette noire avant)
ovs_init:
        ld bc,GA+#80                    ; mode 0, ROM basse et haute actives
        out (c),c
        ld hl,ovs_crtc
oi_l:   ld a,(hl)
        cp #FF
        ret z
        inc hl
        ld b,CRTC_SEL/256
        out (c),a
        ld a,(hl)
        inc hl
        ld b,CRTC_DATA/256
        out (c),a
        jr oi_l

; ovs_rom : A = page de cartouche (absolue) dans la fenetre &C000, sans
;   toucher a cur_page (on la remet ensuite avec ovs_rom_back)
ovs_rom:
        or #80
        ld bc,ROMSEL
        out (c),a
        ret
ovs_rom_back:
        ld a,(cur_page)
        jr ovs_rom

; ovs_show : A = image overscan (OVS_NOM) -> recopiee a l'ecran ; elle devient
;   le decor des grands sprites (ovs_page). Duree : environ 9 images (2 x 16 Ko).
ovs_show:
        add a,COMBAT_PAGE
        ld (ovs_page),a
        call ovs_rom
        ld hl,#C000                     ; haut : la ROM en &C000 -> la RAM en &C000
        ld de,#C000
        ld bc,#4000
        ldir
        ld a,(ovs_page)
        inc a
        call ovs_rom
        ld hl,#C000                     ; bas : la ROM en &C000 -> la RAM en &0000
        ld de,#0000
        ld bc,#4000
        ldir
        jr ovs_rom_back

; ovs_clear : ecran overscan entier a zero (encre 0)
ovs_clear:
        ld hl,#C000
        ld de,#C001
        ld bc,#3FFF
        ld (hl),0
        ldir
        ld hl,#0000                     ; (on lit la ROM mais on ecrit des zeros : LDIR
        ld de,#0000                     ;  recopierait la ROM, d'ou la boucle)
        ld bc,#4000
oc_l:   xor a
        ld (de),a
        inc de
        dec bc
        ld a,b
        or c
        jr nz,oc_l
        ret

; ovs_ligne : adresse de chaque ligne (272 mots)
ovs_ligne:
ovs_r=0
        repeat 34
ovs_ra=0
        repeat 8
        if ovs_r<21
        dw #C020+ovs_r*96+ovs_ra*#800
        else
        dw (ovs_r-21)*96+ovs_ra*#800
        endif
ovs_ra=ovs_ra+1
        rend
ovs_r=ovs_r+1
        rend
