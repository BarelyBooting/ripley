"""Measure the host harness against the RIPterm 1.54 reference numbers (D-029, 2026-12-06).

Usage: python -I measure_ref.py <harness.exe> [--out DIR]

The reference numbers are the measurements in docs/RIPTERM-REFERENCE-2026-12-06.md (our own synthetic
documents run in RIPterm 1.54, captures outside the repo). This script writes equivalent documents
(its own text, nothing from the corpus), renders them with the harness, and compares.

Each line is PASS, FAIL or INFO. INFO lines record a measurement with no agreed expected value
(open questions); they never count as a pass. Exit 0 only if no line is FAIL.

Frame note: RIPlib renders a 640x400 frame and scales every y by 8/7 (ripscrip.c scale_y), RIPterm
renders 640x350. Anchors below are converted with scale_y; only x measurements, sizes, and offsets
from the scaled anchor are compared.
"""
import os
import subprocess
import sys

OUT = os.environ.get("RIPLEY_SCRATCH", "build/scratch/ripley-fm2") + "/measure"
args = sys.argv[1:]
if "--out" in args:
    i = args.index("--out")
    OUT = args[i + 1]
    del args[i:i + 2]
HARNESS = args[0]

DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"


def mn(n, w=2):
    s = ""
    for _ in range(w):
        s = DIGITS[n % 36] + s
        n //= 36
    return s


def scale_y(y):
    return (y * 8) // 7


def render(name, lines):
    os.makedirs(OUT, exist_ok=True)
    path = os.path.join(OUT, name + ".rip")
    with open(path, "w", newline="") as f:
        for ln in lines:
            f.write(ln + "\r\n")
    p = subprocess.run([HARNESS, "--dump", OUT, path], capture_output=True, text=True)
    if p.returncode not in (0, 1):
        raise SystemExit("harness failed: " + p.stdout + p.stderr)
    return read_ppm(os.path.join(OUT, name + ".rip.ppm"))


def read_ppm(path):
    data = open(path, "rb").read()
    parts = data.split(b"\n", 3)
    w, h = map(int, parts[1].split())
    return w, h, parts[3]


def px(img, x, y):
    w, h, d = img
    o = (y * w + x) * 3
    return d[o], d[o + 1], d[o + 2]


def ink(img, x0, x1, y0, y1):
    """Bounding box (xmin, xmax, ymin, ymax) of pixels with r+g+b > 150, or None."""
    w, h, d = img
    xs, ys = [], []
    for y in range(max(y0, 0), min(y1, h)):
        for x in range(max(x0, 0), min(x1, w)):
            o = (y * w + x) * 3
            if d[o] + d[o + 1] + d[o + 2] > 150:
                xs.append(x)
                ys.append(y)
    if not xs:
        return None
    return min(xs), max(xs), min(ys), max(ys)


def runs(img, y0, y1, x0=0, x1=640):
    cols = [False] * 640
    for x in range(x0, x1):
        if ink(img, x, x + 1, y0, y1):
            cols[x] = True
    out, start = [], None
    for x in range(640):
        if cols[x] and start is None:
            start = x
        if not cols[x] and start is not None:
            out.append((start, x - 1))
            start = None
    return out


results = []


def report(status, label, got, expected, note=""):
    results.append(status)
    print(f"{status:4s} {label}: got {got}; reference {expected}" + (f"  [{note}]" if note else ""))


def check(label, got, expected, note=""):
    report("PASS" if got == expected else "FAIL", label, got, expected, note)


# ---- advance of 'I' (items 2 and 3) -----------------------------------------------------------
# RIPterm 1.54, two-length difference: advance = (ink width of 10 glyphs - ink width of 2 glyphs) / 8.
ADV1 = {1: 6, 2: 3, 3: 3, 4: 11, 5: 9, 6: 2, 7: 9, 8: 7, 9: 3, 10: 9}
ADV4 = {1: 10, 2: 5, 3: 6, 4: 19, 6: 4}
FONTNAME = {1: "Triplex", 2: "Small", 3: "Sans", 4: "Gothic", 5: "Script", 6: "Simplex",
            7: "Triplex Script", 8: "Complex", 9: "European", 10: "Bold"}
ADV = {}
INKH = {}


def advance(font, size):
    y = scale_y(200)
    img = render(f"adv-f{font}-s{size}", [
        "!|*|c0F",
        f"!|Y{mn(font)}00{mn(size)}00|@{mn(10)}{mn(200)}II",
        f"!|Y{mn(font)}00{mn(size)}00|@{mn(300)}{mn(200)}IIIIIIIIII",
    ])
    a = ink(img, 0, 290, 0, 400)
    b = ink(img, 290, 640, 0, 400)
    if a is None or b is None:
        return None, None
    wa, wb = a[1] - a[0] + 1, b[1] - b[0] + 1
    return (wb - wa) / 8, b[3] - b[2] + 1


for f, ref in ADV1.items():
    got, h = advance(f, 1)
    ADV[(f, 1)] = got
    INKH[(f, 1)] = h
    check(f"advance of I, size 1, font {f:2d} {FONTNAME[f]}", got, float(ref))
