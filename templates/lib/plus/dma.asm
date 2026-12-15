; (c) 2026 ALONSO Stephane [Fanou]
;=============================================================================
; lib/dma.asm - son par le DMA de l'ASIC
; Chaque canal (0, 1, 2) lit en RAM une liste d'instructions de 16 bits et
; ecrit lui-meme dans le PSG, une instruction par ligne d'ecran, sans le Z80 :
;   LOAD r,v (&0rvv)   PAUSE n (&1nnn)   REPEAT n (&2nnn)   LOOP (&4001)  STOP (&4020)
; Une pause dure n x (diviseur+1) lignes (64 us). Les listes sont generees par
; tools/gfx.py puis recopiees en RAM au demarrage (le DMA ne lit que la RAM).
;=============================================================================

; dma_init : recopie les listes en RAM et arrete les canaux
;   (0.14.5) avec sons_separes=1 dans projet.gxs, les listes sont dans build/sons.asm, que
;   le programme range dans la page SONS_PAGE (equ a definir) : elles sont lues dans cette page
dma_init:
        xor a
        ld (dma_en),a
        ld (ASIC_DCSR),a
        ld hl,dma_lists
        ld de,DMA_RAM
        ld bc,DMA_LISTS_SIZE
        ld a,b                          ; projet sans aucun son : LDIR avec BC = 0
        or c                            ; copierait 64 Ko et effacerait tout
        ret z
        ifdef SONS_PAGE                 ; (0.14.5, sons_separes=1) listes dans la page SONS_PAGE
        push bc
        ld a,SONS_PAGE
        ld bc,ROMSEL
        or #80
        out (c),a
        pop bc
        ldir
        ld a,(cur_page)                 ; la page d'avant revient
        ld bc,ROMSEL
        or #80
        out (c),a
        else
        ldir
        endif
        ret

; dma_bit : A = canal (0-2) -> A = masque (1, 2 ou 4)
dma_bit:
        inc a
        push bc
        ld b,a
        ld a,%10000000
db_l:   rlca
        djnz db_l
        pop bc
        ret

; dma_play : A = canal (0-2), HL = liste (en RAM), B = diviseur
;   le canal est coupe, reprogramme puis relance (depart au debut de la liste)
dma_play:
        push af
        call dma_stop
        pop af
        push af
        add a,a
        add a,a
        ld e,a
        ld d,ASIC_DMA0/256
        ex de,hl                        ; HL = registres du canal, DE = liste
        ld (hl),e
        inc hl
        ld (hl),d
        inc hl
        ld (hl),b
        pop af
        call dma_bit
        ld hl,ASIC_DCSR                 ; canaux qui tournent VRAIMENT (lus dans l'ASIC)
        or (hl)
        and 7
        ld (dma_en),a
        or #70                          ; + efface les interruptions DMA en attente
        ld (hl),a
        ret

; dma_stop : A = canal  (B et HL preserves)
; Le DCSR est relu dans l'ASIC (bits 0-2 = canaux en marche) au lieu de la copie
; dma_en : un son fini (STOP) a remis son bit a 0 tout seul. Avec la copie, le
; bit restait a 1 et la reecriture du DCSR pour un autre son RELANCAIT le canal
; termine juste apres son STOP : il lisait alors la suite de la RAM comme des
; instructions DMA (jusqu'a la pile), finissait par tomber sur un mot « INT »
; et l'interruption DMA, jamais acquittee par le gestionnaire raster, revenait
; sans fin : jeu fige (0.8.5). Ecrire 1 dans les bits 4-6 efface ces
; interruptions, au cas ou.
dma_stop:
        call dma_bit
        cpl
        push hl
        ld hl,ASIC_DCSR
        and (hl)
        and 7
        ld (dma_en),a
        or #70
        ld (hl),a
        pop hl
        ret

; dma_stop_all : coupe les 3 canaux et le son
dma_stop_all:
        xor a
        ld (dma_en),a
        ld a,#70                        ; canaux coupes, interruptions DMA effacees
        ld (ASIC_DCSR),a
        ld a,8
        ld c,0
        call psg_w
        ld a,9
        ld c,0
        call psg_w
        ld a,10
        ld c,0
        jp psg_w

; dma_tempo : A = nouveau diviseur du canal 0 (change le tempo en cours de lecture)
dma_tempo:
        ld (ASIC_DMA0+2),a
        ret
