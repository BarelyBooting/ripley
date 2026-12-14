"""Generate OUR OWN synthetic RIP documents for the second RIPterm 1.54 reference batch (2026-12-06).

Usage: python -I gen_batch2_docs.py <outdir>

P-series (strings, sizes, mouse, text window, viewport, bottom edge) reproduce the documents that were
run in RIPterm 1.54 (byte-identical to the private capture copies; hashes in the capture index).
Q-series were added after the first results: text direction glyph orientation, viewport absolute versus
relative origin, bitmap font 0 sizes, button styles with labels, primitives, fill patterns, write modes.
Nothing here comes from the private corpus. CRLF line ends, base-36 MegaNums.
"""
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from strings_common import mn, write_doc

S_UP, S_LO, S_DIG = "ABCDEFGHIJKLMNOP", "abcdefghijklmnop", "0123456789"


def ft(f, s, x, y, text, d=0):
    return "!|Y" + mn(f) + mn(d) + mn(s) + "00|@" + mn(x) + mn(y) + text


def strings_block(out, fonts, size, tops, step_rows, label):
    L = ["!|*|c0F"]
    for f, top in zip(fonts, tops):
        r1, r2, r3 = top, top + step_rows, top + 2 * step_rows
        L.append(ft(f, size, 10, r1, S_UP))
        L.append(ft(f, size, 330, r1, S_DIG))
        L.append(ft(f, size, 10, r2, S_LO))
        L.append(ft(f, size, 10, r3, "H"))
        L.append(ft(f, size, 200, r3, "p"))
    write_doc(out, label, L)


def size_block(out, sizes, label):
    L = ["!|*|c0F"]
    y = 6
    fac = {2: 0.667, 3: 0.75, 5: 1.333, 6: 1.667, 7: 2, 8: 2.5, 9: 3, 10: 4}
    for s in sizes:
        for f in (1, 6):
            h = int(22 * fac[s]) + 1
            A = y
            B = y + h + 10
            L.append(ft(f, s, 10, A, "H"))
            L.append(ft(f, s, 200, A, "II"))
            L.append(ft(f, s, 10, B, "IIIIIIIIII"))
            y = B + h + 10
    write_doc(out, label, L)


