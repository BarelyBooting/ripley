"""Row-mapping and text-window checks for the patched RIPlib (ri-render-1212, 2026-12-12).

Usage: python -I check_rowmap.py <harness.exe> [--out DIR]

RIPlib draws a 640x400 frame and scales every RIP y by 8/7 (scale_y). These checks pin the patch-layer
fixes that keep RIPterm 1.54's 350-line geometry intact in that frame (patches 1-7 in the ri-render section
of app/src/main/cpp/patches/riplib-provenance.cmake). Each check writes its own small document (no corpus
data), renders it with --dump and reads the framebuffer (palette slots 240..255).

Driven both ways on 2026-12-12: the harness built from ri-integrate-1212 (6a5f0d5) FAILS checks 1, 2 and 5
(text window, pixel rows, source-row line); the harness from ri-render-1212 passes all five. Checks 3 and 4
are guards that pass on both. Checks 6-11 (ri-render2-1212, patches 8-12) FAIL on the ri-touch-1212 (746989a)
harness and pass on ri-render2-1212. Checks 12-22 (patches 16-21, 2026-12-27) FAIL on the 0.9.2 harness except the
guard 15, and pass here. Lines are PASS / FAIL / COULD-NOT-RUN; exit 1 on any FAIL.
"""
import os
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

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

# ---- lines, flood fill, fill patterns and defaults (patches 16 to 21, issues #4 and #5) ----
# Expected values come from RIPterm 1.54 screens. Colours below are palette slots: slot = 240 + colour.
FULL = "|*"


def src(fb, x, y):
    """Colour at source row y (its first frame row)."""
    return fb[sc(y) * W + x] - 240


def lit(fb, colour):
    """Source pixels of one colour; a pixel counts only if every frame row of its source row has it."""
    out = set()
    for y in range(350):
        rows = range(sc(y), sc(y + 1))
        for x in range(W):
            if all(fb[r * W + x] == 240 + colour for r in rows):
                out.add((x, y))
    return out


def line_cmd(x0, y0, x1, y1):
    return "|L" + mn(x0) + mn(y0) + mn(x1) + mn(y1)


