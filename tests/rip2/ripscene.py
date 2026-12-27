"""Builds our own RIPscrip 2.0 measuring scenes. No third-party content."""
import os
DIG = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#&"
HERE = os.path.dirname(os.path.abspath(__file__))


def num(v, w, base=36):
    s = ""
    for _ in range(w):
        s = DIG[v % base] + s
        v //= base
    if v:
        raise ValueError("number does not fit")
    return s


class Scene:
    """w = digits of an XY value, base = base math; kept in step with |n and |J by the caller's calls."""

    def __init__(self, reset=True):
        self.c, self.w, self.base = [], 2, 36
        if reset:
            self.raw("*")

    def raw(self, s):
        self.c.append(s)
        return self

    def n(self, v, w=2):
        return num(v, w, self.base)

    def xy(self, *v):
        return "".join(num(a, self.w, self.base) for a in v)

    def color(self, c):
        return self.raw("c" + self.n(c))

    def back(self, c):
        return self.raw("k" + self.n(c))

    def fill(self, pat, c):
        return self.raw("S" + self.n(pat) + self.n(c))

    def style(self, sty=0, thick=1, pat=0, off=0):
        return self.raw("=" + self.n(off, 1) + self.n(sty, 1) + self.n(pat, 4) + self.n(thick))

    def border(self, on):
        return self.raw("N" + self.n(on))

    def cmd(self, ch, *v):
        return self.raw(ch + self.xy(*v))

    def bar(self, x0, y0, x1, y1, c=None):
        if c is not None:
            self.fill(1, c)
        return self.cmd("B", x0, y0, x1, y1)

    def pix(self, x, y, c=None):
        if c is not None:
            self.color(c)
        return self.cmd("X", x, y)

    def size(self, w):
        self.raw("n" + self.n(w, 1) + "000")
        self.w = w
        return self

    def math(self, base):
        self.raw("J" + num(base, 2))
        self.base = base
        return self

    def text(self):
        out, line = [], "!"
        for c in self.c:
            if len(line) + len(c) + 1 > 200 and line != "!":
                out.append(line)
                line = "!"
            line += "|" + c
            while len(line) > 220:          # a long command continues after a trailing backslash
                out.append(line[:200] + "\\")
                line = line[200:]
        out.append(line)
        return "\r\n".join(out) + "\r\n"

    def save(self, name):
        with open(os.path.join(HERE, "scenes", name + ".rip"), "w", newline="", encoding="ascii") as f:
            f.write(self.text())
