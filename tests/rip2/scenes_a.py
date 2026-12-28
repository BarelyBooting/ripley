"""Batch A: coordinates, viewport, palettes."""
from ripscene import Scene, num

s = Scene()                                  # a1: 1.54 mapping, dots and bar edges
for y in range(350):
    s.pix(y, y, 33 + y % 3)
for i in range(30):                          # bars of height 0..29 (y1 = y0 + i)
    s.bar(300 + i * 8, i * 3, 304 + i * 8, i * 3 + i, 60)
for i in range(30):                          # rectangles, same edges, further down
    s.color(63).cmd("R", 300 + i * 8, 130 + i * 2, 304 + i * 8, 130 + i * 3)
for x in (0, 1, 2, 5, 319, 320, 637, 638, 639):
    s.pix(x, 0, 15)
s.color(14).cmd("L", 550, 0, 550, 349).cmd("L", 560, 100, 639, 349)
s.save("a1_map")

s = Scene()                                  # a2: |n sizes and |J base 64
for w in (2, 3, 4, 5):
    s.size(w)
    s.bar(20 + w * 20, 20, 30 + w * 20, 30, 40 + w)
s.size(2)
s.math(64)
for w in (2, 3, 4, 5):
    s.size(w)
    s.bar(20 + w * 20, 40, 30 + w * 20, 50, 60 + w)
s.size(2)
s.style(0, 5).color(62).cmd("L", 20, 70, 200, 70)
s.math(36).style(0, 5).color(63).cmd("L", 20, 80, 200, 80)
s.raw("n6000").bar(20, 100, 30, 110, 100)     # illegal size: falls back to 2?
s.raw("n2000").bar(40, 100, 50, 110, 101)
s.raw("n1000").bar(60, 100, 70, 110, 102)     # size 1?
s.raw("n2000").bar(80, 100, 90, 110, 103)
s.raw("J0A").bar(100, 100, 110, 110, 104)     # illegal base
s.raw("J10").bar(120, 100, 130, 110, 105)
s.raw("n2").bar(140, 100, 150, 110, 106)      # |n without the reserved digits
s.raw("c2S").cmd("L", 160, 100, 170, 100)     # trailing-digit shortening
s.raw("cz").cmd("L", 160, 105, 170, 105)      # lower case digit in base 36
s.raw("J1S").raw("n30").raw("c" + num(110, 2, 64)).raw("L" + "".join(num(v, 3, 64) for v in (160, 110, 170, 110)))
s.save("a2_nJ")

s = Scene()                                  # a3: world frames
def frame(s, w, h, c, dots):
    s.size(3).cmd("f", w, h)
    for i in range(dots):
        s.pix(i * 7 % w, i, c)
    s.color(c).cmd("R", w // 2, h // 2, w - 1, h - 1)
    s.cmd("C", w // 4, 3 * h // 4, w // 10)
    s.style(0, 3).cmd("L", w // 2 + w // 20, h // 2 + h // 20, w - w // 20, h // 2 + h // 20).style()
    s.bar(3 * w // 5, 3 * h // 5, 4 * w // 5, 4 * h // 5)
frame(s, 1280, 960, 60, 300)
s.save("a3_f1280")
s = Scene()
frame(s, 1000, 1000, 60, 300)
s.save("a4_f1000")
s = Scene()
frame(s, 320, 200, 60, 200)
s.save("a5_f320")

s = Scene()                                  # a6: viewport, relative origin, inclusive edges, |E, reactivation
s.back(1).cmd("v", 100, 50, 299, 149).raw("E")
s.pix(0, 0, 15).pix(199, 99, 15).pix(200, 100, 12).color(14).cmd("L", 0, 50, 400, 50).cmd("L", 50, 0, 50, 300)
s.cmd("C", 199, 99, 30)
s.back(2).cmd("v", 400, 200, 700, 400).raw("E").pix(0, 0, 15).cmd("R", 5, 5, 50, 50)
s.cmd("v", 0, 0, 0, 0).color(12).cmd("L", 0, 0, 300, 300).raw("E")
s.back(4).cmd("v", 90, 299, 20, 200).raw("E").pix(1, 1, 15)       # swapped corners
s.cmd("v", 0, 0, 639, 349).color(13).cmd("L", 330, 10, 390, 10)
s.back(5).cmd("v", 330, 20, 331, 21).raw("E")
s.save("a6_view")
