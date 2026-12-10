#!/usr/bin/env python3
# (c) 2026 ALONSO Stephane [Fanou]
# GX Studio : ecran de presentation (splash) pour les projets CPCteleraNext (0.11.0)
# Relit les donnees du splash assembleur (templates/lib/common/splash_data.asm,
# produites par mksplash.py) et en fait un ecran complet mode 0 (logo + textes),
# compacte (meme RLE), pour le C de CPCtelera :
#   templates/cpctelera/common/src/gxstudio/gx_splash_data.c
# avec, en plus, la ligne « with CPCtelera » en bas de l'ecran.
# Le C n'a ainsi qu'a decompacter vers l'ecran : il n'y relit rien (en cartouche,
# la ROM haute peut recouvrir &C000 en lecture).
# Usage : python3 tools/mksplash_c.py [apercu.png]
import os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, '..', 'templates', 'lib', 'common', 'splash_data.asm')
OUT = os.path.join(HERE, '..', 'templates', 'cpctelera', 'common', 'src', 'gxstudio', 'gx_splash_data.c')

def num(t):
    t = t.strip()
    return int(t[1:], 16) if t.startswith('#') else int(t)

sec, data, eq = None, {}, {}
for line in open(SRC, encoding='latin-1'):
    line = line.split(';')[0].rstrip()
    m = re.match(r'(\w+)\s+equ\s+(\S+)', line)
    if m: eq[m.group(1)] = num(m.group(2)); continue
    m = re.match(r'(\w+):', line)
    if m: sec = m.group(1); data[sec] = []; continue
    m = re.match(r'\s+(db|dw)\s+(.*)', line)
    if m and sec: data[sec] += [num(v) for v in m.group(2).split(',')]

# ecran : octets mode 0, 200 lignes x 80 octets
scr = [[0] * 80 for _ in range(200)]
rle, i = data['splash_rle'], 0
y, x = eq['SPLASH_Y'], 0
def put(b):
    global x, y
    scr[y][eq['SPLASH_X'] + x] = b
    x += 1
    if x == eq['SPLASH_W']: x, y = 0, y + 1
while y < eq['SPLASH_Y'] + eq['SPLASH_H']:
    n = rle[i]; i += 1
    if n & 0x80:
        for _ in range((n & 0x7F) + 2): put(rle[i])
        i += 1
    else:
        for _ in range(n + 1): put(rle[i]); i += 1

def inkbits(c):          # encre -> bits du pixel de gauche (mode 0)
    return ((c & 1) << 7) | ((c & 2) << 2) | ((c & 4) << 3) | ((c & 8) >> 2)
t, font = data['splash_texts'], data['splash_font']
i = 0
while t[i] != 0xFF:
    tx, ty, ink = t[i] // 2, t[i + 1], inkbits(t[i + 2]); i += 3
    while t[i] != 0xFF:
        ch = t[i]; i += 1
        if ch != 0xFE:
            for r in range(16):
                row = font[ch * 16 + r]
                for k in range(4):
                    b, m = 0, 0
                    if row & 0x80: b |= ink; m |= 0xAA
                    if row & 0x40: b |= (ink >> 1) & 0x55; m |= 0x55
                    scr[ty + r][tx + k] = (scr[ty + r][tx + k] & ~m & 0xFF) | b
                    row = (row << 2) & 0xFF
        tx += 4
    i += 1

# ligne propre aux jeux CPCteleraNext (0.11.0) : "with CPCtelera", en bas de l'ecran
# (lignes 184 a 199), meme police (Unifont 8 x 16), en orange (encre 10)
from PIL import Image as _I, ImageDraw as _D, ImageFont as _F
FU = _F.truetype('/usr/share/fonts/opentype/unifont/unifont.otf', 16)
def glyph(ch):
    m = _I.new('1', (8, 16), 0)
    dm = _D.Draw(m); dm.fontmode = '1'
    dm.text((0, 0), ch, font=FU, fill=1)
    return [sum(m.getpixel((x, y)) << (7 - x) for x in range(8)) for y in range(16)]
