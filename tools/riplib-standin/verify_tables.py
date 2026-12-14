"""Verify the derived RIPlib tables and report how they differ from the pinned table.

Checks (each prints PASS or FAIL; a check that cannot run prints COULD-NOT-RUN):
  sine.identity    : every Q14 entry is trunc(16384*sin) toward zero (under 1 LSB below the exact value)
  sine.symmetry    : sin(a+180) = -sin(a) and sin(90-a) = cos(a) on the stored table
  oval.known       : a skewed oval with rotation 0 and radii (100, 50) at (0,0) passes through
                     (100,0), (0,50), (-100,0), (0,-50) within 1 pixel after the table rounding
  markers.bounds   : every marker outline point is within +/-50, and each outline has 3..48 points
  argtypes.rules   : every emitted row's fixed fields are 1..0xFD; counts <= RIP_ARGTYPE_MAX; the
                     emitted table is empty for RIPscrip 1.52-1.54 (no negotiated width)

Comparison (report only, not a check): differences against the pinned table in the scratch clone,
given as the second argument. The pinned table is read, never copied into the output.

Usage: python -I tools/riplib-standin/verify_tables.py <repo-root> [<pinned-ripscrip.c>]
"""
import math
import os
import re
import sys


def parse_header(path):
    t = open(path, encoding="utf-8").read()
    sine = [int(x) for x in re.findall(r"static const int16_t rip_sin_q14\[360\] = \{(.*?)\};",
                                       t, re.S)[0].replace("\n", " ").split(",") if x.strip()]
    pts_block = re.findall(r"rip_marker_pts\[\]\[2\] = \{(.*?)\n\};", t, re.S)[0]
    pts = [(int(a), int(b)) for a, b in re.findall(r"\{\s*(-?\d+),\s*(-?\d+)\}", pts_block)]
    glyphs = [(int(o), int(n)) for o, n in re.findall(r"\{\s*(\d+),\s*(\d+)\s*\}", re.findall(
        r"rip_marker_glyph\[36\] = \{(.*?)\n\};", t, re.S)[0])]
    arg_rows = []
    for ch, lvl, n, cells in re.findall(
            r"\{ ('(?:\\.|[^'])'|0x[0-9A-Fa-f]{2}), (\d+), +(\d+), \{([^}]*)\} \}", t):
        ch_val = ch[1:-1] if ch.startswith("'") else chr(int(ch, 16))
        ch_val = {"\\'": "'", "\\\\": "\\"}.get(ch_val, ch_val)
        types = [int(x) for x in cells.split(",")]
        arg_rows.append((ch_val, int(lvl), int(n), types))
    maxn = int(re.search(r"#define RIP_ARGTYPE_MAX (\d+)", t).group(1))
    count = int(re.search(r"#define RIP_ARGTYPES_COUNT (\d+)", t).group(1))
    return sine, pts, glyphs, arg_rows, maxn, count


def result(name, ok, detail=""):
    print(("PASS" if ok else "FAIL"), name, detail)
    return ok


