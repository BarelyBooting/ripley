"""Batch C: viewport offsets per primitive, arc ends, thick rings, filled shapes, pattern phase, write modes, flood fill."""
from ripscene import Scene, num
from scenes_b import S1, u, NOTEXT
def ang(s, ch, x, y, a0, a1, *r): return s.raw(ch + s.xy(x, y) + num(a0, 2) + num(a1, 2) + s.xy(*r))
s = S1()                                     # c1: everything inside a viewport at (100,60); cell i at 40-pixel pitch
s.cmd("v", 100, 60, 600, 440)
def prims(s):
    yield lambda x, y: s.cmd("X", x + 5, y + 5)
    yield lambda x, y: s.cmd("L", x, y, x + 20, y + 10)
    yield lambda x, y: s.style(0, 3).cmd("L", x, y, x + 20, y + 10).style()
    yield lambda x, y: s.style(4, 1, 0xF0F0).cmd("L", x, y, x + 20, y + 10).style()
    yield lambda x, y: s.cmd("R", x, y, x + 20, y + 10)
    yield lambda x, y: s.cmd("B", x, y, x + 20, y + 10)
    yield lambda x, y: s.cmd("K", x, y, x + 20, y + 10)
    yield lambda x, y: s.cmd("C", x + 10, y + 10, 10)
    yield lambda x, y: s.cmd("G", x + 10, y + 10, 10)
    yield lambda x, y: ang(s, "A", x + 10, y + 10, 0, 360, 10)
    yield lambda x, y: ang(s, "O", x + 10, y + 10, 0, 360, 10, 10)
    yield lambda x, y: ang(s, "V", x + 10, y + 10, 0, 360, 10, 10)
    yield lambda x, y: s.cmd("o", x + 10, y + 10, 10, 10)
    yield lambda x, y: ang(s, "I", x, y + 10, 0, 90, 10)
    yield lambda x, y: ang(s, "i", x, y + 10, 0, 90, 10, 10)
    yield lambda x, y: s.raw("P03" + s.xy(x, y, x + 20, y, x, y + 20))
    yield lambda x, y: s.raw("p03" + s.xy(x, y, x + 20, y, x, y + 20))
    yield lambda x, y: s.raw("l03" + s.xy(x, y, x + 20, y, x, y + 20))
    yield lambda x, y: s.raw("U" + s.xy(x, y, x + 20, y + 20) + "05")
    yield lambda x, y: s.raw("u" + s.xy(x, y, x + 20, y + 20) + "05")
    yield lambda x, y: s.raw("Z" + s.xy(x, y, x + 20, y, x + 20, y + 20, x, y + 20) + "0A")
    yield lambda x, y: s.raw("z020A" + s.xy(x, y) + "0" + s.xy(x + 20, y) + "1" + s.xy(x + 20, y + 20, x + 10, y + 20, x, y + 20))
    yield lambda x, y: s.raw("t020A" + s.xy(x, y) + "0" + s.xy(x + 20, y) + "1" + s.xy(x + 20, y + 20, x + 10, y + 20, x, y + 20))
    yield lambda x, y: s.raw("x020A" + s.xy(x, y) + "0" + s.xy(x + 20, y) + "1" + s.xy(x + 20, y + 20, x + 10, y + 20, x, y + 20))
    yield lambda x, y: s.cmd("R", x, y, x + 20, y + 20).raw("F" + s.xy(x + 5, y + 5) + s.n(s.cc))
    yield lambda x, y: s.style(0, 3).cmd("C", x + 10, y + 10, 10).style()
    yield lambda x, y: s.style(0, 3).cmd("R", x, y, x + 20, y + 10).style()
    yield lambda x, y: s.raw("@" + s.xy(x, y) + "Ab")
    yield lambda x, y: s.cmd("m", x, y).raw("TAb")
