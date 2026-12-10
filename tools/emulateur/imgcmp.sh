#!/bin/bash
# imgcmp.sh fichier(.cpr|.dsk) N "touches" nom : ecran de Caprice32 (GX_SHOT)
# et du Java (PShot) au meme numero d'instruction, compares point par point.
F=$1; N=$2; K=$3; T=$4
S=${TMPDIR:-/tmp}; CAP=${CAP:-$HOME/caprice32}; CFG=${CFG:-cap32.cfg}
JAR=${JAR:-out/gxstudio.jar}; SND=${SND:-snd}   # classes de Snd / PShot
O=""; [[ "${F,,}" == *.cpr ]] && O="-O system.model=3 -O system.ram_size=128"
( cd $CAP && SDL_VIDEODRIVER=dummy SDL_AUDIODRIVER=dummy GX_TRACE=/dev/null GX_TRACE_N=$N \
  GX_TRACE_KEYS="$K" GX_SHOT=$S/c_$T.png timeout 300 ./cap32 -c $CFG $O $F >/dev/null 2>&1 )
java -cp $JAR:$SND fr.gxstudio.emu.PShot $CAP/rom $N "$K" $F $S/j_$T.png
echo "$T : $(python3 $(dirname $0)/cmpimg.py $S/c_$T.png $S/j_$T.png)"