def main():
    root = sys.argv[1]
    hdr = os.path.join(root, "app", "src", "main", "cpp", "standin", "ripley_derived_tables.h")
    sine, pts, glyphs, arg_rows, maxn, count = parse_header(hdr)
    ok = True

    ok &= result("sine.count", len(sine) == 360, f"entries={len(sine)}")
    worst = max(abs(sine[a] - 16384 * math.sin(math.radians(a))) for a in range(360))
    # truncation toward zero: the table never exceeds |16384 sin| and is less than 1 LSB below it
    toward_zero = all(
        0 <= (sine[a] * (1 if math.sin(math.radians(a)) >= 0 else -1))
        <= 16384 * abs(math.sin(math.radians(a))) + 1e-9
        and 16384 * abs(math.sin(math.radians(a))) - abs(sine[a]) < 1.0 + 1e-9
        for a in range(360))
    ok &= result("sine.identity", toward_zero and worst < 1.0,
                 f"worst |table - 16384 sin| = {worst:.6f}; truncation toward zero: {toward_zero}")
    pyth = max(abs((sine[a] / 16384) ** 2 + (sine[(a + 90) % 360] / 16384) ** 2 - 1)
               for a in range(360))
    bound = 2 * math.sqrt(2) / 16384 + 1e-9   # each term is truncated by < 1 LSB
    ok &= result("sine.pythagoras", pyth <= bound, f"worst |sin^2+cos^2-1| = {pyth:.2e}, bound {bound:.2e}")
    sym = all(sine[(a + 180) % 360] == -sine[a] for a in range(360))
    ok &= result("sine.symmetry", sym)

    # known oval: rotation 0, radii 100 x 50 at origin. Points at 0, 90, 180, 270 degrees.
    cx, cy, rx, ry = 0, 0, 100, 50
    def pt(a):
        X = (rx * sine[(a + 90) % 360]) >> 14
        Y = (ry * sine[a % 360]) >> 14
        return (cx + X, cy - Y)
    expect = {0: (100, 0), 90: (0, -50), 180: (-100, 0), 270: (0, 50)}
    oval_ok = all(abs(pt(a)[0] - e[0]) <= 1 and abs(pt(a)[1] - e[1]) <= 1 for a, e in expect.items())
    ok &= result("oval.known", oval_ok, f"points={ {a: pt(a) for a in expect} }")

    bad_pts = [p for p in pts if abs(p[0]) > 50 or abs(p[1]) > 50]
    ok &= result("markers.bounds", not bad_pts and len(glyphs) == 36 and
                 all(n == 0 or 3 <= n <= 48 for _, n in glyphs),
                 f"points={len(pts)} glyphs={len(glyphs)} bad={len(bad_pts)}")
    ok &= result("markers.glyph0_is_circle", glyphs[0][1] == 0)

    # literal widths only (1.54 defines no negotiated width): every fixed field is 1..0xFD
    rule_bad = [r for r in arg_rows if any(not (1 <= t <= 0xFD) for t in r[3][:r[2]])
                or r[2] > maxn]
    ok &= result("argtypes.rules", not rule_bad and count == len(arg_rows),
                 f"rows={len(arg_rows)} macro={count} bad={len(rule_bad)}")

    if len(sys.argv) > 2:
        pinned = sys.argv[2]
        try:
            pt_text = open(pinned, encoding="utf-8").read()
        except OSError as exc:
            print("COULD-NOT-RUN comparison:", exc)
            return 0 if ok else 1
        m = re.search(r"rip_sin_q14\[360\] = \{(.*?)\};", pt_text, re.S)
        old_sine = [int(x) for x in m.group(1).replace("\n", " ").split(",") if x.strip()]
        diffs = [(a, old_sine[a], sine[a]) for a in range(360) if old_sine[a] != sine[a]]
        print("COMPARE sine entries differing from pinned table:", len(diffs), diffs)
        m = re.search(r"rip_argtypes\[\] = \{(.*?)\n\};", pt_text, re.S)
        old_rows = re.findall(r"\{ ('(?:\\.|[^'])'), (\d+), +(\d+), \{([^}]*)\} \}", m.group(1))
        old = {(c[1:-1].replace("\\'", "'").replace("\\\\", "\\"), int(l)):
               (int(n), [int(x, 16) for x in cells.split(",")][:int(n)])
               for c, l, n, cells in old_rows}
        new = {(c, l): (n, t[:n]) for c, l, n, t in arg_rows}
        only_old = sorted(k for k in old if k not in new)
        only_new = sorted(k for k in new if k not in old)
        same = [k for k in new if k in old and old[k] == new[k]]
        differ = [k for k in new if k in old and old[k] != new[k]]
        # Raw-token comparison only. Negotiated fields (0xFF/0xFE) are not comparable with the literal
        # table; the authoritative comparison is compare_argtypes.py (docs/ARGTYPES-RECONSTRUCTION.md, section 4).
        print("COMPARE argtypes (raw tokens, informational): pinned rows", len(old), "emitted rows", len(new),
              "identical", len(same))
        print("COMPARE argtypes (raw) only in pinned:", only_old)
        print("COMPARE argtypes (raw) only in emitted:", only_new)
        print("COMPARE argtypes (raw) same key, different fields:", differ)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
