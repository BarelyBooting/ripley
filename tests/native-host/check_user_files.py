"""Checks fonts and icons the user imports (issue #6) on the host.

Usage: python -I check_user_files.py <harness.exe>
The font and icons are made here, out of straight lines and colour blocks: nothing is read from a real .CHR or .ICN file.
"""
import os
import struct
import subprocess
import sys
import tempfile

W = 640
exe = os.path.abspath(sys.argv[1])
fails = 0


def check(name, ok, detail=""):
    global fails
    fails += not ok
    print(("PASS " if ok else "FAIL ") + name + ("" if ok else f"  {detail}"))


def font(glyph=((0, 0, 0), (1, 0, 30), (1, 20, 30), (1, 20, 0), (1, 0, 0)), n=224, first=32, width=25, top=30, end=True, name=b"TEST"):
    """Every character is the same outline: (pen down, x, y) points."""
    strokes = b"".join(bytes(((x & 127) | 128, (y & 127) | (128 if pen else 0))) for pen, x, y in glyph) + (b"\0\0" if end else b"")
    body = b"+" + struct.pack("<HBBHB", n, 0, first, 16 + 3 * n, 0) + struct.pack("bbb", top, 0, -7) + b"\0" * 5
    body += struct.pack("<%dH" % n, *([0] * n)) + bytes([width] * n) + strokes
    text = b"PK\x08\x08BGI Stroked Font, a RIPley test file\r\n\x1a"
    return (text + struct.pack("<H4sH", 128, name, len(body)) + b"\1\0\1\0").ljust(128, b"\0") + body


