"""Batch D: poly-beziers, flood fill, write modes, ports, default-frame radii."""
from ripscene import Scene, num
from scenes_b import S1, u, NOTEXT
from scenes_c import ang
def pbz(s, ch, x, y, segs, cnt=10):
    t = num(len(segs), 2) + num(cnt, 2) + s.xy(x, y)
    for g in segs:
        t += ("0" if len(g) == 2 else "1") + s.xy(*[v + (y if i & 1 else x) for i, v in enumerate(g)])
    return s.raw(ch + t)
s = S1()                                     # d1: poly-bezier forms, Z segment counts, flood fill
s.color(60).fill(1, 100)
A = [(30, 0), (60, 0, 60, 30, 30, 30), (0, 30)]
for i, ch in enumerate("ztx"):
    pbz(s, ch, 10 + i * 80, 30, A)
    pbz(s, ch, 260 + i * 80, 30, [(60, 0, 60, 30, 0, 30)])           # ends with a curve
    pbz(s, ch, 10 + i * 80, 80, [(60, 0, 60, 30, 0, 30), (0, 10)], 2)
    s.border(0); pbz(s, ch, 260 + i * 80, 80, A); s.border(1)
    s.style(4, 3, 0xF0F0); pbz(s, ch, 10 + i * 80, 130, A); s.style()
s.raw("z050A" + s.xy(510, 90) + "0" + s.xy(510, 30) + "0" + s.xy(530, 30) + "1" + s.xy(560, 30, 560, 60, 530, 60) + "2" + s.xy(565, 60, 565, 90, 530, 90) + "0" + s.xy(510, 90))
for i, n in enumerate((0, 1, 2, 3, 4, 5, 10, 50)):
    s.raw("Z" + s.xy(10 + i * 70, 180, 60 + i * 70, 180, 60 + i * 70, 220, 10 + i * 70, 240) + num(n, 2))
s.style(4, 1, 0xF0F0).raw("Z" + s.xy(10, 250, 60, 250, 60, 290, 10, 310) + "0A").style(0, 4).raw("Z" + s.xy(80, 250, 130, 250, 130, 290, 80, 310) + "0A").style()
s.color(62)
for i, (pre, cmd) in enumerate((("", "F{p}1Q"), ("", "F{p}001Q"), ("", "F{p}1Q0000"), ("", "F{p}"), ("", "F{p}15"))):
    x = 150 + i * 60
    s.cmd("R", x, 250, x + 40, 290).raw(cmd.format(p=s.xy(x + 10, 260)))
s.save("d1_bezfill")

s = Scene().raw(NOTEXT)                      # d2: default frame: flood fill, radii in the 640x350 frame
s.color(15).fill(1, 100)
s.cmd("R", 10, 30, 60, 60).raw("F" + s.xy(20, 40) + "0F")
s.cmd("C", 110, 50, 20).raw("F" + s.xy(110, 50) + "0F")
s.cmd("C", 200, 60, 30).cmd("G", 280, 60, 30)
ang(s, "O", 360, 60, 0, 360, 30, 30); s.cmd("o", 440, 60, 30, 30); ang(s, "A", 500, 90, 0, 90, 40); ang(s, "I", 560, 90, 0, 90, 40)
s.raw("U" + s.xy(20, 110, 100, 150) + "0K").raw("u" + s.xy(120, 110, 200, 150) + "0K")
s.style(0, 5).cmd("R", 220, 110, 300, 150).cmd("L", 320, 130, 400, 130).cmd("L", 420, 110, 420, 150).cmd("C", 480, 130, 20).style()
for i, r in enumerate((1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)):
    ang(s, "O", 20 + i * 30, 180, 0, 360, r, r)
    s.cmd("K", 20 + i * 30, 200 + i, 40 + i * 30, 201 + 2 * i)
s.border(0)
for i in range(12):
    s.cmd("K", 20 + i * 30, 240 + i, 40 + i * 30, 241 + 2 * i)
s.save("d2_frame350")

s = S1()                                     # d3: write modes: base stripes, then each primitive in each mode
for m in range(6):
    y = 30 + m * 60
    s.raw("W00")
    s.bar(0, y, 639, y + 15, 8).bar(0, y + 16, 639, y + 31, 203)
    s.raw("W" + num(m, 2)).color(60).fill(1, 100).back(3)
    s.cmd("L", 10, y, 10, y + 40).cmd("B", 20, y, 40, y + 40).cmd("K", 50, y, 70, y + 40).cmd("C", 100, y + 20, 18).cmd("G", 150, y + 20, 18)
    s.raw("p03" + s.xy(180, y, 210, y, 180, y + 40)).raw("P03" + s.xy(220, y, 250, y, 220, y + 40)).cmd("X", 260, y + 5)
    s.fill(3, 100).cmd("B", 270, y, 300, y + 40).cmd("K", 310, y, 340, y + 40).fill(0, 100).cmd("B", 350, y, 370, y + 40)
    s.style(4, 1, 0xF0F0, 1).cmd("L", 380, y, 380, y + 40).style(4, 1, 0xF0F0).cmd("L", 385, y, 385, y + 40).style(0, 3).cmd("L", 395, y, 395, y + 40).cmd("R", 405, y + 2, 425, y + 38).style()
    s.raw("U" + s.xy(435, y, 465, y + 40) + "08").fill(1, 100).raw("u" + s.xy(475, y, 505, y + 40) + "08")
    ang(s, "I", 515, y + 38, 0, 90, 30)
    s.raw("@" + s.xy(560, y + 4) + "HH").raw("@" + s.xy(560, y + 20) + "HH").raw("Z" + s.xy(590, y, 620, y, 620, y + 40, 590, y + 40) + "05")
