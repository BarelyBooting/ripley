"""Batch I: where a button's label stands in the face, by font, size, height of the face and frame."""
from ripscene import Scene, num
from scenes_b import S1, NOTEXT
from scenes_f import Y

FONTS = (0, 1, 2, 3, 8, 9)
CASES = ((1, 40), (1, 41), (2, 40), (2, 41), (4, 40), (4, 41), (4, 42), (4, 43), (5, 50), (6, 60))   # size, height
PLAIN, CAPDROP = 256, 8192


def button(s, x, y, w, h, colour, text, orient=2, flags=PLAIN, bevel=0):
    two = lambda *v: "".join(num(n, 2) for n in v)
    s.raw("1B" + two(0, 0, orient) + num(flags, 4) + two(bevel, colour, 8, 60, 61, 7, 0, 0, 62, 110) + "000000")
    return s.raw("1U" + s.xy(x, y, x + w, y + h) + "0000" + "<>" + text + "<>")


def faces(frame, name, flags=PLAIN, text="H"):
    s = Scene().raw(NOTEXT).cmd("f", 640, frame)
    for r, f in enumerate(FONTS):
        for c, (size, h) in enumerate(CASES):
            Y(s, f, 0, size)
            button(s, 3 + c * 63, 2 + r * (77 if frame == 480 else 56), 60, h if frame == 480 else h * 3 // 4, 100 + r * 10 + c, text, flags=flags)
    s.save(name)


if __name__ == "__main__":
    faces(480, "i1_label")
    faces(350, "i2_label350")
    faces(480, "i3_labeldrop", PLAIN | CAPDROP)
    for frame, name in ((480, "i4_beside"), (350, "i5_beside350")):
        s = Scene().raw(NOTEXT).cmd("f", 640, frame)
        for r, (f, size) in enumerate(((0, 1), (0, 2), (1, 4), (2, 4), (8, 4))):
            for c, (o, bevel) in enumerate(((0, 0), (1, 0), (3, 0), (4, 0), (0, 3), (1, 3), (3, 3), (4, 3))):
                Y(s, f, 0, size)
                button(s, 25 + c * 78, 28 + r * (90 if frame == 480 else 64), 22, 30 if frame == 480 else 17, 100 + r * 10 + c, "H", o, PLAIN | (512 if bevel else 0), bevel)
        s.save(name)
    # Sizes 1 to 10, widths and heights odd and even, a descender with and without flag 8192.
    for frame, name in ((480, "i6_sizes"), (350, "i7_sizes350"), (400, "i8_sizes400"), (700, "i9_sizes700")):
        s = Scene().raw(NOTEXT).cmd("f", 640, frame)
        for r, (f, text, flags, dh) in enumerate(((0, "H", 0, 0), (0, "H", 0, 1), (0, "Hg", 0, 0), (0, "Hg", CAPDROP, 0), (1, "H", 0, 0), (1, "Hg", 0, 0), (1, "Hg", CAPDROP, 0))):
            for c in range(10):
                Y(s, f, 0, c + 1)
                button(s, 2 + c * 63, 1 + r * (64 * frame // 480 + 1), 60 + (r & 1), 60 * frame // 480 + dh, 100 + r * 10 + c, text, flags=PLAIN | flags)
        s.save(name)
