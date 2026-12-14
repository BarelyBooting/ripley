"""Harness versus production check for the coordinate-size path, 2026-11-30.

Builds two programs from the same feed_core.c and coord_size.c and the same pinned RIPlib sources:
  - the host harness (tests/native-host/rip_harness.c), default golden mode, one feed per file;
  - the production bridge (app/src/main/cpp/bridge.c, included unchanged), driven through its JNI
    functions with a fake JNIEnv, one reset and one feed per file.
Both print the framebuffer and palette digest and the unsupported flag. The streams are the
synthetic fixtures of run_checks.py and the corpus samples (private, read-only). A stream agrees
when both digests and both flags are equal.

Outcomes: PASS, FAIL, or COULD-NOT-RUN (no RIPlib at the pin, no JDK headers, no corpus). A
COULD-NOT-RUN is never counted as a pass.

Usage: python -I tests/coord-size/check_bridge.py
"""
import os
import re
import shutil
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, '..', '..'))
sys.path.insert(0, HERE)
import run_checks as rc  # noqa: E402  (fixtures and the oracle live there)

CPP = os.path.join(ROOT, 'app', 'src', 'main', 'cpp')
RIPLIB = os.environ.get('RIPLIB_DIR', 'work-riplib/riplib-v2.0.1')
JDK = os.environ.get('JDK_INCLUDE', 'C:/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot/include')
PIN = 'cc1186c9b012e56566a1f1b8d3ff788a85821ee8'
CORPUS = rc.CORPUS
SCRATCH = rc.SCRATCH
GCC = os.environ.get('CS_CC', 'gcc')
RIPLIB_POSIX = os.environ.get('RIPLIB_POSIX', 'work-riplib/riplib-v2.0.1')


def record(name, status, detail=''):
    print('%-44s %-17s %s' % (name, status, detail))
    return status


def riplib_sources():
    base = [
        'drawing.c', 'bgi_font.c', 'ripscrip.c', 'ripscrip2.c', 'rip_icons.c', 'rip_icn.c',
        'rip_preproc.c', 'rip_variables.c', 'rip_clipboard.c', 'riplib_version.c',
    ]
    return [os.path.join(RIPLIB, 'src', b) for b in base]


def icon_sources():
    # build_harness.sh adds these when present; the bridge link needs rip_icon_table/rip_icn_table.
    return [os.path.join(RIPLIB, 'icons', b) for b in ('rip_icons_data.c', 'rip_icns_data.c')
            if os.path.exists(os.path.join(RIPLIB, 'icons', b))]


def base_flags(extra):
    return ['-O1', '-std=c11', '-w', '-I', os.path.join(RIPLIB, 'include'), '-I', os.path.join(RIPLIB, 'src'),
            '-I', os.path.join(RIPLIB, 'fonts'), '-I', os.path.join(RIPLIB, 'icons'), '-I', CPP,
            '-I', os.path.join(CPP, 'standin')] + extra


def compile_harness(out):
    """The host harness, built by the same script the golden check uses (tests/native-host)."""
    env = dict(os.environ, RIPLIB_DIR=RIPLIB_POSIX)
    bash = shutil.which('bash') or 'bash'
    return subprocess.run([bash, os.path.join(ROOT, 'tests', 'native-host', 'build_harness.sh'),
                           out.replace(chr(92), '/')], capture_output=True, text=True, env=env)


def compile_bridge(out):
    """The production path: bridge.c included unchanged by bridge_check.c, linked with feed_core.c,
    coord_size.c and the pinned RIPlib sources. Object-by-object, to keep each cc1 run small."""
    objdir = os.path.join(os.path.dirname(out), 'bridge-obj')
    os.makedirs(objdir, exist_ok=True)
    jni = ['-I', JDK, '-I', os.path.join(JDK, 'win32'), '-I', HERE]
    units = [(os.path.join(HERE, 'bridge_check.c'), jni),
             (os.path.join(CPP, 'feed_core.c'), []),
             (os.path.join(CPP, 'coord_size.c'), [])]
    units += [(u, []) for u in riplib_sources() + icon_sources()]
    objs = []
    for src, extra in units:
        o = os.path.join(objdir, os.path.splitext(os.path.basename(src))[0] + '.o')
        r = subprocess.run([GCC, '-c', src, '-o', o] + base_flags(extra), capture_output=True, text=True)
        if r.returncode != 0:
            return r
        objs.append(o)
    return subprocess.run([GCC] + objs + ['-lm', '-o', out], capture_output=True, text=True)


