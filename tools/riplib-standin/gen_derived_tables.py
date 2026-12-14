"""Generate the derived RIPlib tables that replace the three DLL-derived tables.

Output: app/src/main/cpp/standin/ripley_derived_tables.h

1. rip_sin_q14[360]: sign(v) * floor(|v|), v = 16384 * sin(a deg): truncation toward zero, the
   quantisation the pinned table uses. Q14 is the scale RIPlib already uses (RIP_Q14 = 14). Pure
   mathematics: no table is copied from any binary. Exact integer values are snapped (see
   sine_table).

2. rip_marker_pts / rip_marker_glyph[36]: our own marker outlines. Design of this project, not
   derived from any source. The RIPscrip 1.54 text does not define RIP_MARKER or any marker
   geometry (checked: no RIP_MARKER section in RIPSCRIP.DOC 1.54). Marker 0 is a circle (drawn by
   the oval generator, as RIPlib already does); markers 1-35 are simple closed polygons in a
   +/-50 space. See docs/ARGTYPES-RECONSTRUCTION.md section 6.

3. rip_argtypes[]: one row per command section of RIPSCRIP.DOC revision 1.54 (see
   tools/riplib-standin/spec_argtypes.py). Literal MegaNum widths only: the 1.54 text defines no
   negotiated coordinate or colour width, so no field is emitted as 0xFF or 0xFE. Repeated groups
   and text tails are recorded in the documentation, not in the table.

Usage: python -I tools/riplib-standin/gen_derived_tables.py <repo-root> <RIPSCRIP.DOC 1.54>
The spec file is a private-corpus copy (corpus-private/, not committed); its SHA-256 is written
into the header.
"""
import hashlib
import math
import os
import re
import sys
RIP_ARGTYPE_MAX = 16


def sine_table():
    """Q14 sine by truncation toward zero: sign(v) * floor(|v|), v = 16384 * sin(a deg).

    Truncation is the quantisation the pinned table uses (checked: it matches truncation at 356 of
    360 entries; the other four are the exact half-angles 30, 150, 210 and 330 degrees, where the
    exact value is an integer and the pinned table stores one LSB less). Exact integers are snapped
    before flooring so that float error cannot move them; the snap tolerance is 1e-9.
    """
    out = []
    for a in range(360):
        v = 16384.0 * math.sin(math.radians(a))
        m = abs(v)
        near = round(m)
        mag = near if abs(m - near) < 1e-9 else math.floor(m)
        out.append(mag if v >= 0 else -mag)
    return out


MARKER_NAMES = {}


def regular(n, r=50, phase=-90.0):
    pts = []
    for k in range(n):
        t = math.radians(phase + 360.0 * k / n)
        pts.append((round(r * math.cos(t)), round(r * math.sin(t))))
    return pts


def star(points, outer=50, inner=20, phase=-90.0):
    pts = []
    for k in range(2 * points):
        r = outer if k % 2 == 0 else inner
        t = math.radians(phase + 180.0 * k / points)
        pts.append((round(r * math.cos(t)), round(r * math.sin(t))))
    return pts


def plus(t):
    h = t // 2
    return [(-h, -50), (h, -50), (h, -h), (50, -h), (50, h), (h, h), (h, 50), (-h, 50),
            (-h, h), (-50, h), (-50, -h), (-h, -h)]


def cross_x(t):
    # the plus sign rotated by 45 degrees; rotated vertices stay inside the +/-50 box
    s = math.sqrt(0.5)
    return [(round((x - y) * s), round((x + y) * s)) for x, y in plus(t)]


def arrow(direction):
    # pointing right, then rotated for the other directions
    base = [(-50, -20), (10, -20), (10, -50), (50, 0), (10, 50), (10, 20), (-50, 20)]
    rot = {"right": lambda x, y: (x, y), "left": lambda x, y: (-x, -y),
           "up": lambda x, y: (y, -x), "down": lambda x, y: (-y, x)}[direction]
    return [rot(x, y) for x, y in base]


def marker_outlines():
    m = [None] * 36
    m[0] = []                                  # circle: drawn by the oval generator
    for n in range(3, 15):                     # 1..12: regular polygons, 3 to 14 sides
        m[n - 2] = regular(n)
    for p in range(4, 12):                     # 13..20: stars, 4 to 11 points
        m[p + 9] = star(p)
    for i, t in enumerate((10, 16, 22, 28)):   # 21..24: plus signs of four arm widths
        m[21 + i] = plus(t)
    for i, t in enumerate((8, 14, 20, 26)):    # 25..28: crosses of four widths
        m[25 + i] = cross_x(t)
    for i, d in enumerate(("right", "left", "up", "down")):   # 29..32: arrows
        m[29 + i] = arrow(d)
    m[33] = [(-50, -12), (50, -12), (50, 12), (-50, 12)]      # 33: horizontal bar
    m[34] = [(-12, -50), (12, -50), (12, 50), (-12, 50)]      # 34: vertical bar
    m[35] = [(0, -50), (30, 0), (0, 50), (-30, 0)]            # 35: small diamond
    return m


