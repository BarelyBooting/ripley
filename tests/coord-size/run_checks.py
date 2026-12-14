"""Tests for the coordinate-size normaliser (app/src/main/cpp/coord_size.c), 2026-11-30.

Oracle: every expected output is built here from the value, not by the C code. A coordinate of
value v is written as a MegaNum field of the size in force (2.0 1.2 `|n`: width 2 to 5, base 36),
and the expected output writes the same value as two digits. Fixtures in this file state the
command and value; the expected bytes follow from them.

Outcomes per check: PASS, FAIL, or COULD-NOT-RUN (missing compiler, corpus or table). A
COULD-NOT-RUN is printed as such and is never counted as a pass.

Usage: python -I tests/coord-size/run_checks.py
Environment: CS_SCRATCH (scratch directory; default under the session scratch).
"""
import os
import random
import re
import shutil
import subprocess
import sys

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
CPP = os.path.join(ROOT, 'app', 'src', 'main', 'cpp')
SRC = os.path.join(CPP, 'coord_size.c')
TESTSRC = os.path.join(ROOT, 'tests', 'coord-size', 'cs_run.c')
CORPUS = os.environ.get('RIP_CORPUS', 'corpus-private/bbsdocumentary/x-somerips')
SCRATCH = os.environ.get('CS_SCRATCH') or os.path.join(
    os.environ.get('TEMP', '/tmp'), 'ripley-coord-size')
GCC = os.environ.get('CS_CC', 'gcc')
DIG = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ'
results = []


def record(name, status, detail=''):
    results.append((name, status))
    print('%-46s %-17s %s' % (name, status, detail))


def enc(v, w, base=36):
    """MegaNum (base 36) or UltraNum (base 64) field of width w. The oracle's only encoder."""
    if base == 36:
        digits = DIG
    else:
        digits = DIG + 'abcdefghijklmnopqrstuvwxyz#&'
    out = ''
    for _ in range(w):
        out = digits[v % base] + out
        v //= base
    assert v == 0, 'value does not fit in %d digits' % w
    return out


def two(v):
    return enc(v, 2)


CRLF = '\r\n'