EXTRA = "with CPCtelera"
ex, ey, eink = ((160 - 8 * len(EXTRA)) // 2) & ~1, 184, inkbits(10)
for k, ch in enumerate(EXTRA):
    if ch == ' ': continue
    for r, row in enumerate(glyph(ch)):
        tx = ex // 2 + 4 * k
        for kk in range(4):
            b, m = 0, 0
            if row & 0x80: b |= eink; m |= 0xAA
            if row & 0x40: b |= (eink >> 1) & 0x55; m |= 0x55
            scr[ey + r][tx + kk] = (scr[ey + r][tx + kk] & ~m & 0xFF) | b
            row = (row << 2) & 0xFF

raw = bytes(b for line in scr for b in line)
out, i = bytearray(), 0
while i < len(raw):            # RLE : n < &80 : n+1 octets ; n >= &80 : (n & &7F) + 2 fois l'octet suivant
    j = i
    while j + 1 < len(raw) and raw[j + 1] == raw[i] and j - i < 128: j += 1
    if j > i:
        out += bytes([0x80 | (j - i - 1), raw[i]]); i = j + 1
    else:
        k = i + 1
        while k < len(raw) and k - i < 128 and not (k + 1 < len(raw) and raw[k + 1] == raw[k]): k += 1
        out += bytes([k - i - 1]) + raw[i:k]; i = k

FW_HW = [0x14, 0x04, 0x15, 0x1C, 0x18, 0x1D, 0x0C, 0x05, 0x0D, 0x16, 0x06, 0x17, 0x1E, 0x00, 0x1F, 0x0E,
         0x07, 0x0F, 0x12, 0x02, 0x13, 0x1A, 0x19, 0x1B, 0x0A, 0x03, 0x0B]
pal = [FW_HW[c] for c in data['splash_fw']]
L = ['//-----------------------------------------------------------------------------',
     '// gx_splash_data.c - donnees de l\'ecran de presentation de GX Studio',
     '// (c) 2026 ALONSO Stephane [Fanou]',
     '// produit par tools/mksplash_c.py du studio - ne pas modifier a la main',
     '//-----------------------------------------------------------------------------',
     '#include "gx_splash.h"', '',
     '// encres 0-15 : couleurs materielles du Gate Array (aussi valables sur CPC+ / GX4000)',
     'const u8 gx_splash_palette[16] = { ' + ', '.join('0x%02X' % c for c in pal) + ' };', '',
     '/* cartouche : l\'ecran est dans une banque (assets/gx_splash.bin, cfg/cartridge.mk) : pas ici */',
     '#ifndef GX_SPLASH_IN_BANK',
     '// ecran complet mode 0 (200 lignes x 80 octets), RLE (%d -> %d octets) :' % (len(raw), len(out)),
     '// n < 0x80 : n+1 octets copies ; n >= 0x80 : (n & 0x7F) + 2 fois l\'octet suivant',
     'const u8 gx_splash_rle[%d] = {' % len(out)]
for p in range(0, len(out), 16):
    L.append('    ' + ','.join('0x%02X' % b for b in out[p:p + 16]) + ',')
L.append('};')
L.append('#endif')
os.makedirs(os.path.dirname(OUT), exist_ok=True)
open(OUT, 'w').write('\n'.join(L) + '\n')
# 0.11.1 : le meme ecran compacte, en fichier binaire pour une banque de cartouche
# (cfg/cartridge.mk : ADD_BANK_FILE assets/gx_splash.bin) : 5 Ko de moins dans le programme
BIN = os.path.join(HERE, '..', 'templates', 'cpctelera', 'cart', 'assets', 'gx_splash.bin')
os.makedirs(os.path.dirname(BIN), exist_ok=True)
open(BIN, 'wb').write(bytes(out))
print('splash C : ecran %d -> %d octets' % (len(raw), len(out)))
if len(sys.argv) > 1:
    from PIL import Image
    LV = [0, 128, 255]
    rgb = [(LV[(n // 3) % 3], LV[n // 9], LV[n % 3]) for n in data['splash_fw']]
    im = Image.new('RGB', (160, 200))
    def pix(b, s):
        v = b << s
        return ((v >> 7) & 1) | ((v >> 2) & 2) | ((v >> 3) & 4) | ((v << 2) & 8)
    for yy in range(200):
        for xb in range(80):
            b = scr[yy][xb]
            im.putpixel((2 * xb, yy), rgb[pix(b, 0) & 15])
            im.putpixel((2 * xb + 1, yy), rgb[pix(b, 1) & 15])
    im.resize((640, 400), Image.NEAREST).save(sys.argv[1])