def icon(w, h, colour, tail=b"\0\0"):
    row = b""
    out = struct.pack("<HH", w - 1, h - 1)
    for y in range(h):
        for plane in (3, 2, 1, 0):
            bits = "".join(str(colour(x, y) >> plane & 1) for x in range(w)).ljust((w + 7) // 8 * 8, "0")
            row = int(bits, 2).to_bytes(len(bits) // 8, "big")
            out += row
    return out + tail


def run(stream, files=()):
    """Returns (pixels as colour numbers, sent bytes, [result codes])."""
    with tempfile.TemporaryDirectory() as d:
        args = []
        for n, b in files:
            with open(os.path.join(d, n), "wb") as f:
                f.write(b)
            args += ["--user", os.path.join(d, n)]
        p = os.path.join(d, "stream.rip")
        with open(p, "wb") as f:
            f.write(stream)
        out = subprocess.run([exe] + args + ["--dump", d, p], capture_output=True, text=True).stdout
        plan = subprocess.run([exe] + args + ["--plans", "whole", p], capture_output=True, text=True).stdout
        with open(p + ".fb", "rb") as f:
            fb = f.read()
        return fb, plan.split("tx=")[1].split()[0], [int(ln.split()[-1]) for ln in out.splitlines() if ln.startswith("user ")]


def px(fb, x, y):
    return fb[y * 8 // 7 * W + x] - 240 if fb[y * 8 // 7 * W + x] else 0


def m(*v):
    d = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    return "".join(d[n // 36] + d[n % 36] for n in v)


TEXT = ("!|*|c0F|Y01000400|@" + m(100, 100) + "HI\r\n").encode()
FOUR = lambda x, y: (12 if x < 8 else 9) if y < 10 else (2 if x < 8 else 5)
LOAD = lambda n: ("!|*|c0F|1I" + m(100, 100) + "00000" + n + "\r\n").encode()

plain = run(TEXT)
used = run(TEXT, [("TRIP.CHR", font())])
check("1 a valid font is accepted", used[2] == [0], used[2])
check("2 its text looks different from the stand-in", used[0] != plain[0])
check("3 a font for another number changes nothing", run(TEXT, [("GOTH.CHR", font())])[0] == plain[0])
box = [x for x in range(90, 200) if px(used[0], x, 120) == 15]
check("4 its strokes and width are used (size 4 is 1:1)", box == [100, 120, 125, 145], box)

for name, ask in (("OWN.ICN", "OWN"), ("OWN.ICN", "own.icn"), ("own.icn", "OWN.ICN"), ("OWN.HIC", "OWN.HIC"), ("OWN.MSK", "OWN.MSK")):
    fb, _, codes = run(LOAD(ask), [(name, icon(15, 20, FOUR))])
    got = [px(fb, *p) for p in ((100, 100), (114, 100), (100, 119), (114, 119), (115, 100), (100, 120), (107, 109), (108, 110))]
    check(f"5 {name} asked for as {ask} is drawn", codes == [0] and got == [12, 9, 2, 5, 0, 0, 12, 5], (codes, got))
none = run(LOAD("OWN"))[0]
check("6 .HIC is not used for a plain name", run(LOAD("OWN"), [("OWN.HIC", icon(15, 20, FOUR))])[0] == none)
for y in range(100, 107):                                   # each phase of the 350 to 400 row stretch
    fb = run(("!|*|1I" + m(50, y) + "00000OWN\r\n").encode(), [("OWN.ICN", icon(8, 20, lambda x, r: 1 + r % 15))])[0]
    rows = [px(fb, 50, y + r) for r in range(-1, 21)]
    check(f"7 every icon row lands on its own RIP row, from row {y}", rows == [0] + [1 + r % 15 for r in range(20)] + [0], rows)
ask = b"!|1F010000OWN.ICN\r\n"
check("8 RIP_FILE_QUERY does not tell the board about it", run(ask, [("OWN.ICN", icon(8, 8, FOUR))])[1] == run(ask)[1])
own = ("!|*|S0104|B" + m(0, 0, 9, 9) + "|1C" + m(0, 0, 9, 9) + "0|1W0OWN.ICN|1I" + m(100, 100) + "00000OWN\r\n").encode()
check("9 an icon the board saved in this session comes first", px(run(own, [("OWN.ICN", icon(15, 20, lambda x, y: 2))])[0], 105, 105) == 4)

F, I = font(), icon(15, 20, FOUR)
at = lambda b, i, *v: b[:i] + bytes(v) + b[i + len(v):]
REJECT = [
    ("OWN.TXT", I, 1), ("OWN", I, 1), ("TOOLONGNAME.ICN", I, 1), ("A.B.ICN", I, 1), ("SP ACE.ICN", I, 1), (".ICN", I, 1), ("OWN.ICNS", I, 1),
    ("OTHER.CHR", F, 2), ("TRIPX.CHR", F, 2),
    ("OWN.ICN", b"", 3), ("OWN.ICN", b"\0" * 131073, 3), ("TRIP.CHR", b"\0" * 131073, 3),
    ("OWN.ICN", I[:-3], 4), ("OWN.ICN", I + b"\0", 4), ("OWN.ICN", F, 4), ("OWN.ICN", at(I, 0, 255, 255), 4), ("OWN.ICN", at(I, 2, 94, 1), 4),
    ("OWN.ICN", icon(8, 351, FOUR), 4), ("OWN.ICN", icon(641, 8, FOUR), 4),
    ("TRIP.CHR", I, 4), ("TRIP.CHR", at(F, 0, 0), 4), ("TRIP.CHR", F[:-1], 4), ("TRIP.CHR", F[:200], 4), ("TRIP.CHR", at(F, 128, 0), 4),
    ("TRIP.CHR", at(F, 129, 0, 0), 4), ("TRIP.CHR", at(F, 129, 225, 0), 4), ("TRIP.CHR", at(F, 133, 1, 0), 4), ("TRIP.CHR", at(F, 133, 255, 255), 4),
    ("TRIP.CHR", at(F, 128 + 16, 255, 255), 4), ("TRIP.CHR", at(F, 128 + 16 + 2 * 224 - 2, 12, 0), 4), ("TRIP.CHR", font(end=False), 4),
    ("TRIP.CHR", font(width=128), 4), ("TRIP.CHR", font(top=0), 4), ("TRIP.CHR", font(glyph=[(1, 1, 1)] * 1024), 4),
]
for name, data, want in REJECT:
    codes = run(TEXT, [(name, data)])[2]
    check(f"10 {name}, {len(data)} bytes, is refused with code {want}", codes == [want], codes)
check("11 the limits themselves are allowed", run(TEXT, [("TRIP.CHR", font(glyph=[(1, 1, 1)] * 1023)), ("BIG.ICN", icon(640, 350, FOUR)), ("A1$_-~!.ICN", I[:-2])])[2] == [0, 0, 0])
check("12 a refused file leaves the stand-in in use", run(TEXT, [("TRIP.CHR", F[:-1])])[0] == plain[0])
print("FAILED" if fails else "ALL PASS", fails)
sys.exit(1 if fails else 0)
