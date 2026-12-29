"""Synthetic RIPscrip fixtures for the M3 qualification.

Repo-safe: every byte is built from known commands here. No corpus material is read or copied.

Model (checked against RIPlib at the pinned commit, see docs/M3-QUALIFICATION.md):
  * A pixel unit is 10 bytes: "c" "0" <colour> "|" "X" <x:2> <y:2> "|".
    Colour is a base-36 2-digit value, here 0..15. 'X' is RIP_PIXEL (x and y, each 2 base-36 digits).
    RIPlib scales y by 8/7 (ripscrip.c scale_y), so the pixel lands at (x, (y*8)//7).
  * RIP colour c is written to framebuffer index 240 + c (palette_slot in ripscrip.c).
  * A stream is "!|" followed by units. Units with a truncated tail are fine: the partial command
    is never dispatched and draws nothing.

Run: python -I tests/native-host/make_synthetic.py <out-dir>
writes the fixtures and prints one line per file: <name> <bytes>.
"""
import os
import sys

W, H = 640, 400
B36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
UNIT = 10
FB_BASE = 240  # framebuffer index of RIP colour 0


def mega2(v):
    if not 0 <= v < 1296:
        raise ValueError(v)
    return B36[v // 36] + B36[v % 36]


def scale_y(y):
    return (y * 8) // 7


def unit_pos(k):
    """Pre-scale (x, y) for unit k. Distinct for every k that fits the screen."""
    return 2 + (k % 300) * 2, 2 + (k // 300) * 2


def unit_bytes(k):
    x, y = unit_pos(k)
    return ("c0" + B36[k % 16] + "|X" + mega2(x) + mega2(y) + "|").encode("ascii")


def pixel_stream(n):
    """Exactly n bytes. Returns (bytes, complete_unit_count)."""
    if n < 2:
        return (b"!" if n == 1 else b""), 0
    out = bytearray(b"!|")
    count = 0
    while len(out) + UNIT <= n:
        out += unit_bytes(count)
        count += 1
    rest = n - len(out)
    if rest:
        out += unit_bytes(count)[:rest]
    assert len(out) == n
    return bytes(out), count


def expected_units(count):
    """Expected (x, scaled_y, framebuffer_index) for the first `count` units."""
    pts = []
    for k in range(count):
        x, y = unit_pos(k)
        pts.append((x, scale_y(y), FB_BASE + (k % 16)))
    return pts


def mixed_stream(count):
    """Units on their own lines, each line preceded by an ANSI SGR line and some plain text.
    Ends with a complete unit so the last pixel is dispatched."""
    out = bytearray()
    for k in range(count):
        out += b"\x1b[3%dm" % (k % 8)
        out += b"\r\n"
        out += b"plain text %d\r\n" % k
        out += b"!|" + unit_bytes(k) + b"\r\n"
    return bytes(out)


def shapes_stream():
    """Hand-checked commands with explicit expected framebuffer indices.
    Returns (bytes, [(x, y, expected_index), ...]). Expectations are derived by hand:
      line  !|c0F|L0A0A2S1E|  from (10,10) to (100,50): y scaled to 11 and 57; colour 15 -> 255
      fill  !|S0104|          pattern 1, colour 4 -> index 244 on bar pixels
      bar   B0K0K1414|        x 20..40, y 20..40 scaled to 22..45 (22..46 before patch 21)
      pixel !|c0A|X5K1O|      colour 10 -> 250 at (200, 68)
    """
    data = (
        b"!|c0F|L0A0A2S1E|"
        b"S0104|B0K0K1414|"
        b"c0A|X5K1O|"
    )
    pts = [
        (10, 11, 255), (100, 57, 255),  # line endpoints
        (30, 34, 244), (20, 22, 244), (40, 45, 244),  # bar interior and corners
        (19, 22, 240), (41, 45, 240), (30, 46, 240),  # just outside the bar: empty screen is slot 0
        (200, 68, 250),  # single pixel
    ]
    return data, pts


# Issue #4: flood fills that got out of their outline. In both, RIPterm's rules keep the red fill inside.
FILL_FIXTURES = {
    # A Bezier side, then a black Bezier one pixel to the right of it, given from the other end.
    "fill-bezier.rip": b"!|*|c0F|Z8C1O9I2X8Q517Z640K|L7Z642S64|L2S648C1O|c00|Z80648R519J2X8D1O0K|S010C|F5K5A0F|\r\n",
    # An outline that stops one pixel short of the right screen edge.
    "fill-edge.rip": b"!|*|c0F|L0046HQ46|S010C|F8C5K0F|\r\n",
}


def write_all(out_dir):
    os.makedirs(out_dir, exist_ok=True)
    written = []
    for n in (0, 1, 4095, 4096, 4097, 8191, 8192, 8193):
        data, count = pixel_stream(n)
        name = f"pixels-{n}.rip"
        with open(os.path.join(out_dir, name), "wb") as f:
            f.write(data)
        written.append((name, len(data), count))
    data, count = pixel_stream(16384)
    with open(os.path.join(out_dir, "pixels-16384.rip"), "wb") as f:
        f.write(data)
    written.append(("pixels-16384.rip", len(data), count))
    mixed = mixed_stream(600)
    with open(os.path.join(out_dir, "mixed-ansi.rip"), "wb") as f:
        f.write(mixed)
    written.append(("mixed-ansi.rip", len(mixed), 600))
    shapes, _ = shapes_stream()
    with open(os.path.join(out_dir, "shapes.rip"), "wb") as f:
        f.write(shapes)
    written.append(("shapes.rip", len(shapes), None))
    for name, data in FILL_FIXTURES.items():
        with open(os.path.join(out_dir, name), "wb") as f:
            f.write(data)
        written.append((name, len(data), None))
    for name, nbytes, count in written:
        print(name, nbytes, "units=" + str(count) if count is not None else "")
    return written


if __name__ == "__main__":
    if len(sys.argv) != 2:
        print("usage: make_synthetic.py <out-dir>", file=sys.stderr)
        sys.exit(2)
    write_all(sys.argv[1])
