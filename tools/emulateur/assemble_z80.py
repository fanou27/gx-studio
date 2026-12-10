import re, sys, subprocess
src = open(sys.argv[1]).read()
tmpl = open(sys.argv[2]).read()
consts = {'Oa':'Oa','Oa_':'Oa_','Ia':'Ia','Ia_':'Ia_','Ox':'Ox','Ox_':'Ox_','Oy':'Oy','Oy_':'Oy_','Ix':'Ix','Ix_':'Ix_','Iy':'Iy','Iy_':'Iy_'}
out = []
for cname, jname in [('cc_op','CC_OP'),('cc_cb','CC_CB'),('cc_ed','CC_ED'),('cc_xy','CC_XY'),('cc_xycb','CC_XYCB'),('cc_ex','CC_EX'),('breg_tmp2','BREG_TMP2')]:
    m = re.search(r'static byte ' + cname + r'\[256\] = \{(.*?)\};', src, re.S)
    vals = [v.strip() for v in m.group(1).replace('\n',' ').split(',') if v.strip()]
    assert len(vals) == 256, (cname, len(vals))
    rows = ['        ' + ', '.join(vals[i:i+16]) + ',' for i in range(0, 256, 16)]
    out.append('    static final int[] %s = {\n%s\n    };' % (jname, '\n'.join(rows)))
daa = open(sys.argv[3]).read().strip().rstrip(',')
daa = '\n'.join('        ' + l.strip() for l in daa.split('\n'))
ops = open(sys.argv[4]).read()
print(tmpl.replace('%TABLES%', '\n'.join(out)).replace('%DAA%', daa).replace('%OPS%', ops))
