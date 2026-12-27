"""Generate the RIPley stand-in font data header for the patched RIPlib.

Inputs (all staged in the repository, each SHA-256 pinned below):
  * third_party/hershey/<NAME>.jhf  -- Hershey vector fonts (use restriction and acknowledgements in
    HERSHEY-NOTICE.txt). Converted here into BGI stroke data (moveto/lineto, 7-bit signed coordinates).
    Since 2026-12-06; the dwbgi PO faces used before are no longer built (third_party/dwbgi-po stays).
  * third_party/dominus/d16cp437.fnt -- Dominus 16-row CP437 (SIL OFL 1.1), unmodified: 256 glyphs
    of 16 rows each. Used as the 16-row cell (cp437_8x16) by the text window and region text.
  * fonts/font0/font0-cp437-8x8.bin -- the project's own 8x8 CP437 font (Atlas 286 glyphs 00h-7Fh, MIT,
    and the engineering-reviewed redraws for 80h-FFh; see fonts/font0/README.md). MSB-first rows.
    Used for graphics-text font 0 (the RIPterm 1.54 cell is 8x8, docs/RIPTERM-REFERENCE-2026-12-06.md).

Outputs:
  * app/src/main/cpp/standin/ripley_standin_data.h
    - bgi_font_<slot> / bgi_font_<slot>_size for the ten RIP stroke-font slots (same identifiers
      that RIPlib's ripscrip.c already uses, so the call sites do not change).
    - cp437_8x16[4096]: the Dominus d16cp437 bytes, copied unchanged.
    - cp437_8x8[2048]: font0-cp437-8x8.bin with each byte bit-reversed, so bit 0 is the leftmost pixel,
      the layout RIPlib's draw_text expects for an 8-row font (index (ch << 3) | row).

Usage: python -I tools/riplib-standin/gen_standin_data.py <repo-root>
"""
import hashlib
import os
import sys

# RIP stroke-font slot -> Hershey .jhf file (third_party/hershey, notice in HERSHEY-NOTICE.txt).
# Render-fidelity 2026-12-06: the dwbgi PO faces (pixel outlines) are no longer built; their glyph data
# produced broken letters (dropped and stray strokes, docs/RENDER-FIDELITY-STATUS.md). The mapping is ours,
# chosen by look: it carries no claim that a Hershey set resembles the Borland face of the same name.
SLOT_MAP = [
    ("trip", "rowmant.jhf"),    # 01 Triplex         Hershey Roman triplex
    ("litt", "rowmans.jhf"),    # 02 Small           Hershey Roman simplex
    ("sans", "futural.jhf"),    # 03 Sans Serif      Hershey Futura light (sans)
    ("goth", "gothiceng.jhf"),  # 04 Gothic          Hershey Gothic English
    ("scri", "scripts.jhf"),    # 05 Script          Hershey Script simplex
    ("simp", "rowmans.jhf"),    # 06 Simplex         Hershey Roman simplex
    ("tscr", "scriptc.jhf"),    # 07 Triplex Script  Hershey Script complex
    ("lcom", "rowmand.jhf"),    # 08 Complex         Hershey Roman duplex
    ("euro", "futural.jhf"),    # 09 European        Hershey Futura light, single stroke (RIPterm 1.54 R1: thin strokes)
    ("bold", "futural.jhf"),    # 0A Bold            Hershey Futura light, drawn as a thick outline (OUTLINE)
]

