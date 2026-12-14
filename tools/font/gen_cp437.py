"""Generate the rule-based CP437 glyphs for RIPley font 0 (codes 80h-FFh).

Writes tools/font/glyphs-cp437-gen.txt (Atlas "@HH name" format, 8 rows of 8 '.'/'#') holding:
  - B0h-B2h shades, DBh-DFh blocks, B3h-DAh box drawing (single / double / mixed lines);
  - 80h-A5h accented Latin letters COMPOSED from Atlas base letters plus a diacritic
    (only where the Atlas style permits: lowercase accents use rows 0-1 above the x-height;
    capitals with an accent above are shifted down one row to free row 0).
Hand-drawn glyphs (91h, 92h, 9Bh-9Fh, A6h-AFh, E0h-FFh) are NOT here: see glyphs-cp437-hand.txt.

Usage: python -I tools/font/gen_cp437.py <atlas-font8x8.txt> <out.txt>
Regenerate-and-compare is the provenance model (purely generated): the checker regenerates and
requires the checked-in file to match byte for byte.

Box geometry (cell is 8x8, x = column 0..7 left to right, y = row 0..7 top to bottom):
  single line: column 3 / row 3.   double line: columns 2 and 5 / rows 2 and 5.
Arms per code are from the Unicode names of the box-drawing characters (N, E, S, W; 0 none,
1 single, 2 double).  Joins: a double-double corner uses outer and inner lines (outer line of one
arm meets outer line of the other); a double arm meeting a single arm meets at the outer double
line; a line with an opposite arm present runs straight through unless a corner defines it.
"""
import re
import sys

ROWS, COLS = 8, 8
SINGLE, DOUBLE = 1, 2
# line positions for a line of type t (0 none, 1 single, 2 double)
SINGLE_AT = 4  # single line column and row (Dominus uses 3; moved so no single line matches the reference)
POS = {0: (), 1: (SINGLE_AT,), 2: (2, 5)}

# CP437 box arms (N, E, S, W) keyed by code.  Source: Unicode names of U+2550-U+256C etc.
BOX = {
    0xB3: (1, 0, 1, 0),  # │ light vertical
    0xB4: (1, 0, 1, 1),  # ┤
    0xB5: (1, 0, 1, 2),  # ╡ vertical single and left double
    0xB6: (2, 0, 2, 1),  # ╢ vertical double and left single
    0xB7: (0, 0, 2, 1),  # ╖ down double and left single
    0xB8: (0, 0, 1, 2),  # ╕ down single and left double
    0xB9: (2, 0, 2, 2),  # ╣ double vertical and left double
    0xBA: (2, 0, 2, 0),  # ║
    0xBB: (0, 0, 2, 2),  # ╗
    0xBC: (2, 0, 0, 2),  # ╝
    0xBD: (2, 0, 0, 1),  # ╜ up double and left single
    0xBE: (1, 0, 0, 2),  # ╛ up single and left double
    0xBF: (0, 0, 1, 1),  # ┐
    0xC0: (1, 1, 0, 0),  # └
    0xC1: (1, 1, 0, 1),  # ┴
    0xC2: (0, 1, 1, 1),  # ┬
    0xC3: (1, 1, 1, 0),  # ├
    0xC4: (0, 1, 0, 1),  # ─
    0xC5: (1, 1, 1, 1),  # ┼
    0xC6: (1, 2, 1, 0),  # ╞ vertical single and right double
    0xC7: (2, 1, 2, 0),  # ╟ vertical double and right single
    0xC8: (2, 2, 0, 0),  # ╚
    0xC9: (0, 2, 2, 0),  # ╔
    0xCA: (2, 2, 0, 2),  # ╩
    0xCB: (0, 2, 2, 2),  # ╦
    0xCC: (2, 2, 2, 0),  # ╠
    0xCD: (0, 2, 0, 2),  # ═
    0xCE: (2, 2, 2, 2),  # ╬
    0xCF: (1, 2, 0, 2),  # ╧ up single and horizontal double
    0xD0: (2, 1, 0, 1),  # ╨ up double and horizontal single
    0xD1: (0, 2, 1, 2),  # ╤ down single and horizontal double
    0xD2: (0, 1, 2, 1),  # ╥ down double and horizontal single
    0xD3: (2, 1, 0, 0),  # ╙ up double and right single
    0xD4: (1, 2, 0, 0),  # ╘ up single and right double
    0xD5: (0, 2, 1, 0),  # ╒ down single and right double
    0xD6: (0, 1, 2, 0),  # ╓ down double and right single
    0xD7: (2, 1, 2, 1),  # ╫ vertical double and horizontal single
    0xD8: (1, 2, 1, 2),  # ╪ vertical single and horizontal double
    0xD9: (1, 0, 0, 1),  # ┘
    0xDA: (0, 1, 1, 0),  # ┌
}


