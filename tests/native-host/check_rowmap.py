"""Row-mapping and text-window checks for the patched RIPlib (ri-render-1212, 2026-12-12).

Usage: python -I check_rowmap.py <harness.exe> [--out DIR]

RIPlib draws a 640x400 frame and scales every RIP y by 8/7 (scale_y). These checks pin the patch-layer
fixes that keep RIPterm 1.54's 350-line geometry intact in that frame (patches 1-7 in the ri-render section
of app/src/main/cpp/patches/riplib-provenance.cmake). Each check writes its own small document (no corpus
data), renders it with --dump and reads the framebuffer (palette slots 240..255).

Driven both ways on 2026-12-12: the harness built from ri-integrate-1212 (6a5f0d5) FAILS checks 1, 2 and 5
(text window, pixel rows, source-row line); the harness from ri-render-1212 passes all five. Checks 3 and 4
are guards that pass on both. Checks 6-11 (ri-render2-1212, patches 8-12) FAIL on the ri-touch-1212 (746989a)
harness and pass on ri-render2-1212. Lines are PASS / FAIL / COULD-NOT-RUN; exit 1 on any FAIL.
"""
import os
import subprocess
import sys

OUT = "build/scratch/ripley-rowmap"
args = sys.argv[1:]
if "--out" in args:
    i = args.index("--out")
    OUT = args[i + 1]
    del args[i:i + 2]
HARNESS = os.path.abspath(args[0])
W, H = 640, 400
DIG = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"


