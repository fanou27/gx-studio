#!/usr/bin/env python3
"""Traduit les switch de Caprice32 src/z80.cpp en Java (methodes execMain, execCB, ...).
Usage : gen_z80.py z80.cpp > Z80Ops.java.part   (le reste de Z80.java est ecrit a la main)
Les macros (ADC, CALL, LDIR...) deviennent des appels de methodes ecrites a la main dans Z80.java."""
import re, sys

src = open(sys.argv[1]).read()

# ---------------------------------------------------------------- valeurs des opcodes
def enum_values(name):
    m = re.search(r'enum ' + name + r' \{(.*?)\};', src, re.S)
    names = [x.strip() for x in m.group(1).replace('\n', ' ').split(',') if x.strip()]
    return {n: i for i, n in enumerate(names)}
OPS = {'main': enum_values('opcodes'), 'cb': enum_values('CBcodes'), 'ed': enum_values('EDcodes')}
FUNCS = [('execMain', 'z80_execute_instruction', 'main'), ('execCB', 'z80_execute_pfx_cb_instruction', 'cb'),
         ('execDD', 'z80_execute_pfx_dd_instruction', 'main'), ('execDDCB', 'z80_execute_pfx_ddcb_instruction', 'cb'),
         ('execED', 'z80_execute_pfx_ed_instruction', 'ed'), ('execFD', 'z80_execute_pfx_fd_instruction', 'main'),
         ('execFDCB', 'z80_execute_pfx_fdcb_instruction', 'cb')]

# ---------------------------------------------------------------- registres
R8 = ['A', 'F', 'B', 'C', 'D', 'E', 'H', 'L']
HALF = ['IXh', 'IXl', 'IYh', 'IYl']
PAIRS = ['AF', 'BC', 'DE', 'HL']            # accesseurs BC() / setBC()
WIDE = ['SP', 'PC', 'IX', 'IY']             # champs 16 bits
MISC8 = ['I', 'R']                          # 8 bits masques
FLAGS = ['IFF1', 'IFF2', 'IM', 'HALT', 'Rb7']

def get_pair(p):
    if p in PAIRS: return p + '()'
    if p in WIDE: return p
    raise Exception('paire ' + p)
def set_pair(p, v):
    if p in PAIRS: return 'set%s(%s);' % (p, v)
    if p in WIDE: return '%s = (%s) & 0xFFFF;' % (p, v)
    raise Exception('paire ' + p)

def expr(e):
    e = e.strip()
    e = e.replace('read_mem(_PC++)', 'rd(pcInc())')
    e = e.replace('read_mem(', 'rd(').replace('write_mem(', 'wr(')
    e = re.sub(r'z80_IN_handler\(z80\.(\w+)\)', lambda m: 'in(%s)' % get_pair(m.group(1)), e)
    e = re.sub(r'z80_IN_handler\(p\)', 'in(p)', e)
    e = e.replace('addr.w.l', 'addr')
    e = e.replace('cc_ex[bOpCode]', 'CC_EX[op]').replace('iCycleCount', 'cyc')
    e = re.sub(r'\bz80\.EI_issued\b', 'EI_issued', e)
    e = re.sub(r'\bz80\.int_pending\b', 'int_pending', e)
    for h in HALF: e = re.sub(r'\b_' + h + r'\b', h + '()', e)
    for p in PAIRS: e = re.sub(r'\b_' + p + r'\b', p + '()', e)
    for p in WIDE: e = re.sub(r'\b_' + p + r'\b', p, e)
    for r in FLAGS + MISC8 + R8: e = re.sub(r'\b_' + r + r'\b', r, e)
    e = re.sub(r'\b(SET|RES|RLC|RRC|RL|RR|SLA|SRA|SLL|SRL)\(', lambda m: m.group(1).lower() + 'b(', e)
    if '_' in re.sub(r'\w+_\w*|[a-z]\w*', '', e) or 'z80.' in e:
        raise Exception('expression non traduite : ' + e)
    return e

