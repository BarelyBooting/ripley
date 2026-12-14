"""Split-invariance tests for the RIPscrip 1.54 command rows, through the patched RIPlib build.

For each row of the 1.54 argument table, streams are built: valid (the spec example when its
argument bytes agree with the table, otherwise a stream built from the table widths), truncated
(last byte removed), and wrong argument count (one extra digit pair). Each stream is also placed so
that the command crosses a chunk boundary: 4096 bytes (RIPlib text/line buffer size used by the
harness tests) and 8192 bytes (FEED_CHUNK in app/src/main/cpp/feed_core.h).

The host harness (tests/native-host/rip_harness.c, built against the patched RIPlib checkout) feeds
each stream whole, byte by byte, in fixed:1 slices, and cut at every byte offset. Every plan must give
the same framebuffer, palette, text, state, mouse and pixel results as the whole feed. Invariance
says nothing about whether a result is right; it checks that fragment and chunk boundaries do not
change the outcome.

Planted defects (tests/argtypes/planted/): the same suite must FAIL when the feed loop drops a byte
per feed call, and when it drops a byte at the internal FEED_CHUNK boundary. A suite that still
passes on either defect is reported as a FAIL of the test itself.

Results: PASS, FAIL, or COULD-NOT-RUN (spec, patched checkout, shell or compiler missing).

Usage: python -I tests/argtypes/check_splits.py
Environment: RIP154_SPEC (RIPSCRIP.DOC 1.54), RIPLIB_PATCHED (patched checkout), RIP_BASH (Git Bash),
             ARGTYPES_SCRATCH (scratch directory; removed when the run ends unless it is set).
"""
import os
import re
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, '..', '..'))
sys.path.insert(0, os.path.join(ROOT, 'tools', 'riplib-standin'))
import spec_argtypes as spec  # noqa: E402

SPEC = os.environ.get('RIP154_SPEC', 'corpus-private/bbsdocumentary/x-ripsc154/RIPSCRIP.DOC')
PATCHED = os.environ.get('RIPLIB_PATCHED',
                         'app/.cxx/Debug/HASH/arm64-v8a/_deps/riplib-src')
PINNED_SRC = os.environ.get('RIPLIB_PINNED_SRC', 'work-riplib/riplib-pinned/src/ripscrip.c')
SHELL = os.environ.get('RIP_BASH', r'C:\Program Files\Git\usr\bin\bash.exe')
BOUNDARIES = (4096, 8192)
LINE_RE = re.compile(r'^(\S+) (\S+) (\d+) (.*)$')
results = []


def record(name, status, detail=''):
    results.append((name, status))
    print('%-40s %-16s %s' % (name, status, detail))


def to_posix(path):
    """Git Bash spelling of a Windows path: D:/x -> /d/x."""
    p = path.replace('\\', '/')
    if len(p) > 2 and p[1] == ':':
        p = '/' + p[0].lower() + p[2:]
    return p


def build_harness(out, feed_core=None, extra_cflags=None):
    env = dict(os.environ, RIPLIB_DIR=to_posix(PATCHED))
    if feed_core:
        env['FEED_CORE'] = to_posix(feed_core)
    if extra_cflags:
        env['EXTRA_CFLAGS'] = extra_cflags
    script = to_posix(os.path.join(ROOT, 'tests', 'native-host', 'build_harness.sh'))
    p = subprocess.run([SHELL, script, to_posix(out)], env=env, capture_output=True, text=True)
    if p.returncode == 3:
        return None, (p.stdout + p.stderr).strip()
    if p.returncode != 0:
        return None, 'build failed: ' + (p.stdout + p.stderr).strip()[-300:]
    return out, ''


def valid_streams(rows):
    """(label, kind, bytes) for each row: valid, truncated, wrong-count."""
    out = []
    for r in rows:
        head = b'!|' + (str(r['level']) if r['level'] else '').encode() + bytes([r['cmd']])
        ex = spec.example_args(r)
        fixed = sum(r['widths'])
        if ex is not None and (len(ex) == fixed if r['tail'] == 'none' else len(ex) >= fixed):
            body, how = ex.encode('latin-1'), 'spec-example'
        else:
            body = b''.join(b'1' * w for w in r['widths'])
            if r['tail'] in ('text', 'vartext'):
                body += b'text'
            how = 'constructed'
        if r['tail'] == 'varlist':
            body += b'0102' * 2
        out.append((r['name'], 'valid', how, head + body + b'\n'))
        if r['widths']:
            out.append((r['name'], 'truncated', how, head + body[:-1] + b'\n'))
            out.append((r['name'], 'wrong-count', how, head + body + b'00\n'))
    return out


def run(exe, files, plans):
    p = subprocess.run([exe, '--plans', plans] + files, capture_output=True, text=True)
    return p.returncode, p.stdout, p.stderr


def parse(stdout):
    by = {}
    for line in stdout.splitlines():
        m = LINE_RE.match(line)
        if m:
            by.setdefault(m.group(1), []).append((m.group(2), m.group(3), m.group(4)))
    return by


