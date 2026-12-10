;=============================================================================
; (c) 2026 ALONSO Stephane [Fanou]
; {{NAME}} - jeu d'enquete / aventure isometrique (GX4000 / CPC+), cree avec GX Studio
;
; Ce jeu ne contient pas de code a ecrire : tout est dans assets/
;   assets/salles/   les salles (images PNG) et le plan (salles.txt)
;   assets/enigmes/  l'enquete (enquete.txt) : objets, indices, regles, fins
;   assets/sprites/  le heros (clara_*), les objets (o_*), les decors animes (x_*)
;   assets/sons/     musiques et bruitages
; Le moteur (lib/aventure) est fourni par GX Studio : Projet > Mettre a jour la
; bibliotheque le remplace par celui du studio. Avant chaque compilation, le studio
; lance lib/aventure/outils/GenJeu.java (salles et enquete -> src/data/).
;
; Ce fichier assemble la cartouche :
;   page 0      : demarrage et ecran de presentation (bibliotheque GX Studio),
;                 bibliotheque, liaison C, moteur d'affichage (lib/aventure/moteur.asm),
;                 police du panneau, demarrage du C et routines de SDCC,
;                 tables des salles (src/data/salles_gen.c), listes de son
;   page 1      : images des sprites (assets/sprites, converties par le studio)
;   page 2      : le moteur d'aventure en C (lib/aventure/*.c) et les tables de
;                 l'enquete (src/data/enigmes_gen.c), visible en &C000 pendant le jeu
;   pages 3 ... : decors compresses des salles et ecran titre (src/data/pages.asm)
;   page suivante : les textes (interface, salles, enquete)
;=============================================================================
        buildcpr

        include "../build/config.inc"
RAM_START       equ #8000               ; variables (mises a zero au demarrage)
STACK_TOP       equ #C000
DMA_RAM         equ #A000               ; copie des listes de son (le DMA lit la RAM)
SAVE_RAM        equ #9E00               ; sauvegarde PicoGX (256 octets, src/sauve.asm)
PGX_RAM         equ #9F00               ; routines PicoGX copiees en RAM (128 octets)
PAGE_SPR        equ 1
PAGE_DATA       equ 2

        include "../lib/plus/hw.inc"
        include "../build/c_vars.inc"   ; C_RAM_SIZE : variables du C (genere)

;--------------------------------------------------------------- variables ---
vptr=RAM_START
macro VAR name,size
{name} equ vptr
vptr=vptr+{size}
mend
 VAR frame_flag,1                       ; variables de la bibliotheque
 VAR frame_count,1
 VAR pri_ptr,2
 VAR pri_pending,2
 VAR pri_arm,1
 VAR cur_page,1
 VAR lib_tmp,2
 VAR dma_en,1
 VAR joy,1
 VAR joy_new,1
 VAR txt_tbl,16
 VAR txt0_tbl,4
 VAR spr_tab,16*5
 VAR spr_want,16
 VAR spr_have,16
 VAR tile_vars,12
 VAR scroll_vars,16
 VAR linebuf,80                         ; moteur : ligne en cours de decompression
 VAR txt_x,1                            ; moteur : texte du panneau
 VAR txt_x0,1
 VAR txt_y,1
 VAR txt_inkp,2
 VAR pal_salle,2+32                     ; bloc raster : mode 0 + 16 encres de la salle
 VAR c_ram,C_RAM_SIZE                   ; variables du C
        assert vptr<SAVE_RAM

;------------------------------------------------------------------ PAGE 0 ---
        bank 0
        org #0000
        include "../lib/plus/boot.asm"  ; au debut (vecteurs &0000 et &0038), ecran de presentation
        include "../lib/plus/raster.asm"
        include "../lib/plus/sprites.asm"
        include "../lib/plus/dma.asm"
        include "../lib/common/input.asm"
        include "../lib/common/tiles.asm"
        include "../lib/common/anim.asm"
        include "../lib/common/text0.asm"
txt_ink equ set_ink0
txt_at  equ text0_at
        include "../lib/c/gx_c.asm"     ; liaison C <-> bibliotheque
        include "../lib/aventure/moteur.asm"   ; moteur d'affichage (assembleur)
        include "../lib/aventure/police.asm"   ; police 8 x 12 du panneau
        include "data/images_salles.asm"       ; table des images des salles (GenSalles)
        include "../lib/aventure/sauve.asm"    ; sauvegarde sur la carte SD de la PicoGX

main:
        call c_init                     ; variables du C
        call _main                      ; main() de lib/aventure/main.c
        jr main

        include "../build/gen.asm"      ; ressources (assets/)
        ; le C reparti (documentation 6.9) : en page 0, ce qui doit toujours etre visible
        include "../build/c/init.asm"           ; c_init : variables du C
        include "../build/c/lib_c_gx.asm"       ; gx_text_num, gx_rand (lib/c/gx.c)
        include "../build/c/rt_crtenter.asm"    ; routines de SDCC
        include "../build/c/rt_divsigned.asm"
        include "../build/c/rt_divunsigned.asm"
        include "../build/c/rt_modsigned.asm"
        include "../build/c/rt_modunsigned.asm"
        include "../build/c/src_data_salles_gen.asm"   ; tables des salles (donnees)
code_end:
        assert code_end<=#4000          ; la page 0 est pleine : reduire le code ou les donnees

;------------------------------------------------------------------ PAGE 1 ---
        bank 1
        org #C000
SPRITES:
        incbin "../build/sprites.bin"

;------------------------------------------------------------------ PAGE 2 ---
        bank 2
        org #C000
FONT:   incbin "../build/font.bin"
        include "../build/images.inc"
        ; le moteur d'aventure en C (lib/aventure : fourni par GX Studio, le meme pour tous les jeux)
        include "../build/c/lib_aventure_main.asm"
        include "../build/c/lib_aventure_clara.asm"
        include "../build/c/lib_aventure_panneau.asm"
        include "../build/c/lib_aventure_objets.asm"
        include "../build/c/lib_aventure_aventure.asm"
        include "../build/c/lib_aventure_sons.asm"
        include "../build/c/src_data_enigmes_gen.asm"   ; l'enquete en tables (GenEnigmes)
        include "../build/c/lib_aventure_profils.asm"
        include "../build/c/data.asm"           ; valeurs initiales des variables du C
page2_fin:
        assert page2_fin<=#10000                ; la page 2 est pleine

;------------------------------------------------------------ PAGES 3 ... ---
        include "data/pages.asm"
        include "../lib/aventure/textes.asm"    ; page des textes : ceux de l'interface (lib/aventure)
        include "data/salles_textes.asm"        ; suite de la page : textes des salles (GenSalles)
        include "data/enigmes_textes.asm"       ; suite de la page : textes de l'enquete (GenEnigmes)
