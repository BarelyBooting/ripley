"""Batch G: justification bits one per cell, default-frame bitmap font, protection, header, missing files, poly-bezier retries."""
from ripscene import Scene, num
from scenes_b import S1, u, NOTEXT
from scenes_d import cp, pbz
from scenes_f import Y, at
s = S1()                                     # g1: 8 per row, 78 apart, colour per cell; row pairs dir 0, dir 1; font 1 size 4
FL = (0, 1, 2, 4, 8, 16, 32, 64, 128, 256, 12, 5)
for d in (0, 1):
    for i, fl in enumerate(FL):
        x, y = 60 + i % 6 * 100, 50 + i // 6 * 100 + d * 210
        Y(s, 1, 0, 4, 0); Y(s, 1, d, 4, fl).back(33); at(s, x, y, "Hg", 100 + i); s.color(60).cmd("X", x, y)
s.save("g1_just")
s = Scene().raw(NOTEXT)                      # g2: default frame
for z in (1, 2, 3):
    Y(s, 0, 0, z); at(s, 10, 10 + z * z * 8, "H", 100); at(s, 60, 10 + z * z * 8, "g", 101); at(s, 110, 10 + z * z * 8, "HHH", 102)
Y(s, 0, 0, 1)
s.color(60).raw("1T" + s.xy(300, 20, 430, 60) + "00")
for t in "abcdef": s.raw("1t0" + t + "H")
s.raw("1E")
Y(s, 1, 0, 4).raw("1T" + s.xy(450, 20, 630, 140) + "00")
for t in "HHHH": s.raw("1t0" + t)
s.raw("1E")
Y(s, 0, 0, 1)
s.raw("1B000002008W0001000000000000000000000000000000"[:0])
s.raw("h020000" + "00").color(60).cmd("R", 10, 150, 40, 170)
s.raw("y00000X02020000001a1a000000marin").color(61); at(s, 100, 150, "Hg"); s.raw("y00000X02020000001a1a000000MARIN"); at(s, 180, 150, "Hg")
s.raw("y000000140200000000000000" + "00marin"); at(s, 260, 150, "Hg")
Y(s, 0, 0, 1); at(s, 340, 150, "Hg", 62)
s.fill(1, 100).raw("2P3" + s.xy(20, 200, 70, 230) + "0008" + "0000").raw("2s300000").bar(0, 0, 10, 10, 100)
s.raw("2s000000").raw("2P4" + s.xy(100, 200, 150, 230) + "0000" + "0000").raw("2s401000").raw("2p4000").raw("2s400000").bar(0, 0, 10, 10, 101)   # protect by switch, delete
s.raw("2s002000").raw("2s000000").raw("2P5" + s.xy(200, 200, 250, 230) + "0001" + "0000").raw("2s500000").bar(0, 0, 10, 10, 102).raw("2p5000")
s.raw("1C" + s.xy(0, 200, 640 - 1, 230) + "0").raw("1P" + s.xy(0, 260) + "000")
s.save("g2_misc")
s = S1()                                     # g3: files that do not exist, and the poly-bezier once more with 1.54-style numbers
s.color(60).cmd("R", 5, 30, 30, 50).raw("1I" + s.xy(40, 30) + "00" + "0" + "0" + "0" + "NOSUCH.BMP").cmd("R", 5, 60, 30, 80)
s.raw("1R00000000NOSUCH.RIP").cmd("R", 5, 90, 30, 110).raw("1b" + s.xy(200, 30, 260, 80) + "00" + "00" + "00" + "0000" + "NOSUCH.BMP").cmd("R", 5, 120, 30, 140)
s.raw("1i" + s.xy(300, 30, 360, 80) + "0000" + "000000000000").raw("1p0000NOSUCH.JPG").cmd("R", 5, 150, 30, 170).raw("1w0000NOSUCH.WAV").cmd("R", 5, 180, 30, 200)
s.raw("q").cmd("R", 5, 210, 30, 230).raw("j00").raw("9Z").raw("4A00").cmd("R", 5, 240, 30, 260)
s.save("g3_missing")
