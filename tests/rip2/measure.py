"""Checks the models of RIP2-MEASURED.md against the captures (RIPCAPS = folder with the PNG files).
Prints ok / FAIL / could-not-run per fact. Captures are not in the repository."""
import random
from px import *
from fit import *


def cut(m, cx, cy, r):
    return {(int(b) - r, int(a) - r) for a, b in zip(*np.nonzero(m[cy - r:cy + r + 1, cx - r:cx + r + 1]))}


def inner(S):
    return {(x, y) for x, y in S if (x + 1, y) in S and (x, y + 1) in S and (x + 1, y + 1) in S}


def world_to_device():
    k = load("a1_map").sum(2)
    return all(k[y * 480 // 350, y] > 0 for y in range(200, 300)) and (k[60:464, 200:300] > 0).sum() == 100


def default_palette():
    a = load("a7_pal")
    return all(tuple(a[(i // 32 * 12 + 5) * 480 // 350, i % 32 * 20 + 9]) == P8[i] for i in range(33, 256))


def nearest_colour():
    a, rnd = load("aa_direct"), random.Random(7)
    for j in range(128):
        c = [rnd.randrange(256) for _ in "rgb"]
        i = 128 + j
        ds = [sum(((v >> 2) - p) ** 2 for v, p in zip(c, q)) for q in P6]
        best = max(n for n in range(256) if ds[n] == min(ds))
        if tuple(a[(i // 32 * 12 + 5) * 480 // 350, i % 32 * 20 + 9]) != P8[best]:
            return False
    return True


def thin_circles():
    m = idx("b4_curves") == 60
    return cut(m, 80, 150, 52) == set(ring(50, 50)) and cut(m, 400, 150, 62) == set(ring(60, 60))


def thick_circles():
    m = idx("c3_thick") == 60
    return all(cut(m, 45 + i * 75, 60, 36) == thick_ring(30, 30, t) for i, t in enumerate(range(2, 10)))


def filled_circles():
    im = idx("c4_filled")
    return cut(im == 100, 80, 160, 22) == inner(solid(20, 20)) and cut(im == 100, 80, 50, 22) == solid(20, 20) - set(ring(20, 20))


def round_corners_default_frame():
    m = idx("d2_frame350") == 15
    c = {(int(b), int(a)) for a, b in zip(*np.nonzero(m[150:171, 20:41]))}
    return c == {(20 - x, 20 - y) for x, y in quarter(20, 20)}


def scaled_copy():
    t, x = tag("e1_scale"), 5
    for w in (50, 37, 99, 100, 101, 150):
        src = [(k + 1) * 100 // w if w <= 100 else -(-(k + 1) * 100 // w) for k in range(w)]
        if [int(v) for v in t[35, x:x + w]] != [v if v < 100 else -1 for v in src]:
            return False
        x += w + 5
    return True


if __name__ == "__main__":
    bad = 0
    for f in (world_to_device, default_palette, nearest_colour, thin_circles, thick_circles, filled_circles,
              round_corners_default_frame, scaled_copy):
        try:
            r = "ok" if f() else "FAIL"
        except FileNotFoundError as e:
            r = "could-not-run (%s)" % e.filename
        bad += r != "ok"
        print(f.__name__, r)
    sys.exit(bad != 0)
