"""Batch E: copy scaling, |L in a viewport, XOR joints, table switches, clipboard, blits, reset."""
from ripscene import Scene, num
from scenes_b import S1, u, NOTEXT
from scenes_c import ang
from scenes_d import cp, pbz
s = S1()                                     # e1: source columns and rows tagged by colour (100 + n)
s.raw("2P1" + s.xy(0, 0, 100, 60) + "0003" + "0000")
for x in range(100):
    s.bar(x, 0, x, 59, 100 + x)
s.raw("2P2" + s.xy(0, 0, 100, 60) + "0003" + "0000")
for y in range(60):
    s.bar(0, y, 99, y, 100 + y)
s.raw("2s000000")
W = [50, 37, 99, 100, 101, 150]
x = 5
for w in W:                                  # x scaling, destination given as x .. x+w
    s.raw(cp(1, (0, 0, 100, 60), 0, (x, 30, x + w, 40), 0)); x += w + 5
s.raw(cp(1, (0, 0, 99, 59), 0, (5, 45, 0, 0), 0)).raw(cp(1, (10, 10, 29, 29), 0, (120, 45, 0, 0), 0)).raw(cp(1, (0, 0, 0, 0), 0, (150, 45, 0, 0), 0))
s.raw(cp(1, (0, 0, 0, 0), 0, (270, 45, 470, 55), 0)).raw(cp(1, (10, 0, 10, 9), 0, (480, 45, 500, 55), 0)).raw(cp(1, (90, 0, 140, 20), 0, (510, 45, 560, 65), 0))
s.raw(cp(1, (29, 29, 10, 10), 0, (570, 45, 0, 0), 0))                # swapped source
x = 5
for h in (30, 23, 59, 60, 61, 90, 120):
    s.raw(cp(2, (0, 0, 100, 60), 0, (x, 120, x + 10, 120 + h), 0)); x += 15
s.raw(cp(1, (0, 0, 100, 60), 0, (600, 120, 700, 180), 0))            # past the right edge of the screen
s.raw(cp(1, (0, 0, 100, 60), 0, (120, 250, 220, 310), 0)).raw("v" + s.xy(300, 200, 340, 240)).raw(cp(1, (0, 0, 100, 60), 0, (10, 10, 110, 70), 0)).raw("v" + s.xy(0, 0, 639, 479))
s.save("e1_scale")

s = S1()                                     # e2: |L |C in viewports, XOR joints, bezier tries
s.color(60).fill(1, 100).cmd("v", 100, 60, 500, 300).cmd("L", 200, 100, 220, 110).color(61).cmd("C", 50, 50, 10)
s.color(62).raw("2P1" + s.xy(520, 60, 620, 160) + "0002" + "0000").cmd("v", 20, 20, 90, 90).cmd("L", 30, 30, 60, 40).color(63).cmd("C", 10, 10, 8).cmd("R", 0, 0, 70, 70)
s.raw("2s000000").cmd("v", 0, 0, 639, 479)
s.raw("W01").color(60).cmd("R", 10, 330, 30, 350).raw("P03" + s.xy(40, 330, 60, 330, 60, 350)).raw("l03" + s.xy(70, 330, 90, 330, 90, 350)).cmd("C", 110, 340, 10)
s.raw("Z" + s.xy(130, 330, 160, 330, 160, 350, 130, 350) + "05").style(0, 3).cmd("R", 170, 330, 190, 350).raw("l03" + s.xy(200, 330, 220, 330, 220, 350)).style()
s.raw("U" + s.xy(230, 330, 250, 350) + "05").cmd("L", 260, 340, 260, 340).raw("W00")
x = 10
for ch in "zt":                              # other possible layouts of the poly-bezier
    b = lambda *v: s.xy(*[a + (x if i % 2 == 0 else 380) for i, a in enumerate(v)])
    s.raw(ch + "02" + b(0, 0) + "0" + b(30, 0) + "0" + b(30, 30)); x += 40
    s.raw(ch + "020A" + b(0, 0) + "0" + b(30, 0) + "0" + b(30, 30)); x += 40
    s.raw(ch + "020A" + b(0, 0) + "00" + b(30, 0) + "00" + b(30, 30)); x += 40
    s.raw(ch + "030A" + b(0, 0, 30, 0, 30, 30)); x += 40
    s.raw(ch + "010A" + b(0, 0) + "0" + b(30, 30)); x += 40
    s.raw(ch + "0A02" + b(0, 0) + "0" + b(30, 0) + "0" + b(30, 30)); x += 40
