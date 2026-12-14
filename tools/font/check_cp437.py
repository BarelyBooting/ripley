"""Checks for RIPley font 0 (CP437 8x8).  Run from the repository root:

    python -I tools/font/check_cp437.py

Each check reports PASS, FAIL or COULD-NOT-RUN separately. The exit status is non-zero if any check
FAILs or COULD-NOT-RUN (a check that could not run is never counted as a pass).

Checks:
  coverage     all 256 positions present once in the sources; built file is 2048 bytes
  mapping      CP437 reference table equals Python's cp437 codec; headers with U+ agree with it
  atlas        codes 00h-7Fh of the built file equal the Atlas file
  rebuild      built file equals a fresh build from the sources (byte for byte)
  regen        the generated glyph file equals a fresh run of gen_cp437.py (regenerate-and-compare)
  blank        no glyph in 80h-FEh is blank (FFh no-break space is blank by definition)
  duplicate    no two glyphs in 80h-FFh are identical
  box_join     every box-drawing glyph has, on each cell edge, exactly the pixels of its arm type
               (so a line leaves the cell where the neighbour's line enters it)
  box_seam     for every pair of box glyphs that meet across a cell edge (E against W, S against N),
               the edge pixels are identical on both sides; reports the seam count per line type
               (single, double) and the junction classes present. Zero seams is COULD-NOT-RUN.
  blocks       shades 25/50/75% lit, the same share in each 4x4 quadrant; full and half blocks
               match their Unicode definition at the correct edge
  near_ref     no glyph in 80h-FFh is identical to, or within 2 pixels (Hamming distance) of, the
               reference glyph of the same code in third_party/dominus/d08cp437.fnt
               (FFh exempt: blank by definition). COULD-NOT-RUN if the reference file is missing.
  control      report only: 00h-1Fh and 7Fh glyph state (graphic in CP437; see README)
"""
import codecs
import hashlib
import importlib.util
import os
import re
import sys
import tempfile

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
FONT_DIR = os.path.join(ROOT, "fonts", "font0")
ATLAS = os.path.join(FONT_DIR, "font8x8-atlas.txt")
BIN = os.path.join(FONT_DIR, "font0-cp437-8x8.bin")
GEN = os.path.join(ROOT, "tools", "font", "glyphs-cp437-gen.txt")
HAND = os.path.join(ROOT, "tools", "font", "glyphs-cp437-hand.txt")
MAP = os.path.join(ROOT, "tools", "font", "cp437-unicode.txt")
DOMINUS = os.path.join(ROOT, "third_party", "dominus", "d08cp437.fnt")
EXEMPT_NEAR = {0xFF}  # no-break space: blank by definition
# block elements whose Unicode definition fixes the pixels exactly (full block; exact half blocks).
# No drawing choice exists that would move them off a reference; listed in the output, not silent.
EXEMPT_DEFINITIONAL = {0xDB, 0xDC, 0xDD, 0xDE, 0xDF}

PASS, FAIL, CNR = "PASS", "FAIL", "COULD-NOT-RUN"