BYTE_LOCALS = set()

def assign(lhs, op, rhs):
    lhs = lhs.strip()
    r = expr(rhs) if not isinstance(rhs, tuple) else rhs[0]
    def comb(cur):
        return r if op == '=' else '%s %s (%s)' % (cur, op[0], r)
    name = lhs[1:] if lhs.startswith('_') else lhs
    if lhs.startswith('_') and name in R8 + MISC8:
        return '%s = (%s) & 0xFF;' % (name, comb(name))
    if lhs.startswith('_') and name in FLAGS:
        return '%s = %s;' % (name, comb(name))
    if lhs.startswith('_') and name in HALF:
        return 'set%s(%s);' % (name, comb(name + '()'))
    if lhs.startswith('_') and name in PAIRS + WIDE:
        return set_pair(name, comb(get_pair(name)))
    if lhs in ('iCycleCount', 'cyc'):
        return 'cyc = %s;' % comb('cyc')
    if lhs in ('z80.EI_issued', 'EI_issued'):
        return 'EI_issued = %s;' % comb('EI_issued')
    if lhs == 'iWSAdjust':
        return 'iWSAdjust = %s;' % comb('iWSAdjust')
    if lhs in BYTE_LOCALS:
        return '%s = (%s) & 0xFF;' % (lhs, comb(lhs))
    raise Exception('affectation non traduite : %s %s %s' % (lhs, op, rhs))

MAC0 = {'JP': 'jp();', 'JR': 'jr();', 'CALL': 'call();', 'RET': 'ret();', 'DAA': 'daa();', 'RLA': 'rla();',
        'RLCA': 'rlca();', 'RRA': 'rra();', 'RRCA': 'rrca();', 'NEG': 'neg();', 'EXX': 'exx();', 'RLD': 'rld();',
        'RRD': 'rrd();', 'LDI': 'ldi();', 'LDD': 'ldd();', 'CPI': 'cpi();', 'CPD': 'cpd();', 'INI': 'ini();',
        'IND': 'ind();', 'OUTI': 'outi();', 'OUTD': 'outd();', 'LDIR': 'ldir(op);', 'LDDR': 'lddr(op);',
        'CPIR': 'cpir(op);', 'CPDR': 'cpdr(op);', 'INIR': 'inir(op);', 'INDR': 'indr(op);', 'OTIR': 'otir(op);',
        'OTDR': 'otdr(op);', 'z80_wait_states': 'waitStates();'}
ALU = {'ADC': 'adc', 'ADD': 'add', 'SUB': 'sub', 'SBC': 'sbc', 'AND': 'and', 'OR': 'or', 'XOR': 'xor', 'CP': 'cp'}

def split_args(s):
    out, depth, cur = [], 0, ''
    for ch in s:
        if ch == ',' and depth == 0: out.append(cur); cur = ''; continue
        if ch == '(': depth += 1
        if ch == ')': depth -= 1
        cur += ch
    out.append(cur)
    return [x.strip() for x in out]

