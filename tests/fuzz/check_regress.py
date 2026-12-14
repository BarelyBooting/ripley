#!/usr/bin/env python3
"""Replay tests/fuzz/regress/*.rip through a built fuzz driver and compare its TX lines.

Usage: python tests/fuzz/check_regress.py <fuzz_driver.exe>
Each fixture NAME.rip has NAME.expect: the exact `TX <n>:<printable>` lines (empty file = no outbound
bytes). Sanitizer-built drivers abort on a memory error, which counts as FAIL. Exit 0 all PASS, 1 any FAIL.
The fixtures were driven in both directions (docs/M6-NATIVE-FUZZ.md): m6-host-* fail on a checkout
patched without the M6 host-marker patch, m6-keep-* pass on both (positive controls: legitimate
protocol replies must still go out).
"""
import glob, os, subprocess, sys
exe = sys.argv[1]
here = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'regress')
bad = 0
for rip in sorted(glob.glob(os.path.join(here, '*.rip'))):
    name = os.path.basename(rip)
    exp = open(rip[:-4] + '.expect', 'rb').read().decode('latin-1').splitlines()
    p = subprocess.run([exe, '--run', '--show-tx', rip], capture_output=True)
    got = [l for l in p.stdout.decode('latin-1').splitlines() if l.startswith('TX ')]
    ok = p.returncode == 0 and got == exp
    print(('PASS ' if ok else 'FAIL ') + name + ('' if ok else '  rc=%d got=%r expected=%r' % (p.returncode, got, exp)))
    bad += not ok

# Work cap (finding F2): a ~1 MB stream of full-screen RIP_PIE_SLICE commands costs ~500 s uncapped.
# With the cap the whole stream must finish inside 30 s (sanitized build) (driver watchdog: exit 3 = hang) and report
# dropped input. Built without the budget (FEED_CORE = a feed_core.c whose ripley_work_charge always returns 1) this FAILs by the watchdog.
import tempfile
D36 = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ'
mn = lambda v: D36[v // 36 % 36] + D36[v % 36]
body = 'I' + mn(320) + mn(200) + mn(0) + mn(360) + 'ZZ'
with tempfile.TemporaryDirectory() as td:
    f = os.path.join(td, 'hostile-pie-1MB.rip')
    open(f, 'wb').write(b'!|*\r\n!|S0101\r\n!|c0F\r\n' + (('!|' + body + '\r\n') * 65000).encode())
    p = subprocess.run([exe, '--run', '--plans', '1', '--timeout-ms', '30000', '--out', td, f], capture_output=True)
    out = p.stdout.decode('latin-1')
    ok = p.returncode == 0 and 'capped_inputs=1 ' in out
    print(('PASS ' if ok else 'FAIL ') + 'work-cap hostile-pie-1MB' + ('' if ok else '  rc=%d out=%r err=%r' % (p.returncode, out[-200:], p.stderr.decode('latin-1')[-200:])))
    bad += not ok
sys.exit(1 if bad else 0)