def compare(entries):
    """None when every plan agrees with the whole feed; otherwise a message."""
    ref = next(((n, r) for p, n, r in entries if p == 'whole'), None)
    if ref is None:
        return 'no whole-feed result'
    for p, n, r in entries:
        if (n, r) != ref:
            return 'plan %s differs from whole' % p
    return None


def split_plans(length):
    return ';'.join(['whole', 'byte', 'fixed:1'] + ['split:%d' % k for k in range(1, length)])


def run_every_offset(exe, streams, scratch):
    """Returns (pass, fail, first_fail_messages) over streams, each with its full plan list."""
    ok = bad = 0
    msgs = []
    for i, (name, kind, how, data) in enumerate(streams):
        path = os.path.join(scratch, 'e%05d.rip' % i)
        open(path, 'wb').write(data)
        rc, out, err = run(exe, [path], split_plans(len(data)))
        if rc not in (0, 1):
            bad += 1
            msgs.append('%s %s: harness rc %d' % (name, kind, rc))
            continue
        msg = compare(parse(out).get(os.path.basename(path), []))
        if msg:
            bad += 1
            msgs.append('%s %s: %s' % (name, kind, msg))
        else:
            ok += 1
    return ok, bad, msgs


def boundary_streams(rows, boundary, keep_j=20):
    """Command starts at boundary - j (j in 1..keep_j), so it crosses the boundary."""
    out = []
    for r in rows:
        head = b'!|' + (str(r['level']) if r['level'] else '').encode() + bytes([r['cmd']])
        ex = spec.example_args(r)
        body = ex.encode('latin-1') if ex is not None and len(ex) >= sum(r['widths']) else b'1' * sum(r['widths'])
        cmd = head + body + b'\n'
        for j in range(1, min(len(cmd), keep_j)):
            out.append((r['name'], j, b'x' * (boundary - j - 1) + b'\n' + cmd))
    return out


def run_boundary(exe, cases, boundary, scratch):
    ok = bad = 0
    first = []
    paths = []
    for i, (name, j, data) in enumerate(cases):
        p = os.path.join(scratch, 'b%d_%05d.rip' % (boundary, i))
        open(p, 'wb').write(data)
        paths.append((p, name, j))
    for k in range(0, len(paths), 120):
        chunk = paths[k:k + 120]
        rc, out, err = run(exe, [c[0] for c in chunk], 'whole;split:%d' % boundary)
        by = parse(out)
        for p, name, j in chunk:
            msg = compare(by.get(os.path.basename(p), [])) if rc in (0, 1) else 'rc %d' % rc
            if msg:
                bad += 1
                if len(first) < 3:
                    first.append('%s j=%d: %s' % (name, j, msg))
            else:
                ok += 1
    return ok, bad, first


def run_guard(exe, cases, scratch):
    """Return a list of mismatch messages; an empty list means every case had the expected flag."""
    mism = []
    for i, (name, data, want) in enumerate(cases):
        path = os.path.join(scratch, 'g%03d.rip' % i)
        open(path, 'wb').write(data)
        rc, out, err = run(exe, [path], 'whole')
        m = re.search(r'unsup=(\d)', out)
        if rc not in (0, 1) or not m:
            mism.append('%s: no result (rc %d)' % (name, rc))
        elif int(m.group(1)) != want:
            mism.append('%s: unsup=%s, expected %d' % (name, m.group(1), want))
    return mism