# Vertical metric targets per RIP slot: (org_to_cap, org_to_dec), in unscaled stroke units.
# Source: the 1.54 technical reference, 3.1-bgi-stroked-fonts.md, "Decoded headers" table
# (work-refs/bbs-land-rip/version/1.54/techspecs/), and the renderer's own definition in
# docs/spec/08-font-specification.md section 8.8 (top = cap height above the origin, bottom =
# descender below it; text height is (top - bottom) x scale). The PO glyph grids are not in these
# units (their cap heights run from 21 to 60 units, see docs/FONT-METRICS.md), so each glyph
# set is scaled by TARGET_CAP / standin_top before the header is written. Owner ruling pending on
# citing these integers (docs/FONT-METRICS.md, section 6).
TARGET_METRICS = {
    "trip": (24, -7),    # 01 Triplex       (TRIP)
    "litt": (7, -2),     # 02 Small         (LITT)
    "sans": (25, -7),    # 03 Sans Serif    (SANS)
    "goth": (25, -7),    # 04 Gothic        (GOTH)
    "scri": (25, -12),   # 05 Script        (SCRI)
    "simp": (28, -7),    # 06 Simplex       (SIMP)
    "tscr": (24, -7),    # 07 Triplex Script(TSCR)
    "lcom": (28, -7),    # 08 Complex       (LCOM)
    "euro": (45, -10),   # 09 European      (EURO)
    "bold": (53, -7),    # 0A Bold          (BOLD)
}

# Advance of the capital I in unscaled stroke units, per slot (docs/FONT-METRICS.md, section 11).
# Measured in RIPterm 1.54 (docs/RIPTERM-REFERENCE-2026-12-06.md item 2), two-length-difference method.
# The measured size-4 advance is the raw width (size 4 is 1:1, ripley_charsize.h). Where only the size-1
# advance was measured (slots 05, 07, 08, 09, 0A) the raw width is the value whose 3/5 scaling, truncated
# per glyph, gives the measured advance: 9 -> 15, 7 -> 12, 3 -> 5. That inference gives a range (for 9:
# 15 to 16), so those five targets are labelled approximations; size 4 of those slots was not measured.
# Advances of every other glyph are NOT measured: they keep the PO face's own proportions, scaled by the
# same per-slot factor as I.
I_ADVANCE_RAW = {
    "trip": 10,   # measured at size 4 (10) and size 1 (6)
    "litt": 5,    # measured at size 4 (5) and size 1 (3)
    "sans": 6,    # measured at size 4 (6) and size 1 (3)
    "goth": 19,   # measured at size 4 (19) and size 1 (11)
    "scri": 15,   # size 1 only (9)
    "simp": 4,    # measured at size 4 (4) and size 1 (2)
    "tscr": 15,   # size 1 only (9)
    "lcom": 12,   # size 1 only (7)
    "euro": 5,    # size 1 only (3)
    "bold": 15,   # size 1 only (9)
}

# Glyph cap height per slot, in unscaled stroke units: the height of 'I' above its baseline. Measured in
# RIPterm 1.54 (2026-12-06, V1 documents, size 4 is 1:1): ink rows of 'I' minus 1. Size 1 agrees through the
# charsize table for every slot (cs(21,1)+1 = 13 rows, cs(42,1)+1 = 26, cs(40,1)+1 = 25, cs(6,1)+1 = 4).
# The header 'top' in TARGET_METRICS is a different quantity: it places the baseline (org_to_cap + |org_to_dec|,
# the V1 rule) and is not the height of 'I'. The previous code scaled the glyphs to the header top, which
# made them 15 to 80 percent taller than RIPterm's (docs/RENDER-FIDELITY-STATUS.md, "stroke heights").
GLYPH_CAP = {
    "trip": 21, "litt": 6, "sans": 21, "goth": 21, "scri": 21,
    "simp": 21, "tscr": 21, "lcom": 21, "euro": 42, "bold": 40,
}