N = len(list(prims(s)))
for i, f in enumerate(prims(s)):
    s.cc = 60 + i
    s.color(60 + i).fill(1, 100 + i)
    f(i % 10 * 40 + 10, i // 10 * 60 + 10)
s.save("c1_viewrel")

s = S1()                                     # c2: arc ends, r 40, 0..t and t..90; ovals 40x20
s.color(60)
for i, t in enumerate(range(3, 88, 3)):
    ang(s, "A", 2 + i % 14 * 45, 45 + i // 14 * 42, 0, t, 40)
for i, t in enumerate(range(3, 88, 3)):
    ang(s, "O", 2 + i % 14 * 45, 165 + i // 14 * 24, 0, t, 40, 20)
for i, t in enumerate(range(93, 178, 3)):
    ang(s, "A", 42 + i % 14 * 45, 260 + i // 14 * 42, 90, t, 40)
for i, t in enumerate(range(3, 88, 3)):
    ang(s, "A", 2 + i % 14 * 45, 385 + i // 14 * 42, t, 90, 40)
s.save("c2_arcs")

s = S1()                                     # c3: thick rings
s.color(60)
for i, t in enumerate((2, 3, 4, 5, 6, 7, 8, 9)):
    s.style(0, t).cmd("C", 45 + i * 75, 60, 30)
    ang(s, "O", 45 + i * 75, 140, 0, 360, 30, 12)
    s.raw("U" + s.xy(20 + i * 75, 180, 70 + i * 75, 230) + "0C")
s.style()
for i, r in enumerate((0, 1, 2, 3, 5, 8, 12, 25, 40)):
    s.raw("U" + s.xy(20 + i * 65, 250, 70 + i * 65, 300) + s.n(r))
    s.raw("U" + s.xy(20 + i * 65, 320, 70 + i * 65, 340) + s.n(r))
s.style(4, 1, 0xF0F0).raw("U" + s.xy(20, 360, 100, 400) + "0A").style(4, 3, 0xF0F0).raw("U" + s.xy(120, 360, 200, 400) + "0A").style()
s.raw("U" + s.xy(280, 400, 220, 360) + "0A")
s.save("c3_thick")

s = S1()                                     # c4: filled shapes; rows: border on, border off, border thick 3
for row, (b, t) in enumerate(((1, 1), (0, 1), (1, 3))):
    s.border(b).style(0, t).color(60).fill(1, 100)
    y = 30 + row * 110
    s.cmd("K", 10, y, 50, y + 30).cmd("G", 80, y + 20, 20).cmd("o", 135, y + 20, 25, 12)
    ang(s, "I", 170, y + 30, 0, 90, 30); ang(s, "I", 230, y + 20, 30, 300, 20); ang(s, "i", 285, y + 20, 45, 200, 25, 12)
    s.raw("p03" + s.xy(320, y, 350, y + 10, 325, y + 35)).raw("u" + s.xy(360, y, 400, y + 30) + "08")
    s.raw("x020K" + s.xy(420, y) + "0" + s.xy(450, y) + "1" + s.xy(450, y + 30, 435, y + 30, 420, y + 30))
    s.raw("p05" + s.xy(480, y + 35, 495, y, 510, y + 35, 472, y + 12, 518, y + 12))          # star: even-odd
    s.cmd("K", 530, y, 530, y + 20).cmd("K", 540, y, 550, y).cmd("K", 560, y, 561, y + 1).cmd("B", 570, y, 570, y + 5).cmd("K", 600, y + 10, 580, y)
    s.raw("p02" + s.xy(530, y + 30, 560, y + 35)).raw("p04" + s.xy(570, y + 20, 590, y + 20, 590, y + 40, 570, y + 40))
    y += 50
    for i, r in enumerate((0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10)):
        s.cmd("G", 20 + i * 28, y + 15, r)
        s.cmd("o", 330 + i * 28, y + 15, r, 10 - r)
s.save("c4_filled")

s = S1()                                     # c5: pattern bitmaps and phase
for i in range(14):
    s.fill(i, 60).cmd("B", 16 + i * 40, 32, 47 + i * 40, 63)
s.fill(3, 60)
s.cmd("B", 19, 85, 50, 120).cmd("K", 61, 87, 90, 120)
s.cmd("G", 120, 100, 18).raw("p04" + s.xy(145, 83, 175, 83, 175, 118, 145, 118)).raw("u" + s.xy(181, 83, 215, 118) + "05")
s.cmd("R", 221, 83, 255, 118).raw("F" + s.xy(230, 100) + s.n(15))
s.cmd("v", 283, 85, 500, 200).cmd("B", 0, 0, 30, 30).cmd("K", 41, 3, 70, 30).cmd("v", 0, 0, 639, 479)
s.color(15)
s.raw("s" + "".join(num(v, 2) for v in (0x80, 0x40, 0x20, 0x10, 8, 4, 2, 1)) + num(60, 2)).cmd("B", 16, 140, 47, 171)
s.fill(12, 60).cmd("B", 56, 140, 87, 171)      # past the table: user pattern?
s.raw("s" + "00" * 8 + num(60, 2)).cmd("B", 96, 140, 127, 171)
s.save("c5_pattern")
