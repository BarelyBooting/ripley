"""Batch H: |y sizes, missing files without the dialogue, unknown commands, protection."""
from ripscene import Scene, num
from scenes_b import S1, u, NOTEXT
from scenes_f import Y, at
s = S1()                                     # h1: which digits are the size in |y (26 characters, then the name)
base = "00000X02020000001a1a000000"
s.color(60)
for i in range(6, 26, 2):                    # one two-digit field at a time set to 1C (48)
    s.raw("y" + base[:i] + "1C" + base[i + 2:] + "marin"); at(s, 20 + (i - 6) // 2 % 5 * 120, 30 + (i - 6) // 10 * 110, "Hg", 60 + (i - 6) // 2)
for k, fl in enumerate(("0000", "000X", "001C", "0010")):
    s.raw("y00" + fl + "1C" + "00" * 9 + "marin"); at(s, 20 + k * 150, 260, "Hg", 90 + k)
s.raw("y00000X1C020000001a1a000000nosuch"); at(s, 20, 380, "Hg", 100)
s.raw("y0P01C0000000marin"); at(s, 140, 380, "Hg", 101)              # the draft's 13-character form
s.save("h1_outline")
s = S1()                                     # h2
r = lambda i: s.color(60).cmd("R", 5 + i * 30, 30, 25 + i * 30, 50)
r(0); s.raw("1b" + s.xy(200, 100, 260, 150) + "00" + "00" + "00" + "0000" + "NOSUCH.BMP"); r(1)
s.raw("1w0000NOSUCH.WAV"); r(2); s.raw("q"); r(3); s.raw("j00"); r(4); s.raw("9Z"); r(5); s.raw("4A00"); r(6)
s.raw("-0505050505"); r(7); s.raw("Vxx"); r(8); s.raw("c"); s.cmd("R", 275, 30, 295, 50)
s.color(60).raw("c0F0F0F").cmd("R", 305, 30, 325, 50)                 # too many digits
s.color(60).raw("L" + s.xy(5, 60, 100)).raw("L" + s.xy(5, 70, 100, 70) + "ZZ")   # short, long
s.raw("cz").cmd("R", 335, 30, 355, 50).raw("c1c").cmd("R", 365, 30, 385, 50)     # lower case in base 36
s.raw("2A01").color(60).cmd("R", 395, 30, 415, 50).raw("d1c8" + u(0xFF8040)).raw("2A00").cmd("R", 425, 30, 445, 50)
s.color(4).raw("2A01").raw("a0400").cmd("R", 455, 30, 475, 50)         # table 1 stays selected: is entry 4 black there?
s.save("h2_errors")