# Slots drawn as closed outlines of a stroked skeleton: brush width in stroke units (size 4, 1:1). In RIPterm
# 1.54 the European and Bold faces are hollow letters (R1 captures, size 4: 'H' stems of Bold are 7 px wide
# outer to outer, cap height 40; European about 5 px at cap 42), and RIP content relies on that: a flood
# fill inside a title outline stays inside the letter (corpus MSG5, BEAR). A single-stroke face lets the fill
# leak over the whole screen, so these two faces are built as closed contours.
# Correction 2026-12-12 (ri-render-1212): only Bold is hollow. The R1 capture (size 4, caps/R1-size4-f09-10.png in
# the private RIPterm reference captures, batch 2 of 2026-12-06) shows European as single 1-pixel strokes and Bold as closed
# outlines. The outline is also kept inside the measured metrics: the outer contour spans the cap height and
# sits on the baseline, and the advance includes the brush (measure_ref.py: I advance 9 at size 1, baseline rows).
OUTLINE = {"bold": 7.0}
OUTLINE_GRID = 4      # raster cells per stroke unit when the brush is rasterised
OUTLINE_EPS = 0.6     # simplification tolerance in stroke units

# Horizontal scale per slot and glyph class (capitals A-Z, lowercase a-z, digits 0-9), applied to the Hershey
# x coordinates and advances; every other glyph uses the capital factor. Hershey glyphs are y-scaled to
# GLYPH_CAP. The factors are fitted so that the ink width of 'ABCDEFGH', 'abcdefgh' and '01234' at size 4
# (1:1) matches RIPterm 1.54 (tests/ripterm-ref/compare_strings.py, R1 captures). Per-glyph advances other
# than 'I' are NOT measured.
CLASS_X = {
    "trip": (0.906, 0.882, 1.052),
    "litt": (1.010, 1.145, 1.000),
    "sans": (0.936, 0.980, 1.105),
    "goth": (0.936, 0.896, 1.053),
    "scri": (0.943, 1.038, 1.051),
    "simp": (0.860, 0.839, 1.105),
    "tscr": (0.989, 1.291, 0.941),
    "lcom": (1.102, 1.028, 1.126),
    "euro": (0.837, 0.736, 0.816),     # refitted 2026-12-12, single stroke
    "bold": (0.774, 0.730, 0.831),     # refitted 2026-12-12, outline inside the cap height
}

