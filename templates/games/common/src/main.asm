;=============================================================================
;  {{NAME}} - jeu GX Studio en C pour {{TARGET}} (cartouche CPR)
;  Modele : {{GAME_LABEL}}
;
;  Le jeu est ecrit en C (src/main.c) avec l'API des modeles (lib/gdk/gdk.h) et
;  la bibliotheque GX Studio (lib/c/gx.h). Les niveaux se dessinent dans
;  l'editeur de scene (assets/scenes/*.scn) : objets et zones places sur la carte.
;
;  Cartouche : page 0 = demarrage, bibliotheque, API, routines de SDCC ;
;              page 1 = images des sprites ;
;              page 2 = police, tuiles, cartes, scenes, sons, et le code du jeu
;              (src/*.c), qui tourne en &C000 : la page 2 reste visible tout
;              le temps (voir la documentation, chapitre 6.9).
;=============================================================================
        buildcpr

        include "../build/config.inc"
RAM_START       equ #8000               ; variables (mises a zero au demarrage)
STACK_TOP       equ #C000
DMA_RAM         equ #A000               ; copie des listes de son (le DMA lit la RAM)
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
 VAR scroll_vars,40                     ; (scroll.asm : 16, scroll8.asm : 40)
 VAR c_ram,C_RAM_SIZE                   ; variables du C
        assert vptr<DMA_RAM

;------------------------------------------------------------------ PAGE 0 ---
        bank 0
        org #0000
        include "../lib/plus/boot.asm"  ; au debut (vecteurs &0000 et &0038)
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
{{GDK_SCROLL}}
        include "../lib/gdk/gdk_core.asm"

main:
        call c_init                     ; variables du C
        call _main                      ; main() de src/main.c
        jr main

        include "../build/c/init.asm"   ; demarrage du C
        include "../build/c/rt.asm"     ; routines de SDCC (divisions...)
        include "../build/c/lib.asm"    ; bibliotheques en C (gx, gdk)
code_end:
        print "PAGE0_END=",{hex}code_end
        assert code_end<=#4000          ; la page 0 est pleine

;------------------------------------------------------------------ PAGE 1 ---
        bank 1
        org #C000
SPRITES:
        incbin "../build/sprites.bin"

;------------------------------------------------------------------ PAGE 2 ---
        bank 2
        org #C000
FONT:   incbin "../build/font.bin"
        include "../build/images.inc"   ; tuiles, cartes, scenes
        include "../build/gen.asm"      ; palettes, sons, constantes
        include "../build/c/src.asm"    ; le jeu (src/*.c)
        include "../build/c/data.asm"
page2_end:
        print "PAGE2_END=",{hex}page2_end
        assert page2_end<=#10000        ; la page 2 est pleine
