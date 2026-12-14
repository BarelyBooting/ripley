"""Markdown tables for docs/ARGTYPES-RECONSTRUCTION.md, generated from the spec texts and the pinned source.

Nothing here is typed by hand: every table is printed from the parsers. Run with the three
RIPscrip texts (1.52, 1.53, 1.54) and the pinned ripscrip.c.

Usage: python -I tools/riplib-standin/report_argtypes.py <1.54> <1.53> <1.52> <pinned ripscrip.c>
"""
import os
import sys
from collections import Counter

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import spec_argtypes as spec  # noqa: E402
import compare_argtypes as cmp  # noqa: E402


def key(r):
    return (r['cmd'], r['level'])


def tokstr(widths):
    return ','.join(str(w) for w in widths) if widths else '(none)'


def main(argv):
    p154, p153, p152, pinned_path = argv[1:5]
    r154 = spec.rows_from_spec(open(p154, 'rb').read().decode('latin-1'))
    r153 = spec.rows_from_spec(open(p153, 'rb').read().decode('latin-1'))
    r152 = spec.rows_from_spec(open(p152, 'rb').read().decode('latin-1'))
    pin = cmp.pinned_rows(pinned_path)
    v154 = {key(r): r for r in r154}
    v153 = {key(r): r for r in r153}
    v152 = {key(r): r for r in r152}
    pmap = {(p['letter'], p['level']): p for p in pin}
    out = []

    # A. counts by version and level (the command next to each count is printed with it)
    out.append('### A. Counts by version and level\n')
    out.append('| Version | Source (RIPSCRIP.DOC) | Sections | Level 0 | Level 1 | Level 9 |')
    out.append('|---|---|---|---|---|---|')
    for label, rows, src in (('1.52', r152, 'x-ripspecs'), ('1.53', r153, 'x-ripspec'), ('1.54', r154, 'x-ripsc154')):
        c = Counter(r['level'] for r in rows)
        out.append('| %s | %s | %d | %d | %d | %d |' % (label, src, len(rows), c[0], c[1], c[9]))
    out.append('')
    only154 = sorted(set(v154) - set(v153) - set(v152))
    out.append('Sections present only in 1.54: %s (command: %s)' % (
        ', '.join('%s/%d' % (chr(k[0]) if k[0] != 0x1B else '<escape>', k[1]) for k in only154) or 'none',
        ', '.join(v154[k]['name'] for k in only154) or 'none'))
    diff = []
    for k in sorted(set(v154) & set(v153)):
        if v154[k]['widths'] != v153[k]['widths'] or v154[k]['tail'] != v153[k]['tail']:
            diff.append(k)
    out.append('Shared 1.53/1.54 sections whose widths differ: %s' % (
        ', '.join('%s/%d' % (chr(k[0]), k[1]) for k in diff) or 'none'))
    d52 = [k for k in sorted(set(v152) & set(v153)) if v152[k]['widths'] != v153[k]['widths'] or
           v152[k]['tail'] != v153[k]['tail']]
    out.append('Shared 1.52/1.53 sections whose widths differ: %s' % (
        ', '.join('%s/%d' % (chr(k[0]) if k[0] != 0x1B else '<esc>', k[1]) for k in d52) or 'none'))
    for k in d52:
        out.append('  - %s/%d: 1.52 %s (level %d), 1.53 %s (level %d)' % (
            chr(k[0]) if k[0] != 0x1B else '<escape>', k[1], tokstr(v152[k]['widths']), v152[k]['level'],
            tokstr(v153[k]['widths']), v153[k]['level']))
    out.append('')

    # B. per-command table for 1.54 with version and pinned comparison
    out.append('### B. Per-command table (RIPscrip 1.54 sections, in document order)\n')
    out.append('| # | Command | Level | Section (1.54 line) | Fixed widths | Fields | Tail | 1.53 | 1.52 | Pinned table |')
    out.append('|---|---|---|---|---|---|---|---|---|---|')
    for i, r in enumerate(r154, 1):
        k = key(r)
        ch = chr(r['cmd']) if r['cmd'] != 0x1B else '<escape>'
        s53 = 'same' if (k in v153 and v153[k]['widths'] == r['widths']) else ('absent' if k not in v153 else 'differs')
        s52 = 'same' if (k in v152 and v152[k]['widths'] == r['widths']) else ('absent' if k not in v152 else 'differs')
        p = pmap.get(k)
        pin_s = ('identical' if p and p['widths'] == r['widths'] else ('differs' if p else 'no row (literal-only)'))
        out.append('| %d | `%s` | %d | %s (%d) | %s | %d | %s | %s | %s | %s |' % (
            i, ch, r['level'], r['name'], r['line'], tokstr(r['widths']), len(r['widths']), r['tail'], s53, s52,
            pin_s))
    out.append('')
    neg = sum(1 for r in r154 for w in r['widths'] if w in (0xFF, 0xFE))
    out.append('Negotiated (0xFF/0xFE) fields in the 1.54 rows: %d (command: rows_from_spec over RIPSCRIP.DOC 1.54, '
               'counting widths in (0xFF, 0xFE))' % neg)
    out.append('')

    # C. pinned-only identifiers
    out.append('### C. Pinned-table identifiers with no section in 1.54\n')
    only = [p for p in pin if (p['letter'], p['level']) not in v154]
    out.append('| Command | Level | Pinned widths (negotiated fields at 2) | Spec status |')
    out.append('|---|---|---|---|')
    for p in sorted(only, key=lambda x: (x['level'], x['letter'])):
        ch = chr(p['letter']) if p['letter'] != 0x1B else '<escape>'
        out.append('| `%s` | %d | %s | not in RIPscrip 1.52-1.54 text: unsupported |' % (
            ch, p['level'], tokstr(p['widths'])))
    out.append('')
    lv = Counter(p['level'] for p in only)
    out.append('Count: %d (command: `pinned rows with no 1.54 section`). By level: %s' % (
        len(only), ', '.join('level %d %d' % (k, v) for k, v in sorted(lv.items()))))
    out.append('')

    # D. differences where both tables have the key
    out.append('### D. Differences where both tables define the command\n')
    out.append('| Command | Level | 1.54 widths | Pinned (negotiated at 2) | Pinned raw tokens | Same total |')
    out.append('|---|---|---|---|---|---|')
    for p in pin:
        k = (p['letter'], p['level'])
        if k in v154 and v154[k]['widths'] != p['widths']:
            r = v154[k]
            ch = chr(k[0])
            raw = [t for t in p['raw']]
            out.append('| `%s` | %d | %s | %s | %s | %s |' % (
                ch, k[1], tokstr(r['widths']), tokstr(p['widths']), ' '.join(raw),
                'yes' if sum(r['widths']) == sum(p['widths']) else 'no'))
    out.append('')
    print('\n'.join(out))


if __name__ == '__main__':
    main(sys.argv)