# Horizontal metrics of RIPterm 1.54's stroke text, measured 2026-12-27 for issue #3 on screens of our own documents
# (tests/ripterm-ref/docs). Only distances were read: where each letter starts, how wide its ink is, how far on the next
# one starts. No outline was traced or copied; every shape still comes from the Hershey data above.
#   fx      ink width factor on the Hershey x coordinates (capitals, lowercase), the median over A-H and a-h at size 4
#   gap     advance minus ink width, the same for every letter of a face; it gives the advance of the unmeasured letters
#   digits  the common advance of all ten digits; each digit keeps its own bearing, counted from that of '0'
#   adv     advances of A-P and a-p. A-H and a-h come from size 4, where one unit is one pixel; I-P and i-p come from
#           size 1: the smallest change to the gap rule that puts the letters on the observed starts and string end
# Letters start at the pen with no left bearing, as RIPterm's do (ours used to start 3 units later). Q-Z and q-z were not
# measured, apart from the letters in "more" (Bold, two title screens). Script (slot 05) and lowercase Triplex Script are not refitted: their letters join, so starts cannot be read.
MEASURED = {
    "trip": {"fx": (1.000, 1.000), "gap": (3, 2), "digits": 21,
             "adv": ("21 18 18 20 19 18 20 21 10 15 22 18 23 23 19 20", "17 19 16 18 16 13 16 21 14 10 20 10 32 21 17 18")},
    "litt": {"fx": (1.000, 1.167), "gap": (2, 2), "digits": 6,
             "adv": ("6 6 6 6 6 6 6 6 5 5 6 5 7 6 7 6", "6 6 6 6 6 5 6 6 4 4 6 5 9 6 6 6")},
    "sans": {"fx": (1.000, 1.083), "gap": (5, 5), "digits": 22,
             "adv": ("21 18 20 19 17 17 20 19 5 15 19 17 21 19 21 19", "18 18 17 18 17 13 18 17 7 8 17 5 28 17 18 18")},
    "goth": {"fx": (1.000, 1.000), "gap": (4, 2), "digits": 21,
             "adv": ("26 22 21 21 20 22 22 21 19 17 24 22 26 21 24 20", "14 16 14 12 13 14 14 16 8 8 17 9 24 16 16 16")},
    "simp": {"fx": (1.062, 1.000), "gap": (3, 3), "digits": 22,
             "adv": ("19 17 19 18 14 14 18 19 4 14 18 13 20 18 19 18", "16 15 15 16 15 10 16 13 5 9 14 7 25 15 16 15")},
    "tscr": {"fx": (1.058, 1.291), "gap": (2, 3), "digits": 19,
             "adv": ("20 23 19 22 23 23 19 27 15 20 23 22 32 29 18 23", "20 21 17 24 17 23 22 22 12 22 21 13 35 26 20 28")},
    "lcom": {"fx": (1.261, 1.139), "gap": (5, 5), "digits": 23,
             "adv": ("23 22 20 22 21 21 23 25 12 15 24 20 25 21 25 21", "20 21 18 21 18 14 19 22 8 14 22 12 34 22 19 20"),
             "ink": {"h": 19}},
    "euro": {"fx": (0.949, 0.875), "gap": (6, 6), "digits": 32,
             "adv": ("37 32 34 35 30 29 35 33 6 27 33 29 40 34 36 33", "26 27 26 27 27 21 27 25 10 16 25 6 44 25 29 27")},
    "bold": {"fx": (0.832, 0.848), "gap": (7, 7), "digits": 33,
             "adv": ("36 32 34 33 31 28 33 30 15 27 34 29 37 32 33 32", "28 30 29 30 29 18 29 30 14 22 26 15 39 27 29 30"),
             "more": {"P": 30, "R": 30, "l": 14, "n": 27, "r": 20, "s": 27, "t": 17, "u": 27}},
}
# Advance of the space, measured between words on RIPterm screens (12 strings on 8 screens for Small, 10 on 4 for Triplex,
# 24 on 2 for Triplex Script, 2 each for Gothic and Bold, 4 on 1 for Sans); the other faces keep the Hershey space.
SPACE = {"litt": 6, "trip": 17, "tscr": 19, "goth": 16, "sans": 16, "bold": 21}
# RIPley's own skeletons, drawn for this project from scratch (issue #3): lists of (x, y) in stroke units, y up from the
# middle of the bottom stroke. Bold 'a' has two storeys, because screens that fill Bold titles put one seed in the upper
# hook and one where the bowl meets the stem; the single-storey Hershey letter has nothing in either place. Bold '!' stands
# at the pen, where its two seeds go.
OWN_SKELETONS = {("bold", "!"): [[(0, 33), (0, 11)], [(0, 1), (0, 0)]],
                 ("bold", "a"): [[(1, 19), (3, 22), (6, 23), (11, 23), (14, 22), (16, 19), (16, 0)],
                                 [(16, 13), (6, 13), (2, 11.5), (0, 8.5), (0, 4.5), (2, 1.5), (5, 0), (11, 0), (16, 4)]]}
# Joined lowercase Triplex Script: a-h fit at size 4, but the size-1 string shows i-p 8 px short.
I_TO_Z = {"tscr": 1.10}
JOINED = {("scri", 0), ("scri", 1), ("scri", 2), ("tscr", 1)}

# Pen-up marker in the .jhf coordinate pairs. Coordinates are the character code minus ord('R').
JHF_UP = " R"
FIRST_CHAR = 0x20
NUM_CHARS = 95   # 0x20..0x7E

