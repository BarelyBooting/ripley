"""Render the visual check of RIPley font 0 (CP437 8x8) from the built binary.

    python -I tools/font/render_atlas.py fonts/font0/font0-cp437-8x8.bin docs/font0-atlas.png \
        docs/font0-atlas.txt docs/font0-samples.png

Outputs:
  docs/font0-atlas.png    16x16 grid of all 256 glyphs at 3x scale, with code numbers
  docs/font0-atlas.txt    text sheet: the same grid in '#'/'.' form, with code headers
  docs/font0-samples.png  sample lines (ASCII text, a box frame, shade and block bars) at 3x
Needs Pillow.  The PNG is for a human to inspect; the checks are in check_cp437.py.
"""
import sys

from PIL import Image, ImageDraw, ImageFont

SCALE = 3
CELL_W, CELL_H = 8 * SCALE + 12, 8 * SCALE + 18  # glyph plus margin and label space


def glyph_rows(blob, code):
    return [format(b, "08b").replace("0", ".").replace("1", "#") for b in blob[code * 8:code * 8 + 8]]


def draw_glyph(draw, x0, y0, rows, ink=(0, 0, 0)):
    for y, row in enumerate(rows):
        for x, c in enumerate(row):
            if c == "#":
                draw.rectangle([x0 + x * SCALE, y0 + y * SCALE,
                                x0 + x * SCALE + SCALE - 1, y0 + y * SCALE + SCALE - 1], fill=ink)


def render_grid(blob, out_png, out_txt):
    font = ImageFont.load_default(size=10)
    W, H = 16 * CELL_W, 16 * CELL_H
    img = Image.new("RGB", (W, H), (255, 255, 255))
    d = ImageDraw.Draw(img)
    lines = ["RIPley font 0, CP437 8x8. Row = high nibble, column = low nibble.", ""]
    lines.append("     " + "  ".join(f"{c:X}" for c in range(16)))
    for r in range(16):
        for c in range(16):
            code = r * 16 + c
            x0, y0 = c * CELL_W, r * CELL_H
            d.rectangle([x0, y0, x0 + CELL_W - 1, y0 + CELL_H - 1], outline=(200, 200, 200))
            d.text((x0 + 4, y0 + 2), f"{code:02X}", fill=(120, 0, 0), font=font)
            draw_glyph(d, x0 + 6, y0 + 16, glyph_rows(blob, code))
    for r in range(16):
        lines.append("")
        lines.append(f"{r:X}0-{r:X}F")
        for k in range(8):
            cells = []
            for c in range(16):
                cells.append(glyph_rows(blob, r * 16 + c)[k])
            lines.append("  ".join(cells))
    img.save(out_png)
    open(out_txt, "w", encoding="utf-8", newline="\n").write("\n".join(lines) + "\n")


def encode_line(text):
    """Map text to CP437 codes for the sample: characters the codec knows, else '?'."""
    out = []
    for ch in text:
        try:
            out.append(ch.encode("cp437")[0])
        except UnicodeEncodeError:
            out.append(0x3F)
    return out


def render_samples(blob, out_png):
    samples = [
        "The quick brown fox jumps over the lazy dog 0123456789",
        "Café naïve Ça à l’été – Ångström über",
        "Greek: α β? δ Ω π σ  Math: ± ≤ ≥ ≈ ∞ √",
        "¿¡ ¢£¥ ₧ «»  ½ ¼ ² ° ∙ ·",
    ]
    box = [
        [0xDA] + [0xC4] * 10 + [0xBF],
        [0xB3] + [ord(" ")] * 10 + [0xB3],
        [0xB3] + list(b"box frame ") + [ord(" ")] * 0 + [0xB3],
        [0xB3] + [ord(" ")] * 10 + [0xB3],
        [0xC0] + [0xC4] * 10 + [0xD9],
    ]
    shade = [0xDB] * 4 + [0xB2] * 4 + [0xB1] * 4 + [0xB0] * 4 + [0xDB] * 4
    dbl = [
        [0xC9] + [0xCD] * 10 + [0xBB],
        [0xBA] + [ord(" ")] * 10 + [0xBA],
        [0xC8] + [0xCD] * 10 + [0xBC],
    ]
    rows_out = [encode_line(s) for s in samples]
    rows_out += [[]] + box + [[]] + [shade] + [[]] + dbl
    width = max(len(r) for r in rows_out) * 8 * SCALE + 16
    height = len(rows_out) * (8 * SCALE + 6) + 16
    img = Image.new("RGB", (width, height), (255, 255, 255))
    d = ImageDraw.Draw(img)
    y = 8
    for codes in rows_out:
        x = 8
        for code in codes:
            draw_glyph(d, x, y, glyph_rows(blob, code))
            x += 8 * SCALE
        y += 8 * SCALE + 6
    img.save(out_png)


def main():
    binp, out_png, out_txt, samples_png = sys.argv[1:5]
    blob = open(binp, "rb").read()
    assert len(blob) == 2048, "font must be 2048 bytes"
    render_grid(blob, out_png, out_txt)
    render_samples(blob, samples_png)
    print("wrote", out_png, out_txt, samples_png)


if __name__ == "__main__":
    main()
