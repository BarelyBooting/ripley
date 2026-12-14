"""Table tests for the RIPscrip 1.54 argument widths and the header that RIPlib's normaliser reads.

Two layers are tested:
  reconstruction   the literal widths parsed from RIPSCRIP.DOC 1.54 (tools/riplib-standin/spec_argtypes.py)
  header           app/src/main/cpp/standin/ripley_derived_tables.h, read by RIPlib's normaliser

Tests (each reports PASS, FAIL or COULD-NOT-RUN; COULD-NOT-RUN is never counted as a pass):
  T1 header-negotiated-only  the header holds exactly the rows with a negotiated (0xFF/0xFE) field,
                             which for 1.52-1.54 is none. A literal row would make the normaliser clear
                             coord_size_unsupported (see split tests, guard test).
  T2 example-consistent      each spec example's argument bytes equal the widths (fixed rows)
  T3 truncation-rejected     dropping the last argument byte of a fixed row fails the length gate
  T4 count-rejected          a row with one field too few or too many fails the length gate
  T5 unknown-unsupported     no header row for an identifier that the pinned table has but 1.54 does not

Planted failures run on temporary copies and must be detected:
  P1 a literal row for 'w' is added to the header          -> T1 FAIL
  P2 an unknown identifier ('"', level 0) is added to header -> T5 FAIL
  P3 a reconstruction width is changed (w, first field 2 -> 3) -> T2 FAIL

Usage: python -I tests/argtypes/check_table.py
Environment: RIP154_SPEC, RIPLEY_STANDIN_HEADER, RIPLIB_PINNED_SRC.
"""
import os
import re
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, '..', '..'))
sys.path.insert(0, os.path.join(ROOT, 'tools', 'riplib-standin'))
import spec_argtypes as spec  # noqa: E402
import compare_argtypes as cmp  # noqa: E402

SPEC = os.environ.get('RIP154_SPEC', 'corpus-private/bbsdocumentary/x-ripsc154/RIPSCRIP.DOC')
HEADER = os.environ.get('RIPLEY_STANDIN_HEADER',
                        os.path.join(ROOT, 'app', 'src', 'main', 'cpp', 'standin', 'ripley_derived_tables.h'))
PINNED = os.environ.get('RIPLIB_PINNED_SRC', 'work-riplib/riplib-pinned/src/ripscrip.c')
ROW = re.compile(r"\{ ('(?:\\.|[^'])'|0x[0-9A-Fa-f]{2}), (\d+), +(\d+), \{([^}]*)\} \}")
results = []


def record(name, status, detail=''):
    results.append((name, status))
    print('%-34s %-16s %s' % (name, status, detail))


def header_rows(text):
    rows = []
    for ch, lvl, n, cells in ROW.findall(text):
        code = ord(ch[1:-1].replace("\\'", "'").replace('\\\\', '\\')) if ch.startswith("'") else int(ch, 16)
        widths = [int(x) for x in cells.split(',')][:int(n)]
        rows.append({'cmd': code, 'level': int(lvl), 'widths': widths})
    return rows


def header_count(text):
    m = re.search(r'#define RIP_ARGTYPES_COUNT (\d+)', text)
    return int(m.group(1)) if m else None


def spec_rows():
    return spec.rows_from_spec(open(SPEC, 'rb').read().decode('latin-1'))


def has_negotiated(row):
    return any(w in (0xFF, 0xFE) for w in row['widths'])


def t1(text):
    rows = header_rows(text)
    count = header_count(text)
    if count is None:
        return 'FAIL', 'RIP_ARGTYPES_COUNT not defined'
    if rows or count != 0:
        return 'FAIL', 'header carries %d rows, count macro %s; expected none' % (len(rows), count)
    return 'PASS', 'header rows 0, count 0 (no negotiated-width command in RIPscrip 1.52-1.54)'


# Spec examples that disagree with their own Arguments line, checked by hand in 1.52, 1.53 and 1.54.
# They are reported as could-not-run for those rows, never as a pass. Any other mismatch is a FAIL.
KNOWN_SPEC_DEFECTS = {
    'RIP_COLOR': 'example "!|cA" has one digit; Arguments say color:2',
    'RIP_OVAL': 'example "1E1A18003G150Z" has no "!|" and 14 digits; Arguments total 12',
    'RIP_BEGIN_TEXT': 'example "!|1T00110011" has 8 digits; Arguments total 10 (res:2 missing)',
}


def t2(srows):
    ok, defective, bad = 0, [], []
    for r in srows:
        ex = spec.example_args(r)
        if ex is None or (r['tail'] == 'none' and len(ex) != sum(r['widths'])):
            if r['name'] in KNOWN_SPEC_DEFECTS:
                defective.append(r['name'])
            else:
                bad.append(r['name'])
            continue
        ok += 1
    if bad:
        return 'FAIL', '%d rows mismatch their example: %s' % (len(bad), ', '.join(bad)), defective
    return 'PASS', '%d consistent' % ok, defective