s.save("e2_misc")

s = S1()                                     # e3: clipboard and blits, level 2 table switches
for i in range(8):
    s.bar(10 + i * 5, 30, 14 + i * 5, 69, 100 + i * 9)
s.cmd("R", 10, 30, 49, 69)
s.raw("1C" + s.xy(10, 30, 49, 69) + "0")
for m in range(5):
    s.bar(60 + m * 50, 30, 105 + m * 50, 45, 203).raw("1P" + s.xy(62 + m * 50, 32) + num(m, 2) + "0")
s.raw("1g" + s.xy(10, 30, 49, 69, 10, 90) + "00").raw("1g" + s.xy(10, 30, 49, 69, 60, 90) + "10").raw("1g" + s.xy(10, 30, 49, 69, 110, 90) + "40")
s.raw("1G" + s.xy(10, 30, 49, 69) + "00" + num(150, 2)).raw("1G" + s.xy(60, 30, 105, 69) + "10" + num(150, 2))
s.color(60).fill(1, 100).style(0, 3)
s.raw("2Y10").cmd("R", 10, 210, 40, 230).cmd("B", 50, 210, 80, 230).color(62).fill(1, 110).raw("2Y00").cmd("R", 90, 210, 120, 230).cmd("B", 130, 210, 160, 230)
s.raw("2E01").cmd("R", 10, 240, 40, 260).cmd("B", 50, 240, 80, 260).raw("2E00").cmd("R", 90, 240, 120, 260)
s.style().raw("2P3" + s.xy(200, 200, 300, 250) + "0008" + "0000")            # protected from the start
s.raw("2p3000").raw("2s300000").cmd("R", 0, 0, 20, 20).raw("2s302000").raw("2s000000").raw("2p3000").raw("2s300000").cmd("R", 30, 0, 50, 20).raw("2s000000")
s.raw("2P4" + s.xy(320, 200, 420, 250) + "0004" + "0000").raw("2s400000").cmd("R", 0, 0, 20, 20).cmd("v", 0, 0, 50, 40).cmd("R", 30, 0, 50, 20).raw("2s000000")
s.raw("2P5" + s.xy(430, 200, 530, 250) + "0002" + "0000").raw("n3000").raw("n2000").cmd("R", 0, 0, 20, 20)
s.raw("!a comment|c0F").raw("(").raw(")").cmd("R", 30, 0, 50, 20).raw("#").raw("2s000000")
s.color(60).cmd("R", 10, 300, 40, 320).raw("3D003C").cmd("R", 50, 300, 80, 320)
s.save("e3_clip")

s = S1()                                     # e4: what |* keeps; |e |E; drawn before and after a reset
s.color(60).back(33).fill(3, 100).style(0, 3).border(0).raw("W01").raw("d" + u(16, 2) + "8" + u(0xFF8040)).size(3).math(64)
s.raw("2P1" + s.xy(0, 0, 50, 50) + s.n(2, 4) + "0000").raw("*")
s.w, s.base = 2, 36
s.raw(NOTEXT).cmd("R", 10, 30, 50, 60).cmd("K", 60, 30, 100, 60).cmd("L", 110, 30, 150, 60).cmd("X", 160, 30).cmd("R", 10, 100, 200, 340)
s.raw("S01" + num(16, 2)).cmd("B", 170, 30, 200, 60).raw("S00").cmd("B", 210, 30, 240, 60)
s.raw(cp(1, (0, 0, 0, 0), 0, (300, 100, 400, 200), 0))
s.save("e4_reset")
