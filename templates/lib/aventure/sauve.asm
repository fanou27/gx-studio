;=============================================================================
; (c) 2026 ALONSO Stephane [Fanou]
; Moteur d'aventure isometrique de GX Studio - lib/aventure/sauve.asm : sauvegarde sur la carte SD de la PicoGX
;
; La PicoGX (firmware 1.0.5 et plus) garde 16 Ko par jeu dans
; saves/<cartouche>.sav. On lui parle par une suite de lectures consecutives
; dans la page 0 de la cartouche (methode des Reliques de Ramses II) :
;   (&133C) (&25C4) (&0005) = lecture : la page 0 rend la sauvegarde
;   (&133C) (&25C4) (&0006) = ecriture : chaque lecture de la page 0 ecrit
;                             l'octet bas de son adresse, a la suite
;   (&133C) (&25C4) (&0007) = fin (en ecriture : la sauvegarde part sur la SD)
; Ces lectures doivent se suivre sans autre acces a la cartouche : le code est
; recopie en RAM (PGX_RAM) et tourne interruptions coupees.
; Sans PicoGX, on relit le code du jeu : signature et somme de controle sont
; fausses, le C prend les valeurs par defaut (profils vides, scores d'usine).
;
; Format (256 octets en RAM en SAVE_RAM, decrit en C dans src/profils.c) :
;   +0 "MAL1", +4 version, +5 dernier joueur, +6 derniere difficulte
;   +8   4 profils x 16, +72 10 scores x 12, +254 somme des octets 0 a 253
;
; Fonctions pour le C :
;   uint8_t sauve_lire(void)   relit la SD ; 1 si la sauvegarde est valable
;   void sauve_ecrire(void)    calcule la somme et ecrit sur la SD
;=============================================================================
PGX_A           equ #133C
PGX_B           equ #25C4
SAVE_TAILLE     equ 256
SV_SOMME        equ 254
_save_ram       equ SAVE_RAM

; gx: code-ram &9F00 128
;   (le code de pgx_code est recopie en PGX_RAM = &9F00 : declare pour le
;    debogueur du studio, sinon il signale « CALL hors programme »)

;--------------------------------------------- routines copiees en RAM ------
; (code relogeable : seulement des sauts relatifs)
pgx_code:
        di                              ; lecture : la sauvegarde -> SAVE_RAM
        ld a,(PGX_A)
        ld a,(PGX_B)
        ld a,(5)
        ld hl,0
        ld de,SAVE_RAM
        ld bc,SAVE_TAILLE
        ldir
        ld a,(PGX_A)
        ld a,(PGX_B)
        ld a,(7)
        ei
        ret
pgx_ecr:
        di                              ; ecriture : SAVE_RAM -> carte SD
        ld a,(PGX_A)
        ld a,(PGX_B)
        ld a,(6)
        ld hl,SAVE_RAM
        ld de,SAVE_TAILLE
        ld b,0
pgx_e1: ld c,(hl)
        ld a,(bc)                       ; lire &00xx = ecrire l'octet xx
        inc hl
        dec de
        ld a,d
        or e
        jr nz,pgx_e1
        ld a,(PGX_A)
        ld a,(PGX_B)
        ld a,(7)
        ld bc,#3000                     ; laisser la carte souffler
pgx_e2: dec bc
        ld a,b
        or c
        jr nz,pgx_e2
        ei
        ret
pgx_fin:
        assert pgx_fin-pgx_code<=128
PGX_LIRE        equ PGX_RAM
PGX_ECRIRE      equ PGX_RAM+pgx_ecr-pgx_code

; sauve_lire() : recopie les routines en RAM, relit la SD, verifie
_sauve_lire:
        GX_ENTER
        ld hl,pgx_code
        ld de,PGX_RAM
        ld bc,pgx_fin-pgx_code
        ldir
        call PGX_LIRE
        call sv_verifie
        ld l,1
        jr z,sl_ok
        ld l,0
sl_ok:  GX_LEAVE

; sauve_ecrire() : somme de controle, puis ecriture sur la SD
_sauve_ecrire:
        GX_ENTER
        call sv_calcsom
        ld (SAVE_RAM+SV_SOMME),hl
        call PGX_ECRIRE
        GX_LEAVE

; sv_verifie : Z si la sauvegarde en RAM est valable (signature + somme)
sv_verifie:
        ld hl,SAVE_RAM
        ld de,sv_magic
        ld b,4
svv_l:  ld a,(de)
        cp (hl)
        ret nz
        inc hl
        inc de
        djnz svv_l
        call sv_calcsom
        ld de,(SAVE_RAM+SV_SOMME)
        or a
        sbc hl,de
        ret

; sv_calcsom : HL = somme des octets 0 a 253 (+ 1 : une sauvegarde toute a zero est fausse)
sv_calcsom:
        ld de,SAVE_RAM
        ld hl,1
        ld bc,SV_SOMME
svs_l:  ld a,(de)
        add a,l
        ld l,a
        jr nc,svs_n
        inc h
svs_n:  inc de
        dec bc
        ld a,b
        or c
        jr nz,svs_l
        ret

sv_magic:
        db "MAL1"
