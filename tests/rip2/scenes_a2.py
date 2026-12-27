from ripscene import Scene, num
def sw(s, i, c=None):                        # swatch i: 32 a row, 20x10
    s.bar(i % 32 * 20, i // 32 * 12, i % 32 * 20 + 18, i // 32 * 12 + 10, i % 256 if c is None else c)
u = lambda v, w=4: num(v, w, 64)
s = Scene()                                  # a7: default palette
for i in range(256):
    sw(s, i)
s.save("a7_pal")

s = Scene()                                  # a8: |d |D |a |Q
for i in range(256):
    sw(s, i)
s.raw("d" + num(16, 2) + "8" + u(0xFF8040))
s.raw("d" + num(17, 2) + "6" + u(63 << 12 | 32 << 6 | 16))
s.raw("d" + num(18, 2) + "2" + u(3 << 4 | 2 << 2 | 1))
s.raw("d" + num(19, 2) + "4" + u(15 << 8 | 7 << 4 | 1))
s.raw("d" + num(20, 2) + "1" + u(5))
s.raw("d" + num(21, 2) + "9" + u(0xFF8040))
s.raw("d" + num(22, 2) + "0" + u(0xFF8040))
s.raw("d" + num(23, 2) + "8" + u(0xFF8040).lower())
s.raw("d" + num(24, 2) + "3" + u(7 << 6 | 4 << 3 | 1))
s.raw("d" + num(25, 2) + "5" + u(31 << 10 | 16 << 5 | 1))
s.raw("d" + num(26, 2) + "7" + u(127 << 14 | 64 << 7 | 1))
s.raw("D" + num(3, 2) + num(40, 2) + "8" + u(0x102030) + u(0x405060) + u(0xFFEEDD))   # num start bits
s.raw("D" + num(2, 2) + "8" + num(50, 2) + u(0xFF0000) + u(0x00FF00))                 # num bits start
for i in range(16):                          # |a value coding; entries 1..15 then past 15
    if i:
        s.raw("a" + num(i, 2) + num(i * 4 + 3, 2))
s.raw("a" + num(200, 2) + num(63, 2)).raw("a" + num(0, 2) + num(8, 2))
s.save("a8_setpal")

s = Scene()                                  # a9: |Q, value over 63, then |* keeps what?
for i in range(256):
    sw(s, i)
s.raw("Q" + "".join(num((i * 4 + 1) % 64 if i else 0, 2) for i in range(16)))
s.raw("a" + num(5, 2) + num(64 + 36, 2))
s.save("a9_Q")

s = Scene()                                  # aa: |M direct colour, nearest entry
i = 0
def dc(s, bits, digits, vals):
    global i
    s.raw("M1" + str(bits))
    for r, g, b in vals:
        v = r << 2 * bits | g << bits | b
        s.raw("S01" + u(v, digits)).cmd("B", i % 32 * 20, i // 32 * 12, i % 32 * 20 + 18, i // 32 * 12 + 10)
        i += 1
dc(s, 8, 4, [(255, 0, 0), (0, 255, 0), (0, 0, 255), (255, 255, 255), (128, 128, 128), (100, 100, 100), (10, 10, 10), (200, 100, 50),
             (50, 100, 200), (90, 200, 90), (30, 60, 90), (250, 240, 200), (170, 85, 0), (85, 85, 85), (127, 63, 191), (160, 200, 20),
             (20, 20, 200), (64, 64, 64), (192, 192, 192), (105, 36, 85), (0, 40, 0), (0, 80, 128), (235, 128, 235), (150, 150, 100)])
i = 32
dc(s, 1, 1, [(1, 0, 0), (0, 1, 1), (1, 1, 1)])
dc(s, 2, 1, [(3, 0, 0), (1, 2, 3), (2, 2, 2)])
dc(s, 3, 2, [(7, 0, 0), (1, 3, 5), (4, 4, 4)])
dc(s, 4, 2, [(15, 0, 0), (5, 10, 15), (8, 8, 8)])
dc(s, 5, 3, [(31, 0, 0), (10, 20, 30), (16, 16, 16)])
dc(s, 6, 3, [(63, 0, 0), (27, 9, 36), (32, 32, 32)])
dc(s, 7, 4, [(127, 0, 0), (27, 90, 36), (64, 64, 64)])
s.raw("M00")
i = 64
for r in range(0, 256, 17):                  # greys, then a red ramp
    dc(s, 8, 4, [(r, r, r)])
for r in range(0, 256, 17):
    dc(s, 8, 4, [(r, 0, 0)])
for g in range(0, 256, 17):
    dc(s, 8, 4, [(0, g, 0)])
for g in range(0, 256, 17):
    dc(s, 8, 4, [(0, 0, g)])
import random
rnd = random.Random(7)
dc(s, 8, 4, [tuple(rnd.randrange(256) for _ in "rgb") for _ in range(128)])
s.raw("M00").bar(0, 200, 18, 210, 60)
s.raw("M18").raw("c" + u(0xFF0000)).cmd("L", 0, 220, 100, 220).raw("M00").cmd("L", 0, 225, 100, 225)
s.save("aa_direct")
