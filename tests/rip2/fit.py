"""Models of the RIPterm 2.30 primitives that the captures confirm (see RIP2-MEASURED.md)."""
import math


def quarter(rx, ry):
    """4-connected walk from (0,ry) to (rx,0): right while the midpoint of the next cell is inside, else down."""
    x, y = 0, ry
    q = [(x, y)]
    while y > 0 or x < rx:
        if y == 0:
            x += 1
        elif x == rx:
            y -= 1
        elif ry * ry * (x + .5) ** 2 + rx * rx * (y - .5) ** 2 < rx * rx * ry * ry:
            x += 1
        else:
            y -= 1
        q.append((x, y))
    return q


def ring(rx, ry):
    """Whole ellipse in counterclockwise order from (rx,0); y is up."""
    q = quarter(rx, ry)[::-1]                       # (rx,0) .. (0,ry)
    h = q + [(-x, y) for x, y in q[::-1][1:]]
    return h + [(-x, -y) for x, y in h[1:]]


def brush(pts, t):
    a = -(t // 2)
    return {(x + i, y + j) for x, y in pts for i in range(a, a + t) for j in range(a, a + t)}


def solid(rx, ry):
    """Everything on or inside the thin ring."""
    if rx < 0 or ry < 0:
        return set()
    row = {}
    for x, y in quarter(rx, ry):
        row[y] = max(row.get(y, 0), x)
    return {(x, s * y) for y, w in row.items() for x in range(-w, w + 1) for s in (1, -1)}


def thick_ring(rx, ry, t):
    """Thickness t: between radius r-(t-1)//2 and r+t//2, both rings included."""
    lo, hi = (t - 1) // 2, t // 2
    a, b = rx - lo, ry - lo
    inner = solid(a, b) - {(x, y) for x, y in ring(a, b)} if a >= 0 and b >= 0 else set()
    return solid(rx + hi, ry + hi) - inner