def fixtures():
    """(name, input bytes, expected output bytes, expected counters dict)."""
    f = []

    def add(name, inp, exp, counts=None):
        f.append((name, inp.encode('latin-1'), exp.encode('latin-1'), counts or {}))

    # Identity: no coordinate-size command. Output must equal input exactly.
    add('identity.plain-commands',
        '!|*' + CRLF + '!|c01|L00010002000300' + CRLF + 'raw text line' + CRLF + '!|@0505Hi there' + CRLF,
        '!|*' + CRLF + '!|c01|L00010002000300' + CRLF + 'raw text line' + CRLF + '!|@0505Hi there' + CRLF)
    add('identity.bang-mid-line-is-text',
        'see !|L00010002000300 here' + CRLF + '!|L0A0A0A0A' + CRLF,
        'see !|L00010002000300 here' + CRLF + '!|L0A0A0A0A' + CRLF)

    # |n3: three-digit coordinates become two digits; the size command is rewritten to n2.
    add('n3.four-coordinates',
        '!|n3000' + CRLF + '!|L' + enc(10, 3) + enc(20, 3) + enc(300, 3) + enc(400, 3) + CRLF,
        '!|n2000' + CRLF + '!|L' + two(10) + two(20) + two(300) + two(400) + CRLF,
        {'size_cmds': 1, 'rewritten': 1})

    # Size transitions within one session: 3, back to 2, then 4, then reset.
    add('n.transitions',
        '!|n3000' + CRLF + '!|L' + enc(7, 3) + enc(8, 3) + enc(9, 3) + enc(10, 3) + CRLF +
        '!|n2000' + CRLF + '!|L' + two(7) + two(8) + two(9) + two(10) + CRLF +
        '!|n4000' + CRLF + '!|L' + enc(1000, 4) + enc(2, 4) + enc(3, 4) + enc(4, 4) + CRLF +
        '!|*' + CRLF + '!|L0A0B0C0D' + CRLF,
        '!|n2000' + CRLF + '!|L' + two(7) + two(8) + two(9) + two(10) + CRLF +
        '!|n2000' + CRLF + '!|L' + two(7) + two(8) + two(9) + two(10) + CRLF +
        '!|n2000' + CRLF + '!|L' + two(1000) + two(2) + two(3) + two(4) + CRLF +
        '!|*' + CRLF + '!|L0A0B0C0D' + CRLF,
        {'size_cmds': 3, 'rewritten': 2})

    # Shortened last parameter (2.0 1.1 rule 10): last field drops leading zeros.
    add('n3.shortened-last',
        '!|n3000' + CRLF + '!|L' + '00A' + '00A' + '00A' + '5' + CRLF + '!|L' + '00A' + '00A' + '00A' + '0A' + CRLF,
        '!|n2000' + CRLF + '!|L' + '0A' + '0A' + '0A' + '05' + CRLF + '!|L' + '0A' + '0A' + '0A' + '0A' + CRLF,
        {'size_cmds': 1, 'rewritten': 2})

    # Rule 15: too little data discards the command; the next command still runs. A dropped
    # command leaves its bare '!|' prefix, which RIPlib ignores (no command letter).
    add('n3.malformed-then-resync',
        '!|n3000' + CRLF + '!|L00A0' + CRLF + '!|L' + enc(5, 3) * 4 + CRLF,
        '!|n2000' + CRLF + '!|' + CRLF + '!|L' + two(5) * 4 + CRLF,
        {'size_cmds': 1, 'rewritten': 1, 'drop_malformed': 1})

    # Value above 1295 (two digits cannot carry it): command refused and counted, not clamped.
    add('n3.out-of-range-refused',
        '!|n3000' + CRLF + '!|L' + '100' + enc(5, 3) * 3 + CRLF + '!|L' + enc(6, 3) * 4 + CRLF,
        '!|n2000' + CRLF + '!|' + CRLF + '!|L' + two(6) * 4 + CRLF,
        {'size_cmds': 1, 'rewritten': 1, 'drop_range': 1})

    # Unknown command (not in the 2.0 table) under a non-default size: dropped and counted.
    add('n3.unknown-command-dropped',
        '!|n3000' + CRLF + '!|"' + enc(1, 3) + enc(2, 3) + CRLF + '!|L' + enc(3, 3) * 4 + CRLF,
        '!|n2000' + CRLF + '!|' + CRLF + '!|L' + two(3) * 4 + CRLF,
        {'size_cmds': 1, 'rewritten': 1, 'drop_unknown': 1})

    # Poly-bezier: variable XY layout not derived from the 2.0 table; refused under |n3, counted.
    add('n3.poly-bezier-layout-refused',
        '!|n3000' + CRLF + '!|z' + '02' + '02' + enc(1, 3) * 4 + '0' + CRLF + '!|L' + enc(3, 3) * 4 + CRLF,
        '!|n2000' + CRLF + '!|' + CRLF + '!|L' + two(3) * 4 + CRLF,
        {'size_cmds': 1, 'rewritten': 1, 'drop_layout': 1})

    # Polyline: count-then-pairs (VL). Count stays two digits; each pair is widened.
    add('n3.polyline-count-pairs',
        '!|n3000' + CRLF + '!|l02' + enc(10, 3) + enc(20, 3) + enc(30, 3) + enc(40, 3) + CRLF,
        '!|n2000' + CRLF + '!|l02' + two(10) + two(20) + two(30) + two(40) + CRLF,
        {'size_cmds': 1, 'rewritten': 1})

    # Level-1 command (GET_IMAGE, 2.0 4.0): four XY and a one-digit reserved field.
    add('n3.level1-command',
        '!|n3000' + CRLF + '!|1C' + enc(1, 3) + enc(2, 3) + enc(3, 3) + enc(4, 3) + '0' + CRLF,
        '!|n2000' + CRLF + '!|1C' + two(1) + two(2) + two(3) + two(4) + '0' + CRLF,
        {'size_cmds': 1, 'rewritten': 1})

    # Continuation inside digits (2.0 1.1 rules 5, 13): the line break is not a field digit.
    add('n3.continuation-inside-field',
        '!|n3000' + CRLF + '!|L00A\\' + CRLF + '00A00A0A' + CRLF,
        '!|n2000' + CRLF + '!|L0A0A0A0A' + CRLF,
        {'size_cmds': 1, 'rewritten': 1})

    # Escaped bar inside a text parameter (rule 11) is text, not a command separator.
    add('n3.escaped-bar-in-text',
        '!|n3000' + CRLF + '!|@' + enc(10, 3) + enc(20, 3) + 'a\\|b' + CRLF,
        '!|n2000' + CRLF + '!|@' + two(10) + two(20) + 'a\\|b' + CRLF,
        {'size_cmds': 1, 'rewritten': 1})

    # Several commands in one frame, separated by bars (rule 4).
    add('n3.frame-of-commands',
        '!|n3000|L' + enc(1, 3) + enc(2, 3) + enc(3, 3) + enc(4, 3) + '|c01' + CRLF,
        '!|n2000|L' + two(1) + two(2) + two(3) + two(4) + '|c01' + CRLF,
        {'size_cmds': 1, 'rewritten': 1})

    # Base 64 (RIP_SET_BASE_MATH, 2.0 1.2): UltraNum coordinates are widened to MegaNum.
    # 100 = UltraNum '1a' = MegaNum '2S'.
    add('base64.ultranum-xy',
        '!|J1S' + CRLF + '!|L1a1a1a1a' + CRLF,
        '!|J1S' + CRLF + '!|L2S2S2S2S' + CRLF,
        {'rewritten': 1})

    return f


