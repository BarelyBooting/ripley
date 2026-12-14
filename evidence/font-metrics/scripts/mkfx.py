# Synthetic fixtures written here (our own commands only). Usage: python -I mkfx.py <outdir>
import os, sys
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
def md(n):  # RIP mega-digit: 0-9 then A-Z
    return chr(48 + n) if n < 10 else chr(55 + n)
def m2(n): return md(n // 36) + md(n % 36)
def write(name, data):
    open(os.path.join(out, name), "wb").write(data if isinstance(data, bytes) else data.encode("latin-1"))
TEXT = "Hello World"
# Stroke fonts, slot 01..0A, at sizes 1, 2, 4. Origin (20,150) to keep ink on-screen.
# |Y = font:2 dir:2 size:2 flags:2 (mega-digit pairs, RIPlib 'case Y'). flags 00 = default bottom
# alignment (vjust 0, reads font.top); flags 40 = baseline (vjust 3, no top offset).
for slot in range(1, 11):
    for size in (1, 2, 4):
        for flags, tag in ((m2(0x00), "bot"), (m2(0x40), "base")):
            oy = {1: 200, 2: 220, 4: 300}[size]
            s = f"!|c0F|!|Y{m2(slot)}00{m2(size)}{flags}|!|@{m2(20)}{m2(oy)}{TEXT}|"
            write(f"f{slot:02d}-s{size}-{tag}.rip", s)
# Rules as line primitives (no text at all): 1-px horizontal lines and a 1-px rectangle.
write("rule-line-only.rip", f"!|c0F|!|L{m2(20)}{m2(30)}{m2(128)}{m2(30)}|!|L{m2(20)}{m2(40)}{m2(128)}{m2(40)}|")
write("rule-rect-only.rip", f"!|c0F|!|R{m2(20)}{m2(50)}{m2(128)}{m2(50)}|")
# Rules as CP437 0xC4 text in bitmap font 0 (the text-boxes.rip mechanism), no stroke text.
run = bytes([0xC4] * 20)
write("rule-c4-text.rip", b"!|c0F|!|@" + m2(20).encode() + m2(30).encode() + run + b"|")
# Size-4 stroke text overflow, Triplex (slot 01) and Sans (slot 03), long string.
write("size4-long-trip.rip", f"!|c0F|!|Y{m2(1)}00{m2(4)}00|!|@{m2(20)}{m2(150)}ABCDEFGHIJ|")
write("size4-long-sans.rip", f"!|c0F|!|Y{m2(3)}00{m2(4)}00|!|@{m2(20)}{m2(150)}ABCDEFGHIJ|")
print("wrote", len(os.listdir(out)), "fixtures to", out)