def _load_module(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def read_rows_file(path):
    """code -> (header, rows) from an Atlas-format file."""
    out = {}
    cur = None
    for raw in open(path, encoding="utf-8"):
        line = raw.rstrip("\r\n")
        if not line.strip():
            continue
        if re.fullmatch(r"[.#]{8}", line):
            cur[1].append(line)
        elif line.startswith("@"):
            m = re.fullmatch(r"@([0-9A-Fa-f]{2}) (\S.*)", line)
            if not m:
                raise SystemExit(f"bad header {line!r} in {path}")
            cur = (m.group(2), [])
            out[int(m.group(1), 16)] = cur
        elif line.startswith("#"):
            continue
        else:
            raise SystemExit(f"unrecognised line {line!r} in {path}")
    return out


def load_map():
    m = {}
    for line in open(MAP, encoding="utf-8"):
        mm = re.match(r"([0-9A-F]{2}) U\+([0-9A-F]{4})  ", line)
        if mm:
            m[int(mm.group(1), 16)] = int(mm.group(2), 16)
    return m


def load_sources():
    """Return ({code: rows}, {code: header}) for all 256 codes from the three source files."""
    rows, heads = {}, {}
    atlas = read_rows_file(ATLAS)
    for code, (h, r) in atlas.items():
        rows[code], heads[code] = r, h
    for path in (GEN, HAND):
        for code, (h, r) in read_rows_file(path).items():
            if code in rows:
                raise SystemExit(f"code {code:02X} in more than one source")
            rows[code], heads[code] = r, h
    return rows, heads


def rows_to_bytes(rows):
    return bytes(int(r.replace(".", "0").replace("#", "1"), 2) for r in rows)


def glyph_bits(rows):
    return {(x, y) for y in range(8) for x in range(8) if rows[y][x] == "#"}


def hamming(a, b):
    return len(glyph_bits(a) ^ glyph_bits(b))


def result(name, status, detail):
    return (name, status, detail)


def check_coverage(rows, heads, bin_bytes):
    ok = all(c in rows for c in range(256)) and len(bin_bytes) == 2048
    miss = [f"{c:02X}" for c in range(256) if c not in rows]
    return result("coverage", PASS if ok else FAIL,
                  f"{len(rows)} glyph positions in sources, {len(bin_bytes)} bytes in built file" +
                  (f"; missing {' '.join(miss)}" if miss else ""))


def check_mapping(heads):
    table = load_map()
    codec = {}
    for c in range(256):
        codec[c] = ord(bytes([c]).decode("cp437"))
    bad_table = [f"{c:02X}" for c in range(256) if table.get(c) != codec[c]]
    bad_hdr = []
    for c in range(0x80, 0x100):
        m = re.search(r"U\+([0-9A-F]{4})", heads.get(c, ""))
        if not m or int(m.group(1), 16) != codec[c]:
            bad_hdr.append(f"{c:02X}")
    status = PASS if not bad_table and not bad_hdr else FAIL
    return result("mapping", status,
                  f"table has {len(table)} entries; table-vs-codec mismatches: {bad_table or 'none'}; "
                  f"80h-FFh headers without matching U+: {bad_hdr or 'none'}")


def check_atlas(bin_bytes):
    atlas = read_rows_file(ATLAS)
    ref = b"".join(rows_to_bytes(atlas[c][1]) for c in range(0x80))
    ok = bin_bytes[:0x400] == ref
    return result("atlas", PASS if ok else FAIL, "built codes 00h-7Fh equal the Atlas file" if ok else "codes 00h-7Fh differ from the Atlas file")


def check_rebuild(rows, bin_bytes):
    fresh = b"".join(rows_to_bytes(rows[c]) for c in range(256))
    ok = fresh == bin_bytes
    return result("rebuild", PASS if ok else FAIL,
                  f"sha256 built {hashlib.sha256(bin_bytes).hexdigest()}, from sources {hashlib.sha256(fresh).hexdigest()}")


def check_regen():
    import subprocess
    with tempfile.TemporaryDirectory() as d:
        out = os.path.join(d, "regen.txt")
        p = subprocess.run([sys.executable, "-I", os.path.join(ROOT, "tools", "font", "gen_cp437.py"), ATLAS, out],
                           cwd=ROOT, capture_output=True, text=True)
        if p.returncode != 0:
            return result("regen", CNR, "gen_cp437.py did not run: " + p.stderr.strip()[-200:])
        same = open(out, "rb").read() == open(GEN, "rb").read()
    return result("regen", PASS if same else FAIL,
                  "checked-in glyphs-cp437-gen.txt equals a fresh regeneration" if same else
                  "glyphs-cp437-gen.txt differs from a fresh regeneration (run gen_cp437.py)")


def check_blank(rows):
    bad = [f"{c:02X}" for c in range(0x80, 0xFF) if all(r == "........" for r in rows[c])]
    return result("blank", PASS if not bad else FAIL, f"blank glyphs in 80h-FEh: {bad or 'none'}")


def check_duplicate(rows):
    seen, dup = {}, []
    for c in range(0x80, 0x100):
        key = tuple(rows[c])
        if key in seen:
            dup.append(f"{seen[key]:02X}={c:02X}")
        else:
            seen[key] = c
    return result("duplicate", PASS if not dup else FAIL, f"identical pairs: {dup or 'none'}")


def check_box_join(rows):
    gen = _load_module("gen_cp437", os.path.join(ROOT, "tools", "font", "gen_cp437.py"))
    pos = gen.POS
    bad = []
    for c, (n, e, s, w) in gen.BOX.items():
        g = rows[c]
        top = {x for x in range(8) if g[0][x] == "#"}
        bot = {x for x in range(8) if g[7][x] == "#"}
        left = {y for y in range(8) if g[y][0] == "#"}
        right = {y for y in range(8) if g[y][7] == "#"}
        if top != set(pos[n]) or bot != set(pos[s]) or left != set(pos[w]) or right != set(pos[e]):
            bad.append(f"{c:02X}")
    return result("box_join", PASS if not bad else FAIL,
                  f"{len(gen.BOX)} box glyphs; edge mismatches: {bad or 'none'}")


def junction_class(arms):
    """Junction type of a box glyph from its arm types (N, E, S, W): straight or corner/T/cross,
    and whether the lines are single, double or mixed."""
    kinds = {t for t in arms if t}
    lines = "single" if kinds == {1} else "double" if kinds == {2} else "mixed"
    count = sum(1 for t in arms if t)
    shape = {3: "T", 4: "cross"}.get(count, "corner")
    if count == 2 and (arms[0] and arms[2] or arms[1] and arms[3]):
        shape = "straight"
    return f"{shape}-{lines}"


def check_box_seam(rows):
    """Every seam between two box glyphs (right edge of A against left edge of B where A has an E arm and
    B a W arm; bottom against top for S/N) carries the same pixels on both sides. Reports the seam count
    per junction class so a class with no seam is visible; zero seams is COULD-NOT-RUN, not a pass."""
    gen = _load_module("gen_cp437", os.path.join(ROOT, "tools", "font", "gen_cp437.py"))
    BOX = gen.BOX

    def right(c):
        return frozenset(y for y in range(8) if rows[c][y][7] == "#")

    def left(c):
        return frozenset(y for y in range(8) if rows[c][y][0] == "#")

    def bottom(c):
        return frozenset(x for x in range(8) if rows[c][7][x] == "#")

    def top(c):
        return frozenset(x for x in range(8) if rows[c][0][x] == "#")

    bad, seams = [], {}
    for a, (an, ae, as_, aw) in BOX.items():
        for b, (bn, be, bs, bw) in BOX.items():
            if ae and ae == bw:
                cls = f"E{ae}"
                seams[cls] = seams.get(cls, 0) + 1
                if right(a) != left(b):
                    bad.append(f"{a:02X}|{b:02X}")
            if as_ and as_ == bn:
                cls = f"S{as_}"
                seams[cls] = seams.get(cls, 0) + 1
                if bottom(a) != top(b):
                    bad.append(f"{a:02X}/{b:02X}")
    if not seams:
        return result("box_seam", CNR, "no box seams found: population empty")
    counted = ", ".join(f"{k}:{v}" for k, v in sorted(seams.items()))
    classes = sorted({junction_class(BOX[c]) for c in BOX})
    return result("box_seam", PASS if not bad else FAIL,
                  f"seams checked by line type (E1/E2 horizontal single/double, S1/S2 vertical): {counted}; "
                  f"junction classes present: {', '.join(classes)}; mismatched seams: {bad or 'none'}")


# the pixel each block element must have: (x, y) -> bool, from the Unicode definition
BLOCK_RULE = {
    0xDB: lambda x, y: True,        # full block
    0xDC: lambda x, y: y >= 4,      # lower half block
    0xDD: lambda x, y: x < 4,       # left half block
    0xDE: lambda x, y: x >= 4,      # right half block
    0xDF: lambda x, y: y < 4,       # upper half block
}
SHADE_CELLS = {0xB0: 16, 0xB1: 32, 0xB2: 48}  # lit pixels of 64: 25%, 50%, 75%


def check_blocks(rows):
    """Shades: exact coverage (25/50/75%) and the same coverage in each 4x4 quadrant, so the
    dither is uniform. Blocks: every pixel matches the Unicode definition (full, half at the correct edge)."""
    problems = []
    for c, n in SHADE_CELLS.items():
        lit = [(x, y) for y in range(8) for x in range(8) if rows[c][y][x] == "#"]
        if len(lit) != n:
            problems.append(f"{c:02X} has {len(lit)} lit pixels, want {n}")
        for qx in (0, 4):
            for qy in (0, 4):
                q = sum(1 for x, y in lit if qx <= x < qx + 4 and qy <= y < qy + 4)
                if q != n // 4:
                    problems.append(f"{c:02X} quadrant ({qx},{qy}) has {q}, want {n // 4}")
    for c, rule in BLOCK_RULE.items():
        for y in range(8):
            for x in range(8):
                if (rows[c][y][x] == "#") != rule(x, y):
                    problems.append(f"{c:02X} pixel ({x},{y})")
                    break
    return result("blocks", PASS if not problems else FAIL,
                  f"shades {' '.join(f'{c:02X}' for c in SHADE_CELLS)} at 25/50/75% per quadrant; "
                  f"blocks {' '.join(f'{c:02X}' for c in BLOCK_RULE)} at their edges; "
                  f"problems: {problems[:6] or 'none'}")


def check_near(rows):
    if not os.path.exists(DOMINUS):
        return result("near_ref", CNR, "reference file third_party/dominus/d08cp437.fnt is missing")
    with open(DOMINUS, "rb") as _f:
        ref = _f.read()
    if len(ref) != 2048:
        return result("near_ref", CNR, "reference file is not 2048 bytes")
    close, worst = [], {}
    for c in range(0x80, 0x100):
        if c in EXEMPT_NEAR or c in EXEMPT_DEFINITIONAL:
            continue
        ref_rows = [format(b, "08b").replace("0", ".").replace("1", "#") for b in ref[c * 8:c * 8 + 8]]
        d = hamming(rows[c], ref_rows)
        worst[c] = d
        if d <= 2:
            close.append(f"{c:02X}(d={d})")
    detail = (f"checked against Dominus same code, {len(worst)} glyphs; min distance {min(worst.values())}; "
              f"within 2: {close or 'none'}; exempt (definitional, listed): "
              + " ".join(f"{c:02X}" for c in sorted(EXEMPT_DEFINITIONAL)) + "; exempt FF blank")
    return result("near_ref", PASS if not close else FAIL, detail)


def check_control(rows):
    parts = []
    for c in list(range(0x00, 0x20)) + [0x7F]:
        blank = all(r == "........" for r in rows[c])
        if blank and c not in (0x00,):
            parts.append(f"{c:02X}:blank")
    return result("control", PASS, "report only; blank among 00h-1Fh,7Fh: " + (" ".join(parts) or "none"))


def run_all(rows=None, heads=None, bin_bytes=None):
    if rows is None:
        rows, heads = load_sources()
    if bin_bytes is None:
        bin_bytes = open(BIN, "rb").read()
    results = [
        check_coverage(rows, heads, bin_bytes),
        check_mapping(heads),
        check_atlas(bin_bytes),
        check_rebuild(rows, bin_bytes),
        check_regen(),
        check_blank(rows),
        check_duplicate(rows),
        check_box_join(rows),
        check_box_seam(rows),
        check_blocks(rows),
        check_near(rows),
        check_control(rows),
    ]
    return results


def main():
    res = run_all()
    for name, status, detail in res:
        print(f"{status:14s} {name:10s} {detail}")
    bad = [r for r in res if r[1] != PASS]
    print("RESULT:", "ALL PASS" if not bad else f"{len(bad)} not passing")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
