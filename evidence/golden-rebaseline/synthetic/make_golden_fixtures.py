"""Synthetic fixtures for the golden rebaseline. Built only from RIPscrip commands typed here.

Pre-scale coordinates: RIPlib scales y by 8/7 for every command (scale_y). Each text row below is
placed at a pre-scale y chosen so that consecutive rows are 16 px apart after scaling.
Run: python -I make_golden_fixtures.py <out-dir>
"""
import os, sys
B36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"

def m2(v):
    assert 0 <= v < 1296, v
    return B36[v // 36] + B36[v % 36]

def at(x, y, text_bytes):
    return b"!|@" + m2(x).encode() + m2(y).encode() + text_bytes + b"|"

def scaled_y(y):
    return (y * 8) // 7

def text_boxes():
    out = bytearray(b"!|c0F|")
    x0, cols = 40, 20          # box of 20 cells, left edge x0, cell width 8
    x1 = x0 + 8 * (cols - 1)   # right cell x = 192
    y_top = 40
    row_step = 14              # 14 pre-scale = 16 px after 8/7 scaling
    rows = 6
    y_bot = y_top + row_step * (rows + 1)
    out += at(x0, y_top, b"\xDA" + b"\xC4" * (cols - 2) + b"\xBF")
    for r in range(1, rows + 1):
        y = y_top + row_step * r
        out += at(x0, y, b"\xB3")
        out += at(x1, y, b"\xB3")
    out += at(x0, y_bot, b"\xC0" + b"\xC4" * (cols - 2) + b"\xD9")
    # standalone horizontal run, bitmap font (font 0)
    out += at(x0, 200, b"\xC4" * 20)
    # bitmap text with known cell origin
    out += at(x0, 240, b"HELLO WORLD")
    # stroke font 1 (Triplex slot), size 4
    out += b"!|Y01000400|"
    out += at(x0, 280, b"Hello")
    return bytes(out)

def ovals():
    out = bytearray(b"!|c0F|")
    for i, (cx, cy, r) in enumerate([(100, 60, 30), (300, 120, 60), (520, 200, 110), (200, 300, 90)]):
        out += b"!|O" + m2(cx).encode() + m2(cy).encode() + m2(0).encode() + m2(359).encode() + m2(r).encode() + m2(r // 2).encode() + b"|"
    for st, en in [(30, 150), (150, 210), (210, 330)]:
        out += b"!|O" + m2(420).encode() + m2(340).encode() + m2(st).encode() + m2(en).encode() + m2(100).encode() + m2(60).encode() + b"|"
    return bytes(out)

def sweep_sine():
    # Ovals with every radius 10..200 and arcs that start or end at the three changed half-angles
    # (30, 150, 210 degrees), so the sine table is read at each changed entry many times.
    out = bytearray(b"!|c0F|")
    for r in range(10, 201):
        out += b"!|O" + m2(320).encode() + m2(200).encode() + m2(0).encode() + m2(359).encode() + m2(r).encode() + m2(r).encode() + b"|"
        out += b"!|O" + m2(320).encode() + m2(200).encode() + m2(30).encode() + m2(150).encode() + m2(r).encode() + m2(r // 2 + 1).encode() + b"|"
        out += b"!|O" + m2(320).encode() + m2(200).encode() + m2(210).encode() + m2(330).encode() + m2(r // 3 + 1).encode() + m2(r).encode() + b"|"
    return bytes(out)

def sweep_skew():
    # RIP_SKEWED_OVAL_CHORD '+' (level 0): cx cy rx ry start end skew. Reads rip_sin14 at every
    # step angle, and at the skew angle, so the changed sine entries (30, 150, 210) are read.
    out = bytearray(b"!|c0F|")
    for r in range(10, 201):
        for (sa, ea, sk) in [(0, 359, 0), (0, 359, 30), (30, 150, 0), (210, 330, 30), (150, 210, 150)]:
            out += b"!|+" + m2(320).encode() + m2(200).encode() + m2(r).encode() + m2(r // 2 + 1).encode()                 + m2(sa).encode() + m2(ea).encode() + m2(sk).encode() + b"|"
    return bytes(out)

def arg_n3():
    # |n sets coordinate size 3 (res 000); the '"' command at level 0 has four negotiated coordinates.
    return b"!|n3000|" + b"!|c0F|" + b'!|"' + b"010010200100" + b"05" + b"|"

def icon_alchemy():
    # |I: x:2 y:2 mode:2 clipboard:1 res:2 filename -- built-in name ALCHEMY (pinned icon table)
    return b"!|c0F|" + b"!|1I" + m2(20).encode() + m2(20).encode() + b"00" + b"0" + b"00" + b"ALCHEMY" + b"|"

def write(out_dir):
    os.makedirs(out_dir, exist_ok=True)
    files = {
        "text-boxes.rip": text_boxes(),
        "geom-ovals.rip": ovals(),
        "sweep-sine.rip": sweep_sine(),
        "sweep-skew.rip": sweep_skew(),
        "arg-n3.rip": arg_n3(),
        "icon-alchemy.rip": icon_alchemy(),
    }
    for name, data in files.items():
        with open(os.path.join(out_dir, name), "wb") as f:
            f.write(data)
        print(name, len(data))

if __name__ == "__main__":
    write(sys.argv[1])
