;=============================================================================
; lib/combat/variables.asm - variables de l'overscan et des grands sprites
; (GX Studio 0.14.1)   (c) 2026 ALONSO Stephane [Fanou]
; A inclure dans la liste des variables de main.asm (macro VAR), en RAM
; &8000-&BFFF. GS_BUF : taille du tampon d'une image, par emplacement ; il
; doit etre au moins egal a la plus grande image (GS_NOM_MAX, dans gen.asm).
;=============================================================================
        ifndef GS_BUF
GS_BUF  equ 4096
        endif
 VAR ovs_page,1                         ; page du haut de l'image overscan affichee
 VAR gs_ay,2                            ; parametre de gs_set : ligne de l'ancrage
 VAR gs_ymin,2                          ; gs_render : lignes a parcourir
 VAR gs_ymax,2
 VAR gs_n,2
 VAR gs_y,2                             ; gs_render : ligne en cours
 VAR gs_lptr,2
 VAR gs_lad,2
 VAR gs_bas,1
 VAR gs_on0,1                    ; emplacement 0 : 1 = une image a dessiner
 VAR gs_chg0,1                   ; 1 = image, colonne ou ligne changee depuis le dernier dessin
 VAR gs_act0,1                   ; (gs_render) a refaire sur la ligne en cours
 VAR gs_fx0,1                    ; colonne de l'ancrage
 VAR gs_top0,2                   ; premiere ligne de l'image
 VAR gs_nl0,1                    ; nombre de lignes
 VAR gs_otop0,2                  ; lignes dessinees la fois precedente
 VAR gs_obot0,2
 VAR gs_e0,2                     ; etendue de la ligne en cours
 VAR gs_lp0,2                    ; (gs_render) donnees de la ligne
 VAR gs_nc0,1                    ; (gs_render) nouvelle etendue
 VAR gs_nw0,1
 VAR gs_oc0,1                    ; (gs_render) ancienne etendue
 VAR gs_ow0,1
 VAR gs_skip0,1                  ; (gs_render) lignes a sauter, a dessiner
 VAR gs_cnt0,1
 VAR gs_tp0,2                    ; (gs_render) pointeur dans la table des lignes
 VAR gs_key0,3                   ; table et numero de l'image en tampon
 VAR gs_on1,1                    ; emplacement 1 : 1 = une image a dessiner
 VAR gs_chg1,1                   ; 1 = image, colonne ou ligne changee depuis le dernier dessin
 VAR gs_act1,1                   ; (gs_render) a refaire sur la ligne en cours
 VAR gs_fx1,1                    ; colonne de l'ancrage
 VAR gs_top1,2                   ; premiere ligne de l'image
 VAR gs_nl1,1                    ; nombre de lignes
 VAR gs_otop1,2                  ; lignes dessinees la fois precedente
 VAR gs_obot1,2
 VAR gs_e1,2                     ; etendue de la ligne en cours
 VAR gs_lp1,2                    ; (gs_render) donnees de la ligne
 VAR gs_nc1,1                    ; (gs_render) nouvelle etendue
 VAR gs_nw1,1
 VAR gs_oc1,1                    ; (gs_render) ancienne etendue
 VAR gs_ow1,1
 VAR gs_skip1,1                  ; (gs_render) lignes a sauter, a dessiner
 VAR gs_cnt1,1
 VAR gs_tp1,2                    ; (gs_render) pointeur dans la table des lignes
 VAR gs_key1,3                   ; table et numero de l'image en tampon
 VAR gs_ext0,272*2                      ; etendues dessinees, ligne par ligne
 VAR gs_ext1,272*2                      ; (juste apres gs_ext0 : gs_init efface les deux)
 VAR gs_buf0,GS_BUF                     ; images recopiees depuis la cartouche
 VAR gs_buf1,GS_BUF
