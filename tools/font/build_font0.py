"""Build RIPley font 0 (8x8, CP437, 256 glyphs, 2048 bytes).

Codes 00h-7Fh: Atlas 286 original 8x8 font (MIT, Tony Atkins), read from the Atlas file
  src/core/font/font8x8.txt ("@HH name" header, then 8 rows of '#' and '.').
Codes 80h-FFh: Dominus d08cp437.fnt (SIL OFL 1.1), copied unmodified; raw bytes, 8 per glyph,
  most significant bit = left pixel.

Usage: python -I tools/font/build_font0.py <atlas-font8x8.txt> <d08cp437.fnt> <out.bin>
Prints the SHA-256 of the output. Parsing follows the Atlas tool (tools/c1/mkfont.py): a line
of exactly 8 '.'/'#' characters is a pixel row and is checked BEFORE the '#'-comment rule.
"""
import hashlib
import re
import sys


def read_atlas(path):
    glyphs = []  # (code, rows)
    for raw in open(path, encoding="utf-8"):
        line = raw.rstrip("\r\n")
        if not line.strip():
            continue
        if re.fullmatch(r"[.#]{8}", line):
            if not glyphs:
                raise SystemExit("pixel row outside a glyph")
            glyphs[-1][1].append(line)
        elif line.startswith("@"):
            m = re.fullmatch(r"@([0-9A-Fa-f]{2}) (\S.*)", line)
            if not m:
                raise SystemExit(f"bad glyph header: {line!r}")
            glyphs.append((int(m.group(1), 16), []))
        elif line.startswith("#"):
            continue
        else:
            raise SystemExit(f"unrecognised line: {line!r}")
    if [c for c, _ in glyphs] != list(range(0x80)):
        raise SystemExit("Atlas font must hold codes 00h-7Fh once each, in order")
    out = {}
    for code, rows in glyphs:
        if len(rows) != 8:
            raise SystemExit(f"glyph {code:02X} has {len(rows)} rows")
        out[code] = bytes(int(r.replace(".", "0").replace("#", "1"), 2) for r in rows)
    return out


def main():
    atlas, dominus, outp = sys.argv[1], sys.argv[2], sys.argv[3]
    a = read_atlas(atlas)
    d = open(dominus, "rb").read()
    if len(d) != 2048:
        raise SystemExit("Dominus font must be 2048 bytes")
    blob = b"".join(a[c] for c in range(0x80)) + d[0x80 * 8:]
    assert len(blob) == 2048
    open(outp, "wb").write(blob)
    print(hashlib.sha256(blob).hexdigest(), outp)


if __name__ == "__main__":
    main()
