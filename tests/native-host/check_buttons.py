"""Checks RIP_BUTTON (|1U) of the 1.54 renderer on the host.

Usage: python -I check_buttons.py <harness.exe>
The scenes are our own. The places expected here were measured in RIPterm 1.54, which drew the same scenes (2026-12-27).
"""
import os
import re
import subprocess
import sys
import tempfile

W = 640
exe = os.path.abspath(sys.argv[1])
fails = 0
CLIP, SHADOW, ICON, PLAIN, BEVEL, MOUSE = 1, 32, 128, 256, 512, 1024
RED, PURPLE, WHITE, YELLOW, BLUE, GREEN = 4, 5, 15, 14, 9, 10     # face, picture, label, light, dark, corner


def m(*v):
    d = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    return "".join(d[n // 36] + d[n % 36] for n in v)


def style(orient, flags, bevel=0, w=0, h=0, flags2=0):
    return "1B" + m(w, h, orient, flags // 1296, flags % 1296, bevel, WHITE, 1, YELLOW, BLUE, RED, 0, flags2, 12, GREEN) + "000000"


def button(x0, y0, x1, y1, text="<>Hg<>", hotkey=0, chosen=0):
    return "1U" + m(x0, y0, x1, y1, hotkey) + str(chosen) + "0" + text


def draw(*commands):
    """Returns (colour numbers of the 350 source rows, mouse fields in frame rows)."""
    with tempfile.TemporaryDirectory() as d:
        p = os.path.join(d, "s.rip")
        with open(p, "wb") as f:
            f.write("".join("!|" + c + "\r\n" for c in ("*", "Y00000100", "c0F") + commands).encode())
        subprocess.run([exe, "--dump", d, p], capture_output=True)
        out = subprocess.run([exe, "--rects", "--plans", "whole", p], capture_output=True, text=True).stdout
        with open(p + ".fb", "rb") as f:
            fb = f.read()
    rows = [[max(0, v - 240) for v in fb[y * 8 // 7 * W:(y * 8 // 7 + 1) * W]] for y in range(350)]
    return rows, [tuple(map(int, r)) for r in re.findall(r"rect=(-?\d+),(-?\d+),(-?\d+),(-?\d+)", out)]


def box(rows, colours, x0=0, y0=0, x1=W, y1=350):
    at = [(x, y) for y in range(y0, y1) for x in range(x0, x1) if rows[y][x] in colours]
    return at and (min(a[0] for a in at), min(a[1] for a in at), max(a[0] for a in at), max(a[1] for a in at))


def check(name, got, want):
    global fails
    fails += got != want
    print("PASS " + name if got == want else f"FAIL {name}: {got}, expected {want}")


def field(x0, y0, x1, y1):
    return (x0, y0 * 8 // 7, x1, (y1 + 1) * 8 // 7 - 1)


# A 50 by 30 picture on the clipboard, kept as an icon too, and then a clean screen. The buttons are at row 104: like the
# picture's row 300 it is 6 past a multiple of 7. Elsewhere a kept picture can come out one row higher or lower.
PICTURE = ("S0105", "B" + m(10, 300, 59, 329), "1C" + m(10, 300, 59, 329) + "0", "1W0OWN.ICN", "E")
# Where the capitals of the label start, from the corner of a 50 by 30 button: beside it 8 pixels away.
LABEL = [(17, -13), (-24, 12), (17, 11), (57, 12), (17, 31)]
for name, flag, head in (("clipboard", CLIP, ""), ("icon", ICON, "OWN")):
    for o in range(5):
        for size, at in (("no size", (0, 0)), ("x1,y1 of its own", (300, 200))):
            rows, rects = draw(*PICTURE, style(o, flag | MOUSE), button(100, 104, *at, head + "<>Hg<>X^m"))
            check(f"1 {name}, {size}, side {o}: the size of the picture", box(rows, [PURPLE]), (100, 104, 149, 133))
            check(f"1 {name}, {size}, side {o}: the label", box(rows, [WHITE])[:2], (100 + LABEL[o][0], 104 + LABEL[o][1]))
            check(f"1 {name}, {size}, side {o}: the mouse field", rects, [field(100, 104, 149, 133)])
    rows, rects = draw(*PICTURE, style(2, flag | MOUSE | BEVEL, 3, 90, 20), button(100, 104, 0, 0, head + "<>Hg<>X"))
    check(f"2 {name}: not the size of the style", box(rows, [PURPLE]), (100, 104, 149, 133))
    check(f"2 {name}: the bevel is around it", box(rows, [YELLOW, BLUE, GREEN]), (97, 101, 152, 136))
    check(f"2 {name}: the mouse field has the bevel", rects, [field(97, 101, 152, 136)])
check("3 no clipboard, no button", draw(style(2, CLIP | MOUSE), button(100, 100, 200, 150, "<>Hg<>X"))[1], [])
rows, rects = draw(style(2, CLIP | BEVEL, 2), button(100, 100, 200, 150))
check("3 and nothing drawn", box(rows, range(1, 16)), [])

# As MajorBBS and Worldgroup write their title: no size anywhere, shadow, the box that was copied just before.
rows, _ = draw("S0101", "B" + m(12, 10, 625, 45), "1C" + m(13, 11, 624, 44) + "0", style(2, 33), button(13, 11, 0, 0, "<>          A Board Title         <>"))
l, t, r, b = box(rows, [WHITE])
check("4 the title is in the middle of the box", (abs(l + r - 637) <= 10, abs(t + b - 55) <= 2, t > 11), (True, True, True))

for o in range(5):
    rows, rects = draw(style(o, PLAIN | MOUSE), button(100, 100, 150, 130, "<>Hg<>X"))
    check(f"5 plain, side {o}", (box(rows, [RED, WHITE] if o == 2 else [RED]), box(rows, [WHITE])[:2], rects),
          ((100, 100, 149, 129), (100 + LABEL[o][0], 100 + LABEL[o][1]), [field(100, 100, 149, 129)]))
rows, rects = draw(style(1, PLAIN | MOUSE | BEVEL, 2), button(100, 60, 0, 0, "<><>X"))
check("6 a plain button without a size reaches back to the corner", (box(rows, [RED]), rects), ((0, 0, 99, 59), [(-2, -2, 101, 62 * 8 // 7 - 1)]))
rows, _ = draw(style(2, PLAIN | BEVEL | 16, 3), button(100, 100, 150, 130, "<><>"))
check("7 bevel and recess", [rows[115][x] for x in range(94, 101)], [0, BLUE, 0, YELLOW, YELLOW, YELLOW, RED])
check("7 on the other side", [rows[115][x] for x in range(149, 156)], [RED, BLUE, BLUE, BLUE, 0, YELLOW, 0])
rows, _ = draw(style(2, PLAIN | 32768 | 8), button(100, 100, 150, 130, "<><>"))
check("8 sunken and chisel", [rows[115][x] for x in (100, 101, 104, 105, 106, 144, 145, 149)], [BLUE, RED, BLUE, YELLOW, RED, BLUE, YELLOW, YELLOW])
rows, _ = draw(style(2, PLAIN | MOUSE | 2), button(100, 100, 150, 130, "<><>X", chosen=1))
check("9 drawn as chosen: inverted", rows[115][120], 15 - RED)
rows, _ = draw(style(2, PLAIN | MOUSE | 2048), button(100, 100, 150, 125, "<>Hg<>X", hotkey=ord("g")))
check("10 the hotkey is underlined", box(rows, [12]), (125, 119, 131, 119))
rows, rects = draw(style(2, ICON | MOUSE), button(100, 100, 0, 0, "NONE<>Hg<>X"))
check("11 a missing icon leaves a box with the label", (box(rows, [8]), box(rows, [WHITE]) != [], rects), ((100, 100, 131, 131), True, [field(100, 100, 131, 131)]))
rows, _ = draw("|".join(("*", "c1", "S024", "B" + m(10, 10, 30, 30), "X" + m(50) + "C", "C" + m(110, 110) + "A", "F" + m(110, 110) + "1")))
check("12 a last number one digit short", (rows[110][100], box(rows, [4], 0, 0, 40, 40) != [], box(rows, [4], 90, 90, 130, 130) != [], rows[12][50]), (1, True, True, 1))
print("FAILED" if fails else "ALL PASS", fails)
sys.exit(1 if fails else 0)
