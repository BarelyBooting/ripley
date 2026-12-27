"""Batch B: viewport clipping, backgrounds, lines, curves, filled shapes, patterns, write modes.
Most scenes use |f 640x480 so that one unit is one pixel."""
from ripscene import Scene, num
NOTEXT = "w0000000000"
def S1(): return Scene().raw(NOTEXT).cmd("f", 640, 480)
u = lambda v, w=4: num(v, w, 64)

s = S1()                                     # b1: what each primitive does at a viewport edge (61x41 view)
def ops():
    yield lambda s: s.bar(0, 0, 90, 90, 60)
    yield lambda s: s.cmd("L", 0, 20, 100, 20)
    yield lambda s: s.cmd("L", 20, 0, 20, 100)
    yield lambda s: s.cmd("L", 0, 0, 120, 40)
    yield lambda s: s.cmd("L", 0, 0, 30, 80)
    yield lambda s: s.cmd("L", 100, 20, 30, 20)
    yield lambda s: s.cmd("L", 90, 10, 90, 60)
    yield lambda s: s.cmd("L", 90, 0, 0, 90)
    yield lambda s: s.cmd("R", 10, 10, 100, 100)
    yield lambda s: s.cmd("C", 50, 30, 20)
    yield lambda s: s.cmd("G", 50, 30, 20)
    yield lambda s: s.raw("p03" + s.xy(10, 10, 100, 20, 20, 70))
    yield lambda s: s.raw("P03" + s.xy(10, 10, 100, 20, 20, 70))
    yield lambda s: s.style(0, 5).cmd("L", 10, 10, 100, 60).style()
    yield lambda s: s.raw("U" + s.xy(10, 10, 100, 60) + "0A")
    yield lambda s: s.raw("u" + s.xy(10, 10, 100, 60) + "0A")
    yield lambda s: s.raw("I" + s.xy(40, 20) + num(0, 2) + num(270, 2) + s.xy(30))
    yield lambda s: s.raw("O" + s.xy(40, 20) + num(0, 2) + num(360, 2) + s.xy(30, 30))
    yield lambda s: s.raw("Z" + s.xy(0, 0, 100, 0, 100, 60, 0, 60) + "0K")
    yield lambda s: s.cmd("K", 10, 10, 100, 100)
    yield lambda s: s.cmd("o", 40, 20, 30, 30)
    yield lambda s: s.style(1, 1).cmd("L", 0, 20, 100, 20).style()
    yield lambda s: s.raw("F" + s.xy(5, 5) + num(44, 2))
    yield lambda s: s.cmd("L", 59, 20, 61, 20).cmd("L", 0, 30, 60, 30).cmd("L", 0, 35, 61, 35)
for i, f in enumerate(ops()):
    x, y = i % 8 * 78 + 10, i // 8 * 90 + 30
    s.cmd("v", 0, 0, 639, 479).color(8).cmd("R", x - 1, y - 1, x + 61, y + 41)
    s.fill(1, 60).cmd("v", x, y, x + 60, y + 40).color(44)
    f(s)
s.save("b1_clip")

s = S1()                                     # b2: |E, |k, off pixels, pattern 0, |d and |D forms, high indexes under XOR
s.bar(10, 40, 90, 80, 60).back(33).cmd("v", 20, 45, 60, 70).raw("E").cmd("v", 0, 0, 639, 479)
s.fill(0, 60).cmd("B", 100, 40, 140, 80).fill(3, 60).cmd("B", 150, 40, 190, 80).fill(10, 60).cmd("B", 200, 40, 240, 80)
s.style(1, 1, 0, 1).color(63).cmd("L", 250, 40, 300, 40).style(1, 1).cmd("L", 250, 45, 300, 45).style()
s.raw("s" + "".join(num(v, 2) for v in (1, 3, 7, 15, 31, 63, 127, 255)) + num(60, 2)).cmd("B", 312, 40, 351, 79)
W = [100 + i for i in range(24)]
for i, c in enumerate(W):
    s.bar(10 + i * 20, 100, 24 + i * 20, 114, c)
