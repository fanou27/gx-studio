#!/bin/bash
# lock.sh fichier(.cpr|.dsk) N "touches" : comparaison pas a pas Caprice32 / Java
# Variables : CAP (Caprice32 avec caprice32-trace.patch), CFG (cap32.cfg :
# scr_style=0, scr_fps=0), JAR (gxstudio.jar), LSC (classes de Lockstep).
F=$1; N=$2; K=$3
S=${TMPDIR:-/tmp}; CAP=${CAP:-$HOME/caprice32}; CFG=${CFG:-cap32.cfg}
JAR=${JAR:-out/gxstudio.jar}; LSC=${LSC:-lsc}
FIFO=$S/fifo_$$; rm -f $FIFO; mkfifo $FIFO
OPTS=""; [[ "${F,,}" == *.cpr ]] && OPTS="-O system.model=3 -O system.ram_size=128"
( cd $CAP && SDL_VIDEODRIVER=dummy SDL_AUDIODRIVER=dummy GX_TRACE=$FIFO GX_TRACE_N=$N \
  GX_TRACE_KEYS="$K" timeout 900 ./cap32 -c $CFG $OPTS "$F" > $S/lock_$$.log 2>&1 ) &
java -cp $JAR:$LSC fr.gxstudio.emu.Lockstep $CAP/rom $FIFO 999999999999 "$K" "$F"
rm -f $FIFO