PINS = {
    "rowmant.jhf": "703d6a641334",
    "rowmans.jhf": "8718fb129c0f",
    "rowmand.jhf": "c56497b162a3",
    "futural.jhf": "4958a1d06ea0",
    "gothiceng.jhf": "2d7a62784906",
    "scripts.jhf": "6b391b2ea3a0",
    "scriptc.jhf": "747f9384b0ad",
    "timesr.jhf": "c454a5ed471a",
    "timesrb.jhf": "a4a632281f28",
    "d16cp437.fnt": "3d3f79e5112783586f9c090e3aa844b861ff2be9e654480e47ad5d98bbf4628b",
    "font0-cp437-8x8.bin": "6820ec4b12eab4d509c87a4e8f29589886642f59d18edd4cded45089839820b5",
}   # .jhf values are the first 12 hex digits of the SHA-256 of the staged file


def sha256(path):
    return hashlib.sha256(open(path, "rb").read()).hexdigest()


def check_pin(name, path):
    want = PINS[name]
    got = sha256(path)
    if not got.startswith(want):
        raise SystemExit(f"{name} does not match its pinned SHA-256 ({got})")


def parse_jhf(path):
    """Return {ascii code: (left, right, [stroke, ...])}, each stroke a list of (x, y) in Hershey units
    (y down, baseline at y = 9 for capitals). Glyph n of the file is ASCII 32 + n."""
    glyphs = {}
    lines = [ln.rstrip("\r\n") for ln in open(path, encoding="ascii") if ln.strip()]
    for n, ln in enumerate(lines[:NUM_CHARS]):
        count = int(ln[5:8])
        left = ord(ln[8]) - ord("R")
        right = ord(ln[9]) - ord("R")
        data = ln[10:]
        if len(data) != 2 * (count - 1):
            raise SystemExit(f"{path}: glyph {n}: {len(data)} data characters for {count} vertices")
        strokes, cur = [], []
        for i in range(0, len(data), 2):
            pair = data[i:i + 2]
            if pair == JHF_UP:
                if cur:
                    strokes.append(cur)
                cur = []
            else:
                cur.append((ord(pair[0]) - ord("R"), ord(pair[1]) - ord("R")))
        if cur:
            strokes.append(cur)
        glyphs[FIRST_CHAR + n] = (left, right, strokes)
    if len(glyphs) != NUM_CHARS:
        raise SystemExit(f"{path}: {len(glyphs)} glyphs, expected {NUM_CHARS}")
    return glyphs


def class_index(code):
    if 0x61 <= code <= 0x7A:
        return 1
    if 0x30 <= code <= 0x39:
        return 2
    return 0


def _seg_dist2(px, py, ax, ay, bx, by):
    dx, dy = bx - ax, by - ay
    ll = dx * dx + dy * dy
    t = 0.0 if ll == 0 else max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / ll))
    qx, qy = ax + t * dx, ay + t * dy
    return (px - qx) ** 2 + (py - qy) ** 2


def _rdp(pts, eps):
    if len(pts) < 3:
        return pts
    ax, ay = pts[0]
    bx, by = pts[-1]
    best, idx = -1.0, 0
    for i in range(1, len(pts) - 1):
        d = _seg_dist2(pts[i][0], pts[i][1], ax, ay, bx, by)
        if d > best:
            best, idx = d, i
    if best <= eps * eps:
        return [pts[0], pts[-1]]
    return _rdp(pts[:idx + 1], eps)[:-1] + _rdp(pts[idx:], eps)