def main():
    head = subprocess.run(['git', '-C', RIPLIB, 'rev-parse', 'HEAD'], capture_output=True, text=True)
    if head.returncode != 0 or head.stdout.strip() != PIN:
        record('bridge.riplib-at-pin', 'COULD-NOT-RUN', 'RIPlib at %s is not the pin %s' % (RIPLIB, PIN))
        return 3
    if not os.path.exists(os.path.join(JDK, 'jni.h')):
        record('bridge.jni-headers', 'COULD-NOT-RUN', 'no jni.h under %s' % JDK)
        return 3
    os.makedirs(SCRATCH, exist_ok=True)
    harness = os.path.join(SCRATCH, 'rip_harness.exe')
    bridge = os.path.join(SCRATCH, 'bridge_check.exe')
    h = compile_harness(harness)
    if h.returncode != 0 or not os.path.exists(harness):
        record('bridge.build-harness', 'FAIL', (h.stderr or h.stdout)[-300:])
        return 1
    record('bridge.build-harness', 'PASS', 'host harness, feed_core.c + coord_size.c, pinned RIPlib')
    b = compile_bridge(bridge)
    if b.returncode != 0:
        record('bridge.build-production', 'FAIL', (b.stderr or b.stdout)[-400:])
        return 1
    record('bridge.build-production', 'PASS', 'bridge.c (unchanged) via JNI with fake JNIEnv; same feed_core.c and coord_size.c')

    files = []
    fx_dir = os.path.join(SCRATCH, 'bridge-fixtures')
    os.makedirs(fx_dir, exist_ok=True)
    for name, inp, _exp, _cnt in rc.fixtures():
        p = os.path.join(fx_dir, name + '.rip')
        with open(p, 'wb') as fh:
            fh.write(inp)
        files.append(p)
    if os.path.isdir(CORPUS):
        files += [os.path.join(CORPUS, f) for f in sorted(os.listdir(CORPUS))
                  if os.path.isfile(os.path.join(CORPUS, f))]
    else:
        record('bridge.corpus', 'COULD-NOT-RUN', 'corpus missing: %s' % CORPUS)

    hp = subprocess.run([harness] + files, capture_output=True, text=True)
    bp = subprocess.run([bridge] + files, capture_output=True, text=True)
    hrows = {}
    for line in hp.stdout.splitlines():
        t = line.split()
        if len(t) >= 5:
            hrows[os.path.basename(t[0])] = (t[2], t[4])
    brows = {}
    for line in bp.stdout.splitlines():
        m = re.match(r'BRIDGE (\S+) fnv=([0-9a-f]+) unsup=(\d)', line)
        if m:
            brows[m.group(1)] = (m.group(2), m.group(3))
    agree = 0
    disagree = []
    for f in files:
        nm = os.path.basename(f)
        if nm not in hrows or nm not in brows:
            disagree.append('%s missing (harness=%s bridge=%s)' % (nm, nm in hrows, nm in brows))
            continue
        if hrows[nm] == brows[nm]:
            agree += 1
        else:
            disagree.append('%s harness=%s bridge=%s' % (nm, hrows[nm], brows[nm]))
    # The regression: the pre-normaliser feed_core (commit c280e29) on the same |n streams.
    base_src = os.path.join(SCRATCH, 'feed_core_pre_normaliser.c')
    show = subprocess.run(['git', '-C', ROOT, 'show', 'c280e29:app/src/main/cpp/feed_core.c'],
                          capture_output=True, text=True)
    if show.returncode != 0:
        record('bridge.regression-baseline', 'COULD-NOT-RUN', 'git show c280e29 failed')
    else:
        with open(base_src, 'w', encoding='utf-8', newline='\n') as fh:
            fh.write(show.stdout)
        env = dict(os.environ, RIPLIB_DIR=RIPLIB_POSIX, FEED_CORE=base_src.replace(chr(92), '/'))
        bash = shutil.which('bash') or 'bash'
        base_harness = os.path.join(SCRATCH, 'rip_harness_pre.exe')
        bh = subprocess.run([bash, os.path.join(ROOT, 'tests', 'native-host', 'build_harness.sh'),
                             base_harness.replace(chr(92), '/')], capture_output=True, text=True, env=env)
        if bh.returncode != 0 or not os.path.exists(base_harness):
            record('bridge.regression-baseline', 'COULD-NOT-RUN', 'pre-normaliser harness did not build')
        else:
            n_files = [f for f in files if os.path.basename(f).startswith('n3.') or os.path.basename(f).startswith('n.')]
            bp2 = subprocess.run([base_harness] + n_files, capture_output=True, text=True)
            hp2 = subprocess.run([harness] + n_files, capture_output=True, text=True)
            base_unsup = {}
            new_unsup = {}
            for line in bp2.stdout.splitlines():
                t = line.split()
                if len(t) >= 5:
                    base_unsup[os.path.basename(t[0])] = t[4]
            for line in hp2.stdout.splitlines():
                t = line.split()
                if len(t) >= 5:
                    new_unsup[os.path.basename(t[0])] = t[4]
            names = sorted(base_unsup)
            rejected_before = sum(1 for n in names if base_unsup[n] == '1')
            rejected_after = sum(1 for n in names if new_unsup.get(n) == '1')
            status_reg = 'PASS' if rejected_before > 0 and rejected_after == 0 else 'FAIL'
            record('bridge.regression-before-after', status_reg,
                   'streams with |n other than 2: %d; session rejected (coord_size_unsupported) before=%d after=%d (baseline feed_core c280e29)' % (
                       len(names), rejected_before, rejected_after))

    status = 'PASS' if not disagree and agree else 'FAIL'
    record('bridge.harness-vs-production', status,
           'streams=%d agree=%d disagree=%d %s' % (len(files), agree, len(disagree), '; '.join(disagree[:3])))
    return 0 if status == 'PASS' else 1


if __name__ == '__main__':
    sys.exit(main())