def mn(v):
    return DIG[v // 36] + DIG[v % 36]


def render(name, lines):
    os.makedirs(OUT, exist_ok=True)
    p = os.path.join(OUT, name + ".rip")
    with open(p, "wb") as f:
        f.write("".join("!" + ln + "\r\n" for ln in lines).encode("latin1"))
    r = subprocess.run([HARNESS, "--dump", OUT, p], capture_output=True)
    fb = p + ".fb"
    if r.returncode not in (0, 1) or not os.path.exists(fb):
        return None
    return open(fb, "rb").read()


results = {"PASS": 0, "FAIL": 0, "COULD-NOT-RUN": 0}


def report(ok, label, detail):
    k = "COULD-NOT-RUN" if ok is None else ("PASS" if ok else "FAIL")
    results[k] += 1
    print(f"{k} {label}: {detail}")


# 1. Text window in character cells, and the LF of a command line's CR LF is not text: after the common
#    `w0010271610` (cells 0-79 x 36-42, bottom of the screen) and many command lines, the top-left block
#    must still hold palette slot 0 (240), not raw byte 0 (the old 80x16 black block).
fb = render("textwindow", ["|*", "|w0010271610"] + ["|c0F"] * 30)
if fb is None:
    report(None, "text window", "harness failed")
else:
    raw0 = sum(1 for y in range(0, 60) for x in range(0, 100) if fb[y * W + x] == 0)
    report(raw0 == 0, "text window: no raw-0 pixels in the top-left 100x60 after 30 command lines", f"{raw0} raw-0 pixels")

# 2. RIP_PIXEL covers every frame row of its source row: source row 6 owns frame rows 6 and 7.
fb = render("pixel", ["|*", "|c0F", "|X" + mn(100) + mn(6)])
if fb is None:
    report(None, "pixel rows", "harness failed")
else:
    got = [y for y in range(0, 20) if fb[y * W + 100] == 255]
    report(got == [6, 7], "pixel rows: X at source row 6 paints frame rows 6 and 7", f"rows {got}")

# 3. A diamond of four separate lines, closed in 350 lines, holds a flood fill: lines meeting diagonally
#    through the rows the 8/7 scale doubles must not let the fill out.
cx, cy, r = 320, 150, 40
pts = [(cx, cy - r), (cx + r, cy), (cx, cy + r), (cx - r, cy)]
lines = ["|*", "|c0F"]
for a, b in zip(pts, pts[1:] + pts[:1]):
    lines.append("|L" + mn(a[0]) + mn(a[1]) + mn(b[0]) + mn(b[1]))
lines += ["|S010E", "|F" + mn(cx) + mn(cy) + "0F"]
fb = render("diamond", lines)
if fb is None:
    report(None, "diamond fill", "harness failed")
else:
    filled = sum(1 for v in fb if v == 254)
    outside = sum(1 for y in range(H) for x in range(0, 200) if fb[y * W + x] == 254)
    report(outside == 0 and 0 < filled < 2 * r * r * 8 // 7 + 4 * r,
           "diamond fill: stays inside the outline", f"{filled} filled, {outside} left of x=200")

# 4. A sliver one source row high between two lines takes the fill only inside: two horizontal lines at
#    source rows 100 and 102 closed by verticals; seed in row 101 fills only frame rows of row 101.
lines = ["|*", "|c0F", "|L" + mn(100) + mn(100) + mn(200) + mn(100), "|L" + mn(100) + mn(102) + mn(200) + mn(102),
         "|L" + mn(100) + mn(100) + mn(100) + mn(102), "|L" + mn(200) + mn(100) + mn(200) + mn(102),
         "|S010E", "|F" + mn(150) + mn(101) + "0F"]
fb = render("sliver", lines)
if fb is None:
    report(None, "sliver fill", "harness failed")
else:
    rows = sorted({y for y in range(H) for x in range(0, W, 7) if fb[y * W + x] == 254})
    report(rows == [115], "sliver fill: seed in source row 101 fills frame row 115 only", f"rows {rows[:8]}{'...' if len(rows) > 8 else ''}")

# 5. A line is rasterised in source rows: a seed on a pixel of the 350-line line (as RIPterm draws it) is a
#    border pixel, so the fill does nothing. The seed is derived here: the first pixel of the source-row
#    line whose frame rows the old frame-row line (endpoints scaled, stepped in 400 rows) does not touch.
def bres(x0, y0, x1, y1):
    out, dx, dy = [], abs(x1 - x0), -abs(y1 - y0)
    sx, sy, err = (1 if x0 < x1 else -1), (1 if y0 < y1 else -1), abs(x1 - x0) - abs(y1 - y0)
    while True:
        out.append((x0, y0))
        if (x0, y0) == (x1, y1):
            return out
        e2 = 2 * err
        if e2 >= dy:
            err += dy; x0 += sx
        if e2 <= dx:
            err += dx; y0 += sy


def sc(y):
    return (y * 8) // 7


src = bres(100, 100, 300, 130)
old = set(bres(100, sc(100), 300, sc(130)))
seed = next(((x, y) for x, y in src if not any((x, r) in old for r in range(sc(y), sc(y + 1)))), None)
if seed is None:
    report(None, "source-row line", "no distinguishing pixel (population empty)")
else:
    fb = render("lineseed", ["|*", "|c0F", "|L" + mn(100) + mn(100) + mn(300) + mn(130),
                             "|S010E", "|F" + mn(seed[0]) + mn(seed[1]) + "0F"])
    if fb is None:
        report(None, "source-row line", "harness failed")
    else:
        filled = sum(1 for v in fb if v == 254)
        report(filled == 0, f"source-row line: seed {seed} on the 350-line line is a border pixel", f"{filled} filled")

# 6. RIP_BEZIER draws <cnt> straight segments (1.54 spec, 2.2-curves.md). One segment between (100,200) and
#    (300,200) is a straight line on source row 200 whatever the control points; RIPlib's adaptive curve
#    bulged up toward the controls at row 100.
fb = render("bezier1", ["|*", "|c0F", "|Z" + mn(100) + mn(200) + mn(100) + mn(100) + mn(300) + mn(100) + mn(300) + mn(200) + mn(1)])
if fb is None:
    report(None, "bezier count", "harness failed")
else:
    above = sum(1 for y in range(0, sc(200)) for x in range(W) if fb[y * W + x] == 255)
    on = fb[sc(200) * W + 200] == 255
    report(above == 0 and on, "bezier count: cnt=1 is one straight segment on row 200", f"{above} lit pixels above, mid lit={on}")

# 7. RIP_BEZIER interior points truncate just below exact integers, ends exact (RIPterm 1.54 capture, DRAGON02
#    with W00, prefix 198: the vertical curve Z7Z2O7Z2L7Z2I7Z2F1E lies on x 286 between its end points at
#    x 287). Source rows 89..95 must be lit at x 286 and not at x 287.
fb = render("bezier286", ["|*", "|c0F", "|Z7Z2O7Z2L7Z2I7Z2F1E"])
if fb is None:
    report(None, "bezier truncation", "harness failed")
else:
    c286 = [y for y in range(89, 96) if fb[sc(y) * W + 286] == 255]
    c287 = [y for y in range(89, 96) if fb[sc(y) * W + 287] == 255]
    report(len(c286) == 7 and not c287, "bezier truncation: x=287 curve drawn on x 286 in rows 89-95", f"x286 rows {c286}, x287 rows {c287}")

# 8. RIP_BUTTON labels use the current stroke font (RIPterm 1.54 captures MSG5, DRAGON02): with Triplex
#    size 4 the label 'I' is taller than any glyph of the 8x16 bitmap font RIPlib used.
fb = render("buttonfont", ["|*", "|1B000002007C030F000F080700000F07000000", "|Y01000400",
                           "|1U" + mn(100) + mn(100) + mn(300) + mn(200) + "0000<>I<>"])
if fb is None:
    report(None, "button label font", "harness failed")
else:
    rows = [y for y in range(sc(110), sc(190)) if any(fb[y * W + x] == 255 for x in range(150, 250))]
    report(len(rows) > 20, "button label font: Triplex size 4 label is a stroke glyph", f"{len(rows)} ink rows")

# 9. A thick RIP_LINE (thickness 3) is three 1-pixel lines offset -1, 0, +1 across the major axis, in source
#    rows (BGI; techspecs 2.1). An x-major line from (100,100) lights x=100 in source rows 99-101 and nothing
#    at x=99; RIPlib's 3x3 brush lit x=99 and erased neighbouring outlines (DRAGON02 fill 375).
fb = render("thickline", ["|*", "|c0F", "|=00000003", "|L" + mn(100) + mn(100) + mn(113) + mn(104)])
if fb is None:
    report(None, "thick line", "harness failed")
else:
    rows = [y for y in range(95, 106) if fb[sc(y) * W + 100] == 255]
    left = sum(1 for y in range(H) if fb[y * W + 99] == 255)
    report(rows == [99, 100, 101] and left == 0, "thick line: three offset lines, no brush past the end", f"x=100 source rows {rows}, x=99 lit {left}")

# 10. RIP_BUTTON <orient> 03 puts the label right of the button, and flags2 bit 2 draws the hotkey character in
#     <uline_col> (1.54 spec 4.2; RIPterm MAIN5 capture: yellow "C" beside the button). Style from MAIN5 with
#     surface 07, dfore 0F, uline 0E; button 100..130 x 100..124; label "C", hotkey 'C' (1V).
fb = render("buttonorient", ["|*", "|1B00000301DY030F000F080700020E07000000", "|Y01000300",
                             "|1U" + mn(100) + mn(100) + mn(130) + mn(124) + "1V00<>C<>C^M"])
if fb is None:
    report(None, "button orientation", "harness failed")
else:
    yel = [(x, y) for y in range(sc(95), sc(130)) for x in range(90, 200) if fb[y * W + x] == 254]
    inside = sum(1 for (x, y) in yel if x <= 130)
    report(len(yel) > 20 and inside == 0, "button orientation: hotkey label right of the button, in uline colour",
           f"{len(yel)} yellow px, {inside} on the button, min x {min((x for x, _ in yel), default=None)}")

# 11. RIP_BEZIER honours thickness 3 (1.54 spec 2.2): a one-segment curve on source row 200 with =00000003 lights
#     source rows 199-201 at its middle (GARFIELD outline curves).
fb = render("bezierthick", ["|*", "|c0F", "|=00000003", "|Z" + mn(100) + mn(200) + mn(100) + mn(100) + mn(300) + mn(100) + mn(300) + mn(200) + mn(1)])
if fb is None:
    report(None, "bezier thickness", "harness failed")
else:
    rows = [y for y in range(195, 206) if fb[sc(y) * W + 200] == 255]
    report(rows == [199, 200, 201], "bezier thickness: thickness 3 curve covers three source rows", f"rows {rows}")

print(f"PASS {results['PASS']}  FAIL {results['FAIL']}  COULD-NOT-RUN {results['COULD-NOT-RUN']}")
sys.exit(1 if results["FAIL"] or results["COULD-NOT-RUN"] else 0)