def main(argv):
    if not os.path.exists(SPEC):
        record('argtypes.split.baseline', 'COULD-NOT-RUN', 'spec not found: ' + SPEC)
        return 3
    if not os.path.isdir(PATCHED):
        record('argtypes.split.baseline', 'COULD-NOT-RUN', 'patched checkout not found: ' + PATCHED)
        return 3
    scratch = os.environ.get('ARGTYPES_SCRATCH') or tempfile.mkdtemp(prefix='argtypes-')
    os.makedirs(scratch, exist_ok=True)
    exe, why = build_harness(os.path.join(scratch, 'harness_patched.exe'))
    if exe is None:
        record('argtypes.split.baseline', 'COULD-NOT-RUN', why)
        return 3

    rows = spec.rows_from_spec(open(SPEC, 'rb').read().decode('latin-1'))
    streams = valid_streams(rows)
    for kind in ('valid', 'truncated', 'wrong-count'):
        sel = [s for s in streams if s[1] == kind]
        ok, bad, msgs = run_every_offset(exe, [(n, k, h, d) for n, k, h, d in sel], scratch)
        record('argtypes.split.every-offset.' + kind, 'PASS' if bad == 0 and ok else 'FAIL',
               'streams pass=%d fail=%d' % (ok, bad) + ('; first: ' + msgs[0] if msgs else ''))

    # unknown identifiers: every identifier the pinned table has and 1.54 does not, fed with six zero
    # digits. No output is expected (unsupported); the requirement is fragment invariance.
    if not os.path.exists(PINNED_SRC):
        record('argtypes.split.unknown-identifiers', 'COULD-NOT-RUN', 'pinned source not found: ' + PINNED_SRC)
    else:
        import compare_argtypes as cmp
        spec_keys = {(r['cmd'], r['level']) for r in rows}
        unk = []
        for p in cmp.pinned_rows(PINNED_SRC):
            if (p['letter'], p['level']) in spec_keys:
                continue
            lvl = str(p['level']) if p['level'] else ''
            unk.append(('%s/%d' % (chr(p['letter']), p['level']), 'unknown', 'pinned-only',
                        b'!|' + lvl.encode() + bytes([p['letter']]) + b'000000\n'))
        ok, bad, msgs = run_every_offset(exe, unk, scratch)
        record('argtypes.split.unknown-identifiers', 'PASS' if bad == 0 and ok else 'FAIL',
               'identifiers pass=%d fail=%d' % (ok, bad) + ('; first: ' + msgs[0] if msgs else ''))

    for b in BOUNDARIES:
        ok, bad, first = run_boundary(exe, boundary_streams(rows, b), b, scratch)
        record('argtypes.split.boundary-%d' % b, 'PASS' if bad == 0 and ok else 'FAIL',
               'pass=%d fail=%d (command crosses byte %d)' % (ok, bad, b) + ('; first: ' + first[0] if first else ''))

    # planted defects: each must be detected by the same suite
    for name, src in (('per-call', 'feed_core_drop_per_call.c'), ('internal', 'feed_core_drop_internal.c')):
        pexe, why = build_harness(os.path.join(scratch, 'harness_planted_%s.exe' % name),
                                  os.path.join(HERE, 'planted', src))
        if pexe is None:
            record('argtypes.split.planted-%s' % name, 'COULD-NOT-RUN', why)
            continue
        det = []
        ok, bad, _ = run_every_offset(pexe, streams[:60], scratch)
        det.append('every-offset bad=%d' % bad)
        for b in BOUNDARIES:
            ok2, bad2, _ = run_boundary(pexe, boundary_streams(rows, b)[:60], b, scratch)
            det.append('boundary-%d bad=%d' % (b, bad2))
        detected = bad > 0 or any('bad=0' not in d for d in det[1:])
        record('argtypes.split.planted-%s' % name, 'PASS' if detected else 'FAIL',
               'defect detected' if detected else 'defect NOT detected (test is blind)', )
        print('    ' + '; '.join(det))

    # guard: a |n stream with coordinate size other than 2 must keep the unsupported flag set, which the
    # app turns into "Unsupported RIP coordinate mode" (SessionViewModel). A header with a literal row
    # would clear it (see docs/ARGTYPES-RECONSTRUCTION.md section 5); the planted header must show that.
    guard_cases = [
        ('n3 then L', b'!|n30000\n!|L00010A0E\n', 1),
        ('n5 then c', b'!|n50000\n!|c01\n', 1),
        ('n2 then L (control)', b'!|n20000\n!|L00010A0E\n', 0),
    ]
    gs = run_guard(exe, guard_cases, scratch)
    record('argtypes.guard.coord-size', 'PASS' if gs == [] else 'FAIL',
           'unsupported flag as expected for %d cases' % len(guard_cases) if gs == [] else '; '.join(gs))
    naive_dir = os.path.join(scratch, 'naive_standin')
    os.makedirs(naive_dir, exist_ok=True)
    shipped = open(os.path.join(ROOT, 'app', 'src', 'main', 'cpp', 'standin', 'ripley_derived_tables.h'),
                   encoding='utf-8').read()
    naive = shipped.replace('static const rip_argtypes_t rip_argtypes[1] = { {0} };',
                            "static const rip_argtypes_t rip_argtypes[] = {\n"
                            "    { 'L', 0,  4, {2,2,2,2,0,0,0,0,0,0,0,0,0,0,0,0} },\n};", 1)
    naive = naive.replace('#define RIP_ARGTYPES_COUNT 0', '#define RIP_ARGTYPES_COUNT 1', 1)
    assert naive != shipped, 'planted header substitution did not apply'
    open(os.path.join(naive_dir, 'ripley_derived_tables.h'), 'w', encoding='utf-8', newline='\n').write(naive)
    nexe, why = build_harness(os.path.join(scratch, 'harness_naive_table.exe'),
                              extra_cflags='-I ' + to_posix(naive_dir))
    if nexe is None:
        record('argtypes.guard.planted-literal-row', 'COULD-NOT-RUN', why)
    else:
        gp = run_guard(nexe, guard_cases, scratch)
        record('argtypes.guard.planted-literal-row', 'PASS' if gp else 'FAIL',
               'literal row clears the guard: ' + ('detected' if gp else 'NOT detected'))

    if not os.environ.get('ARGTYPES_SCRATCH'):
        for f in os.listdir(scratch):
            try:
                os.remove(os.path.join(scratch, f))
            except OSError:
                pass
        try:
            os.rmdir(scratch)
        except OSError:
            pass
    bad_any = any(s == 'FAIL' for _, s in results)
    return 1 if bad_any else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
