#!/usr/bin/env python3
"""Writes app/src/test/resources/fixtures/synthetic-login-rip.bin: an original, synthetic stand-in for a RIP board's
login-to-welcome transition (replaces the private capture board-login-rip-20261213.bin, 0.9.0, lane B item OD-3).

It has the same structure the tests depend on, with made-up text and art: login text that ends in a password prompt;
the RIP query ESC[! followed by "_", CR and ESC[K on the same line; a block of ANSI art (SGR colours, CP437 blocks);
plain text lines; then, straight after an ESC[K, a RIP scene that starts with RIP_RESET_WINDOWS (!|*|1K), sets a
viewport and a text window, draws (lines, bars, fills, a button, text) over several RIP lines, ends with !|#|#|#;
then the post-scene text "Press any key to continue". CC0-1.0 (docs/FIXTURES-CC0.md).

    python -I tools/fixtures/make_synthetic_login.py        # rewrites the file; prints its sha256
"""
import hashlib
import os

ESC = "\x1b"
D = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"


def m(n):
    return D[(n // 36) % 36] + D[n % 36]


def xy(*v):
    return "".join(m(i) for i in v)


def rip(*cmds):
    return "!|" + "|".join(cmds) + "\r\n"


parts = [
    "\r\nExample BBS (synthetic)\r\n",
    "Your handle: example-user\r\n",
    "Password: ********\r\n",
    ESC + "[!_\r" + ESC + "[K\r\n",                       # the RIP query, then CR and erase-line on the same line
]
# ANSI art: four rows of coloured CP437 blocks (original pattern).
blocks = ["\xdb", "\xb2", "\xb1", "\xb0", "\xdc", "\xdf"]
for row in range(4):
    line = "  "
    for col in range(18):
        line += ESC + "[1;%dm" % (31 + (row + col) % 7) + blocks[(row * 3 + col) % len(blocks)] * 3 + " "
    parts.append(line + ESC + "[0m\r\n")
parts += [
    "\r\n",
    ESC + "[1;36mWelcome to the example board." + ESC + "[0m\r\n",
    "Checking your terminal...\r\n",
    "\r\n",
    ESC + "[0m\r",
    ESC + "[K",                                           # the scene follows the ESC[K directly, at line start
]
scene = [
    rip("*", "1K", "v" + xy(0, 0, 639, 349), "w" + xy(1, 40, 78, 42) + "10", "=" + "00000001", "W00", "Y" + "00000100"),
]
# Background, a frame and some bars.
scene.append(rip("S0101", "B" + xy(0, 0, 639, 319), "c0F", "R" + xy(8, 8, 631, 311), "c0E", "R" + xy(12, 12, 627, 307)))
for i in range(6):
    scene.append(rip("S01%02d" % (2 + i), "B" + xy(40 + i * 90, 60, 110 + i * 90, 120),
                     "c0%d" % (9 + i % 6), "L" + xy(40 + i * 90, 130, 110 + i * 90, 130)))
for i in range(8):
    scene.append(rip("c0B", "L" + xy(20, 150 + i * 10, 619, 150 + i * 10), "p" + xy(4, 30 + i * 70, 150 + i * 10)))
scene.append(rip("c0F", "@" + xy(200, 200) + "EXAMPLE BOARD", "@" + xy(200, 216) + "synthetic fixture"))
scene.append(rip("1U" + xy(240, 250, 400, 280) + "00" + "0" + "0" + "<>Enter<>" + "^M"))
scene.append(rip("#", "#", "#"))
parts += scene
parts += ["\r\n", ESC + "[1;37mPress any key to continue" + ESC + "[0m"]

data = "".join(parts).encode("latin-1")
here = os.path.dirname(os.path.abspath(__file__))
out = os.path.join(here, "..", "..", "app", "src", "test", "resources", "fixtures", "synthetic-login-rip.bin")
with open(out, "wb") as f:
    f.write(data)
print(os.path.normpath(out), len(data), hashlib.sha256(data).hexdigest())