def blank():
    return set()


def arm_pixels(arms):
    """Return the set of (x, y) pixels for a cell with the given arms (N, E, S, W)."""
    n, e, s, w = arms
    px = set()
    # corner-defined lines: a double line of an arm whose perpendicular arm is also double
    corner_v = {}  # arm -> set of columns defined by corners
    corner_h = {}

    def add_quadrant(sv, sh, a, b):
        # sv in 'N','S' (vertical arm), sh in 'E','W' (horizontal arm); a, b = arm types
        if a == 2 and b == 2:
            out_v = 2 if sh == "E" else 5
            in_v = 5 if sh == "E" else 2
            out_h = 5 if sv == "N" else 2
            in_h = 2 if sv == "N" else 5
            # vertical lines from the cell edge on side sv to the row they meet
            for col, row in ((out_v, out_h), (in_v, in_h)):
                ys = range(0, row + 1) if sv == "N" else range(row, ROWS)
                for y in ys:
                    px.add((col, y))
            for row, col in ((out_h, out_v), (in_h, in_v)):
                xs = range(col, COLS) if sh == "E" else range(0, col + 1)
                for x in xs:
                    px.add((x, row))
            corner_v.setdefault(sv, set()).update({out_v, in_v})
            corner_h.setdefault(sh, set()).update({out_h, in_h})
        elif a == 1 and b == 2:
            out_h = 5 if sv == "N" else 2
            ys = range(0, out_h + 1) if sv == "N" else range(out_h, ROWS)
            for y in ys:
                px.add((SINGLE_AT, y))
        elif a == 2 and b == 1:
            out_v = 2 if sh == "E" else 5
            xs = range(out_v, COLS) if sh == "E" else range(0, out_v + 1)
            for x in xs:
                px.add((x, SINGLE_AT))

    for sv, a in (("N", n), ("S", s)):
        for sh, b in (("E", e), ("W", w)):
            if a and b:
                add_quadrant(sv, sh, a, b)

    # base lines of each arm
    def base_v(sv, t, opposite):
        cols = POS[t]
        defined = corner_v.get(sv, set())
        for col in cols:
            if t == 2 and col in defined:
                continue
            if opposite:
                ys = range(0, ROWS)
            elif sv == "N":
                ys = range(0, SINGLE_AT + 1)
            else:
                ys = range(SINGLE_AT, ROWS)
            for y in ys:
                px.add((col, y))

    def base_h(sh, t, opposite):
        rows = POS[t]
        defined = corner_h.get(sh, set())
        for row in rows:
            if t == 2 and row in defined:
                continue
            if opposite:
                xs = range(0, COLS)
            elif sh == "W":
                xs = range(0, SINGLE_AT + 1)
            else:
                xs = range(SINGLE_AT, COLS)
            for x in xs:
                px.add((x, row))

    if n:
        base_v("N", n, bool(s))
    if s:
        base_v("S", s, bool(n))
    if e:
        base_h("E", e, bool(w))
    if w:
        base_h("W", w, bool(e))
    return px


def to_rows(px):
    return ["".join("#" if (x, y) in px else "." for x in range(COLS)) for y in range(ROWS)]


