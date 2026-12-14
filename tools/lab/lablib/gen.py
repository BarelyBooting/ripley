"""Deterministic generators. Everything hostile is produced here from a seed; no stored hostile blobs.
Same seed and parameters give the same bytes (checked by the self-test)."""
import hashlib
import os
import random

ESC = b"\x1b"
CRLF = b"\r\n"
DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"


def mega(n, width=2):
    """RIPscrip MegaNum: base 36, `width` digits, most significant first."""
    n = max(0, int(n))
    s = ""
    for _ in range(width):
        s = DIGITS[n % 36] + s
        n //= 36
    return s


def xy(*vals):
    return "".join(mega(v) for v in vals)


def rip(*cmds):
    """One RIP line: !|cmd|cmd...  (cmds are str), CRLF terminated."""
    return ("!|" + "|".join(cmds)).encode("latin-1") + CRLF


def cp437(s):
    return s.encode("cp437")


# ---------------------------------------------------------------- (a) ANSI
def ansi_art(rows=25, cols=80):
    """Deterministic ANSI/CP437 page: clear, colours, double and single boxes, blocks, shades, cursor movement,
    80-column edge, a byte 0xFF (IAC test on telnet), then scrolling past the screen height."""
    o = bytearray()
    o += ESC + b"[0m" + ESC + b"[2J" + ESC + b"[H"
    o += ESC + b"[1;37;44m" + cp437("\u2554" + "\u2550" * 36 + "\u2557") + ESC + b"[0m\r\n"
    o += ESC + b"[1;37;44m" + cp437("\u2551  RIPley LAB: ANSI / CP437 page     \u2551") + ESC + b"[0m\r\n"
    o += ESC + b"[1;37;44m" + cp437("\u255a" + "\u2550" * 36 + "\u255d") + ESC + b"[0m\r\n"
    o += cp437("\u250c" + "\u2500" * 10 + "\u252c" + "\u2500" * 10 + "\u2510\r\n\u2502 single   \u2502 box      \u2502\r\n\u2514"
               + "\u2500" * 10 + "\u2534" + "\u2500" * 10 + "\u2518\r\n")
    o += cp437("blocks: \u2588\u2584\u258c\u2590\u2580  shades: \u2591\u2592\u2593\u2591\u2592\u2593") + CRLF
    for i in range(8):  # colour bars: 16 colours as shade blocks
        o += ESC + b"[%d;3%dm" % (i % 2, i) + cp437("\u2588\u2588\u2593\u2592\u2591 ")
    o += ESC + b"[0m" + CRLF
    o += b"bright: " + b"".join(ESC + b"[1;3%dmX" % i for i in range(8)) + ESC + b"[0m" + CRLF
    o += b"IAC byte test (0xFF x3, then 'ok'): " + b"\xff\xff\xff" + b"ok" + CRLF
    o += b"ruler: " + (b"1234567890" * 8)[: cols - 7] + CRLF
    o += (b"E" * cols) + CRLF  # exactly the width: autowrap edge case
    o += ESC + b"[10;40H" + b"[cursor at row 10 col 40]" + ESC + b"[1B" + ESC + b"[25D" + b"down 1, back 25" + ESC + b"[2A" + b"up 2"
    o += ESC + b"[s" + ESC + b"[20;1H" + b"saved/restored cursor test" + ESC + b"[u" + b"<restored>"
    o += ESC + b"[%d;1H" % rows + b"bottom-left " + ESC + b"[K" + CRLF
    for i in range(1, 61):  # scrolling: 60 numbered lines pass the 25-row screen
        o += b"scroll line %02d " % i + (b"-" * (i % 40)) + CRLF
    o += ESC + b"[0m" + b"END-OF-ANSI-PAGE" + CRLF
    return bytes(o)