def stmt(s):
    s = s.strip()
    if not s: return ''
    if s in MAC0: return MAC0[s]
    m = re.fullmatch(r'(\w+)\((.*)\)', s, re.S)
    if m:
        f, args = m.group(1), split_args(m.group(2))
        if f in ALU: return '%s(%s);' % (ALU[f], expr(args[0]))
        if f in ('INC', 'DEC'):
            v = args[0]
            return assign(v, '=', ('%s(%s)' % (f.lower(), expr(v)),))
        if f in ('BIT', 'BIT_XY'): return 'bit(%s, %s);' % (args[0], expr(args[1]))
        if f == 'RST': return 'rst(%s);' % args[0]
        if f == 'PUSH': return 'push(%s);' % get_pair(args[0])
        if f == 'POP': return set_pair(args[0], 'pop()')
        if f == 'ADD16': return set_pair(args[0], 'add16(%s, %s)' % (get_pair(args[0]), get_pair(args[1])))
        if f == 'ADC16': return 'adc16(%s);' % get_pair(args[0])
        if f == 'SBC16': return 'sbc16(%s);' % get_pair(args[0])
        if f == 'LD16_MEM': return set_pair(args[0], 'ld16mem()')
        if f == 'LDMEM_16': return 'ldmem16(%s);' % get_pair(args[0])
        if f == 'EX_SP': return set_pair(args[0], 'exSP(%s)' % get_pair(args[0]))
        if f == 'EX':
            a, b = args
            if (a, b) == ('z80.AF', 'z80.AFx'): return 'exAF();'
            if (a, b) == ('z80.DE', 'z80.HL'): return 'exDEHL();'
            raise Exception('EX ' + s)
        if f in ('wr', 'write_mem'):
            # write_mem(X, _R = F(...)) : affectation imbriquee
            m2 = re.fullmatch(r'(_\w+)\s*=\s*(.*)', args[1], re.S)
            if m2:
                return assign(m2.group(1), '=', m2.group(2)) + ' wr(%s, %s);' % (expr(args[0]), expr(m2.group(1)))
            return 'wr(%s, %s);' % (expr(args[0]), expr(args[1]))
        if f == 'z80_OUT_handler':
            port = args[0]
            port = 'p' if port == 'p' else get_pair(port.replace('z80.', ''))
            return 'out(%s, %s);' % (port, expr(args[1]))
        if f.startswith('z80_execute_pfx_'):
            return {'cb': 'execCB();', 'dd': 'execDD();', 'ed': 'execED();', 'fd': 'execFD();',
                    'ddcb': 'execDDCB();', 'fdcb': 'execFDCB();'}[f[16:-12]]
    # declarations
    m = re.fullmatch(r'signed char (\w+)\s*=\s*(.*)', s, re.S)
    if m: return 'int %s = (byte) %s;' % (m.group(1), expr(m.group(2)))
    m = re.fullmatch(r'byte (\w+)\s*=\s*(.*)', s, re.S)
    if m:
        BYTE_LOCALS.add(m.group(1))
        return 'int %s = (%s) & 0xFF;' % (m.group(1), expr(m.group(2)))
    if s == 'reg_pair addr': return None
    if s == 'reg_pair p': return None
    # increments
    m = re.fullmatch(r'(_?\w+)\s*(\+\+|--)', s) or re.fullmatch(r'(\+\+|--)\s*(_?\w+)', s)
    if m:
        a, b = m.groups()
        var, o = (a, b) if a not in ('++', '--') else (b, a)
        return assign(var, '+=' if o == '++' else '-=', '1')
    # affectations en chaine
    m = re.fullmatch(r'([\w.]+)\s*=\s*([\w.]+)\s*=\s*(.*)', s, re.S)
    if m and '(' not in m.group(2):
        return assign(m.group(2), '=', m.group(3)) + ' ' + assign(m.group(1), '=', m.group(2))
    m = re.fullmatch(r'([\w.]+)\s*(=|\+=|-=|\^=|\|=|&=)\s*(.*)', s, re.S)
    if m: return assign(m.group(1), m.group(2), m.group(3))
    raise Exception('instruction non traduite : ' + s)

def cond(c):
    c = c.strip()
    m = re.fullmatch(r'!\((.*)\)', c)
    if m: return '(%s) == 0' % expr(m.group(1))
    m = re.fullmatch(r'--(_\w+)', c)
    if m:
        r = m.group(1)[1:]
        return '(%s = (%s - 1) & 0xFF) != 0' % (r, r)
    return '(%s) != 0' % expr(c)