def counters_from(stderr):
    out = {}
    for tok in stderr.split():
        if '=' in tok:
            k, v = tok.split('=', 1)
            out[k] = v
    return out


def build(src, out):
    p = subprocess.run([GCC, '-std=c11', '-Wall', '-Wextra', '-Werror', '-I', CPP, src, TESTSRC, '-o', out],
                       capture_output=True, text=True)
    return p.returncode == 0, p.stderr


class Run:
    def __init__(self, stdout, stderr):
        self.stdout = stdout
        self.stderr = stderr


def run_mode(binary, path, mode_args):
    if mode_args:
        p = subprocess.run([binary, path] + mode_args, capture_output=True)
        return Run(p.stdout, p.stderr)
    # Whole-stream normalisation writes its output to a file (binary); stdout is text on Windows.
    outp = os.path.join(SCRATCH, 'out-' + os.path.basename(path) + '.bin')
    p = subprocess.run([binary, path, outp], capture_output=True)
    data = open(outp, 'rb').read() if os.path.exists(outp) else b''
    return Run(data, p.stderr)


def check_fixtures(binary, tag, fx_dir):
    ok_all = True
    for name, inp, exp, counts in fixtures():
        path = os.path.join(fx_dir, name + '.rip')
        with open(path, 'wb') as fh:
            fh.write(inp)
        whole = run_mode(binary, path, [])
        got = whole.stdout
        cnt = counters_from(whole.stderr.decode('ascii', 'replace'))
        problems = []
        if got != exp:
            problems.append('output differs (got %d bytes, want %d)' % (len(got), len(exp)))
        for k, v in counts.items():
            if cnt.get(k) != str(v):
                problems.append('%s=%s want %s' % (k, cnt.get(k), v))
        for k in ('drop_malformed', 'drop_range', 'drop_unknown', 'drop_layout', 'drop_base64', 'drop_overflow'):
            if k not in counts and cnt.get(k) not in (None, '0'):
                problems.append('unexpected %s=%s' % (k, cnt.get(k)))
        if cnt.get('pending') not in (None, '0'):
            problems.append('pending=%s at end of fixture' % cnt.get('pending'))
        if problems:
            ok_all = False
            record('%s.oracle.%s' % (tag, name), 'FAIL', '; '.join(problems))
        else:
            record('%s.oracle.%s' % (tag, name), 'PASS', 'bytes=%d' % len(got))
    return ok_all


def check_splits(binary, tag, path, label, random_plans=200):
    res = {}
    ev = run_mode(binary, path, ['--every']).stdout.decode()
    m = re.search(r'EVERY splits=(\d+) mismatches=(\d+)', ev)
    if not m:
        return 'COULD-NOT-RUN', 'no EVERY line: %r' % ev[:120]
    splits, mism = int(m.group(1)), int(m.group(2))
    bw = run_mode(binary, path, ['--bytewise']).stdout.decode()
    mb = re.search(r'mismatches=(\d+)', bw)
    rnd = run_mode(binary, path, ['--random', str(random_plans), '7']).stdout.decode()
    mr = re.search(r'mismatches=(\d+)', rnd)
    bad = mism + (int(mb.group(1)) if mb else 1) + (int(mr.group(1)) if mr else 1)
    detail = 'every-offset splits=%d mismatches=%d; bytewise mismatches=%s; random plans=%d mismatches=%s' % (
        splits, mism, mb.group(1) if mb else '?', random_plans, mr.group(1) if mr else '?')
    res[label] = bad
    return ('PASS' if bad == 0 else 'FAIL'), detail