def argtype_rows(spec_bytes):
    """Argument-width rows from the TeleGrafix RIPscrip 1.54 text (see spec_argtypes.py).

    Literal widths only: the 1.54 text defines no negotiated coordinate or colour width, so no
    field is emitted as 0xFF or 0xFE. Each row is (letter byte, level, fixed widths). A repeated or
    variable-length tail is not represented; it is recorded in docs/ARGTYPES-RECONSTRUCTION.md.
    """
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import spec_argtypes
    rows = []
    seen = set()
    for r in spec_argtypes.rows_from_spec(spec_bytes.decode("latin-1")):
        key = (r["cmd"], r["level"])
        if key in seen:
            raise SystemExit(f"duplicate argtype row {key}")
        seen.add(key)
        if len(r["widths"]) > RIP_ARGTYPE_MAX:
            raise SystemExit(f"{r['name']}: {len(r['widths'])} fields exceed RIP_ARGTYPE_MAX")
        if any(not (1 <= w <= 0xFD) for w in r["widths"]):
            raise SystemExit(f"{r['name']}: width out of range {r['widths']}")
        rows.append((r["cmd"], r["level"], r["widths"]))
    return rows


def c_char(code):
    """C literal for a command byte: printable characters as 'x', anything else as hex."""
    if code < 0x21 or code > 0x7E:
        return f"0x{code:02X}"
    ch = chr(code)
    return "'\\''" if ch == "'" else ("'\\\\'" if ch == "\\" else f"'{ch}'")


def main():
    root, spec_path = sys.argv[1], sys.argv[2]
    spec_raw = open(spec_path, "rb").read()
    spec_sha = hashlib.sha256(spec_raw).hexdigest()
    rows = argtype_rows(spec_raw)
    sines = sine_table()
    markers = marker_outlines()

    L = []
    L.append("/* ripley_derived_tables.h -- GENERATED by tools/riplib-standin/gen_derived_tables.py.\n"
             " * Do not edit by hand. These replace the three DLL-derived tables removed from RIPlib.\n"
             f" * Spec input: RIPSCRIP.DOC revision 1.54 (TeleGrafix), SHA-256 {spec_sha}\n"
             " */\n#pragma once\n#include <stdint.h>\n\n")

    L.append("/* Q14 sine, 360 entries: trunc(16384 * sin(a deg)), toward zero (see generator). */\n")
    L.append("static const int16_t rip_sin_q14[360] = {\n")
    for i in range(0, 360, 10):
        L.append("    " + ", ".join(f"{v:6d}" for v in sines[i:i + 10]) + ",\n")
    L.append("};\n\n")

    flat = []
    offs = []
    for m in markers:
        offs.append((len(flat), len(m)))
        flat.extend(m)
    for x, y in flat:
        assert -50 <= x <= 50 and -50 <= y <= 50
    assert max(n for _, n in offs) <= 48
    L.append("/* Marker outlines: project design (see generator), +/-50 space, marker 0 = circle. */\n")
    L.append("static const int8_t rip_marker_pts[][2] = {\n")
    for i in range(0, len(flat), 8):
        L.append("    " + ", ".join(f"{{{x:4d},{y:4d}}}" for x, y in flat[i:i + 8]) + ",\n")
    L.append("};\n\n")
    L.append("static const struct { uint16_t off; uint8_t n; } rip_marker_glyph[36] = {\n")
    for i, (o, n) in enumerate(offs):
        L.append(f"    {{ {o:4d}, {n:2d} }},   /* {i:2d} */\n")
    L.append("};\n\n")

    # RIPlib's normaliser (ripscrip.c, rip_normalise_widths) runs only for a row match, and after any
    # match it clears coord_size_unsupported, which the app uses to reject |n streams it cannot
    # decode (SessionViewModel). A literal-width row would therefore clear that guard without
    # converting anything. Only rows with a negotiated field (0xFF/0xFE) can need the normaliser,
    # and the 1.54 text has none, so no row is emitted. The literal widths stay in
    # spec_argtypes.py and docs/ARGTYPES-RECONSTRUCTION.md. See that document, section 5.
    emitted = [row for row in rows if any(t in (0xFF, 0xFE) for t in row[2])]
    L.append("/* Argument widths for the RIPlib normaliser. Only commands with a negotiated (0xFF/0xFE)\n"
             " * field appear here. RIPscrip 1.52-1.54 defines no negotiated width, so the table is empty\n"
             " * and the unsupported-coordinate-size guard stays set for |n streams. The literal widths\n"
             " * are in tools/riplib-standin/spec_argtypes.py and docs/ARGTYPES-RECONSTRUCTION.md. */\n"
             "#define RIP_ARGTYPE_MAX 16\n"
             "typedef struct {\n"
             "    uint8_t letter;   /* command character            */\n"
             "    uint8_t level;    /* 0..3                         */\n"
             "    uint8_t n;        /* argument count               */\n"
             "    uint8_t t[RIP_ARGTYPE_MAX];\n"
             "} rip_argtypes_t;\n\n")
    if emitted:
        L.append("static const rip_argtypes_t rip_argtypes[] = {\n")
        for cmd, level, types in emitted:
            pad = types + [0] * (RIP_ARGTYPE_MAX - len(types))
            cells = ",".join(f"{t:d}" for t in pad)
            L.append(f"    {{ {c_char(cmd)}, {level}, {len(types):2d}, {{{cells}}} }},  /* {len(types)} fixed */\n")
        L.append("};\n")
    else:
        L.append("static const rip_argtypes_t rip_argtypes[1] = { {0} };  /* placeholder; count is 0 */\n")
    L.append(f"#define RIP_ARGTYPES_COUNT {len(emitted)}\n")

    out = os.path.join(root, "app", "src", "main", "cpp", "standin", "ripley_derived_tables.h")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w", encoding="utf-8", newline="\n") as fh:
        fh.write("".join(L))
    print("wrote", out, "literal rows in spec:", len(rows), "emitted rows:", len(emitted),
          "marker points:", len(flat))
    print("sha256", hashlib.sha256(open(out, "rb").read()).hexdigest())


if __name__ == "__main__":
    main()