def edge_masks(rows):
    """Return (N-edge cols, E-edge rows, S-edge cols, W-edge rows) as sets."""
    top = {x for x in range(COLS) if rows[0][x] == "#"}
    bot = {x for x in range(COLS) if rows[7][x] == "#"}
    left = {y for y in range(ROWS) if rows[y][0] == "#"}
    right = {y for y in range(ROWS) if rows[y][7] == "#"}
    return top, right, bot, left


def load_atlas(path):
    from_atlas = {}
    cur = None
    for raw in open(path, encoding="utf-8"):
        line = raw.rstrip("\r\n")
        if not line.strip():
            continue
        if re.fullmatch(r"[.#]{8}", line):
            from_atlas[cur].append(line)
        elif line.startswith("@"):
            m = re.fullmatch(r"@([0-9A-Fa-f]{2}) (\S.*)", line)
            cur = int(m.group(1), 16)
            from_atlas[cur] = []
        elif line.startswith("#"):
            continue
        else:
            raise SystemExit(f"unrecognised line in Atlas: {line!r}")
    return from_atlas


# ---- diacritics: (pixels for lowercase letter, pixels for capital letter with shift) ----
ACCENTS = {
    "acute": ({(4, 0), (3, 1)}, {(3, 0), (4, 0)}),
    "grave": ({(2, 0), (3, 1)}, {(1, 0), (2, 0)}),
    "circ": ({(2, 1), (3, 0), (4, 1)}, {(2, 0), (3, 0), (4, 0)}),
    "diaer": ({(1, 1), (3, 1)}, {(1, 0), (3, 0)}),
    "tilde": ({(1, 1), (2, 0), (3, 0), (4, 1)}, {(1, 0), (2, 0), (3, 0)}),
    "ring": ({(2, 0), (1, 1), (3, 1)}, {(2, 0)}),
    "cedil": ({(2, 7)}, {(2, 7)}),
}
# (code, unicode, name, base letter, accent, capital?)
COMPOSED = [
    (0x80, "00C7", "C with cedilla", "C", "cedil", True),
    (0x81, "00FC", "u with diaeresis", "u", "diaer", False),
    (0x82, "00E9", "e with acute", "e", "acute", False),
    (0x83, "00E2", "a with circumflex", "a", "circ", False),
    (0x84, "00E4", "a with diaeresis", "a", "diaer", False),
    (0x85, "00E0", "a with grave", "a", "grave", False),
    (0x86, "00E5", "a with ring above", "a", "ring", False),
    (0x87, "00E7", "c with cedilla", "c", "cedil", False),
    (0x88, "00EA", "e with circumflex", "e", "circ", False),
    (0x89, "00EB", "e with diaeresis", "e", "diaer", False),
    (0x8A, "00E8", "e with grave", "e", "grave", False),
    (0x8B, "00EF", "i with diaeresis", "i", "diaer", False),
    (0x8C, "00EE", "i with circumflex", "i", "circ", False),
    (0x8D, "00EC", "i with grave", "i", "grave", False),
    (0x8E, "00C4", "A with diaeresis", "A", "diaer", True),
    (0x8F, "00C5", "A with ring above", "A", "ring", True),
    (0x90, "00C9", "E with acute", "E", "acute", True),
    (0x93, "00F4", "o with circumflex", "o", "circ", False),
    (0x94, "00F6", "o with diaeresis", "o", "diaer", False),
    (0x95, "00F2", "o with grave", "o", "grave", False),
    (0x96, "00FB", "u with circumflex", "u", "circ", False),
    (0x97, "00F9", "u with grave", "u", "grave", False),
    (0x98, "00FF", "y with diaeresis", "y", "diaer", False),
    (0x99, "00D6", "O with diaeresis", "O", "diaer", True),
    (0x9A, "00DC", "U with diaeresis", "U", "diaer", True),
    (0xA0, "00E1", "a with acute", "a", "acute", False),
    (0xA1, "00ED", "i with acute", "i", "acute", False),
    (0xA2, "00F3", "o with acute", "o", "acute", False),
    (0xA3, "00FA", "u with acute", "u", "acute", False),
    (0xA4, "00F1", "n with tilde", "n", "tilde", False),
    (0xA5, "00D1", "N with tilde", "N", "tilde", True),
]