for f, ref in ADV4.items():
    got, h = advance(f, 4)
    ADV[(f, 4)] = got
    INKH[(f, 4)] = h
    check(f"advance of I, size 4, font {f:2d} {FONTNAME[f]}", got, float(ref))

# ---- stroke size scale (item 2) -----------------------------------------------------------------
# RIPterm: font 1 pitch 6 (size 1) and 10 (size 4); ratio 1.67. Ink heights 13 and 22 (ratio 1.69).
# The advance check above already pins pitch. The ink-height ratio is the scale itself.
for f in (1, 6):
    h1, h4 = INKH.get((f, 1)), INKH.get((f, 4))
    if h1 and h4:
        ratio = h4 / h1
        report("PASS" if 1.5 <= ratio <= 1.8 else "FAIL",
               f"ink height ratio size4/size1, font {f}", f"{h1} -> {h4} = {ratio:.2f}",
               "1.67 to 1.69 (13 -> 22 for Triplex)")
        print(f"     ink height absolute, font {f}: size 1 {h1} px, size 4 {h4} px "
              f"(RIPterm Triplex I: 13 and 22; stand-in glyph height is not matched, see docs)")

# ---- stroke text vertical anchor (V1) ---------------------------------------------------------------
# RIPterm 1.54, measured 2026-12-06 with two anchors (y 40 and 190) per font and size, one font per column
# so rows cannot overlap (measurements-v1-anchor-2026-12-06.txt): the ink bottom row of `I` (its baseline)
# is the anchor row plus trunc((org_to_cap + |org_to_dec|) x charsize factor); identical at both anchors.
# An earlier European and Bold size-1 figure (27) was an analysis-band artefact, see docs/FONT-METRICS.md 12.
V1_BOTTOM = {
    1: {1: 18, 2: 5, 3: 19, 4: 19, 5: 22, 6: 21, 7: 18, 8: 21, 9: 33, 10: 36},
    4: {1: 31, 2: 9, 3: 32, 4: 32, 5: 37, 6: 35, 7: 31, 8: 35, 9: 55, 10: 60},
}


