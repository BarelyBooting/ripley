#!/usr/bin/env python3
"""Write the M6 fuzz seed corpus to a directory (default build/scratch/ripley-m6/seeds).

Seeds: (1) tests/native-host/synthetic/*.rip, (2) the inputs of tests/coord-size fixtures,
(3) targeted adversarial streams generated here. Nothing is read from corpus-private; pass
--private DIR to add those files to a LOCAL seed dir (never commit that dir).
Usage: python tests/fuzz/make_seeds.py [OUTDIR] [--private DIR]
"""
import os, sys, glob, shutil, importlib.util

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
A = sys.argv[1:]
priv = None
if '--private' in A:
    i = A.index('--private'); priv = A[i + 1]; del A[i:i + 2]
OUT = A[0] if A else 'build/scratch/ripley-m6/seeds'
os.makedirs(OUT, exist_ok=True)
D36 = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ'

def mn(v):                      # two MegaNum digits
    return D36[(v // 36) % 36] + D36[v % 36]
def cmd(c, *a, lvl=''):         # one RIP command line
    return ('!|' + lvl + c + ''.join(a)).encode('latin-1') + b'\r\n'
def xy(*v):
    return ''.join(mn(x) for x in v)

seeds = {}
for p in sorted(glob.glob(os.path.join(ROOT, 'tests/native-host/synthetic/*.rip'))):
    seeds['syn-' + os.path.basename(p)] = open(p, 'rb').read()

spec = importlib.util.spec_from_file_location('rc', os.path.join(ROOT, 'tests/coord-size/run_checks.py'))
rc = importlib.util.module_from_spec(spec); spec.loader.exec_module(rc)
for name, inp, exp, counts in rc.fixtures():
    seeds['cs-' + name + '.rip'] = inp

H = b'!|*\r\n'
S = lambda *c: b''.join(c)
big = 'ZZ'
seeds['adv-huge-coords'] = S(H, cmd('L', big * 4), cmd('R', big * 4), cmd('C', big * 3), cmd('B', big * 4),
    cmd('O', big * 6), cmd('A', big * 5), cmd('I', big * 6), cmd('@', big * 2, 'huge'), cmd('v', big * 4),
    cmd('w', big * 4, '10'), cmd('Z', big * 8, '99'), cmd('G', big * 3), cmd('U', big * 5), cmd('+', big * 7),
    cmd('X', big * 2), cmd('f', big * 2), cmd('j', big * 2), cmd('x', '01', big * 8, '40'))
seeds['adv-neg-wrap'] = S(H, *[cmd('L', *[mn(v) for v in (a, b, c, d)]) for a in (0, 1295) for b in (0, 1295)
    for c in (639, 640, 1294) for d in (399, 400, 1294)])
seeds['adv-poly-count'] = S(H, cmd('P', 'ZZ', xy(1, 2, 3, 4)), cmd('p', '00'), cmd('p', '01', xy(5, 5)),
    cmd('l', '7Z', xy(1, 1, 2, 2)), cmd('<', 'ZZ', '03', xy(1, 1, 5, 5, 1, 9)), cmd('<', '02', 'ZZ', xy(1, 1)),
    cmd('z', 'ZZ', xy(1, 1)), cmd('x', 'ZZ', xy(1, 1)), cmd('t', 'ZZ', xy(1, 1)), cmd('Z', xy(1, 2, 3, 4, 5, 6, 7, 8), 'ZZ'))
seeds['adv-long-text'] = S(H, b'!|@0505' + b'A' * 200000 + b'\r\n', b'!|T' + b'B' * 5000 + b'\r\n',
    b'!|1T' + b'C' * 4000 + b'\r\n', b'!|"' + b'0000ZZZZ00' + b'wrap ' * 20000 + b'\r\n')
seeds['adv-continuation'] = S(H, b'!|L0000\\\r\n' * 3000, b'0A0A\r\n', b'!|@0505' + b'x\\\r\n' * 30000 + b'\r\n')
seeds['adv-nesting-states'] = S(H, *([cmd('^')] * 400 + [cmd('~')] * 500 + [cmd('^'), cmd('v', xy(10, 10, 20, 20))] * 300))
seeds['adv-mouse-flood'] = S(H, *[cmd('M', xy(0, 0, i % 600, i % 390, 0, 0)[:0] or '00', xy(i % 600, i % 390, 600, 390), '1', '0', '00000', 'region%d' % i, lvl='1')
    for i in range(400)], cmd('K', lvl='1'), *[cmd(':', xy(i % 600, i % 390, 639, 399, 65 + i % 26, 0), '00000') for i in range(400)])
seeds['adv-palette-viewport-flood'] = S(H, *[cmd('Q', ''.join(mn(j + i) for j in range(16))) + cmd('v', xy(i % 600, i % 390, 639, 399))
    + cmd('a', mn(i % 16), mn(i % 64)) + cmd('D', mn(i % 200), mn(16), '1', '1234' * 8, lvl='1') + cmd('d', mn(i % 256), '1', 'FFFF') for i in range(3000)])
seeds['adv-actions'] = S(H,
    cmd('G', 'http://example.com/a', lvl='1'), cmd('G', 'file:///c:/windows/win.ini', lvl='1'), cmd('G', 'javascript:alert(1)', lvl='1'),
    cmd('G', 'http://' + 'a' * 5000, lvl='1'),
    cmd('F', '00', '0000', '../../../etc/passwd', lvl='1'), cmd('F', '00', '0000', 'C:\\\\windows\\\\system.ini', lvl='1'),
    cmd('F', '00', '0000', '/dev/zero', lvl='1'), cmd('F', '00', '0000', 'a' * 300, lvl='1'), cmd('F', '00', '0000', 'x%s%n%s.icn', lvl='1'),
    cmd('R', '..\\\\..\\\\boot.ini', lvl='1'), cmd('R', 'scene.rip', lvl='1'), cmd('O', '../../font.chr', lvl='1'), cmd('O', 'SANS', lvl='1'),
    cmd('N', '00', '../../..', lvl='1'), cmd('N', '00', '/sdcard/', lvl='1'), cmd('N', '00', 'icons', lvl='1'),
    cmd('A', '0000', 'a' * 64, lvl='1'), cmd('A', '0000', 'a' * 65, lvl='1'), cmd('Z', '0000', 'x.mid\rINJECT\r', lvl='1'),
    cmd('I', xy(1, 1, 0), '0', '00', '../x.icn', lvl='1'), cmd('I', xy(1, 1, 0), '1', '00', 'a' * 400, lvl='1'),
    cmd('W', '00x.icn', lvl='1'), cmd('C', xy(0, 0, 639, 399), '00', lvl='1'), cmd('W', '00evil.icn', lvl='1'), cmd('P', xy(0, 0), '00', lvl='1'),
    cmd('X', '05', xy(0, 0, 639, 399), lvl='1'), cmd('X', '01', lvl='1'), cmd('X', '04', lvl='1'), cmd('X', '06', xy(600, 300), '00', lvl='1'),
    cmd('X', '05', xy(0, 0, 1295, 1295), lvl='1'), cmd('X', '05', xy(639, 399, 0, 0), lvl='1'), cmd('X', '02', lvl='1'),
    cmd('D', 'ABC00', '$APP0$:?name?default', lvl='1'), cmd('Q', 'ABC00', '$APP0$', lvl='1'), cmd('Q', '00000', '$APP9$', lvl='1'),
    b'!|1\x1b0000$APP0$\r\n', b'!|1\x1b0000$' + b'Z' * 300 + b'$\r\n', b'!|1\x1b00' + b'$RIPVER$\r\n', b'!|1\x1b0000$GOTOURL$\r\n',
    b'!|1\x1b0000$DATE$\r\n', b'!|1\x1b0000$ZEROS$\r\n', cmd('B', 'ZZ' * 10, lvl='1'), cmd('U', '0000ZZZZ', 'x' * 100, lvl='1'),
    cmd('b', xy(0, 0, 10, 10), '00', '../x.bmp', lvl='1'), cmd('e', xy(0, 0, 10, 10), '0000', 'w' * 200, lvl='1'),
    cmd('T', xy(0, 0, 50, 50), '0', '0', '0', lvl='1'), cmd('t', 'text ' * 200, lvl='1'), cmd('E', lvl='1'),
    cmd('G', xy(0, 0, 10, 10), '0000', lvl='1'), cmd('k', xy(0, 0, 639, 399), '0000', lvl='1'), cmd('i', xy(0, 0, 639, 399), '0000', lvl='1'))
seeds['adv-query-flood'] = S(H, b'!|1\x1b0000$RIPVER$\r\n' * 5000, cmd('F', '00', '0000', 'a.icn', lvl='1') * 5000,
    cmd('A', '0000', 'snd', lvl='1') * 5000, b'!|1\x1b0000$APP0$\r\n' * 3000, b'\x1b[!' * 4000, b'\x1b[1!' * 3000, b'\x1b[2!' * 2000)
seeds['adv-mixed-ansi-rip'] = S(b'\x1b[2J\x1b[0;0Hhello\r\n\x1b[1;31m', H, cmd('L', xy(0, 0, 100, 100)), b'\x1b[999;999H\x1b[s\x1b[u',
    b'plain ', b'!', b'|', b'L', b'0000', b'\x1b[', b'0A0A\r\n', b'!|', b'\x1b', b'[2J', cmd('@', xy(5, 5), 'text'), b'\x1b[?25h')
seeds['adv-truncated'] = S(H, b'!|L0000', b'!|1', b'!|1M', b'!|@05', b'\x1b[', b'!|1\x1b00$APP')
seeds['adv-coordsize'] = S(b'!|n3\r\n', b'!|L' + b'ZZZ' * 4 + b'\r\n', b'!|n5\r\n', b'!|L' + b'Z' * 20 + b'\r\n', b'!|n4\r\n',
    b'!|P' + b'ZZ' + b'Z' * 4000 + b'\r\n', b'!|n9\r\n', b'!|n0\r\n', b'!|J64\r\n', b'!|n3\r\n', b'!|L' + b'\\\r\n'.join([b'0', b'0', b'0'] * 10) + b'\r\n',
    b'!|n2\r\n', b'!|' + b'L' + b'0' * 1500 + b'\r\n')
seeds['adv-headers-modes'] = S(cmd('h', '000000'), cmd('h', '0000000000000000'), cmd('M', '3', '8'), cmd('M', '0', '0'), cmd('M', '9', '9'), cmd('J', '40'),
    cmd('J', '24'), cmd('r', '0', '0', '0000'), cmd('y', 'A' * 24), cmd('q', '99'), cmd('f', xy(0, 0)), cmd('`', xy(0, 0, 9, 9) * 5, '0'),
    cmd('{', xy(0, 0, 9, 9, 3, 3)), cmd('.', '99', xy(0, 0, 9, 9), '00'), cmd(';', xy(5, 5), '35', xy(10, 10), '00', '00'), cmd('d', '00', '1', '0000'))
seeds['adv-fonts-text'] = S(H, *[cmd('Y', mn(f), mn(d), mn(sz), '00') + cmd('@', xy(5, 5 + f)) + b'Hello wide fonts\r\n'
    for f in range(0, 20) for d in (0, 1) for sz in (0, 1, 10, 35, 99)])

for k, v in seeds.items():
    n = k if '.' in k else k + '.rip'
    open(os.path.join(OUT, n), 'wb').write(v)
if priv:
    for p in sorted(glob.glob(os.path.join(priv, '*')))[:200]:
        if os.path.isfile(p) and os.path.getsize(p) < 200000:
            shutil.copy(p, os.path.join(OUT, 'priv-' + os.path.basename(p)))
# libFuzzer corpus: first 8 bytes of an input are the fragmentation seed (LLVMFuzzerTestOneInput)
LF = OUT.rstrip('/' + chr(92)) + '-lf'
os.makedirs(LF, exist_ok=True)
for n in os.listdir(OUT):
    open(os.path.join(LF, n), 'wb').write(bytes([7, 0, 0, 0, 0, 0, 0, 0]) + open(os.path.join(OUT, n), 'rb').read())
print('wrote %d seeds to %s' % (len(os.listdir(OUT)), OUT))