def translate(body):
    BYTE_LOCALS.clear()
    body = body.strip()
    body = body.replace('z80_wait_states', 'z80_wait_states;')
    body = re.sub(r'reg_pair addr;\s*addr\.b\.l = read_mem\(_PC\+\+\);\s*addr\.b\.h = read_mem\(_PC\+\+\);',
                  'int addr = rd16pc();', body)
    body = re.sub(r'reg_pair p;\s*p\.b\.l = read_mem\(_PC\+\+\);\s*p\.b\.h = _A;', 'int p = rd(pcInc()) | (A << 8);', body)
    body = re.sub(r'z80\.(\w+)\.b\.l = read_mem\(_PC\+\+\);\s*z80\.\1\.b\.h = read_mem\(_PC\+\+\);',
                  lambda m: 'PAIRLOAD(%s);' % m.group(1), body)
    out, i, n = [], 0, len(body)
    while i < n:
        ch = body[i]
        if ch.isspace(): i += 1; continue
        if ch in '{}': out.append(ch); i += 1; continue
        if ch == ';': i += 1; continue
        if body.startswith('if', i) and re.match(r'if\s*\(', body[i:]):
            j = body.index('(', i); depth = 0; k = j
            while True:
                if body[k] == '(': depth += 1
                elif body[k] == ')':
                    depth -= 1
                    if depth == 0: break
                k += 1
            out.append('if (%s)' % cond(body[j + 1:k])); i = k + 1; continue
        if body.startswith('else', i): out.append('else'); i += 4; continue
        if body.startswith('int addr = rd16pc();', i): out.append('int addr = rd16pc();'); i += 20; continue
        if body.startswith('int p = rd(pcInc()) | (A << 8);', i):
            out.append('int p = rd(pcInc()) | (A << 8);'); i += len('int p = rd(pcInc()) | (A << 8);'); continue
        depth, k = 0, i
        while k < n:
            c2 = body[k]
            if c2 == '(': depth += 1
            elif c2 == ')': depth -= 1
            elif depth == 0 and c2 in ';}': break
            k += 1
        s = body[i:k]
        m = re.fullmatch(r'PAIRLOAD\((\w+)\)', s.strip())
        if m: out.append('{ int lo = rd(pcInc()); int hi = rd(pcInc()); %s }' % set_pair(m.group(1), 'lo | (hi << 8)'))
        else:
            t = stmt(s)
            if t: out.append(t)
        i = k
    return ' '.join(out)

res = []
for jname, cname, table in FUNCS:
    i = src.index('void ' + cname + '()')
    j = src.index('switch(bOpCode)', i)
    k = src.index('\n}\n', j)
    block = src[j:k]
    res.append('    private void %s() {' % jname)
    # en-tete identique au C
    if 'cb' in table and jname in ('execDDCB', 'execFDCB'):
        res.append('        int o = (byte) rd(pcInc()); int op = rd(pcInc()); cyc += CC_XYCB[op];')
    elif jname == 'execMain':
        res.append('        int op = rd(pcInc()); cyc = CC_OP[op]; R = (R + 1) & 0xFF;')
    else:
        t = {'execCB': 'CC_CB', 'execDD': 'CC_XY', 'execFD': 'CC_XY', 'execED': 'CC_ED'}[jname]
        res.append('        int op = rd(pcInc()); cyc += %s[op]; R = (R + 1) & 0xFF;' % t)
    res.append('        switch (op) {')
    seen = set()
    for line in block.split('\n'):
        m = re.match(r'\s*case (\w+):(.*)$', line)
        if not m: continue
        name, body = m.group(1), m.group(2)
        val = OPS[table][name]
        if val in seen: raise Exception('doublon ' + name)
        seen.add(val)
        body = body.strip()
        assert body.endswith('break;'), body
        body = body[:-6]
        try:
            j_ = translate(body)
        except Exception as ex:
            sys.stderr.write('%s %s : %s\n' % (jname, name, ex)); j_ = '/* TODO */'
        res.append('            case 0x%02X: %s break; // %s' % (val, j_, name))
    res.append('        }')
    res.append('    }')
    res.append('')
print('\n'.join(res))