def outline_loops(strokes, width):
    """Closed contours (lists of (x, y) in stroke units, last point == first) of the union of the strokes
    thickened by a round brush of `width`; where a stroke starts or ends in a horizontal or vertical segment the end is
    square, so a stem has corners (issue #3: fills are often seeded in the corner of a stem). Strokes are lists of (x, y). Rasterise on a grid of
    OUTLINE_GRID cells per unit, follow the boundary between inside and outside cells, simplify."""
    r = width / 2.0
    g = OUTLINE_GRID
    segs = []
    for st in strokes:
        if len(st) == 1:
            segs.append((st[0][0], st[0][1], st[0][0], st[0][1]))
        for a, b in zip(st, st[1:]):
            segs.append((a[0], a[1], b[0], b[1]))
    if not segs:
        return []
    squares = []
    for st in strokes:
        for (ex, ey), (nx_, ny_) in ((st[0], st[1]), (st[-1], st[-2])) if len(st) > 1 and st[0] != st[-1] else ():
            if ex == nx_ or ey == ny_:
                squares.append((ex, ey))
    x0 = min(min(sg[0], sg[2]) for sg in segs) - r - 1
    y0 = min(min(sg[1], sg[3]) for sg in segs) - r - 1
    x1 = max(max(sg[0], sg[2]) for sg in segs) + r + 1
    y1 = max(max(sg[1], sg[3]) for sg in segs) + r + 1
    nx, ny = int((x1 - x0) * g) + 1, int((y1 - y0) * g) + 1
    inside = set()
    for ax, ay, bx, by in segs:
        ci0 = max(0, int((min(ax, bx) - r - x0) * g) - 1)
        ci1 = min(nx - 1, int((max(ax, bx) + r - x0) * g) + 1)
        cj0 = max(0, int((min(ay, by) - r - y0) * g) - 1)
        cj1 = min(ny - 1, int((max(ay, by) + r - y0) * g) + 1)
        for i in range(ci0, ci1 + 1):
            for j in range(cj0, cj1 + 1):
                if (i, j) in inside:
                    continue
                if _seg_dist2(x0 + (i + 0.5) / g, y0 + (j + 0.5) / g, ax, ay, bx, by) <= r * r:
                    inside.add((i, j))
    for ex, ey in squares:
        for i in range(max(0, int((ex - r - x0) * g)), min(nx, int((ex + r - x0) * g) + 1)):
            for j in range(max(0, int((ey - r - y0) * g)), min(ny, int((ey + r - y0) * g) + 1)):
                if abs(x0 + (i + 0.5) / g - ex) <= r and abs(y0 + (j + 0.5) / g - ey) <= r:
                    inside.add((i, j))
    # directed boundary edges, inside on the left (counter-clockwise outer boundary)
    nxt = {}
    for (i, j) in inside:
        if (i, j - 1) not in inside:
            nxt.setdefault((i, j), []).append((i + 1, j))
        if (i + 1, j) not in inside:
            nxt.setdefault((i + 1, j), []).append((i + 1, j + 1))
        if (i, j + 1) not in inside:
            nxt.setdefault((i + 1, j + 1), []).append((i, j + 1))
        if (i - 1, j) not in inside:
            nxt.setdefault((i, j + 1), []).append((i, j))
    loops = []
    while nxt:
        start = next(iter(nxt))
        loop = [start]
        cur = start
        while True:
            outs = nxt[cur]
            cur2 = outs.pop()
            if not outs:
                del nxt[cur]
            loop.append(cur2)
            cur = cur2
            if cur == start or cur not in nxt:
                break
        if loop[-1] == loop[0] and len(loop) > 3:
            loops.append([(x0 + i / g, y0 + j / g) for i, j in loop])
    out = []
    for lp in loops:
        simp = _rdp(lp, OUTLINE_EPS)
        if len(simp) >= 4:
            out.append(simp)
    return out


