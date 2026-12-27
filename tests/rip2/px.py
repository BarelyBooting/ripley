"""Pixel helpers for captures of RIPterm 2.30 (640x480 PNG)."""
import sys, os
import numpy as np
from PIL import Image
CAP = os.environ.get("RIPCAPS", r"D:\Scratch\ripterm230\caps\measured")
_l = [0, 9, 18, 27, 36, 45, 54, 63]
_b = [0, 21, 42, 63]
_r = [0, 10, 21, 31, 42, 52, 63]
P6 = [(0,0,0),(0,0,42),(0,42,0),(0,42,42),(42,0,0),(42,0,42),(42,21,0),(42,42,42),(21,21,21),(21,21,63),(21,63,21),(21,63,63),(63,21,21),(63,21,63),(63,63,21),(63,63,63)]
P6 += [(v,)*3 for v in (0,4,8,13,17,21,25,29,34,38,42,46,50,55,59,63)]
P6 += [(r, g, b) for r in _r for g in _l for b in _b]      # the draft's default table, 6-bit
P8 = [tuple(v << 2 | v >> 4 for v in c) for c in P6]


def load(name):
    return np.asarray(Image.open(os.path.join(CAP, name + ".png")).convert("RGB")).astype(int)


def key(a):
    return a[..., 0] << 16 | a[..., 1] << 8 | a[..., 2]


def idx(name):
    """Index image by exact match with the default palette (first entry wins); -1 where no entry matches."""
    k = key(load(name))
    out = np.full(k.shape, -1)
    for i in range(255, -1, -1):
        r, g, b = P8[i]
        out[k == (r << 16 | g << 8 | b)] = i
    return out


def box(m):
    ys, xs = np.nonzero(m)
    return None if len(xs) == 0 else (int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max()), len(xs))


def show(im, x0, y0, x1, y1, bg=0):
    for y in range(y0, y1 + 1):
        print("%3d " % y + "".join("." if v == bg else ("%02X" % v)[-1] if v >= 0 else "?" for v in im[y, x0:x1 + 1]))


def tag(name, lo=100, n=100):
    """Value n where a pixel has the colour of entry lo+n, else -1."""
    k = key(load(name))
    out = np.full(k.shape, -1)
    for i in range(n - 1, -1, -1):
        r, g, b = P8[lo + i]
        out[k == (r << 16 | g << 8 | b)] = i
    return out
