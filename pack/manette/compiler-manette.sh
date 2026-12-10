#!/usr/bin/env bash
# GX Studio - compile manette.exe (Windows 64 bits) depuis un Linux :
#   sudo apt install mingw-w64 ; pack/manette/compiler-manette.sh
set -euo pipefail
ICI="$(cd "$(dirname "$0")" && pwd)"
x86_64-w64-mingw32-gcc -O2 -s -static -o "$ICI/manette.exe" "$ICI/manette.c" -lwinmm
echo "OK : $ICI/manette.exe"
