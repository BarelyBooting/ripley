"""Shared helpers for the RIPterm 1.54 reference comparisons (second batch, 2026-12-06).

Our own synthetic documents only. A RIPterm capture is a 640x350 PNG (client area of the
DOSBox-X window, the bottom 14 rows are RIPterm's status bar); a host render is the 640x400 frame
the harness writes as PPM. RIPlib scales every y by 8/7 (ripscrip.c scale_y), so a RIPterm y maps to
(y * 8) // 7 in the host frame. Only x extents, sizes after unscaling, and offsets from the anchor
are compared. Needs Pillow for PNG input (python -I, standard library otherwise).
"""
import os
import subprocess

DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
RT_W, RT_H, RT_VISIBLE_H = 640, 350, 336   # rows 336..349 hold RIPterm's status bar


def mn(n, w=2):
    s = ""
    for _ in range(w):
        s = DIGITS[n % 36] + s
        n //= 36
    return s


def scale_y(y):
    return (y * 8) // 7


def write_doc(directory, name, lines):
    os.makedirs(directory, exist_ok=True)
    path = os.path.join(directory, name + ".rip")
    with open(path, "w", newline="") as f:
        for ln in lines:
            f.write(ln + "\r\n")
    return path


class Img:
    """Row-major RGB image with an ink predicate (any pixel with r+g+b > 150)."""

    def __init__(self, w, h, data, rt=False):
        self.w, self.h, self.d, self.rt = w, h, data, rt

    def at(self, x, y):
        o = (y * self.w + x) * 3
        return self.d[o], self.d[o + 1], self.d[o + 2]

    def on(self, x, y):
        r, g, b = self.at(x, y)
        return r + g + b > 150

    def bbox(self, x0, x1, y0, y1, pred=None):
        pred = pred or (lambda p: sum(p) > 150)
        lim = RT_VISIBLE_H if self.rt else self.h
        xs, ys = [], []
        for y in range(max(y0, 0), min(y1, lim, self.h)):
            for x in range(max(x0, 0), min(x1, self.w)):
                if self.rt and x < 8 and y < 8:
                    continue          # constant cursor block in the top-left corner of every capture
                if pred(self.at(x, y)):
                    xs.append(x)
                    ys.append(y)
        if not xs:
            return None
        return min(xs), max(xs), min(ys), max(ys), len(xs)


def read_ppm(path):
    data = open(path, "rb").read()
    parts = data.split(b"\n", 3)
    w, h = map(int, parts[1].split())
    return Img(w, h, parts[3])


def read_png(path):
    from PIL import Image
    im = Image.open(path).convert("RGB")
    return Img(im.width, im.height, im.tobytes(), rt=True)


def render_host(harness, outdir, docpath):
    os.makedirs(outdir, exist_ok=True)
    p = subprocess.run([harness, "--dump", outdir, docpath], capture_output=True, text=True)
    if p.returncode not in (0, 1):
        raise SystemExit("harness failed: " + p.stdout + p.stderr)
    return read_ppm(os.path.join(outdir, os.path.basename(docpath) + ".ppm"))
