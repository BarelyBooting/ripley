"""Argument-width table reconstructed from the TeleGrafix RIPscrip 1.54 specification.

Input: the RIPSCRIP.DOC text of Revision 1.54 (TeleGrafix, 19 July 1993), read from the owner-held
private corpus. It is never copied into the repository. Each command section has a header block
of labelled lines (Function, Level, Command, Arguments, Format, Example) followed by the "Uses ..."
lines; Arguments and Format may wrap onto indented continuation lines inside that block.

Row fields:
  name, level, command byte, fixed widths (MegaNum digits per field, in order), tail kind, example.
  tail kind: none | text (text to end of line, delimited by the line end) | vartext (variable-length
             text, "...text" or "filename...") | varlist (a count-driven repeated group)

Rules, from the 1.54 text:
  - "name:N" is a field of N base-36 MegaNum digits (wire-format section, item 10; command
    reference, ARGUMENTS definition).
  - a field with no width specifier is the text tail and must be last.
  - "c1:2 ... c16:2" is a fixed list of sixteen fields and is expanded.
  - "npoints:2, x1:2, y1:2, ... xn:2, yn:2" is one fixed count field and a repeated group (varlist).
  - "<none>" means no arguments.

Usage: python -I spec_argtypes.py <RIPSCRIP.DOC> [--tsv OUT.tsv]
"""
import hashlib
import re
import sys

BARE_HEAD = re.compile(r'^\s*(RIP_[A-Z_0-9]+)\s*$')
RULE = re.compile(r'^\s*-{3,}\s*$')
SYMBOL_LINE = re.compile(r'^\s*Symbol:\s*(RIP_[A-Z_0-9]+)\s*$')
FIELD = re.compile(r'^\s*(Function|Level|Command|Arguments|Format|Example|Symbol):\s*(.*?)\s*$')
MARK = re.compile(r'\s+>\s*(v[0-9.]+)\s*$')
WIDTH_TOKEN = re.compile(r'^[A-Za-z_0-9]+:\d+$')
NUMBERED = re.compile(r'^([A-Za-z_]+)(\d+):(\d+)$')


def _strip_marker(line):
    m = MARK.search(line)
    return line[:m.start()] if m else line


def parse_sections(text):
    """Return one dict per command section: name plus the header fields (wrapped lines joined)."""
    sections = []
    cur = None
    field = None
    lines = [_strip_marker(l) for l in text.replace('\r', '').split('\n')]
    for i, raw in enumerate(lines):
        sym = SYMBOL_LINE.match(raw)
        # a bare name is a heading only when a rule line follows it; prose can repeat the name alone
        bare = BARE_HEAD.match(raw) if i + 1 < len(lines) and RULE.match(lines[i + 1]) else None
        if sym or bare:
            name = (sym or bare).group(1)
            cur = {'name': name, 'fields': {}, 'done': False, 'line': i + 1}
            sections.append(cur)
            field = None
            continue
        if cur is None or cur['done']:
            continue
        if raw.lstrip().startswith('Uses ') or raw.lstrip().startswith('Uses\t'):
            cur['done'] = True
            continue
        fm = FIELD.match(raw)
        if fm:
            field = fm.group(1)
            cur['fields'][field] = fm.group(2)
            continue
        if field in ('Arguments', 'Format') and raw.strip() and raw.startswith(' ' * 10):
            cur['fields'][field] = cur['fields'][field] + ' ' + raw.strip()
    return sections


def parse_args(argstr):
    """Return (fixed_widths, tail_kind) for an Arguments string."""
    s = argstr.strip()
    if s == '<none>':
        return [], 'none'
    s = re.sub(r'\s+and\s+', ', ', s)
    toks = [t for t in re.split(r'[,\s]+', s) if t]
    widths = []
    i = 0
    while i < len(toks):
        t = toks[i]
        if t == '...':
            prev = NUMBERED.match(toks[i - 1]) if i > 0 else None
            nxt = NUMBERED.match(toks[i + 1]) if i + 1 < len(toks) else None
            if prev and nxt and prev.group(1) == nxt.group(1) and prev.group(3) == nxt.group(3):
                # "c1, c2, ... c16": members c3..c16 complete a fixed list; c16 is consumed here
                lo, hi = int(prev.group(2)), int(nxt.group(2))
                widths.extend([int(prev.group(3))] * (hi - lo))
                i += 2
                continue
            # repeated group: it starts at the field numbered 1 before the ellipsis (x1, y1 ...)
            start = i
            while start - 1 >= 0 and re.match(r'^[A-Za-z_]+1:\d+$', toks[start - 1]):
                start -= 1
            return widths[:start], 'varlist'
        if WIDTH_TOKEN.match(t):
            widths.append(int(t.rsplit(':', 1)[1]))
            i += 1
            continue
        if t.endswith('...') or t.startswith('...'):
            return widths, 'vartext'
        return widths, 'text'
    return widths, 'none'


def _level(s):
    m = re.match(r'\s*(\d+)', s)
    if not m:
        raise ValueError('level is not numeric: %r' % s)
    return int(m.group(1))


def _cmd_byte(label):
    label = label.strip()
    if label == '<escape>':
        return 0x1B
    if len(label) != 1:
        raise ValueError('command label is not one byte: %r' % label)
    return ord(label)


def rows_from_spec(text):
    rows = []
    for sec in parse_sections(text):
        f = sec['fields']
        for key in ('Command', 'Arguments'):
            if key not in f:
                raise ValueError('section %s has no %s field' % (sec['name'], key))
        widths, tail = parse_args(f['Arguments'])
        rows.append({
            'name': sec['name'],
            'line': sec['line'],
            'level': _level(f.get('Level', '0')),
            'cmd': _cmd_byte(f['Command']),
            'args': f['Arguments'],
            'widths': widths,
            'tail': tail,
            'format': f.get('Format', ''),
            'example': f.get('Example', ''),
        })
    return rows


def example_args(row):
    """Argument bytes of the spec example: strip "!|", the level digits, then the command byte."""
    ex = row['example'].strip()
    if not ex.startswith('!|'):
        return None
    body = ex[2:]
    if row['level']:
        body = body[len(str(row['level'])):]
    if body.startswith('<escape>'):
        return body[len('<escape>'):]
    return body[1:]


def main(argv):
    raw = open(argv[1], 'rb').read()
    sha = hashlib.sha256(raw).hexdigest()
    rows = rows_from_spec(raw.decode('latin-1'))
    lines = ['name\tlevel\tcmd\tfixed_widths\tnum_fields\ttail\targs_text\texample']
    for r in rows:
        lines.append('\t'.join([
            r['name'], str(r['level']), '%02X' % r['cmd'],
            ','.join(str(w) for w in r['widths']), str(len(r['widths'])),
            r['tail'], r['args'], r['example'],
        ]))
    text = '\n'.join(lines) + '\n'
    if '--tsv' in argv:
        open(argv[argv.index('--tsv') + 1], 'w', encoding='utf-8', newline='\n').write(text)
    sys.stdout.write(text)
    sys.stderr.write('spec sha256 %s\nrows %d\n' % (sha, len(rows)))


if __name__ == '__main__':
    main(sys.argv)