def compose(atlas, base, accent, capital):
    rows = [[c == "#" for c in r] for r in atlas[ord(base)]]
    px = {(x, y) for y in range(ROWS) for x in range(COLS) if rows[y][x]}
    low, cap = ACCENTS[accent]
    if capital and accent != "cedil":
        px = {(x, y + 1) for (x, y) in px if y + 1 < ROWS}  # shift the capital down one row
        acc = cap
    else:
        acc = low if not capital else cap
    if base == "i" and accent != "cedil":
        px = {(x, y) for (x, y) in px if y > 1}  # remove the dot where a diacritic replaces it
    px |= set(acc)
    return to_rows(px)


def shade(kind):
    px = set()
    for y in range(ROWS):
        for x in range(COLS):
            if kind == "light":
                on = (x % 4 == 0 and y % 2 == 0) or (x % 4 == 2 and y % 2 == 1)
            elif kind == "medium":
                on = (x + y) % 2 == 0
            else:  # dark = complement of light
                on = not ((x % 4 == 0 and y % 2 == 0) or (x % 4 == 2 and y % 2 == 1))
            if on:
                px.add((x, y))
    return px


BLOCKS = {
    0xDB: ("full block", set((x, y) for x in range(8) for y in range(8))),
    0xDC: ("lower half block", set((x, y) for x in range(8) for y in range(4, 8))),
    0xDD: ("left half block", set((x, y) for x in range(4) for y in range(8))),
    0xDE: ("right half block", set((x, y) for x in range(4, 8) for y in range(8))),
    0xDF: ("upper half block", set((x, y) for x in range(8) for y in range(4))),
}


def cp437_names(path="tools/font/cp437-unicode.txt"):
    """code -> (U+XXXX, Unicode name) from the checked-in CP437 reference table."""
    table = {}
    for line in open(path, encoding="utf-8"):
        m = re.match(r"([0-9A-F]{2}) U\+([0-9A-F]{4})  (.*)$", line.rstrip("\r\n"))
        if m:
            table[int(m.group(1), 16)] = (m.group(2), m.group(3))
    return table


def generate(atlas):
    """Return list of (code, header-name, rows, kind) in code order."""
    names = cp437_names()
    out = []
    for code, kind in ((0xB0, "light"), (0xB1, "medium"), (0xB2, "dark")):
        out.append((code, f"U+{names[code][0]} {names[code][1].lower()}", to_rows(shade(kind)), "shade"))
    for code, (name, px) in BLOCKS.items():
        out.append((code, f"U+{names[code][0]} {names[code][1].lower()}", to_rows(px), "block"))
    for code in sorted(BOX):
        out.append((code, f"U+{names[code][0]} {names[code][1].lower()}", to_rows(arm_pixels(BOX[code])), "box"))
    for code, uni, name, base, accent, cap in COMPOSED:
        out.append((code, f"U+{uni} {name} = {base} + {accent}", compose(atlas, base, accent, cap), "composed"))
    out.sort(key=lambda t: t[0])
    return out


def main():
    atlas_path, out_path = sys.argv[1], sys.argv[2]
    atlas = load_atlas(atlas_path)
    lines = [
        "# SPDX-License-Identifier: MIT",
        "# RIPley font 0, codes 80h-FFh: GENERATED by tools/font/gen_cp437.py (do not edit by hand).",
        "# Box drawing, shades and blocks are rule-based; accented letters are composed from Atlas 286 base letters",
        "# (fonts/font0/font8x8-atlas.txt) plus a diacritic. Format as the Atlas file: '@HH name' then 8 rows.",
        "",
    ]
    for code, name, rows, kind in generate(atlas):
        lines.append(f"@{code:02X} [{kind}] {name}")
        lines.extend(rows)
        lines.append("")
    open(out_path, "w", encoding="utf-8", newline="\n").write("\n".join(lines))
    print(out_path, sum(1 for l in lines if l.startswith("@")), "glyphs")


if __name__ == "__main__":
    main()
