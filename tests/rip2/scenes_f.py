"""Batch F: text metrics and position, buttons, regions, delay, leftovers."""
from ripscene import Scene, num
from scenes_b import S1, u, NOTEXT
from scenes_d import cp
def Y(s, f, d, z, fl=0): return s.raw("Y" + num(f, 2) + num(d, 2) + num(z, 2) + num(fl, 2))
def at(s, x, y, t, c=None):
    if c is not None: s.color(c)
    return s.raw("@" + s.xy(x, y) + t)
s = S1()                                     # f1: font 0 cells
for z in range(1, 6):
    Y(s, 0, 0, z)
    y = 20 + sum(range(1, z)) * 10
    at(s, 10, y, "H", 100); at(s, 80, y, "HHH", 101); at(s, 240, y, "g", 102); at(s, 310, y, "HHHHH", 103)
    Y(s, 0, 1, z); at(s, 530 + z * 9 + sum(range(1, z)) * 8, 220, "HH", 104)
Y(s, 0, 0, 1)
s.color(60).raw("m" + s.xy(10, 240)).raw("THH").raw("Tgg").color(61).raw("L" + s.xy(10, 260, 20, 260)).raw("TKK")
Y(s, 0, 0, 0); at(s, 10, 280, "H", 105); Y(s, 0, 0, 11); at(s, 100, 280, "H", 106); Y(s, 11, 0, 1); at(s, 300, 280, "H", 107); Y(s, 0, 0, 0)
s.save("f1_font0")

for frame, name in ((480, "f2_fonts"), (350, "f3_fonts350")):
    s = Scene().raw(NOTEXT).cmd("f", 640, frame)
    for f in range(1, 11):
        Y(s, f, 0, 4)
        x, y = (f - 1) % 2 * 320 + 5, 10 + (f - 1) // 2 * (90 if frame == 480 else 66)
        for i, (t, dx) in enumerate((("H", 0), ("g", 55), ("x", 105), ("HHH", 150))):
            at(s, x + dx, y, t, 100 + i)
    s.save(name)

s = S1()                                     # f4: magnification steps
for r, f in enumerate((1, 2, 3)):
    x = 5
    for z in range(1, 11):
        Y(s, f, 0, z); at(s, x, 5 + r * 150, "H", 100 + z); x += 12 + z * 9
s.save("f4_mag")

s = S1()                                     # f5: justification round a marked point
for r, (f, z) in enumerate(((0, 2), (1, 4))):
    for i, fl in enumerate((0, 1, 2, 4, 8, 16, 32, 18, 9, 3)):
        x, y = 40 + i * 62, 60 + r * 90
        Y(s, f, 0, z, fl).back(33); at(s, x, y, "Hg", 100)
        s.color(60).cmd("X", x, y)
        x, y = 40 + i * 62, 230 + r * 110
        Y(s, f, 1, z, fl); at(s, x, y, "Hg", 100)
        s.color(60).cmd("X", x, y)
s.save("f5_justify")

def B(s, wid, hgt, orient, flags, bev, f2=0, grp=0):
    n = lambda v, w=2: num(v, w)
    return s.raw("1B" + s.xy(wid, hgt) + n(orient) + n(flags, 4) + n(bev) + n(15) + n(8) + n(60) + n(61) + n(100) + n(grp) + n(f2) + n(62) + n(110) + "0" + "00000")
s = S1()                                     # f6: button effects: bright 60, dark 61, surface 100, underline 62, corner 110
Y(s, 0, 0, 1)
P = 256
for i, (fl, bev) in enumerate(((P, 0), (P | 512, 1), (P | 512, 3), (P | 8, 0), (P | 16, 0), (P | 32768, 0), (P | 512 | 16, 2), (P | 512 | 8 | 16 | 32768, 2))):
    B(s, 0, 0, 2, fl, bev).raw("1U" + s.xy(20 + i * 76, 30, 70 + i * 76, 60) + "0000" + "<>Ab<>")
for i, o in enumerate(range(5)):
    B(s, 0, 0, o, P | 32, 0).raw("1U" + s.xy(60 + i * 110, 100, 100 + i * 110, 130) + "0000" + "<>Ab<>")
B(s, 40, 20, 2, P | 1024 | 2048, 0).raw("1U" + s.xy(20, 180, 0, 0) + num(65, 2) + "00" + "<>Ab<>^M")
B(s, 0, 0, 2, P | 1024, 0, 2).raw("1U" + s.xy(80, 180, 120, 200) + num(65, 2) + "00" + "<>Ab<>^M")
B(s, 0, 0, 2, P | 1024 | 2, 0).raw("1U" + s.xy(140, 180, 180, 200) + num(65, 2) + "10" + "<>Ab<>^M")
B(s, 0, 0, 2, P, 0, 8).raw("1U" + s.xy(200, 180, 280, 200) + "0000" + "<>Ab<>")
B(s, 0, 0, 2, P, 0, 16).raw("1U" + s.xy(300, 180, 380, 200) + "0000" + "<>Ab<>")
B(s, 0, 0, 2, P | 512, 2, 32).raw("1U" + s.xy(400, 180, 440, 200) + "0000" + "<>Ab<>")
s.fill(3, 120); B(s, 0, 0, 2, P | 512, 2, 64).raw("1U" + s.xy(460, 180, 500, 200) + "0000" + "<>Ab<>")
for i, h in enumerate((10, 20, 30, 50, 80)):
    B(s, 0, 0, 2, P | 8, 0).raw("1U" + s.xy(20 + i * 100, 230, 110 + i * 100, 230 + h) + "0000" + "<><>")
s.raw("1M00" + s.xy(20, 330, 80, 360) + "1000000" + "x").color(15).cmd("R", 100, 330, 160, 360)
s.raw("1T" + s.xy(200, 330, 330, 370) + "00").raw("1t0left word").raw("1t1one two three").raw("1t1one").raw("1t0four").raw("1t0five").raw("1t0six").raw("1E")
s.raw("y0000000X000000000000000000default").raw("@" + s.xy(400, 330) + "Hg").raw("y00000X02020000001a1a000000default").raw("@" + s.xy(480, 330) + "Hg")
s.save("f6_buttons")

s = S1()                                     # f7: twenty bars, one second (60) apart by |3D
for i in range(20):
    s.bar(10 + i * 30, 100, 30 + i * 30, 120, 60).raw("3D" + num(60, 4))
s.save("f7_delay")
