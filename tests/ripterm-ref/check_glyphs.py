"""Per-glyph coverage check for the ten RIP stroke fonts of the stand-in data.

Usage: python -I check_glyphs.py <harness.exe> <ripley_standin_data.h> <outdir> [--plant]

Two layers, each reported PASS / FAIL, never merged:
  data    every glyph 0x21..0x7E of each font, decoded from the generated header: it has at least one stroke
          (no empty glyph), no point lies left of the origin or right of the advance by more than REACH, and
          every stroke starts with a move (no line from the previous glyph's pen position).
  render  each glyph is drawn alone at size 4 by the host harness in its own cell; the cell must hold ink
          (no vanished glyph) and its horizontal extent must equal the extent the decoded data predicts, within
          TOL (a stray stroke, a dropped stroke or a clipped glyph moves the extent).
--plant  proves the guard can fail: it damages the decoded data of 'M' in the first font (a point far to the
         right of the advance), blanks the render of 'n' in the second font, and the check must then FAIL
         on exactly those glyphs. Exit 1 on any FAIL, 0 on none.
"""
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from strings_common import mn, write_doc, render_host, scale_y   # noqa: E402

SLOTS = ["trip", "litt", "sans", "goth", "scri", "simp", "tscr", "lcom", "euro", "bold"]
TOL = 2          # render ink may differ from the data's own extents by this many pixels
REACH = 12       # a point further than this outside [0, advance] is a stray stroke (script faces overshoot a little)
BS = chr(92)


def load_fonts(header):
    text = open(header, encoding="utf-8").read()
    fonts = {}
    for slot in SLOTS:
        m = re.search(r"static const uint8_t bgi_font_%s\[\] = \{(.*?)\};" % slot, text, re.S)
        data = bytes(int(h, 16) for h in re.findall(r"0x([0-9A-Fa-f]{2})", m.group(1)))
        p = data.find(b"+")
        nc = data[p + 1] | (data[p + 2] << 8)
        first = data[p + 4]
        so = data[p + 5] | (data[p + 6] << 8)
        offs = [data[p + 16 + 2 * i] | (data[p + 17 + 2 * i] << 8) for i in range(nc)]
        widths = list(data[p + 16 + 2 * nc:p + 16 + 3 * nc])
        glyphs = {}
        for i in range(nc):
            k = p + so + offs[i]
            pts = []
            while True:
                b0, b1 = data[k], data[k + 1]
                k += 2
                op = ((b0 >> 6) & 2) | ((b1 >> 7) & 1)
                if op == 0:
                    break
                sx = (b0 & 0x7F) - 128 if b0 & 0x40 else (b0 & 0x7F)
                sy = (b1 & 0x7F) - 128 if b1 & 0x40 else (b1 & 0x7F)
                pts.append((op, sx, sy))
            glyphs[first + i] = (widths[i], pts)
        fonts[slot] = glyphs
    return fonts


def check_data(fonts, plant):
    fails, n = [], 0
    for fi, slot in enumerate(SLOTS):
        for code in range(0x21, 0x7F):
            adv, pts = fonts[slot][code]
            if plant and fi == 0 and code == ord("M"):
                pts = pts + [(3, adv + 40, 5)]
            n += 1
            why = None
            if not pts:
                why = "empty glyph"
            elif pts[0][0] != 2:
                why = "first op is not a move"
            else:
                xs = [x for _, x, _ in pts]
                if min(xs) < -REACH or max(xs) > adv + REACH:
                    why = "point more than %d outside [0, advance %d]: x %d..%d" % (REACH, adv, min(xs), max(xs))
            if why:
                fails.append("data  font %2d %-4s %r: %s" % (fi + 1, slot, chr(code), why))
    return n, fails


def check_render(harness, header, fonts, outdir, plant):
    fails, n = [], 0
    cw, ch = 64, 90
    for fi, slot in enumerate(SLOTS):
        codes = list(range(0x21, 0x7F))
        for half in range(5):
            part = codes[half * 20:(half + 1) * 20]   # every second cell only: no neighbour inside a window
            lines = ["!|*|c0F"]
            cells = []
            for i, code in enumerate(part):
                x = 4 + (i % 5) * 2 * cw
                y = 4 + (i // 5) * ch
                c = chr(code)
                if plant and fi == 1 and c == "n":
                    c = " "
                t = c.replace(BS, BS + BS).replace("!", BS + "!").replace("|", BS + "|")
                lines.append("!|Y" + mn(fi + 1) + "00" + "04" + "00|@" + mn(x) + mn(y * 7 // 8) + t)
                cells.append((code, x, y))
            doc = write_doc(os.path.join(outdir, "docs"), "g%d-%d" % (fi + 1, half), lines)
            im = render_host(harness, os.path.join(outdir, "out"), doc)
            for code, x, y in cells:
                adv, pts = fonts[slot][code]
                n += 1
                hy = scale_y(y * 7 // 8)   # the harness frame is 8/7 taller than the RIP coordinate
                box = im.bbox(x - cw + 1, x + cw - 1, hy, hy + ch)
                if box is None:
                    fails.append("render font %2d %-4s %r: no ink" % (fi + 1, slot, chr(code)))
                    continue
                xs = [px for _, px, _ in pts]
                lo, hi = x + min(xs), x + max(xs)
                if abs(box[0] - lo) > TOL or abs(box[1] - hi) > TOL:
                    fails.append("render font %2d %-4s %r: ink x %d..%d, data predicts %d..%d"
                                 % (fi + 1, slot, chr(code), box[0], box[1], lo, hi))
    return n, fails


def main():
    harness, header, outdir = sys.argv[1], sys.argv[2], sys.argv[3]
    plant = "--plant" in sys.argv
    fonts = load_fonts(header)
    dn, df = check_data(fonts, plant)
    rn, rf = check_render(harness, header, fonts, outdir, plant)
    for line in df + rf:
        print("FAIL", line)
    print("data:   %d glyphs checked, %d FAIL" % (dn, len(df)))
    print("render: %d glyphs checked, %d FAIL" % (rn, len(rf)))
    print("PASS" if not (df or rf) else "FAIL")
    return 1 if (df or rf) else 0


if __name__ == "__main__":
    sys.exit(main())