s.raw("d" + num(100, 2) + "8" + u(0xFF8040))             # base 36 entry
s.raw("d" + u(101, 2) + "8" + u(0xFF8040))               # base 64 entry
s.raw("d" + u(102, 2) + "6" + u(63 << 12 | 32 << 6 | 16))
s.raw("d" + u(103, 2) + "4" + u(15 << 8 | 7 << 4 | 1))
s.raw("d" + u(104, 2) + "2" + u(3 << 4 | 2 << 2 | 1))
s.raw("d" + u(105, 2) + "1" + u(5))
s.raw("d" + u(106, 2) + "0" + u(0xFF8040))
s.raw("d" + u(107, 2) + "9" + u(0xFF8040))
s.raw("d" + u(108, 2) + "7" + u(127 << 14 | 64 << 7 | 1))
s.raw("d" + u(109, 2) + "3" + u(7 << 6 | 4 << 3 | 1))
s.raw("d" + u(110, 2) + "5" + u(31 << 10 | 16 << 5 | 1))
s.raw("D" + u(2, 2) + u(112, 2) + "6" + u(63 << 12 | 32 << 6 | 16) + u(32 << 12))
s.raw("D" + u(3, 2) + u(115, 2) + "8" + u(0x112233) + u(0x445566))    # fewer colours than num
s.raw("D" + u(1, 2) + u(118, 2) + "8" + u(0x112233) + u(0x445566))    # more colours than num
s.raw("a" + num(120, 2) + num(63, 2))
s.math(64).raw("a" + num(121, 2, 64) + num(63, 2, 64)).raw("d" + u(122, 2) + "8" + u(0x80FF40)).math(36)
s.raw("M18").raw("S01" + u(0xFFFFFF)).cmd("B", 10, 140, 24, 154).raw("S01" + u(0)).cmd("B", 30, 140, 44, 154).raw("M00")
s.raw("W01").bar(10, 140, 44, 154, 64).raw("W00")        # XOR 64 shows which duplicate index was used
s.save("b2_back")

s = S1()                                     # b3: thickness and caps, patterns
for t in range(0, 10):
    s.color(60 + t).style(0, t).cmd("L", 20 + t * 45, 40, 40 + t * 45, 40).cmd("L", 30 + t * 45, 60, 30 + t * 45, 80)
    s.cmd("L", 20 + t * 45, 100, 40 + t * 45, 120).cmd("L", 20 + t * 45, 140, 40 + t * 45, 147).cmd("L", 20 + t * 45, 170, 27 + t * 45, 190)
s.color(63)
for st in range(1, 6):
    y = 210 + st * 8
    s.style(st, 1, 0xF0A1).cmd("L", 20, y, 83, y).cmd("L", 163, y, 100, y).cmd("L", 183, y, 246, y + 5)
    s.style(st, 3, 0xF0A1).cmd("L", 270, y, 333, y)
    s.style(st, 1, 0xF0A1).cmd("L", 340 + st * 6, 210, 340 + st * 6, 273).cmd("L", 380 + st * 6, 273, 380 + st * 6, 210)
    s.style(st, 1, 0xF0A1).cmd("L", 420, y, 440, y).cmd("L", 441, y, 480, y)
s.style(4, 1, 0xF0A1).cmd("R", 20, 280, 100, 320).raw("l03" + s.xy(120, 280, 143, 280, 143, 320)).raw("P03" + s.xy(160, 280, 183, 280, 183, 320))
s.style(4, 3, 0xF0A1).cmd("R", 220, 280, 300, 320).style(4, 1, 0xF0A1).cmd("C", 340, 300, 20).style(4, 3, 0xF0A1).cmd("C", 400, 300, 20)
s.back(33).style(4, 3, 0xF0A1, 1).cmd("L", 440, 280, 503, 280).style(4, 1, 0xF0A1, 1).cmd("R", 440, 290, 503, 320)
for t in range(1, 7):
    s.color(80).style(0, t).cmd("R", t * 60 - 30, 340, t * 60, 370)
s.style(0, 5).raw("l03" + s.xy(420, 340, 450, 340, 450, 370)).raw("l03" + s.xy(480, 340, 500, 370, 520, 340))
s.style(0, 1).cmd("X", 540, 340).style(0, 5).cmd("X", 550, 340).cmd("L", 560, 340, 560, 340).style().cmd("L", 570, 340, 570, 340)
s.save("b3_lines")

s = S1()                                     # b4: circles, arcs, ovals
s.color(60)
x = 10
for r in range(0, 13):
    s.cmd("C", x + r, 60, r)
    x += 2 * r + 5
s.cmd("C", 80, 150, 50).cmd("C", 400, 150, 60)
s.style(0, 3).cmd("C", 200, 150, 40).style(0, 6).cmd("C", 280, 150, 30).style()
a = lambda s, ch, x, y, a0, a1, *r: s.raw(ch + s.xy(x, y) + num(a0, 2) + num(a1, 2) + s.xy(*r))
for i, (a0, a1) in enumerate([(0, 90), (45, 135), (90, 45), (30, 30), (0, 360), (300, 420), (0, 720), (350, 10), (180, 270), (10, 20)]):
    a(s, "A", 30 + i * 60, 250, a0, a1, 25)
for i, (a0, a1, rx, ry) in enumerate([(0, 360, 25, 10), (0, 90, 25, 10), (0, 45, 25, 10), (30, 200, 25, 10), (0, 360, 10, 25), (30, 200, 10, 25), (0, 360, 25, 0), (0, 360, 0, 25), (0, 0, 25, 10)]):
    a(s, "O", 30 + i * 60, 310, a0, a1, rx, ry)
    a(s, "V", 30 + i * 60, 370, a0, a1, rx, ry)
s.style(0, 4)
a(s, "A", 60, 420, 0, 180, 25); a(s, "O", 140, 420, 0, 180, 40, 15)
s.save("b4_curves")