def hershey_to_bgi(glyphs, slot):
    """Build a BGI-format font body (metadata prefix, '+' header, offsets, widths, strokes) from parsed
    Hershey glyphs. Hershey baseline is y = 9; BGI y is up from the baseline, scaled so that the capital
    'I' is GLYPH_CAP units tall. Every coordinate must fit the 7-bit signed stroke range: nothing is clamped,
    an overflow stops the build."""
    cap = GLYPH_CAP[slot]
    i_left, i_right, i_strokes = glyphs[0x49]
    i_top = max(9 - y for st in i_strokes for _, y in st)
    ky = cap / i_top
    offs, widths, strokes = bytearray(), bytearray(), bytearray()
    for code in range(FIRST_CHAR, FIRST_CHAR + NUM_CHARS):
        left, right, sts = glyphs[code]
        kx = CLASS_X[slot][class_index(code)]
        kxg = kx * ky
        adv = right - left
        w_out = OUTLINE.get(slot, 0.0)
        ky_g = ky * (cap - w_out) / cap        # outline: the skeleton is the cap height less the brush
        kxg = kx * ky_g
        if code == 0x49:
            adv_out = I_ADVANCE_RAW[slot]
            kxg = (adv_out - w_out) / adv if adv else 1.0
        else:
            adv_out = round(adv * kxg + w_out)
        if slot in I_TO_Z and 0x69 <= code <= 0x7A:
            kxg *= I_TO_Z[slot]
            adv_out = round(adv * kxg + w_out)
        x_org = left
        xs = [x for st in sts for x, _ in st]
        m = MEASURED.get(slot)
        if code == 0x20:
            adv_out = SPACE.get(slot, adv_out)
        cls = class_index(code)
        if m and xs and (slot, cls) not in JOINED and chr(code).isalnum():
            if cls == 2:
                adv_out = m["digits"]
                x_org = left + min(x for st in glyphs[0x30][2] for x, _ in st) - glyphs[0x30][0]
                if slot in ("trip", "litt", "sans", "goth", "simp", "tscr", "lcom"):
                    kxg = ky_g
            else:
                x_org = min(xs)
                ink = max(xs) - x_org
                kxg = m.get("ink", {}).get(chr(code), m["fx"][cls] * ink * ky_g) / ink if ink else ky_g
                n = code - (0x61 if cls else 0x41)
                known = [int(v) for v in m["adv"][cls].split()]
                adv_out = known[n] if n < len(known) else round(ink * kxg + w_out) + m["gap"][cls]
                adv_out = m.get("more", {}).get(chr(code), adv_out)
                if code == 0x49:
                    adv_out = I_ADVANCE_RAW[slot]
                if ink * kxg + w_out > adv_out:          # a letter never runs into the next one
                    kxg = (adv_out - w_out) / ink
        pts = []
        if slot in OUTLINE:
            sk = [[((x - x_org) * kxg, (9 - y) * ky_g) for x, y in st] for st in sts]
            sk = OWN_SKELETONS.get((slot, chr(code)), sk)
            shift = OUTLINE[slot] / 2.0
            for lp in outline_loops(sk, OUTLINE[slot]):
                for j, (x, y) in enumerate(lp):
                    sx, sy = round(x + shift), round(y + shift)
                    if not (-64 <= sx <= 63 and -64 <= sy <= 63):
                        raise SystemExit(f"{slot}: glyph {code:#04x} point ({sx},{sy}) outside the 7-bit stroke range")
                    pts.append((2 if j == 0 else 3, sx, sy))
        else:
            for st in sts:
                for j, (x, y) in enumerate(st):
                    sx = round((x - x_org) * kxg)
                    sy = round((9 - y) * ky)
                    if not (-64 <= sx <= 63 and -64 <= sy <= 63):
                        raise SystemExit(f"{slot}: glyph {code:#04x} point ({sx},{sy}) outside the 7-bit stroke range")
                    pts.append((2 if j == 0 else 3, sx, sy))
        if adv_out > 255:
            raise SystemExit(f"{slot}: glyph {code:#04x} advance {adv_out} too large")
        offs += bytes([len(strokes) & 0xFF, (len(strokes) >> 8) & 0xFF])
        strokes += _encode_glyph(pts)
        widths.append(adv_out)
    t_cap, t_dec = TARGET_METRICS[slot]
    stroke_off = 16 + 3 * NUM_CHARS
    head = bytearray(16)
    head[0] = 0x2B
    head[1] = NUM_CHARS & 0xFF
    head[2] = NUM_CHARS >> 8
    head[4] = FIRST_CHAR
    head[5] = stroke_off & 0xFF
    head[6] = stroke_off >> 8
    head[8] = t_cap & 0xFF
    head[10] = t_dec & 0xFF
    prefix = bytes([0x00]) + b"RIPLEY-HERSHEY-STANDIN".ljust(37, b"\x00")
    return prefix + bytes(head) + bytes(offs) + bytes(widths) + bytes(strokes)


