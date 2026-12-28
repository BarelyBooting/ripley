"""The RIPscrip 1.54 command table: one row per command, with a CC0 fixture, an expected result and a measured status.

Usage:
  python -I command_table.py <harness.exe> --check   run every row and compare docs/RIP-COMPATIBILITY.md and commands/ with the result
  python -I command_table.py <harness.exe> --write   the same run, then write the fixtures and the table
  add --plant to --check to prove the checker can fail: it swaps one measured status and must then report drift

Apart from "not supported", the status column is never typed. For each row the fixture is rendered and its expectation tested; then the command under
test is taken out of the fixture and the expectation is tested again. The second run has to FAIL, otherwise the fixture
says nothing about the command and the row counts as "not tested". So a row reads
  passed       the expectation holds with the command and does not hold without it
  failed       the expectation does not hold with the command
  not tested   the expectation holds either way, or there is nothing to observe on the host
  not supported  the one status that is declared in the row and not measured: RIPley leaves the command out on purpose
  could not run  no harness output
The expected results come from the 1.54 text or from RIPterm 1.54 screens of our own documents. Reading our source is not
evidence. The fixtures are our own work (docs/FIXTURES-CC0.md) and hold no text from the specification.
"""
import os
import re
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
DOC = os.path.join(HERE, "..", "..", "docs", "RIP-COMPATIBILITY.md")
FIX = os.path.join(HERE, "commands")
BEGIN, END = "<!-- command table: begin (tests/native-host/command_table.py --write) -->", "<!-- command table: end -->"
W, H = 640, 400
B36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"