def v1_measure(size):
    got = {}
    lines = ["!|*|c0F"]
    for f in range(1, 11):
        x = 8 + 62 * (f - 1)
        for y in (40, 190):
            lines.append(f"!|Y{mn(f)}00{mn(size)}00|@{mn(x)}{mn(y)}II")
    img = render(f"v1-s{size}", lines)
    for f in range(1, 11):
        x = 8 + 62 * (f - 1)
        for y in (40, 190):
            b = ink(img, x - 4, x + 58, scale_y(y) - 100, scale_y(y) + 100)
            got[(f, y)] = ((7 * (b[3] + 1) + 7) // 8 - 1 - y) if b else None   # source row of the bottom ink frame row (RIPterm figures are 350-line rows)
    return got


v1_mism = 0
for size in (1, 4):
    got = v1_measure(size)
    for f in range(1, 11):
        for y in (40, 190):
            exp = V1_BOTTOM[size][f]
            if got[(f, y)] != exp:
                v1_mism += 1
                report("FAIL", f"stroke baseline row minus anchor row, size {size}, font {f}, anchor {y}", got[(f, y)], exp)
    print(f"     stroke vertical anchor size {size}: {sum(1 for k, v in got.items() if v == V1_BOTTOM[size][k[0]])} of 20 equal RIPterm")
    if all(got[(f, y)] == V1_BOTTOM[size][f] for f in range(1, 11) for y in (40, 190)):
        report("PASS", f"stroke baseline row minus anchor row, size {size}, all 10 fonts, both anchors", "20 of 20", "20 of 20")
    # Planted wrong expectation: the comparison must fail on every entry, or it could not have caught anything.
    planted = sum(1 for f in range(1, 11) for y in (40, 190) if got[(f, y)] != V1_BOTTOM[size][f] + 1)
    report("PASS" if planted == 20 else "FAIL", f"planted expectation (+1 row) is detected, size {size}", f"{planted} of 20 differ", "20 of 20")

# ---- font 0 (item 1) -----------------------------------------------------------------------------
for size, ay, ref_pitch, ref_h in ((1, 10, 8, 7), (2, 120, 16, 14)):
    img = render(f"font0-s{size}", ["!|*|c0F", f"!|Y00000{size}00|@{mn(10)}{mn(ay)}HHHHHHHH"])
    top = scale_y(ay)
    box = ink(img, 0, 640, 0, 400)
    rr = runs(img, 0, 400)
    pitch = sorted(b[0] - a[0] for a, b in zip(rr, rr[1:]))[len(rr) // 2] if len(rr) > 1 else None
    check(f"font 0 size {size} pitch", pitch, ref_pitch)
    check(f"font 0 size {size} ink rows", box[3] - box[2] + 1 if box else None, ref_h)
    check(f"font 0 size {size} ink top minus anchor row", box[2] - top if box else None, 0,
          f"anchor {ay} -> row {top}")

# ---- palette (item 4) -----------------------------------------------------------------------------
# RIPterm: R = 85*b5 + 170*b2, G = 85*b4 + 170*b1, B = 85*b3 + 170*b0 (64 of 64).
bad = []
total = 0
for blk in range(4):
    lines = ["!|*|c0F"]
    for c in range(16):
        lines.append(f"!|a{mn(c)}{mn(blk * 16 + c)}")
    for c in range(16):
        x = 10 + c * 38
        lines.append(f"!|S01{mn(c)}|B{mn(x)}{mn(100)}{mn(x + 30)}{mn(200)}")
    img = render(f"palette-{blk}", lines)
    for c in range(16):
        m = blk * 16 + c
        e = ((85 * ((m >> 5) & 1) + 170 * ((m >> 2) & 1)),
             (85 * ((m >> 4) & 1) + 170 * ((m >> 1) & 1)),
             (85 * ((m >> 3) & 1) + 170 * (m & 1)))
        g = px(img, 10 + c * 38 + 15, scale_y(150))
        total += 1
        if g != e:
            bad.append((m, g, e))
check("palette master entries equal to the RIPterm formula", f"{total - len(bad)} of {total}", f"{total} of {total}",
      "first mismatches " + ", ".join(f"{m}:{g}!={e}" for m, g, e in bad[:2]) if bad else "")

# ---- region text justify (item 5) -------------------------------------------------------------------
img = render("region", ["!|*|c0F", f"!|1T{mn(10)}{mn(20)}{mn(310)}{mn(120)}00",
                        "!|1t0AAAA BBB CCCC DD", "!|1t1EEE FFFF GG HHHHH", "!|1E"])
y0 = scale_y(20)
l1 = ink(img, 0, 640, y0, y0 + 16)
l2 = ink(img, 0, 640, y0 + 16, y0 + 32)
check("region text justify 0: right end of ink", l1[1] if l1 else None, 136, "RIPterm 10..136")
check("region text justify 1: right end of ink", l2[1] if l2 else None, 310, "RIPterm 10..310")

# Justify 1 edge cases: equal spacing within one pixel, line end on x1, a one-word line and a line
# that is already too wide are left as justify 0 draws them.
img = render("region-h", ["!|*|c0F", f"!|1T{mn(10)}{mn(20)}{mn(310)}{mn(120)}00", "!|1t1H H H H H H", "!|1E"])
rr = runs(img, y0, y0 + 16)
starts = [r[0] for r in rr]
steps = [b - a for a, b in zip(starts, starts[1:])]
check("justify 1: six one-letter words, word-to-word steps differ by at most 1 px",
      (max(steps) - min(steps) <= 1) if steps else None, True, f"steps {steps}")
check("justify 1: six one-letter words, first and last ink", (rr[0][0], rr[-1][1]) if rr else None, (11, 310),
      "first is x0 + 1: the 16-row cell's H starts at its column 1")
one0 = render("region-one0", ["!|*|c0F", f"!|1T{mn(10)}{mn(20)}{mn(310)}{mn(120)}00", "!|1t0HHHH", "!|1E"])
one1 = render("region-one1", ["!|*|c0F", f"!|1T{mn(10)}{mn(20)}{mn(310)}{mn(120)}00", "!|1t1HHHH", "!|1E"])
check("justify 1: one-word line equals justify 0", one0[2] == one1[2], True)
long0 = render("region-long0", ["!|*|c0F", f"!|1T{mn(10)}{mn(20)}{mn(60)}{mn(120)}00", "!|1t0HHHHH HHHHH HHHHH", "!|1E"])
long1 = render("region-long1", ["!|*|c0F", f"!|1T{mn(10)}{mn(20)}{mn(60)}{mn(120)}00", "!|1t1HHHHH HHHHH HHHHH", "!|1E"])
check("justify 1: line wider than the region equals justify 0", long0[2] == long1[2], True)

# ---- viewport (item 6): records only ---------------------------------------------------------------------
img = render("vp-h3", ["!|*|c0F|S010F", f"!|v{mn(100)}{mn(100)}{mn(300)}{mn(200)}", f"!|B{mn(10)}{mn(10)}{mn(40)}{mn(40)}"])
b3 = ink(img, 0, 640, 0, 400)
img = render("vp-h", ["!|*|c0F|S010F", f"!|v{mn(100)}{mn(100)}{mn(300)}{mn(200)}", f"!|B{mn(50)}{mn(50)}{mn(400)}{mn(250)}"])
bh = ink(img, 0, 640, 0, 400)
report("INFO", "viewport 100..300 x 100..200, bar 10..40 (relative-origin test)",
       f"ink bbox {b3}", "RIPterm (110,140,110,140) = relative; absolute reading = no ink",
       "y rows scaled by 8/7 in RIPlib")
report("INFO", "viewport 100..300 x 100..200, bar 50..400 x 50..250",
       f"ink bbox {bh}", "RIPterm (150,300,150,200) = relative; absolute reading = (100,300,100,200)",
       "y rows scaled by 8/7 in RIPlib")

fails = results.count("FAIL")
print(f"PASS {results.count('PASS')}  FAIL {fails}  INFO {results.count('INFO')}")
sys.exit(1 if fails else 0)