def main():
    if not shutil.which(GCC) and not os.path.exists(GCC):
        record('coord-size.build', 'COULD-NOT-RUN', 'no compiler %s' % GCC)
        return summarise()
    os.makedirs(SCRATCH, exist_ok=True)
    binary = os.path.join(SCRATCH, 'cs_run.exe')
    ok, err = build(SRC, binary)
    if not ok:
        record('coord-size.build', 'FAIL', err.strip()[-300:])
        return summarise()
    record('coord-size.build', 'PASS', 'gcc -Wall -Wextra -Werror, %s' % os.path.relpath(SRC, ROOT))

    fx_dir = os.path.join(SCRATCH, 'fixtures')
    os.makedirs(fx_dir, exist_ok=True)
    check_fixtures(binary, 'coord-size', fx_dir)
    for name, inp, exp, counts in fixtures():
        path = os.path.join(fx_dir, name + '.rip')
        st, det = check_splits(binary, 'coord-size', path, name)
        record('coord-size.split.%s' % name, st, det)

    # Byte identity for streams without |n: corpus samples (private, read-only) and fixtures.
    if os.path.isdir(CORPUS):
        files = sorted(f for f in os.listdir(CORPUS) if os.path.isfile(os.path.join(CORPUS, f)))
        n_bad = 0
        n_pend = 0
        n_bytes = 0
        for fn in files:
            p = os.path.join(CORPUS, fn)
            data = open(p, 'rb').read()
            has_n = re.search(rb'\|n[0-9]', data) is not None
            if has_n:
                continue
            r = run_mode(binary, p, [])
            cnt = counters_from(r.stderr.decode('ascii', 'replace'))
            pend = int(cnt.get('pending', '0'))
            n_pend += pend
            n_bytes += len(data)
            if r.stdout != data:
                if not (pend and r.stdout == data[:len(data) - pend]):
                    n_bad += 1
        pat = [fn for fn in files if re.search(rb'\|n[0-9]', open(os.path.join(CORPUS, fn), 'rb').read())]
        record('coord-size.identity.corpus-no-size-cmd', 'PASS' if n_bad == 0 else 'FAIL',
               'files=%d bytes=%d pending=%d differing=%d; files containing |n: %d (command: grep over %s)' % (
                   len(files), n_bytes, n_pend, n_bad, len(pat), CORPUS))
        for fn in files[:4]:
            p = os.path.join(CORPUS, fn)
            st, det = check_splits(binary, 'coord-size', p, 'corpus.' + fn, random_plans=20)
            record('coord-size.split.corpus.%s' % fn, st, det)
    else:
        record('coord-size.identity.corpus-no-size-cmd', 'COULD-NOT-RUN', 'corpus missing: %s' % CORPUS)

    identity_fx = [n for n, _i, _e, _c in fixtures() if n.startswith('identity.')]
    for n in identity_fx:
        p = os.path.join(fx_dir, n + '.rip')
        inp = dict((k, i) for k, i, _e, _c in [(a, b, c, d) for a, b, c, d in fixtures()])[n]
        r = run_mode(binary, p, [])
        same = r.stdout == inp
        record('coord-size.identity.fixture.%s' % n, 'PASS' if same else 'FAIL',
               'bytes=%d' % len(inp))

    run_planted(binary, fx_dir)
    run_empty_table(fx_dir)
    return summarise()


PLANTS = [
    ('planted-width', 'unsigned w = c->size;', 'unsigned w = 2;',
     'read_xy reads two digits whatever |n says'),
    ('planted-drop-command', '    if (rc == ERR_OK) {\n        for (uint16_t k = 0; k < o; k++) e(ud, c->out[k]);',
     '    if (rc == ERR_OK) {\n        for (uint16_t k = 0; k < o && 0; k++) e(ud, c->out[k]);',
     'a rewritten command is dropped silently (emits nothing)'),
    ('planted-split-state', 'void cs_feed(cs_t *c, const uint8_t *p, size_t n, cs_emit_fn emit, void *ud) {\n',
     'void cs_feed(cs_t *c, const uint8_t *p, size_t n, cs_emit_fn emit, void *ud) {\n    c->esc = 0;\n',
     'the escape state is lost at every chunk boundary'),
    ('planted-clamp', 'if (v > CS_MAX_VALUE) return ERR_RANGE;', 'if (v > CS_MAX_VALUE) v = CS_MAX_VALUE;',
     'values above 1295 are clamped instead of refused'),
]