s.save("d3_modes")

def cp(sp, a, dp, b, m, w=2, res="00000"):
    q = lambda v: "".join(num(i, w) for i in v)
    return "2C" + num(sp, 1) + q(a) + num(dp, 1) + q(b) + str(m) + res
s = S1()                                     # d4: ports on screen: origin, state
s.color(60).fill(1, 100).style(0, 1)
s.raw("2P1" + s.xy(100, 60, 199, 119) + "0002" + "0000")     # flag 2: make current
s.cmd("B", 0, 0, 5, 5).cmd("R", 10, 10, 30, 20).cmd("L", 40, 10, 60, 20).cmd("C", 80, 20, 8).cmd("R", 90, 50, 150, 100)   # inherited state?
s.color(62).fill(1, 110).style(0, 3)
s.raw("2s000000").cmd("R", 10, 30, 40, 50).cmd("B", 50, 30, 60, 50)              # port 0 state after the switch back
s.raw("2s100000").cmd("R", 10, 30, 30, 45).cmd("B", 40, 30, 50, 45)              # port 1 state after coming back
s.cmd("v", 60, 30, 90, 55).cmd("R", 0, 0, 40, 10).raw("2s000000").cmd("R", 70, 30, 80, 50)
s.raw("2s100000").cmd("X", 1, 1).cmd("R", 5, 14, 10, 18)                          # viewport kept?
s.raw("2s000000")
s.raw("2P2" + s.xy(300, 60, 360, 100) + "0000" + "0000").cmd("R", 5, 60, 15, 70)   # flag 0: stays in 0
s.raw("2s200000").back(35).raw("E").cmd("R", 0, 0, 60, 40).cmd("R", 2, 2, 10, 10)
s.raw("2s700000").cmd("R", 20, 60, 30, 70)                                        # undefined port: goes to 0?
s.raw("2p2000").cmd("R", 35, 60, 45, 70).raw("2s200000").cmd("R", 50, 60, 60, 70)
s.raw("2s100000").raw("2P0" + s.xy(400, 60, 500, 100) + "0002" + "0000").cmd("R", 20, 0, 30, 5)   # define 0: refused; where are we?
s.raw("2p1000").cmd("R", 65, 60, 75, 70)
s.save("d4_ports")

s = S1()                                     # d5: off-screen port and copies
s.color(60).fill(1, 100)
s.raw("2P1" + s.xy(0, 0, 99, 59) + "0003" + "0000").raw("E").cmd("R", 0, 0, 99, 59).bar(10, 10, 29, 29, 101).cmd("G", 60, 30, 20).cmd("L", 0, 0, 99, 59)
s.raw("2s000000").bar(0, 200, 639, 219, 8)
s.raw(cp(1, (0, 0, 99, 59), 0, (10, 30, 109, 89), 0))
s.raw(cp(1, (0, 0, 0, 0), 0, (120, 30, 0, 0), 0))
s.raw(cp(1, (0, 0, 99, 59), 0, (230, 30, 429, 149), 0))      # 2x
s.raw(cp(1, (0, 0, 99, 59), 0, (440, 30, 489, 59), 0))       # half
s.raw(cp(1, (10, 10, 29, 29), 0, (500, 30, 0, 0), 0))
s.raw(cp(1, (10, 10, 29, 29), 0, (530, 30, 559, 44), 0))     # uneven
s.raw(cp(1, (50, 10, 150, 90), 0, (440, 70, 540, 150), 0))   # source past the edge
for m in range(5):
    s.raw(cp(1, (0, 0, 39, 39), 0, (10 + m * 50, 190, 49 + m * 50, 229), m))
s.raw("2C1" + s.xy(0, 0, 39, 39) + "0" + s.xy(300, 190, 339, 229) + "0")       # short form without the reserved digits
s.raw("2C1" + s.xy(0, 0, 39, 39) + "0" + s.xy(350, 190))                          # shorter
s.raw(cp(0, (10, 30, 49, 69), 0, (400, 190, 439, 229), 0))   # screen to screen
s.raw(cp(0, (10, 30, 109, 89), 0, (30, 50, 129, 109), 0))    # overlapping
s.raw("2C1" + s.xy(10, 10, 29, 29) + "0" + s.xy(450, 190, 469, 209) + "000000")
s.raw("W01").raw(cp(1, (0, 0, 39, 39), 0, (500, 190, 539, 229), 0)).raw("W00")       # |W ignored?
s.raw(cp(9, (0, 0, 39, 39), 0, (550, 190, 589, 229), 0))     # missing port
s.raw(cp(1, (0, 0, 99, 59), 0, (10, 300, 109, 359), 0))
s.raw("2p1000").raw(cp(1, (0, 0, 99, 59), 0, (120, 300, 219, 359), 0))       # after delete
s.save("d5_off")