def t3_t4(srows):
    trunc_ok = trunc_n = cnt_ok = cnt_n = 0
    for r in srows:
        if r['tail'] != 'none' or not r['widths']:
            continue
        ex = spec.example_args(r)
        if ex is None or len(ex) != sum(r['widths']):
            continue
        trunc_n += 1
        if len(ex[:-1]) != sum(r['widths']):
            trunc_ok += 1
        if len(r['widths']) >= 2:
            cnt_n += 1
            if len(ex) != sum(r['widths'][:-1]) and len(ex) != sum(r['widths'] + [1]):
                cnt_ok += 1
    return (('PASS' if trunc_n and trunc_ok == trunc_n else 'FAIL'),
            '%d of %d truncated fixed examples rejected' % (trunc_ok, trunc_n)), \
           (('PASS' if cnt_n and cnt_ok == cnt_n else 'FAIL'),
            '%d of %d wrong-count checks rejected' % (cnt_ok, cnt_n))


def t5(text):
    have = {(r['cmd'], r['level']) for r in header_rows(text)}
    pinned = cmp.pinned_rows(PINNED)
    pinned_only = {(p['letter'], p['level']) for p in pinned} - {(r['cmd'], r['level']) for r in spec_rows()}
    leaked = sorted(k for k in have if k in pinned_only)
    if leaked:
        return 'FAIL', 'header holds %d identifiers that 1.54 does not define: %s' % (len(leaked), leaked[:3])
    return 'PASS', '%d pinned-only identifiers, none in the header' % len(pinned_only)


def main(argv):
    if not os.path.exists(SPEC):
        for n in ('argtypes.header-negotiated-only', 'argtypes.example-consistent', 'argtypes.truncation-rejected',
                  'argtypes.count-rejected', 'argtypes.unknown-unsupported'):
            record(n, 'COULD-NOT-RUN', 'spec not found: ' + SPEC)
        return 3
    text = open(HEADER, encoding='utf-8').read()
    srows = spec_rows()
    st, d = t1(text)
    record('argtypes.header-negotiated-only', st, d)
    st, d, defective = t2(srows)
    record('argtypes.example-consistent', st, d)
    if defective:
        record('argtypes.example-consistent.spec-defect', 'COULD-NOT-RUN',
               '%d spec examples do not match their Arguments line, so they cannot check the row: %s'
               % (len(defective), ', '.join(defective)))
    (s3, d3), (s4, d4) = t3_t4(srows)
    record('argtypes.truncation-rejected', s3, d3)
    record('argtypes.count-rejected', s4, d4)
    if not os.path.exists(PINNED):
        record('argtypes.unknown-unsupported', 'COULD-NOT-RUN', 'pinned source not found: ' + PINNED)
    else:
        st, d = t5(text)
        record('argtypes.unknown-unsupported', st, d)

    # planted failures on temporary copies
    tmp = tempfile.mkdtemp(prefix='argtypes-table-')
    p1 = text.replace('static const rip_argtypes_t rip_argtypes[1] = { {0} };  /* placeholder; count is 0 */\n'
                      '#define RIP_ARGTYPES_COUNT 0',
                      "static const rip_argtypes_t rip_argtypes[] = {\n"
                      "    { 'w', 0,  6, {2,2,2,2,1,1,0,0,0,0,0,0,0,0,0,0} },\n};\n"
                      "#define RIP_ARGTYPES_COUNT 1", 1)
    p2 = text.replace('static const rip_argtypes_t rip_argtypes[1] = { {0} };',
                      "static const rip_argtypes_t rip_argtypes[] = {\n"
                      "    { '\"', 0,  1, {2,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0} },\n};", 1)
    p2 = p2.replace('#define RIP_ARGTYPES_COUNT 0', '#define RIP_ARGTYPES_COUNT 1', 1)
    assert p1 != text and p2 != text, 'planted header substitution did not apply'
    for tag, body in (('P1', p1), ('P2', p2)):
        path = os.path.join(tmp, tag + '.h')
        open(path, 'w', encoding='utf-8', newline='\n').write(body)
        if tag == 'P1':
            st, d = t1(body)
            record('argtypes.planted-P1', 'PASS' if st == 'FAIL' else 'FAIL',
                   'T1=%s (%s)' % (st, d))
        else:
            st, d = t5(body)
            record('argtypes.planted-P2', 'PASS' if st == 'FAIL' else 'FAIL', 'T5=%s (%s)' % (st, d))
    # P3: a wrong width in the reconstruction (in memory) must fail the example test
    bad = [dict(r) for r in srows]
    for r in bad:
        if r['cmd'] == ord('w') and r['level'] == 0:
            r['widths'] = [3] + r['widths'][1:]
    st, d, _ = t2(bad)
    record('argtypes.planted-P3', 'PASS' if st == 'FAIL' else 'FAIL', 'T2=%s (%s)' % (st, d))
    for f in os.listdir(tmp):
        os.remove(os.path.join(tmp, f))
    os.rmdir(tmp)
    return 1 if any(s == 'FAIL' for _, s in results) else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