def run_planted(binary, fx_dir):
    src_text = open(SRC, encoding='utf-8').read()
    for name, old, new, desc in PLANTS:
        if src_text.count(old) != 1:
            record('coord-size.%s' % name, 'COULD-NOT-RUN', 'anchor count %d: %s' % (src_text.count(old), desc))
            continue
        mdir = os.path.join(SCRATCH, 'mutant-' + name)
        os.makedirs(mdir, exist_ok=True)
        msrc = os.path.join(mdir, 'coord_size.c')
        shutil.copy(os.path.join(CPP, 'coord_size.h'), mdir)
        shutil.copy(os.path.join(CPP, 'coord_size_table.h'), mdir)
        with open(msrc, 'w', encoding='utf-8', newline='\n') as fh:
            fh.write(src_text.replace(old, new, 1))
        mbin = os.path.join(mdir, 'cs_run.exe')
        ok, err = build(msrc, mbin)
        if not ok:
            record('coord-size.%s' % name, 'FAIL', 'mutant does not compile: %s' % err[-200:])
            continue
        # Same fixtures, same oracle, same split checks as the real build.
        caught = []
        for fname, _i, _e, _c in fixtures():
            p = os.path.join(fx_dir, fname + '.rip')
            r = run_mode(mbin, p, [])
            exp = [e for n, _i2, e, _c2 in fixtures() if n == fname][0]
            if r.stdout != exp:
                caught.append('oracle:' + fname)
            st, _ = check_splits(mbin, 'mutant', p, fname, random_plans=50)
            if st == 'FAIL':
                caught.append('split:' + fname)
        if caught:
            record('coord-size.%s' % name, 'PASS', 'mutant detected (%s): %s' % (desc, ', '.join(caught[:4])))
        else:
            record('coord-size.%s' % name, 'FAIL', 'mutant NOT detected: %s' % desc)


def run_empty_table(binary_fx_dir):
    """Planted: the 2.0 table emptied (no command has a layout). The oracle must FAIL."""
    mdir = os.path.join(SCRATCH, 'mutant-empty-table')
    os.makedirs(mdir, exist_ok=True)
    shutil.copy(os.path.join(CPP, 'coord_size.c'), mdir)
    shutil.copy(os.path.join(CPP, 'coord_size.h'), mdir)
    with open(os.path.join(mdir, 'coord_size_table.h'), 'w', encoding='utf-8', newline='\n') as fh:
        hdr = [
            '#ifndef COORD_SIZE_TABLE_H',
            '#define COORD_SIZE_TABLE_H',
            'typedef struct { unsigned char level; unsigned char cmd; const char *spec; int src_line; } cs_row_t;',
            'static const cs_row_t cs_table[1] = { { 255, 0, "", 0 } };',
            '#define CS_TABLE_COUNT 1',
            '#endif',
        ]
        fh.write('\n'.join(hdr) + '\n')
    mbin = os.path.join(mdir, 'cs_run.exe')
    ok, err = build(os.path.join(mdir, 'coord_size.c'), mbin)
    if not ok:
        record('coord-size.planted-empty-table', 'FAIL', 'mutant does not compile: %s' % err[-200:])
        return
    caught = []
    for fname, _i, exp, _c in fixtures():
        p = os.path.join(binary_fx_dir, fname + '.rip')
        r = run_mode(mbin, p, [])
        if r.stdout != exp:
            caught.append(fname)
    if caught:
        record('coord-size.planted-empty-table', 'PASS',
               'empty table detected: oracle fails on %d of %d fixtures' % (len(caught), len(fixtures())))
    else:
        record('coord-size.planted-empty-table', 'FAIL', 'empty table NOT detected')


def summarise():
    counts = {'PASS': 0, 'FAIL': 0, 'COULD-NOT-RUN': 0}
    for _n, s in results:
        counts[s] = counts.get(s, 0) + 1
    print('TOTAL PASS=%d FAIL=%d COULD-NOT-RUN=%d (computed by: this script, from the rows above)' % (
        counts['PASS'], counts['FAIL'], counts['COULD-NOT-RUN']))
    return 0 if counts['FAIL'] == 0 and counts['COULD-NOT-RUN'] == 0 else 1


if __name__ == '__main__':
    sys.exit(main())