def m(*v):
    return "".join(B36[n // 36] + B36[n % 36] for n in v)


class Shot:
    """One rendered fixture. Coordinates are RIP coordinates (640x350)."""

    def __init__(self, fb, ppm, plan):
        self.fb, self.rgb = fb, ppm.split(b"\n", 3)[3]
        self.mouse = int(re.search(r"mouse=(\d+)", plan)[1])
        self.vp = tuple(int(v) for v in re.search(r"vp=([\d,]+)", plan)[1].split(","))
        self.tx, self.txhash = re.search(r"tx=(\d+):(\w+)", plan).groups()

    def px(self, x, y):
        v = self.fb[(y * 8 // 7) * W + x]
        return v - 240 if v >= 240 else 0

    def color(self, x, y):
        o = ((y * 8 // 7) * W + x) * 3
        return tuple(self.rgb[o:o + 3])

    def is_(self, *triples):
        return all(self.px(x, y) == c for x, y, c in triples)

    def ink(self, x0, y0, x1, y1, c=15):
        return sum(self.px(x, y) == c for y in range(y0, y1 + 1) for x in range(x0, x1 + 1))

    def sent(self, data):
        h = 0xcbf29ce484222325
        for b in data:
            h = ((h ^ b) * 0x100000001b3) & (2 ** 64 - 1)
        return int(self.tx) == len(data) and self.txhash == f"{h:016x}"


R = "|*|c0F"                                   # reset, white pen: the start of most fixtures
BLUE = "|S0101|B" + m(0, 0, 639, 349)          # a blue screen to draw on
BOX = "|S0104|B" + m(20, 20, 39, 39)           # a red 20x20 block to copy
GRAB = BOX + "|1C" + m(20, 20, 39, 39) + "0"
# (level, letter, name, before, command under test, after, expected result in words, test, note)
ROWS = [
 (0, "w", "RIP_TEXT_WINDOW", "|*", "|w" + m(10, 10, 40, 20) + "00", "\r\nHELLO", "text lands in the window: cell 10,10 is ink, the top left is not",
  lambda s: s.ink(80, 80, 130, 90, 7) + s.ink(80, 80, 130, 90, 15) > 20, ""),
 (0, "v", "RIP_VIEWPORT", R, "|v" + m(100, 100, 200, 200), "|S0104|B" + m(0, 0, 639, 349), "drawing is clipped to 100,100 to 200,200",
  lambda s: s.is_((150, 150, 4), (99, 150, 0), (201, 150, 0), (150, 202, 0)), "RIPterm places coordinates relative to the viewport; RIPley clips but keeps them absolute."),
 (0, "*", "RIP_RESET_WINDOWS", R + BLUE + "|1M00" + m(0, 0, 50, 50) + "1100000X", "|*", "", "the screen is black and the mouse fields are gone",
  lambda s: s.px(300, 200) == 0 and s.mouse == 0, ""),
 (0, "e", "RIP_ERASE_WINDOW", "|*|w" + m(10, 10, 40, 20) + "00\r\nHELLO\r\n!", "|e", "", "the text window is empty again",
  lambda s: s.ink(80, 80, 130, 90, 7) + s.ink(80, 80, 130, 90, 15) == 0, ""),
 (0, "E", "RIP_ERASE_VIEW", R + BLUE + "|v" + m(100, 100, 200, 200), "|E", "", "the viewport is black, the rest stays blue",
  lambda s: s.is_((150, 150, 0), (50, 50, 1)), ""),
 (0, "g", "RIP_GOTOXY", "|*|w" + m(10, 10, 40, 20) + "00", "|g" + m(20, 3), "\r\nHELLO", "text starts at column 20, row 3 of the window",
  lambda s: s.ink(240, 122, 290, 133, 7) + s.ink(240, 122, 290, 133, 15) > 20, ""),
 (0, "H", "RIP_HOME", "|*|w" + m(10, 10, 40, 20) + "00\r\nHELLO\r\n!", "|H", "\r\nMMMMMMMMMM", "text starts again at the window's first cell",
  lambda s: s.ink(120, 80, 160, 87, 7) + s.ink(120, 80, 160, 87, 15) > 20, ""),
 (0, ">", "RIP_ERASE_EOL", "|*|w" + m(10, 10, 40, 20) + "00\r\nHELLO\r\n!|H", "|>", "", "the first line of the window is empty",
  lambda s: s.ink(80, 80, 130, 90, 7) + s.ink(80, 80, 130, 90, 15) == 0, ""),
 (0, "c", "RIP_COLOR", "|*|c0F", "|c0C", "|L" + m(10, 100, 200, 100), "the line has colour 12", lambda s: s.px(100, 100) == 12, ""),
 (0, "Q", "RIP_SET_PALETTE", R + BLUE, "|Q" + m(0, 36, 2, 3, 4, 5, 20, 7, 56, 57, 58, 59, 60, 61, 62, 63), "", "entry 1 is EGA value 36, light red: 255,0,0",
  lambda s: s.color(300, 200) == (255, 0, 0), ""),
 (0, "a", "RIP_ONE_PALETTE", R + BLUE, "|a" + m(1, 36), "", "entry 1 is EGA value 36: 255,0,0", lambda s: s.color(300, 200) == (255, 0, 0), ""),
 (0, "W", "RIP_WRITE_MODE", R + BLUE + "|W01", "|W00", "|L" + m(10, 100, 200, 100), "|W00 draws the plain colour",
  lambda s: s.px(100, 100) == 15, "RIPterm 1.54 draws |W01 in copy mode too, and so does RIPley, so on screen the two modes look the same."),
 (0, "m", "RIP_MOVE", R, "|m" + m(200, 100), "|THELLO", "text starts at 200,100", lambda s: s.ink(200, 100, 240, 108) > 30, ""),
 (0, "T", "RIP_TEXT", R + "|m" + m(200, 100), "|THELLO", "", "text is drawn at the current position", lambda s: s.ink(200, 100, 240, 108) > 30, ""),
 (0, "@", "RIP_TEXT_XY", R, "|@" + m(200, 100) + "HELLO", "", "text is drawn at 200,100", lambda s: s.ink(200, 100, 240, 108) > 30, ""),
 (0, "Y", "RIP_FONT_STYLE", R, "|Y00000400", "|@" + m(200, 100) + "H", "font 0 at size 4 is a 32-pixel cell",
  lambda s: s.ink(200, 110, 232, 130) > 100, ""),
 (0, "X", "RIP_PIXEL", R, "|X" + m(100, 100), "", "one pixel at 100,100", lambda s: s.is_((100, 100, 15), (101, 100, 0), (100, 101, 0)), ""),
 (0, "L", "RIP_LINE", R, "|L" + m(10, 100, 200, 100), "", "a line from 10,100 to 200,100", lambda s: s.is_((10, 100, 15), (200, 100, 15), (201, 100, 0)), ""),
 (0, "R", "RIP_RECTANGLE", R, "|R" + m(10, 10, 100, 100), "", "four sides, empty inside",
  lambda s: s.is_((10, 50, 15), (100, 50, 15), (50, 10, 15), (50, 100, 15), (50, 50, 0)), ""),
 (0, "B", "RIP_BAR", R + "|S0104", "|B" + m(10, 10, 100, 100), "", "filled in the fill colour, no border",
  lambda s: s.is_((10, 10, 4), (100, 100, 4), (50, 50, 4), (101, 50, 0)), ""),
 (0, "C", "RIP_CIRCLE", R, "|C" + m(300, 150, 60), "", "60 pixels across from the centre, 46 up and down, empty inside",
  lambda s: s.is_((240, 150, 15), (360, 150, 15), (300, 150, 0)) and s.ink(300, 103, 300, 105) > 0 and s.ink(300, 195, 300, 197) > 0, ""),
 (0, "O", "RIP_OVAL", R, "|O" + m(300, 150, 0, 360, 80, 40), "", "outline through 220,150 and 300,110",
  lambda s: s.is_((220, 150, 15), (380, 150, 15), (300, 150, 0)) and s.ink(300, 108, 300, 112) > 0, ""),
 (0, "o", "RIP_FILLED_OVAL", R + "|S0104", "|o" + m(300, 150, 80, 40), "", "red inside a white outline",
  lambda s: s.is_((300, 150, 4), (220, 150, 15), (380, 150, 15)), ""),
 (0, "A", "RIP_ARC", R, "|A" + m(300, 150, 0, 90, 60), "", "the upper right quarter only",
  lambda s: s.px(360, 150) == 15 and s.ink(240, 100, 290, 200) == 0 and s.ink(301, 100, 360, 149) > 40, ""),
 (0, "V", "RIP_OVAL_ARC", R, "|V" + m(300, 150, 0, 90, 80, 40), "", "the upper right quarter only",
  lambda s: s.px(380, 150) == 15 and s.ink(220, 100, 290, 200) == 0 and s.ink(301, 100, 380, 149) > 40, ""),
 (0, "I", "RIP_PIE_SLICE", R + "|S0104", "|I" + m(300, 150, 0, 90, 60), "", "a red quarter slice with a white outline",
  lambda s: s.is_((320, 135, 4), (300, 140, 15), (330, 150, 15), (280, 160, 0)), ""),
 (0, "i", "RIP_OVAL_PIE_SLICE", R + "|S0104", "|i" + m(300, 150, 0, 90, 80, 40), "", "a red quarter slice with a white outline",
  lambda s: s.is_((320, 135, 4), (300, 140, 15), (330, 150, 15), (280, 160, 0)), ""),
 (0, "Z", "RIP_BEZIER", R, "|Z" + m(100, 200, 150, 100, 250, 100, 300, 200, 20), "", "ends at 100,200 and 300,200, top of the curve at row 125",
  lambda s: s.is_((100, 200, 15), (300, 200, 15)) and s.ink(200, 123, 200, 127) > 0, ""),
 (0, "P", "RIP_POLYGON", R, "|P" + m(3, 100, 100, 200, 100, 200, 200), "", "three sides, closed, empty inside",
  lambda s: s.is_((150, 100, 15), (200, 150, 15), (150, 150, 15), (180, 120, 0)), ""),
 (0, "p", "RIP_FILL_POLYGON", R + "|S0104", "|p" + m(3, 100, 100, 200, 100, 200, 200), "", "red inside a white outline",
  lambda s: s.is_((150, 100, 15), (180, 120, 4), (120, 180, 0)), ""),
 (0, "l", "RIP_POLYLINE", R, "|l" + m(3, 100, 100, 200, 100, 200, 200), "", "two sides, not closed",
  lambda s: s.is_((150, 100, 15), (200, 150, 15), (150, 150, 0)), ""),
 (0, "F", "RIP_FILL", R + "|R" + m(100, 100, 200, 200) + "|S0104", "|F" + m(150, 150, 15), "", "red up to the white border",
  lambda s: s.is_((101, 101, 4), (199, 199, 4), (100, 150, 15), (99, 150, 0)), ""),
 (0, "=", "RIP_LINE_STYLE", R, "|=00000003", "|L" + m(10, 100, 200, 100), "the line is three rows thick",
  lambda s: s.is_((100, 99, 15), (100, 100, 15), (100, 101, 15), (100, 97, 0)), "Rectangles and polygons ignore the thickness."),
 (0, "S", "RIP_FILL_STYLE", R, "|S0204", "|B" + m(0, 0, 100, 100), "style 2: two red rows, two black rows",
  lambda s: s.is_((50, 0, 4), (50, 1, 4), (50, 2, 0), (50, 3, 0), (50, 8, 4)), ""),
 (0, "s", "RIP_FILL_PATTERN", R, "|s" + m(255, 0, 255, 0, 255, 0, 255, 0) + "04", "|B" + m(0, 0, 100, 100), "every other row is red",
  lambda s: s.is_((50, 0, 4), (50, 1, 0), (50, 2, 4)), ""),
 (0, "#", "RIP_NO_MORE", R + "|L" + m(10, 100, 200, 100), "|#|#|#", "|L" + m(10, 120, 200, 120), "nothing changes and later commands still draw",
  lambda s: s.is_((100, 100, 15), (100, 120, 15)), "The end of a scene has no visible effect to observe."),
 (1, "M", "RIP_MOUSE", R, "|1M00" + m(10, 10, 100, 50) + "1100000HOST", "", "one mouse field is registered", lambda s: s.mouse == 1, ""),
 (1, "K", "RIP_KILL_MOUSE_FIELDS", R + "|1M00" + m(10, 10, 100, 50) + "1100000HOST", "|1K", "", "no mouse field is left", lambda s: s.mouse == 0, ""),
 (1, "T", "RIP_BEGIN_TEXT", R, "|1T" + m(100, 100, 400, 200) + "00", "|1t0HELLO|1E", "region text starts at 100,100",
  lambda s: s.ink(100, 98, 140, 116) > 30, ""),
 (1, "t", "RIP_REGION_TEXT", R + "|1T" + m(100, 100, 400, 200) + "00", "|1t0HELLO", "|1E", "one line of text in the region",
  lambda s: s.ink(100, 98, 140, 116) > 30, ""),
 (1, "E", "RIP_END_TEXT", R + "|1T" + m(100, 100, 400, 200) + "00", "|1E", "|1t0HELLO", "text after the end of the region is not drawn",
  lambda s: s.ink(100, 98, 140, 116) == 0, ""),
 (1, "C", "RIP_GET_IMAGE", R + BOX, "|1C" + m(20, 20, 39, 39) + "0", "|1P" + m(200, 100) + "000", "the copied block can be put elsewhere",
  lambda s: s.is_((205, 105, 4), (220, 105, 0)), ""),
 (1, "P", "RIP_PUT_IMAGE", R + GRAB, "|1P" + m(200, 100) + "000", "", "the block appears at 200,100", lambda s: s.is_((200, 100, 4), (219, 119, 4), (220, 105, 0)), ""),
 (1, "W", "RIP_WRITE_ICON", R + GRAB, "|1W0OWN.ICN", "|1I" + m(200, 100) + "00000OWN.ICN", "the saved icon loads under its name",
  lambda s: s.is_((205, 105, 4), (220, 105, 0)), "Kept in memory for the session, not in a file."),
 (1, "I", "RIP_LOAD_ICON", R + GRAB + "|1W0OWN.ICN", "|1I" + m(200, 100) + "00000OWN.ICN", "", "the icon appears at 200,100",
  lambda s: s.is_((205, 105, 4), (220, 105, 0)), "RIPley ships no original icon files, but you can add your own. Three WORLD icons have a stand-in in the app. A missing icon shows as an empty 32x32 box."),
 (1, "B", "RIP_BUTTON_STYLE", R, "|1B" + m(100, 50, 2) + "0000" + m(3, 0, 15, 15, 8, 4, 0, 0, 0, 0) + "000000", "|1U" + m(100, 100, 0, 0, 0) + "00<><>", "a red button, 100 by 50 as the style says",
  lambda s: s.is_((150, 125, 4), (190, 140, 4), (201, 125, 0), (150, 151, 0)), "Bevels are drawn inside the box; RIPterm draws them around it."),
 (1, "U", "RIP_BUTTON", R + "|1B" + m(0, 0, 2) + "0000" + m(3, 0, 15, 15, 8, 4, 0, 0, 0, 0) + "000000", "|1U" + m(100, 100, 200, 150, 0) + "00<><>HOST", "", "a button is drawn and can be tapped",
  lambda s: s.px(150, 125) == 4 and s.mouse == 1, ""),
 (1, "D", "RIP_DEFINE", R, "|1D00000APP1,10:?question?own text", "|@" + m(100, 100) + "$APP1$", "",
  None, "The variable needs the user's answer, which the host harness cannot give."),
 (1, "<esc>", "RIP_QUERY", R, "|1\x1b0000$RIPVER$", "", "a reply is sent",
  lambda s: int(s.tx) > 0, "No reply. RIPlib expects one argument digit more than the 1.54 text gives, and answers only for variables the stream defined itself."),
 (1, "G", "RIP_COPY_REGION", R + BOX, "|1G" + m(20, 20, 39, 39, 0, 200), "", "the block is copied to line 200, same columns",
  lambda s: s.is_((25, 205, 4), (40, 205, 0), (25, 25, 4)), ""),
 (1, "R", "RIP_READ_SCENE", R, "|1R00000000OWN.RIP", "", "", "not supported", "There are no scene files on the device."),
 (1, "F", "RIP_FILE_QUERY", R, "|1F010000ABSENT.ICN", "", "the reply to a missing file is 0 and a return", lambda s: s.sent(b"0\r"), ""),
 (9, "<esc>", "RIP_ENTER_BLOCK_MODE", R, "|9\x1b00010000OWN.ICN<>", "", "", "not supported", "RIP commands do not start file transfers."),
]


def fixture(row, with_command=True):
    s = row[3] + (row[4] if with_command else "") + row[5]
    return ("!" + s + ("\r\n" if not s.endswith("\n") else "")).encode("latin1")


def file_name(row):
    return f"{row[0]}-{row[2][4:].lower().replace('_', '-')}.rip"


def shoot(exe, items):
    """Render {name: bytes}; returns {name: Shot or None}."""
    out = {}
    with tempfile.TemporaryDirectory() as d:
        paths = []
        for name, data in items.items():
            p = os.path.join(d, name)
            with open(p, "wb") as f:
                f.write(data)
            paths.append(p)
        subprocess.run([exe, "--dump", d] + paths, capture_output=True)
        plans = subprocess.run([exe, "--plans", "whole"] + paths, capture_output=True, text=True).stdout.splitlines()
        plans = {ln.split(" ")[0]: ln for ln in plans if "mouse=" in ln}
        for name, p in zip(items, paths):
            try:
                with open(p + ".fb", "rb") as f, open(p + ".ppm", "rb") as g:
                    out[name] = Shot(f.read(), g.read(), plans[name])
            except (OSError, KeyError):
                out[name] = None
    return out


def measure(exe):
    items = {}
    for r in ROWS:
        items[file_name(r)] = fixture(r)
        items["without-" + file_name(r)] = fixture(r, False)
    shots = shoot(exe, items)
    status = {}
    for r in ROWS:
        n, test = file_name(r), r[7]
        a, b = shots[n], shots["without-" + n]
        if a is None or b is None:
            status[n] = "could not run"
        elif test is None or isinstance(test, str):
            status[n] = test or "not tested"
        elif not test(a):
            status[n] = "failed"
        else:
            status[n] = "not tested" if test(b) else "passed"
    return status


def table(status):
    esc = lambda s: s.replace("|", "\\|")
    out = [BEGIN, "", "| Level | Command | Name (section of the 1.54 text) | Fixture | Expected result | Status | Note |", "|---|---|---|---|---|---|---|"]
    for r in ROWS:
        n = file_name(r)
        out.append(f"| {r[0]} | `{esc('|' + (str(r[0]) if r[0] else '') + r[1])}` | {r[2]} | `{n}` | {esc(r[6]) or 'none on the host'} | {status[n]} | {esc(r[8])} |")
    count = {}
    for v in status.values():
        count[v] = count.get(v, 0) + 1
    out += ["", f"{len(ROWS)} commands: " + ", ".join(f"{count[k]} {k}" for k in ("passed", "failed", "not tested", "not supported", "could not run") if k in count) + ".", "", END]
    return "\n".join(out)


def main():
    exe = os.path.abspath(sys.argv[1])
    status = measure(exe)
    for r in ROWS:
        print(f"{status[file_name(r)]:14s} {r[0]} {r[1]:6s} {r[2]}")
    if "--plant" in sys.argv:
        k = next(n for n, v in status.items() if v == "passed")
        status[k] = "failed"
    new = table(status)
    with open(DOC, encoding="utf-8", newline="") as f:
        doc = f.read()
    a, b = doc.index(BEGIN), doc.index(END) + len(END)
    if "--write" in sys.argv:
        os.makedirs(FIX, exist_ok=True)
        for r in ROWS:
            with open(os.path.join(FIX, file_name(r)), "wb") as f:
                f.write(fixture(r))
        with open(DOC, "w", encoding="utf-8", newline="") as f:
            f.write(doc[:a] + new + doc[b:])
        return 0
    drift = [] if doc[a:b] == new else ["docs/RIP-COMPATIBILITY.md does not match the measured table"]
    have = set(os.listdir(FIX)) if os.path.isdir(FIX) else set()
    want = {file_name(r): fixture(r) for r in ROWS}
    for n in sorted(have ^ set(want)):
        drift.append(f"commands/{n}: extra or missing")
    for n in sorted(have & set(want)):
        with open(os.path.join(FIX, n), "rb") as f:
            if f.read() != want[n]:
                drift.append(f"commands/{n}: differs from the script")
    if "could not run" in status.values():
        drift.append("some rows could not run")
    print("DRIFT: " + "; ".join(drift) if drift else f"OK: table and fixtures match {len(ROWS)} measured rows")
    return 1 if drift else 0


if __name__ == "__main__":
    sys.exit(main())