def down_line(x0, y0, x1, y1):
    """The rule under test, written again from its description: from the upper end down, ties step the minor axis."""
    if y1 < y0:
        x0, y0, x1, y1 = x1, y1, x0, y0
    dx, dy, step = abs(x1 - x0), y1 - y0, 1 if x0 <= x1 else -1
    out = set()
    for i in range(max(dx, dy) + 1):
        if dx >= dy:
            out.add((x0 + step * i, y0 + (2 * i * dy + dx) // (2 * dx) if dx else y0))
        else:
            out.add((x0 + step * ((2 * i * dx + dy) // (2 * dy)), y0 + i))
    return out


# 12. One line, both ways round, in every octant, with exact ties (slopes 1/2 and 3/2 among them).
bad = []
for i, (dx, dy) in enumerate([(40, 20), (20, 40), (-40, 20), (-20, 40), (37, 11), (-11, 37), (60, 4), (30, 30), (24, 36)]):
    want = down_line(300, 100, 300 + dx, 100 + dy)
    for way, ends in (("down", (300, 100, 300 + dx, 100 + dy)), ("up", (300 + dx, 100 + dy, 300, 100))):
        fb = render(f"line{i}{way}", [FULL, "|c0F", line_cmd(*ends)])
        if fb is None or lit(fb, 15) != want:
            bad.append((dx, dy, way))
report(not bad, "line direction: a line is the same pixels from either end", f"wrong: {bad}")

# 13. Issue #4, first cause. The outline is drawn first; then a black line runs beside it, one pixel to the right, given
#     from the bottom up. In RIPterm the two never share a pixel, so the outline stays closed and the fill stays inside.
#     Stepped from its first end, the black line cut single pixels out of the outline and the fill flooded the screen.
fb = render("leakline", [FULL, "|c0F", line_cmd(200, 50, 240, 130), line_cmd(240, 130, 160, 130), line_cmd(160, 130, 200, 50),
                         "|c00", line_cmd(241, 130, 201, 50), "|S010C", "|F" + mn(200) + mn(100) + "0F"])
if fb is None:
    report(None, "line leak", "harness failed")
else:
    red = lit(fb, 12)
    report(len(red) > 1000 and (400, 100) not in red, "line leak: a neighbouring line drawn bottom-up leaves the outline closed",
           f"{len(red)} filled, outside filled={(400, 100) in red}")

from make_synthetic import FILL_FIXTURES   # noqa: E402

fb = render("bezierleak", [ln[1:] for ln in FILL_FIXTURES["fill-bezier.rip"].decode().split("\r\n") if ln])
report(None if fb is None else src(fb, 200, 190) == 12 and src(fb, 20, 20) == 0,
       "bezier leak: a retouched Bezier outline stays closed", "" if fb is None else f"outside {src(fb, 20, 20)}")

# 14. Issue #4, second cause. An outline that stops one pixel short of the screen edge does not leak through the edge
#     column: seen on the right (outline to x 638) and on the left (outline from x 1).
for side, ends in (("right", (0, 150, 638, 150)), ("left", (1, 150, 639, 150))):
    fb = render("edge" + side, [FULL, "|c0F", line_cmd(*ends), "|S010C", "|F" + mn(300) + mn(200) + "0F"])
    if fb is None:
        report(None, f"edge column, {side}", "harness failed")
    else:
        report(src(fb, 300, 200) == 12 and src(fb, 300, 100) == 0, f"edge column, {side}: the fill stays below the line",
               f"below {src(fb, 300, 200)}, above {src(fb, 300, 100)}")

# 15. The edge rule must not close real gaps: a one-pixel hole away from the edge leaks, in RIPterm as here.
fb = render("innergap", [FULL, "|c0F", line_cmd(0, 150, 299, 150), line_cmd(301, 150, 639, 150), "|S010C", "|F" + mn(100) + mn(200) + "0F"])
if fb is None:
    report(None, "inner gap", "harness failed")
else:
    report(src(fb, 100, 100) == 12, "inner gap: a one-pixel hole inside the picture still lets the fill through", f"above {src(fb, 100, 100)}")

# 16. A fill crosses pixels that already have its colour, as long as the row holds something else (GARFIELD).
fb = render("samecolour", [FULL, "|c0F", "|R" + mn(100) + mn(100) + mn(200) + mn(160), "|c0C", line_cmd(150, 101, 150, 159),
                           "|S010C", "|F" + mn(120) + mn(130) + "0F"])
if fb is None:
    report(None, "same colour", "harness failed")
else:
    report(src(fb, 180, 130) == 12 and src(fb, 210, 130) == 0, "same colour: the fill crosses a line of its own colour",
           f"far side {src(fb, 180, 130)}, outside {src(fb, 210, 130)}")

# 17. Fill patterns, as bars and as flood fills: the 8x8 cell of each style, repeated from source row 0, column 0.
CELLS = {1: "FF FF FF FF FF FF FF FF", 2: "FF FF 00 00 FF FF 00 00", 3: "01 02 04 08 10 20 40 80", 4: "E0 C1 83 07 0E 1C 38 70",
         5: "F0 78 3C 1E 0F 87 C3 E1", 6: "A5 D2 69 B4 5A 2D 96 4B", 7: "FF 88 88 88 FF 88 88 88", 8: "81 42 24 18 18 24 42 81",
         9: "CC 33 CC 33 CC 33 CC 33", 10: "80 00 08 00 80 00 08 00", 11: "88 00 22 00 88 00 22 00",
         12: "21 92 4C 2C 2C 4C 92 21"}


def cell_errors(fb, cell, colour, x0, y0, x1, y1):
    rows = [int(b, 16) for b in cell.split()]
    return sum(1 for y in range(y0, y1 + 1) for r in range(sc(y), sc(y + 1)) for x in range(x0, x1 + 1)
               if fb[r * W + x] - 240 != (colour if rows[y & 7] & (0x80 >> (x & 7)) else 0))


for kind in ("bar", "fill"):
    wrong = {}
    for style, cell in CELLS.items():
        setup = "|s81422418182442810E" if style == 12 else "|S" + mn(style) + "0E"
        if kind == "bar":
            doc = [FULL, "|c0F", setup, "|B" + mn(101) + mn(53) + mn(170) + mn(100)]
        else:   # a white box; border and pattern background differ, so the pattern cannot stop its own fill
            doc = [FULL, "|c0F", "|R" + mn(100) + mn(52) + mn(171) + mn(101), setup, "|F" + mn(130) + mn(80) + "0F"]
        fb = render(f"pattern{kind}{style}", doc)
        n = -1 if fb is None else cell_errors(fb, cell, 14, 101, 53, 170, 100)
        if n:
            wrong[style] = n
    report(not wrong, f"fill patterns, {kind}: styles 1 to 12 match the RIPterm cells", f"wrong pixels by style: {wrong}")

# 18. Defaults: a fresh terminal draws and fills in colour 7, and |* puts both back to 7.
circle = "|C" + mn(400) + mn(100) + mn(20)
bar = "|B" + mn(100) + mn(100) + mn(140) + mn(120)
for label, first in (("fresh", []), ("after reset", ["|c0A", "|S0104", FULL])):
    fb = render("default" + label.replace(" ", ""), first + [bar, "|@" + mn(300) + mn(200) + "Hello"])
    if fb is None:
        report(None, f"default colour, {label}", "harness failed")
    else:
        text = {fb[y * W + x] - 240 for y in range(220, 250) for x in range(300, 345)} - {0, -240}   # -240: never drawn
        report(src(fb, 120, 110) == 7 and text == {7}, f"default colour, {label}: bar and text are colour 7", f"bar {src(fb, 120, 110)}, text {text}")
fb = render("defaultline", [line_cmd(10, 150, 300, 150)])
report(None if fb is None else src(fb, 50, 150) == 7, "default colour, fresh: a line is colour 7", "" if fb is None else f"line {src(fb, 50, 150)}")

# 19. From |* to the next |c, lines and outlines draw nothing; fills do, without their outline.
oval = "|o" + mn(250) + mn(40) + mn(40) + mn(25)
fb = render("nopen", ["|c0A", FULL, line_cmd(10, 150, 300, 150), circle, oval])
fb2 = render("pen", ["|c0A", FULL, "|c0A", line_cmd(10, 150, 300, 150), circle, oval])
if fb is None or fb2 is None:
    report(None, "no pen after reset", "harness failed")
else:
    a, b = {v - 240 for v in fb}, {v - 240 for v in fb2}
    report(a == {0, 7} and src(fb, 50, 150) == 0 and src(fb, 250, 40) == 7 and src(fb2, 50, 150) == 10 and 10 in b,
           "no pen after reset: lines wait for a colour, fills do not", f"colours without |c {sorted(a)}, with |c {sorted(b)}")

# 20. |W01 draws lines, rectangles and polygons in copy mode.
fb = render("writemode", [FULL, "|c0F", "|S0101", "|B" + mn(0) + mn(0) + mn(400) + mn(200), "|W01", "|c0A", line_cmd(10, 20, 300, 20),
                          "|R" + mn(10) + mn(40) + mn(60) + mn(60), "|P03" + "".join(mn(v) for v in (100, 40, 160, 40, 130, 80))])
if fb is None:
    report(None, "write mode", "harness failed")
else:
    got = [src(fb, 50, 20), src(fb, 30, 40), src(fb, 130, 40)]
    report(got == [10, 10, 10], "write mode: |W01 draws the plain colour over blue", f"line, rectangle, polygon {got}")

# 21. A button face is solid under any fill style.
fb = render("buttonface", [FULL, "|c0F", "|S0809", "|1B00000200M00305000F080700000F07000000", "|1U" + mn(100) + mn(100) + mn(200) + mn(150) + "0000<><>"])
if fb is None:
    report(None, "button face", "harness failed")
else:
    face = {src(fb, x, y) for x in range(110, 190) for y in range(110, 140)}
    report(face == {7}, "button face: solid under fill style 08", f"colours {sorted(face)}")

# 22. A bar ends on the last frame row of its last source row, in every phase of the 8/7 scale.
bad = []
for y1 in range(107, 114):
    fb = render(f"baredge{y1}", [FULL, "|c0F", "|S010E", "|B" + mn(100) + mn(100) + mn(120) + mn(y1)])
    rows = [] if fb is None else [y for y in range(H) if fb[y * W + 110] == 254]
    if not rows or rows[-1] != sc(y1 + 1) - 1:
        bad.append((y1, rows[-1:] ))
report(not bad, "bar bottom: ends with its source row", f"wrong: {bad}")

# 23. Bold letters: fills seeded where RIP title art seeds them stay inside (issue #3). The seeds are the corner of a stem,
#     the hook and the bowl of 'a', the bar of 'e', and both parts of '!'. Any one that misses floods the screen.
SEEDS = {"p": [(3, 26), (4, 5)], "a": [(3, 20), (20, 12)], "n": [(3, 26), (20, 5)], "E": [(3, 38), (15, 38)], "!": [(3, 30), (3, 2)],
         "l": [(3, 38), (3, 2)], "e": [(12, 15), (3, 15)]}
missed = []
for ch, seeds in SEEDS.items():
    for up, (sx, sy) in enumerate(seeds):
        ty = 100                                        # size 4 is 1:1; the baseline is 60 rows below the anchor (53 + 7)
        fb = render(f"bold{ord(ch)}{up}", [FULL, "|c0F", "|Y0A000400", "|@" + mn(300) + mn(ty) + ch.replace("!", "\\!"),
                                           "|S010C", "|F" + mn(300 + sx) + mn(ty + 60 - sy) + "0F"])
        if fb is None or src(fb, 20, 20) != 0 or src(fb, 300 + sx, ty + 60 - sy) != 12:
            missed.append((ch, sx, sy))
report(not missed, "Bold letters: common fill seeds stay inside the letter", f"missed (letter, x, height): {missed}")

print(f"PASS {results['PASS']}  FAIL {results['FAIL']}  COULD-NOT-RUN {results['COULD-NOT-RUN']}")
sys.exit(1 if results["FAIL"] or results["COULD-NOT-RUN"] else 0)
