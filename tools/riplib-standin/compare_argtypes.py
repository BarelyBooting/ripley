"""Compare the spec-derived argument table with the pinned RIPlib rip_argtypes table.

Reads the pinned table only to report differences. No pinned value is copied into the output
table. Pinned tokens 0xFF (coordinate, negotiated) and 0xFE (colour, negotiated) are compared at
their default width of 2 digits, since the spec-derived table is literal-only.

Usage: python -I compare_argtypes.py <RIPSCRIP.DOC 1.54> <pinned ripscrip.c> [--tsv OUT.tsv]
"""
import os
import re
import sys
from collections import Counter

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import spec_argtypes as spec  # noqa: E402

PIN_ROW = re.compile(r"\{\s*'((?:\\.|[^'\\]))'\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*\{([^}]*)\}\s*\}")
ESC = {"\\'": "'", "\\\\": "\\"}


def pinned_rows(path):
    text = open(path, encoding='utf-8', errors='replace').read()
    start = text.index('rip_argtypes[] = {') if 'rip_argtypes[] = {' in text else text.index('rip_argtypes[]')
    body = text[start:text.index('};', start)]
    rows = []
    for m in PIN_ROW.finditer(body):
        letter = ESC.get(m.group(1), m.group(1))
        lvl, n = int(m.group(2)), int(m.group(3))
        types = [int(x.strip(), 16) if x.strip().startswith('0x') else int(x.strip())
                 for x in m.group(4).split(',') if x.strip()]
        widths = []
        for t in types[:n]:
            widths.append(2 if t in (0xFF, 0xFE) else t)
        raw = ['0xFF' if t == 0xFF else '0xFE' if t == 0xFE else str(t) for t in types[:n]]
        rows.append({'letter': ord(letter), 'level': lvl, 'n': n, 'widths': widths, 'raw': raw,
                     'negotiated': any(t in (0xFF, 0xFE) for t in types[:n])})
    return rows


def classify(spec_rows, pinned):
    s = {(r['cmd'], r['level']): r for r in spec_rows}
    p = {(r['letter'], r['level']): r for r in pinned}
    out = []
    for key in sorted(set(s) | set(p), key=lambda k: (k[1], k[0])):
        sr, pr = s.get(key), p.get(key)
        ch = chr(key[0]) if key[0] != 0x1B else '<escape>'
        if sr and pr:
            if sr['widths'] == pr['widths']:
                cls = 'identical'
            else:
                cls = 'differs'
        elif sr:
            cls = 'spec-only'
        else:
            cls = 'pinned-only'
        out.append((ch, key[1], cls,
                    ','.join(map(str, sr['widths'])) if sr else '-',
                    ','.join(map(str, pr['widths'])) if pr else '-',
                    ('neg' if pr and pr['negotiated'] else ''),
                    (sr['name'] if sr else '')))
    return out


def main(argv):
    spec_rows = spec.rows_from_spec(open(argv[1], 'rb').read().decode('latin-1'))
    pin = pinned_rows(argv[2])
    rows = classify(spec_rows, pin)
    lines = ['cmd\tlevel\tclass\tspec_widths\tpinned_widths\tpinned_negotiated\tspec_name']
    for r in rows:
        lines.append('\t'.join(str(x) for x in r))
    text = '\n'.join(lines) + '\n'
    if '--tsv' in argv:
        open(argv[argv.index('--tsv') + 1], 'w', encoding='utf-8', newline='\n').write(text)
    sys.stdout.write(text)
    c = Counter(r[2] for r in rows)
    sys.stdout.write('pinned rows %d, spec rows %d\n' % (len(pin), len(spec_rows)))
    sys.stdout.write('classes %s\n' % dict(sorted(c.items())))


if __name__ == '__main__':
    main(sys.argv)
