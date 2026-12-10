#!/usr/bin/env python3
"""Planning de touches CPC pour la comparaison pas a pas : keys.py "texte" debut [duree]"""
import sys
M = {}
def put(ch, line, bit, shift=False): M[ch] = (line, bit, shift)
rows = {3: ['^','-','@','P',';',':','/','.'], 4: ['0','9','O','I','L','K','M',','], 5: ['8','7','U','Y','H','J','N',' '],
        6: ['6','5','R','T','G','F','B','V'], 7: ['4','3','E','W','S','D','C','X'], 8: ['1','2',None,'Q',None,'A',None,'Z']}
for l, bits in rows.items():
    for b, c in enumerate(bits):
        if c: put(c, l, b)
put('\n', 2, 2)
shifted = {'"': '2', '!': '1', '#': '3', '$': '4', '%': '5', '&': '6', "'": '7', '(': '8', ')': '9', '_': '0', '=': '-', '|': '@', '+': ';', '*': ':', '?': '/', '>': '.', '<': ','}
for s, base in shifted.items(): put(s, M[base][0], M[base][1], True)
text, n = sys.argv[1].replace('\\n', '\n'), int(sys.argv[2])
hold = int(sys.argv[3]) if len(sys.argv) > 3 else 40000
ev = []
for ch in text:
    l, b, sh = M[ch.upper()]
    if sh: ev.append((n, 2, 5, 1))
    ev.append((n + 10, l, b, 1)); ev.append((n + hold, l, b, 0))
    if sh: ev.append((n + hold + 10, 2, 5, 0))
    n += 2 * hold
print(','.join('%d:%d:%d:%d' % e for e in ev))