def _encode_glyph(pts):
    out = bytearray()
    for op, sx, sy in pts:
        b0 = (0x80 if op & 2 else 0) | (sx & 0x7F)
        b1 = (0x80 if op & 1 else 0) | (sy & 0x7F)
        out += bytes([b0, b1])
    out += b"\x00\x00"
    return bytes(out)


def c_array(name, data):
    lines = []
    for off in range(0, len(data), 16):
        chunk = data[off:off + 16]
        lines.append("    " + ", ".join(f"0x{b:02X}" for b in chunk) + ",")
    body = "\n".join(lines)
    return (f"static const uint8_t {name}[] = {{\n{body}\n}};\n"
            f"static const int {name}_size = sizeof({name});\n")


def main():
    root = sys.argv[1]
    chr_dir = os.path.join(root, "third_party", "hershey")
    f0 = os.path.join(root, "third_party", "dominus", "d16cp437.fnt")
    f8 = os.path.join(root, "fonts", "font0", "font0-cp437-8x8.bin")
    out = os.path.join(root, "app", "src", "main", "cpp", "standin", "ripley_standin_data.h")

    check_pin("d16cp437.fnt", f0)
    check_pin("font0-cp437-8x8.bin", f8)

    parts = [
        "/* ripley_standin_data.h -- GENERATED by tools/riplib-standin/gen_standin_data.py.\n"
        " * Do not edit by hand. Stand-in data only; see third_party/README.md.\n"
        " *   bgi_font_*: Hershey vector fonts (use restriction in third_party/hershey/HERSHEY-NOTICE.txt),\n"
        " *               converted to BGI stroke data, ten RIP stroke slots.\n"
        " *   cp437_8x16: Dominus d16cp437 (SIL OFL 1.1), 16 rows per glyph, unmodified.\n"
        " *   cp437_8x8: fonts/font0 8x8 CP437 font, 8 rows per glyph, bit 0 = leftmost pixel.\n"
        " */\n"
        "#pragma once\n"
        "#include <stdint.h>\n\n"
    ]
    for slot, fname in SLOT_MAP:
        path = os.path.join(chr_dir, fname)
        check_pin(fname, path)
        body = hershey_to_bgi(parse_jhf(path), slot)
        parts.append(f"/* RIP slot {slot}: Hershey {fname}, {len(body)} bytes */\n")
        parts.append(c_array(f"bgi_font_{slot}", body))
        parts.append("\n")

    rows = open(f0, "rb").read()
    assert len(rows) == 256 * 16, len(rows)
    parts.append("/* cp437_8x16: Dominus d16cp437, 256 glyphs x 16 rows. */\n")
    parts.append(c_array("cp437_8x16", rows).replace("static const int cp437_8x16_size = sizeof(cp437_8x16);\n", ""))

    rows8 = open(f8, "rb").read()
    assert len(rows8) == 256 * 8, len(rows8)
    lsb = bytes(int(f"{b:08b}"[::-1], 2) for b in rows8)
    parts.append("\n/* cp437_8x8: fonts/font0 8x8, 256 glyphs x 8 rows, bit 0 = leftmost pixel (draw_text, height 8). */\n")
    parts.append(c_array("cp437_8x8", lsb).replace("static const int cp437_8x8_size = sizeof(cp437_8x8);\n", ""))

    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w", encoding="utf-8", newline="\n") as fh:
        fh.write("".join(parts))
    print("wrote", out, hashlib.sha256(open(out, "rb").read()).hexdigest())


if __name__ == "__main__":
    main()