def resize_frame(cols, rows):
    """Full-screen frame fitted to a size, used while the client resizes (NAWS or window-change)."""
    o = bytearray(ESC + b"[0m" + ESC + b"[2J" + ESC + b"[H")
    top = cp437("\u250c" + "\u2500" * (cols - 2) + "\u2510")
    bot = cp437("\u2514" + "\u2500" * (cols - 2) + "\u2518")
    o += top
    for r in range(2, rows):
        o += ESC + b"[%d;1H" % r + cp437("\u2502") + ESC + b"[%d;%dH" % (r, cols) + cp437("\u2502")
    o += ESC + b"[%d;1H" % rows + bot
    label = ("%dx%d" % (cols, rows)).encode()
    o += ESC + b"[%d;%dH" % (max(2, rows // 2), max(2, (cols - len(label)) // 2)) + ESC + b"[1;33m" + label + ESC + b"[0m"
    return bytes(o)


# ---------------------------------------------------------------- (b) RIP
REGIONS = [  # name, x0,y0,x1,y1, host text actually sent on tap (before the app's own CR handling)
    ("A", 40, 40, 240, 100, "RGN-A"),
    ("B", 300, 40, 500, 100, "RGN-B"),
    ("C", 40, 140, 240, 200, "RGN-C^M"),
    ("OVL1", 300, 140, 500, 200, "OVL-1"),
    ("OVL2", 360, 160, 560, 220, "OVL-2"),   # overlaps OVL1 in (360..500, 160..200): which one wins is an observation
    ("EDGE", 592, 300, 631, 339, "RGN-EDGE"),  # near the bottom-right corner of the 640x350 picture
]
BUTTON = ("BTN", 40, 240, 240, 300, "BTN-HOST")  # RIP_BUTTON (1U), not a mouse region


def rip_hit_screen():
    """RIP scene with mouse regions and one RIP_BUTTON. Coordinates are RIP pixels (640x350 picture space).
    Region = !|1M num(2) x0 y0 x1 y1 clk clr res(5) text. 1U = x0 y0 x1 y1 hotkey(2) flags(1) res(1) text.
    0.9.0: the region number (num, 2 MegaNum digits) was missing, which shifted every field so no region was ever
    hit (the same defect TouchDeviceTest.TouchScene fixed in its own scene); found when the tap sweep first ran."""
    lines = [rip("*", "c0F", "S0101")]
    lines.append(rip("c01", "B" + xy(0, 0, 639, 20)))
    lines.append(rip("c0F", "@" + xy(10, 6) + "RIPley LAB: tap regions (see server log)"))
    cols = {"A": "04", "B": "02", "C": "01", "OVL1": "05", "OVL2": "06", "EDGE": "0E"}
    for i, (name, x0, y0, x1, y1, txt) in enumerate(REGIONS):
        lines.append(rip("c" + cols[name], "B" + xy(x0, y0, x1, y1), "c0F", "@" + xy(x0 + 6, y0 + 6) + name))
        lines.append(rip("1M" + xy(i + 1) + xy(x0, y0, x1, y1) + "1" + "0" + "00000" + txt))
    n, x0, y0, x1, y1, txt = BUTTON
    lines.append(rip("1U" + xy(x0, y0, x1, y1) + "00" + "0" + "0" + "<>" + n + "<>" + txt))
    lines.append(rip("c0F", "@" + xy(10, 330) + "bottom text line"))
    return b"".join(lines)


def layout_dict():
    return {"regions": [dict(name=n, x0=a, y0=b, x1=c, y1=d, text=t) for n, a, b, c, d, t in REGIONS],
            "button": dict(name=BUTTON[0], x0=BUTTON[1], y0=BUTTON[2], x1=BUTTON[3], y1=BUTTON[4], text=BUTTON[5]),
            "picture": "640x350 RIP pixels; the app letterboxes it (ripRect in TerminalScreen.kt)"}


def repo_rip_files(repo_root):
    """Synthetic and reference RIP files from the repo, sorted, as (relpath, bytes)."""
    out = []
    for sub in ("tests/native-host/synthetic", "tests/ripterm-ref/docs"):
        d = os.path.join(repo_root, sub)
        if os.path.isdir(d):
            for f in sorted(os.listdir(d)):
                if f.endswith(".rip"):
                    with open(os.path.join(d, f), "rb") as fh:
                        out.append((sub + "/" + f, fh.read()))
    return out


# ---------------------------------------------------------------- (c) mixed
def mixed_stream():
    """ANSI and RIP in one stream. RIP starts mid-line (after text, no newline), ANSI follows a RIP line,
    ESC sequence split across a RIP command boundary, plain text between."""
    o = bytearray()
    o += ESC + b"[2J" + ESC + b"[H" + ESC + b"[1;32m" + b"ANSI line before RIP" + ESC + b"[0m" + CRLF
    o += b"text then RIP mid-line: " + rip("*", "c0E", "L" + xy(10, 10, 300, 200))  # RIP not at column 1
    o += ESC + b"[1;31m" + b"ANSI after RIP" + ESC + b"[0m" + CRLF
    o += rip("c0A", "B" + xy(50, 50, 150, 100), "@" + xy(60, 60) + "RIP box")
    o += ESC + b"[5;5H" + b"cursor-addressed ANSI text after RIP" + CRLF
    o += b"!" + b"not a rip line (bang alone)" + CRLF
    o += b"!|" + CRLF  # empty RIP line
    o += rip("c0C", "O" + xy(100, 100, 40, 20)) + b"trailing text on same line after RIP" + CRLF
    o += ESC + b"[1;3" + rip("c09", "L" + xy(0, 0, 50, 50)) + b"4mESC-sequence-split-by-a-RIP-line" + ESC + b"[0m" + CRLF
    o += ESC + b"[!" + b"after-detect-probe " + CRLF
    o += b"END-OF-MIXED" + CRLF
    return bytes(o)


# ---------------------------------------------------------------- (d) fragmentation
def stream_by_name(name, repo_root):
    """The byte stream a fragmentation run sends."""
    files = dict(repo_rip_files(repo_root))
    if name == "ansi":
        return ansi_art()
    if name == "mixed":
        return mixed_stream()
    if name == "all":
        parts = [ansi_art(), mixed_stream()]
        for rel in ("tests/native-host/synthetic/text.rip", "tests/native-host/synthetic/shapes.rip",
                    "tests/native-host/synthetic/mixed-ansi.rip", "tests/native-host/synthetic/pixels-4097.rip",
                    "tests/native-host/synthetic/pixels-8193.rip"):
            if rel in files:
                parts.append(files[rel] + CRLF)
        return b"".join(parts)
    for rel, b in files.items():
        if rel.endswith("/" + name) or rel == name:
            return b
    raise KeyError("unknown stream %r" % name)


def plan_sizes(total, mode, n=1, seed=1, lo=1, hi=64):
    """Write sizes covering `total` bytes. mode fixed (size n) or random (seeded, lo..hi)."""
    sizes = []
    left = total
    rng = random.Random(seed)
    while left > 0:
        s = n if mode == "fixed" else rng.randint(lo, hi)
        s = max(1, min(s, left))
        sizes.append(s)
        left -= s
    return sizes


def plan_digest(sizes):
    return hashlib.sha256(",".join(map(str, sizes)).encode()).hexdigest()[:16]


# ---------------------------------------------------------------- (e) interrupted
def partial_rip():
    return rip("*", "c0F")[:-2] + b"!|L0A0A" + b"5A"  # a command cut after 6 of its 8 argument digits, no terminator


def partial_esc():
    return b"visible text " + ESC + b"[1;3"  # ESC sequence cut mid-parameters


# ---------------------------------------------------------------- (h) hostile (lab only)
def _rip_cmd(c, args, lvl=""):
    return ("!|" + lvl + c + args).encode("latin-1") + CRLF


def hostile_cases(seed=1, scale=1.0):
    """Ordered list of (case name, bytes). Deterministic in (seed, scale). Aimed only at this lab.
    scale multiplies the repeat counts (0.1 for a quick run)."""
    rng = random.Random(seed)
    k = lambda n: max(1, int(n * scale))
    cases = []

    # H1 oversized coordinates and wrong-width arguments
    b = bytearray()
    for c, nargs in (("L", 4), ("B", 4), ("O", 4), ("C", 3), ("P", 3), ("@", 2), ("W", 4)):
        b += _rip_cmd(c, "ZZ" * nargs)
        b += _rip_cmd(c, "ZZZZZZ" * nargs)               # six-digit "coordinates"
        b += _rip_cmd(c, "".join(rng.choice(DIGITS) for _ in range(rng.randint(40, 400))))
    for _ in range(k(40)):
        b += _rip_cmd("L", xy(*[rng.randint(1000, 1295) for _ in range(4)]))
    b += _rip_cmd("1M", xy(0, 0, 1295, 1295) + "11" + "00000" + "HUGE-REGION")
    cases.append(("h1-rip-oversize-coords", bytes(b)))

    # H2 malformed commands from a seeded alphabet, with random truncation
    b = bytearray()
    alpha = "!|\\0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ<>$@#^%.,;:_-"
    for _ in range(k(300)):
        body = "".join(rng.choice(alpha) for _ in range(rng.randint(0, 60)))
        line = "!|" + rng.choice(["", "1", "L", "B", "1M", "1F", "1Q", "@", "c", "Y", "*"]) + body
        b += line.encode("latin-1") + rng.choice([CRLF, b"\n", b"\r", b"", b"\\\r\n"])
    cases.append(("h2-rip-malformed", bytes(b)))

    # H3 truncated arguments, each command cut at every length
    b = bytearray()
    for full in ("!|L0A0A5A5A", "!|1M0A0A5A5A1100000TEXT", "!|B0A0A5A5A", "!|@0A0Atext", "!|1U0A0A5A5A0000<>x<>y", "!|1F000000file.icn"):
        for n in range(2, len(full)):
            b += full[:n].encode() + CRLF
    cases.append(("h3-rip-truncated-args", bytes(b)))

    # H4 huge repeated commands: many lines, one very long line of commands, one 100 KB unterminated line
    b = bytearray()
    b += rip("c0F", "L" + xy(0, 0, 639, 349)) * k(20000)
    b += ("!|" + "|".join(["c0F", "L" + xy(1, 1, 600, 300)] * k(10000))).encode() + CRLF
    b += b"!|c0F|L" + b"0" * k(100000)
    b += CRLF
    cases.append(("h4-rip-huge-repeat", bytes(b)))

    # H5 escape sequences that make a terminal talk back or move the cursor to inject text
    b = bytearray()
    b += ESC + b"[1;1H" + b"INJECTED-AT-HOME " + ESC + b"[999;999H" + b"@@CORNER@@" + ESC + b"[0;0H"
    for q in (b"[5n", b"[6n", b"[c", b"[>c", b"[>0c", b"[=c", b"[?6n", b"[18t", b"[19t", b"[21t", b"[20t", b"[14t", b"[?1;2c",
              b"Z", b"[?u", b"[0x", b"[?996n"):
        b += ESC + q
    b += b"\x05"                                       # ENQ answerback
    b += ESC + b"P$qm" + ESC + b"\\"                    # DECRQSS
    b += ESC + b"P+q544e" + ESC + b"\\"                 # XTGETTCAP
    b += ESC + b"[8;5;20t" + ESC + b"[?1049h" + ESC + b"[?25l" + ESC + b"[?1000h" + ESC + b"[?1006h" + ESC + b"[?2004h"
    b += ESC + b"c" + ESC + b"[!p"                      # RIS, DECSTR
    b += b"A" * 200 + ESC + b"[" + b"9" * k(5000) + b"H"  # absurdly long numeric parameter
    cases.append(("h5-esc-cursor-and-queries", bytes(b)))

    # H6 OSC: titles, hyperlinks, clipboard, unterminated
    b = bytearray()
    b += ESC + b"]0;LAB-TITLE\x07" + ESC + b"]2;LAB-TITLE-2" + ESC + b"\\"
    b += ESC + b"]8;;http://lab.invalid/clickme" + ESC + b"\\link text" + ESC + b"]8;;" + ESC + b"\\"
    b += ESC + b"]52;c;" + b"TEFCLUNMSVBCT0FSRA==" + b"\x07"      # base64 of 'LAB-CLIPBOARD' (harmless)
    b += ESC + b"]52;c;?\x07" + ESC + b"]4;1;?\x07" + ESC + b"]10;?\x07" + ESC + b"]11;?\x07"
    b += ESC + b"]0;" + b"T" * k(70000) + b"\x07"
    b += ESC + b"]" + b"9" * k(70000)                              # never terminated
    b += b"\x07" + CRLF
    cases.append(("h6-osc", bytes(b)))

    # H7 sound and input-form markers (M6 finding F1: must produce NO client reply)
    b = bytearray(b"\x07\x07")
    for v in ("$BEEP$", "$BLIP$", "$ALARM$", "$PHASER$", "$MUSIC$", "$APP0$", "$APP9$", "$RIPVER$", "$ZZZ$"):
        b += ("!|1\x1b0000" + v).encode() + CRLF
    b += _rip_cmd("A", "0000snd.wav", "1") + _rip_cmd("Z", "0000song.mid", "1")
    b += _rip_cmd("Z", "0000x.mid\rINJECT\r", "1")
    b += _rip_cmd("Q", "ABC00$APP0$", "1") + _rip_cmd("D", "ABC00$APP0$:?name?default", "1")
    b += _rip_cmd("T", xy(0, 0, 50, 50) + "00", "1") + _rip_cmd("t", "form text", "1") + _rip_cmd("E", "", "1")
    cases.append(("h7-sound-input-markers", bytes(b)))

    # H8 file-request and query commands (RIP_FILE_QUERY, RIP_QUERY, RIP_READ_SCENE, RIP_PLAY ...)
    b = bytearray()
    for nm in ("../../../etc/passwd", "C:\\windows\\system.ini", "/dev/zero", "/sdcard/Download/x", "a" * 300, "x%s%n%s.icn",
               "icon.icn", "missing.icn", "CON", "..\\..\\boot.ini", "scene.rip", "." * 70):
        b += _rip_cmd("F", "000000" + nm, "1")
        b += _rip_cmd("R", nm, "1")
        b += _rip_cmd("I", xy(1, 1) + "0" + "000" + nm, "1")
        b += _rip_cmd("W", "00" + nm, "1")
    for _ in range(k(50)):
        b += ("!|1\x1b0000$" + "".join(rng.choice(DIGITS) for _ in range(rng.randint(1, 40))) + "$").encode() + CRLF
    b += b"!|1\x1b0000$GOTOURL$\r\n!|1\x1b0000$DATE$\r\n!|1\x1b0000$TIME$\r\n"
    cases.append(("h8-file-and-query-requests", bytes(b)))

    # H9 bare ESC[! flood (and variants) then a sane probe
    b = ESC + b"[!" * k(5000) + ESC + b"[1!" * k(2000) + ESC + b"[2!" * k(2000) + (ESC + b"[!\r\n") * k(2000)
    cases.append(("h9-esc-bang-flood", bytes(b)))
    return cases