def main(out):
    # ---- P series (already captured) ----
    strings_block(out, [1, 2, 3, 4, 5], 1, [8, 64, 120, 176, 232], 18, "P1-size1-f01-05")
    strings_block(out, [6, 7, 8, 9], 1, [8, 64, 120, 176], 18, "P1-size1-f06-09")
    strings_block(out, [10], 1, [8], 34, "P1-size1-f10")
    strings_block(out, [1, 2, 3], 4, [8, 108, 208], 36, "P1-size4-f01-03")
    strings_block(out, [4, 5, 6], 4, [8, 108, 208], 36, "P1-size4-f04-06")
    strings_block(out, [7, 8, 9], 4, [8, 108, 208], 36, "P1-size4-f07-09")
    strings_block(out, [10], 4, [8], 36, "P1-size4-f10")
    size_block(out, [2, 3], "P3-sizes2-3")
    size_block(out, [5, 6], "P3-sizes5-6")
    size_block(out, [7, 8], "P3-sizes7-8")
    size_block(out, [9], "P3-size9")
    size_block(out, [10], "P3-size10")
    write_doc(out, "P4-mouse-button", ["!|*|c0F", "!|1M00" + mn(10) + mn(10) + mn(120) + mn(60) + "10" + "00000" + "Test",
                                        "!|1U" + mn(150) + mn(10) + mn(300) + mn(60) + "01" + "0" + "0" + "OK"])
    write_doc(out, "P4-textwindow", ["!|*|c0F", "!|w" + mn(0) + mn(0) + mn(39) + mn(20) + "1" + "0", "!|g" + mn(0) + mn(0),
                                      "HELLO TEXT WINDOW", "second line of raw text"])
    write_doc(out, "P5-viewport-prims", ["!|*|c0F", "!|v" + mn(100) + mn(100) + mn(300) + mn(200),
                                          "!|L" + mn(10) + mn(10) + mn(40) + mn(10), "!|C" + mn(20) + mn(40) + mn(10),
                                          "!|Y01000100|@" + mn(10) + mn(60) + "H"])
    write_doc(out, "P6-bottom-edge", ["!|*|c0F|S010F", "!|B" + mn(0) + mn(330) + mn(639) + mn(349),
                                       "!|S010E|B" + mn(0) + mn(350) + mn(639) + mn(399)])

    # ---- R series: size-4 strings short enough not to touch the screen edge or each other (the P1 size-4
    # strings of 16 capitals saturate the 326 px column limit). 8 capitals + 5 digits on one row, 8 lowercase below.
    def r_block(fonts, step, label):
        L = ["!|*|c0F"]
        y = 6
        for f in fonts:
            L.append(ft(f, 4, 8, y, "ABCDEFGH"))
            L.append(ft(f, 4, 330, y, "01234"))
            L.append(ft(f, 4, 8, y + step, "abcdefgh"))
            y += 2 * step + 4
        write_doc(out, label, L)
    r_block([1, 2, 3, 4], 40, "R1-size4-f01-04")
    r_block([5, 6, 7, 8], 40, "R1-size4-f05-08")
    r_block([9, 10], 66, "R1-size4-f09-10")

    # ---- Q1: text direction, glyph orientation. F, L, P are asymmetric, so the orientation shows.
    write_doc(out, "Q1-direction-glyphs", ["!|*|c0F",
        ft(1, 3, 10, 10, "FLP", 0),            # font 1 horizontal reference
        ft(1, 3, 100, 100, "FLP", 1),          # font 1 vertical
        ft(0, 2, 200, 10, "FLP", 0),           # font 0 horizontal reference
        ft(0, 2, 250, 100, "FLP", 1),          # font 0 vertical
        ft(3, 4, 400, 100, "FLP", 1),          # font 3 size 4 vertical
        ft(6, 2, 520, 100, "FLP", 1)])         # font 6 size 2 vertical

    # ---- Q2: viewport 200..400 x 100..220. Colours say which interpretation drew each primitive.
    # red bar and blue line are written in viewport-relative terms, green bar and cyan line in absolute terms.
    write_doc(out, "Q2-viewport-origin", ["!|*|c0F",
        "!|v" + mn(200) + mn(100) + mn(400) + mn(220),
        "!|c04|S0104|B" + mn(10) + mn(10) + mn(40) + mn(40),             # red   bar (relative reading: 210..240 x 110..140)
        "!|c02|S0102|B" + mn(210) + mn(110) + mn(240) + mn(140),         # green bar (absolute reading: 210..240 x 110..140)
        "!|c01|L" + mn(5) + mn(60) + mn(60) + mn(80),                    # blue  line (relative)
        "!|c03|L" + mn(205) + mn(160) + mn(260) + mn(180),               # cyan  line (absolute)
        "!|c0E|C" + mn(120) + mn(30) + mn(20),                           # yellow circle (relative: 320,130)
        "!|c05|C" + mn(300) + mn(170) + mn(20),                          # magenta circle (absolute)
        "!|c0C|L" + mn(0) + mn(160) + mn(639) + mn(160),                 # light red line across: clip in x, abs y=160 in the viewport
        "!|c0A|B" + mn(150) + mn(120) + mn(450) + mn(200),               # light green big bar: clip test (abs: all of 200..400 x 120..200)
        ft(1, 1, 5, 90, "REL") + "|c0F",
        "!|c0F" + "|Y01000100|@" + mn(210) + mn(200) + "ABS"])

    # ---- Q3: bitmap font 0 sizes 1..10
    write_doc(out, "Q3a-font0-sizes1-4", ["!|*|c0F", ft(0, 1, 10, 10, "HHHHHHHH"), ft(0, 2, 10, 30, "HHHHHHHH"),
                                           ft(0, 3, 10, 70, "HHHHHHHH"), ft(0, 4, 10, 130, "HHHHHHHH")])
    write_doc(out, "Q3b-font0-sizes5-7", ["!|*|c0F", ft(0, 5, 10, 10, "HHH"), ft(0, 6, 10, 70, "HHH"), ft(0, 7, 10, 150, "HHH")])
    write_doc(out, "Q3c-font0-sizes8-10", ["!|*|c0F", ft(0, 8, 10, 10, "HH"), ft(0, 9, 10, 90, "HH"), ft(0, 10, 10, 180, "HH")])
    # font 0 line of mixed text, for the width of a string and for the 0x80+ range
    write_doc(out, "Q3d-font0-string", ["!|*|c0F", ft(0, 1, 10, 10, "The quick brown fox jumps over the lazy dog 0123456789"),
                                         ft(0, 1, 10, 30, "ABCDEFGHIJKLMNOPQRSTUVWXYZ"), ft(0, 1, 10, 50, "abcdefghijklmnopqrstuvwxyz"),
                                         ft(0, 2, 10, 70, "Hello, World"), ft(0, 3, 10, 100, "Hello, World")])

    # ---- Q10: screen edges and the state a fresh session starts with. RIPterm's graphics area ends at row 335
    # above its status bar (P6 drew nothing at all: a bar to row 349 is refused or clipped away).
    E = ["!|*"]
    cols = [1, 2, 3, 4, 5, 6, 9, 14, 12]
    for c, y in zip(cols, [0, 100, 200, 300, 330, 335, 336, 340, 349]):
        E.append("!|c" + mn(c) + "|L" + mn(0) + mn(y) + mn(639) + mn(y))
    E.append("!|c0F|L" + mn(0) + mn(0) + mn(0) + mn(349))
    E.append("!|c0F|L" + mn(639) + mn(0) + mn(639) + mn(349))
    E.append("!|c0E|B" + mn(300) + mn(310) + mn(320) + mn(335))        # bar ending on row 335 (inside)
    E.append("!|c0D|B" + mn(400) + mn(320) + mn(420) + mn(349))        # bar crossing the status bar row
    write_doc(out, "Q10-edges", E)
    # no reset at the start: the state of a freshly started RIPterm (default draw colour, fill colour and style)
    write_doc(out, "Q10b-defaults", ["!|o" + mn(80) + mn(60) + mn(50) + mn(30), "!|B" + mn(200) + mn(30) + mn(300) + mn(90),
                                      "!|L" + mn(10) + mn(150) + mn(300) + mn(150), "!|C" + mn(400) + mn(60) + mn(30),
                                      "!|Y01000100|@" + mn(10) + mn(200) + "Hello"])
    # does RIP_RESET_WINDOWS restore the fill state? red solid fill, reset, then bar and filled oval with no S command
    write_doc(out, "Q10c-fillreset", ["!|c0A|S0104|B" + mn(10) + mn(10) + mn(60) + mn(60), "!|*",
                                       "!|B" + mn(100) + mn(10) + mn(150) + mn(60), "!|o" + mn(250) + mn(40) + mn(40) + mn(25),
                                       "!|L" + mn(10) + mn(150) + mn(300) + mn(150)])

    # ---- Q11: XOR write mode over existing pixels: line, rectangle, polygon, circle, bar, pixel, text.
    X = ["!|*|c0F|S0101|W00"]
    X.append("!|c01|S0101|B" + mn(10) + mn(10) + mn(630) + mn(60))                      # blue strip
    X.append("!|W01|c0A|L" + mn(10) + mn(20) + mn(630) + mn(20))                           # XOR line across the strip and over black
    X.append("!|W01|c0C|R" + mn(100) + mn(40) + mn(200) + mn(80))                          # XOR rectangle outline crossing the strip edge
    X.append("!|W01|c0E|C" + mn(300) + mn(50) + mn(30))                                    # XOR circle
    X.append("!|W01|c0D|S0103|B" + mn(400) + mn(40) + mn(500) + mn(80))                    # XOR bar (ignores the mode in RIPterm)
    X.append("!|W01|c0B|X" + mn(550) + mn(50) + "|X" + mn(551) + mn(30))                  # XOR pixels
    X.append("!|W01|c0F|Y01000100|@" + mn(20) + mn(100) + "XOR text")
    X.append("!|W01|c0A|P" + mn(4) + mn(300) + mn(120) + mn(400) + mn(120) + mn(350) + mn(200) + mn(300) + mn(120))   # XOR polygon outline
    write_doc(out, "Q11-xor-prims", X)

    # ---- Q4: buttons. Style: plain (256), mouse (1024). wid hgt 0 (size from the button command), label centre.
    def bstyle(flags, bev=2, orient=2, dfore=0, dback=8, bright=15, dark=8, surf=7, uline=14, corner=4, grp=0, flags2=0):
        return ("!|1B" + mn(0) + mn(0) + mn(orient) + mn(flags, 4) + mn(bev) + mn(dfore) + mn(dback) + mn(bright) + mn(dark) +
                mn(surf) + mn(grp) + mn(flags2) + mn(uline) + mn(corner) + "000000")

    def button(x0, y0, x1, y1, label, hot=0):
        return "!|1U" + mn(x0) + mn(y0) + mn(x1) + mn(y1) + mn(hot) + "0" + "0" + "<>" + label + "<>"
    L = ["!|*|c07|S0107|B" + mn(0) + mn(0) + mn(639) + mn(349), "!|Y00000100"]
    specs = [(256, "plain"), (256 + 512, "bevel"), (256 + 8, "chisel"), (256 + 32768, "sunken"), (256 + 16, "recess"), (256 + 32, "dropshadow")]
    for i, (fl, name) in enumerate(specs):
        L.append(bstyle(fl))
        col, row = i % 3, i // 3
        L.append(button(20 + col * 200, 20 + row * 80, 180 + col * 200, 70 + row * 80, name))
    # label orientation 0..4 around a plain button
    for o in range(5):
        L.append(bstyle(256, orient=o))
        L.append(button(20 + o * 120, 200, 100 + o * 120, 240, "L%d" % o))
    L.append(bstyle(256, orient=2))
    L.append("!|Y00000200")
    L.append(button(20, 290, 300, 330, "font0 size2"))
    write_doc(out, "Q4-buttons", L)
    write_doc(out, "Q4b-button-fierolike", ["!|*|c0F", "!|Y00000100", bstyle(256 + 32, bev=0, orient=2, dfore=15, dback=8, bright=15, dark=8, surf=1),
                                             button(40, 320, 600, 340, "Image was created with a test string")])

    # ---- Q5: primitives. Each in a 100x100 cell (RIPterm coordinates), colours exact EGA.
    P = ["!|*|c0F"]
    P.append("!|c0F|R" + mn(10) + mn(10) + mn(90) + mn(60))                                     # rectangle
    P.append("!|c0C|O" + mn(150) + mn(40) + mn(0) + mn(360) + mn(40) + mn(25))                  # oval
    P.append("!|c0A|o" + mn(250) + mn(40) + mn(40) + mn(25))                                    # filled oval
    P.append("!|c09|A" + mn(350) + mn(60) + mn(0) + mn(90) + mn(40))                            # arc 0..90
    P.append("!|c0E|I" + mn(450) + mn(60) + mn(0) + mn(90) + mn(40))                            # pie slice
    P.append("!|c0D|V" + mn(550) + mn(60) + mn(0) + mn(180) + mn(40) + mn(25))                  # oval arc
    P.append("!|c0B|i" + mn(50) + mn(160) + mn(0) + mn(270) + mn(40) + mn(25))                  # oval pie slice
    P.append("!|c0F|P" + mn(4) + mn(110) + mn(120) + mn(190) + mn(120) + mn(150) + mn(200) + mn(110) + mn(120))   # polygon (closed by 4 points back to start)
    P.append("!|c0C|S0104|p" + mn(4) + mn(210) + mn(120) + mn(290) + mn(120) + mn(250) + mn(200) + mn(210) + mn(120))  # filled polygon
    P.append("!|c0A|Z" + mn(310) + mn(200) + mn(340) + mn(120) + mn(380) + mn(220) + mn(420) + mn(130) + mn(20))  # bezier
    P.append("!|c0E|l" + mn(4) + mn(450) + mn(120) + mn(500) + mn(120) + mn(450) + mn(200) + mn(520) + mn(190))   # polyline
    P.append("!|c09|X" + mn(600) + mn(130) + "|X" + mn(601) + mn(131))                           # pixels
    P.append("!|c0F|=" + "00" + "0000" + "03" + "|L" + mn(10) + mn(250) + mn(200) + mn(250))     # thick line
    P.append("!|=" + "01" + "0000" + "01" + "|L" + mn(10) + mn(262) + mn(200) + mn(262))        # dotted line
    P.append("!|=" + "02" + "0000" + "01" + "|L" + mn(10) + mn(274) + mn(200) + mn(274))        # centre line
    P.append("!|=" + "03" + "0000" + "01" + "|L" + mn(10) + mn(286) + mn(200) + mn(286))        # dashed
    P.append("!|=" + "04" + "AAAA" + "01" + "|L" + mn(10) + mn(298) + mn(200) + mn(298))        # user pattern
    P.append("!|=" + "00" + "0000" + "01" + "|c0C|S0109|F" + mn(50) + mn(40) + "0F")           # flood fill inside the rectangle (border white)
    write_doc(out, "Q5-primitives", P)

    # fill patterns 0..11 and user pattern, 12 cells each a 40x30 bar
    F = ["!|*|c0F"]
    for i in range(12):
        x0, y0 = 10 + (i % 6) * 100, 10 + (i // 6) * 60
        F.append("!|S" + mn(i) + "0F|B" + mn(x0) + mn(y0) + mn(x0 + 80) + mn(y0 + 40))
    F.append("!|s" + "81" + "42" + "24" + "18" + "18" + "24" + "42" + "81" + "0E|B" + mn(10) + mn(140) + mn(90) + mn(180))
    F.append("!|S010F|B" + mn(110) + mn(140) + mn(190) + mn(180) + "|S0004|B" + mn(210) + mn(140) + mn(290) + mn(180))  # solid fill, then empty (bg colour)
    write_doc(out, "Q6-fillpatterns", F)

    # write modes: 0 copy, 1 xor (the spec: 00 copy, 01 XOR). Overlapping bars; colours exact.
    Wm = ["!|*|c0F"]
    for m in range(2):
        x = 20 + m * 200
        Wm.append("!|W00|S0101|B" + mn(x) + mn(20) + mn(x + 100) + mn(80))                  # blue base
        Wm.append("!|W" + mn(m) + "|c0A|S010C|B" + mn(x + 50) + mn(50) + mn(x + 150) + mn(110))   # light-red bar in mode m
        Wm.append("!|W" + mn(m) + "|c0F|L" + mn(x) + mn(130) + mn(x + 150) + mn(130))            # line over bg / over bar
        Wm.append("!|W00|c0F|Y01000100|@" + mn(x) + mn(150) + "M%d" % m)
    write_doc(out, "Q7-writemodes", Wm)

    # copy / paste regions: |1C get, |1P put with modes 0 copy 1 xor 2 or 3 and 4 not
    Cp = ["!|*|c0F"]
    Cp.append("!|c0E|S010E|B" + mn(10) + mn(10) + mn(50) + mn(40) + "|c0C|C" + mn(30) + mn(25) + mn(10))
    Cp.append("!|1C" + mn(10) + mn(10) + mn(50) + mn(40) + "0")
    for k, mode in enumerate(range(5)):
        Cp.append("!|c01|S0101|B" + mn(20 + k * 100) + mn(100) + mn(80 + k * 100) + mn(150))
        Cp.append("!|1P" + mn(30 + k * 100) + mn(110) + mn(mode) + "0")
    write_doc(out, "Q8-copypaste", Cp)

    # mouse region hit test target: region 100..200 x 100..150, other region below; click bytes are read back by the driver
    write_doc(out, "Q9-mouse-regions", ["!|*|c0F", "!|1K", "!|c0F|R" + mn(100) + mn(100) + mn(200) + mn(150),
        "!|1M00" + mn(100) + mn(100) + mn(200) + mn(150) + "10" + "00000" + "R0^M",
        "!|1M01" + mn(300) + mn(200) + mn(400) + mn(250) + "10" + "00000" + "R1^M",
        "!|c0E|R" + mn(300) + mn(200) + mn(400) + mn(250)])


if __name__ == "__main__":
    main(sys.argv[1])
