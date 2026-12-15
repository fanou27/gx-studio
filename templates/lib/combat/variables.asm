;=============================================================================
; lib/combat/variables.asm - variables de l'overscan et des grands sprites
; (GX Studio 0.14.3)   (c) 2026 ALONSO Stephane [Fanou]
; A inclure dans la liste des variables de main.asm (macro VAR), en RAM
; &8000-&BFFF. Depuis la 0.14.2, les images ne sont plus recopiees en RAM.
; Le programme reserve aussi GS_RAM (boucle de dessin, environ 1,5 Ko) et la
; table des interruptions en GS_IM2 x 256 (voir grands_sprites.asm).
;=============================================================================
 VAR ovs_page,1                         ; page du haut de l'image overscan affichee
 VAR gs_rmr2,1                          ; RMR2 en cours (le relais des interruptions le remet)
 VAR gs_ay,2                            ; parametre de gs_set : ligne de l'ancrage
 VAR gs_ymin,2                          ; gs_render : lignes a parcourir
 VAR gs_ymax,2
 VAR gs_n,2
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
 VAR gs_lp0,2                    ; (gs_render) donnees de la ligne
 VAR gs_nc0,1                    ; (gs_render) nouvelle etendue
 VAR gs_nw0,1
 VAR gs_nd0,1                    ; (gs_render, 0.14.3) premier octet dessine (dernier si retournee)
 VAR gs_mir0,1                   ; (0.14.3) GS_MIROIR : image retournee
 VAR gs_skip0,1                  ; (gs_render) lignes a sauter, a dessiner
 VAR gs_cnt0,1
 VAR gs_tp0,2
 VAR gs_pg0,1                    ; page de l'image (+ &80, pour OUT &DF00)
 VAR gs_im0,2                    ; adresse de l'image (fenetre &C000)
 VAR gs_dy0,1                    ; haut de l'image par rapport a l'ancrage                    ; (gs_render) pointeur dans la table des lignes
 VAR gs_key0,3                   ; table et numero de l'image en tampon
 VAR gs_on1,1                    ; emplacement 1 : 1 = une image a dessiner
 VAR gs_chg1,1                   ; 1 = image, colonne ou ligne changee depuis le dernier dessin
 VAR gs_act1,1                   ; (gs_render) a refaire sur la ligne en cours
 VAR gs_fx1,1                    ; colonne de l'ancrage
 VAR gs_top1,2                   ; premiere ligne de l'image
 VAR gs_nl1,1                    ; nombre de lignes
 VAR gs_otop1,2                  ; lignes dessinees la fois precedente
 VAR gs_obot1,2
 VAR gs_lp1,2                    ; (gs_render) donnees de la ligne
 VAR gs_nc1,1                    ; (gs_render) nouvelle etendue
 VAR gs_nw1,1
 VAR gs_nd1,1                    ; (gs_render, 0.14.3) premier octet dessine (dernier si retournee)
 VAR gs_mir1,1                   ; (0.14.3) GS_MIROIR : image retournee
 VAR gs_skip1,1                  ; (gs_render) lignes a sauter, a dessiner
 VAR gs_cnt1,1
 VAR gs_tp1,2
 VAR gs_pg1,1                    ; page de l'image (+ &80, pour OUT &DF00)
 VAR gs_im1,2                    ; adresse de l'image (fenetre &C000)
 VAR gs_dy1,1                    ; haut de l'image par rapport a l'ancrage                    ; (gs_render) pointeur dans la table des lignes
 VAR gs_key1,3                   ; table et numero de l'image en tampon
 VAR gs_ext,272*4                       ; etendues dessinees, ligne par ligne : colonne et
                                        ; largeur de l'emplacement 0, puis du 1
