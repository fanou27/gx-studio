#!/usr/bin/env bash
# GX Studio - compile les rasm fournis par le pack (pack/rasm) : Linux x86_64 statique et
# Windows 64 bits (MinGW, compilation croisee), depuis un Linux (Debian / Ubuntu) :
#   sudo apt install git build-essential mingw-w64
#   pack/rasm/compiler-rasm.sh
# Version : celle de construire-outils.sh (RASM_REF). rasm (c) Edouard BERGE, licence MIT.
set -euo pipefail
ICI="$(cd "$(dirname "$0")" && pwd)"
REF=$(sed -n 's/^RASM_REF=\([0-9a-z.]*\).*/\1/p' "$ICI/../../construire-outils.sh")
T=$(mktemp -d)
git clone --quiet https://github.com/EdouardBERGE/rasm.git "$T/l"
git -C "$T/l" checkout --quiet "$REF"
cp -r "$T/l" "$T/w"
( cd "$T/l" && make CC=gcc "CFLAGS=-lm -march=x86-64 -static -o rasm.exe" prod >/dev/null )
cd "$T/w"
sed -i '/^#ifndef _WIN32\r\{0,1\}$/{N;/salvador_compress/s/^#ifndef _WIN32/#if !defined(_WIN32) || defined(__GNUC__)/}' rasm.c
cat > gx_salvador.h <<'FIN'
#include <stddef.h>
size_t salvador_compress(const unsigned char *pInputData, unsigned char *pOutBuffer, const size_t nInputSize, const size_t nMaxOutBufferSize,
   const unsigned int nFlags, const size_t nMaxOffset, const size_t nDictionarySize, void(*progress)(long long nOriginalSize, long long nCompressedSize), void *pStats);
size_t salvador_get_max_compressed_size(const size_t nInputSize);
FIN
make CC=x86_64-w64-mingw32-gcc "CFLAGS=-include gx_salvador.h -lm -march=x86-64 -static -o rasm.exe -lws2_32" prod >/dev/null
cp "$T/l/rasm.exe" "$ICI/rasm-linux-x86_64"
cp "$T/w/rasm.exe" "$ICI/rasm.exe"
cp "$T/l/LICENSE" "$ICI/LICENSE-rasm.txt"
rm -rf "$T"
echo "OK : $ICI/rasm-linux-x86_64, $ICI/rasm.exe (rasm $REF)"
