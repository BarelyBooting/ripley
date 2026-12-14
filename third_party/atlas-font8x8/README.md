# RIPley font 0: 8x8 CP437 (interim mixed set)

- `font0-cp437-8x8.bin`: 256 glyphs, 8x8, 2048 bytes. SHA-256 `8229f2a7e652b4167415c6ab1e05884dd3c1b462681afde9f6ea635c8b4cc77b`.
- Codes 00h-7Fh: `font8x8-atlas.txt`, the Atlas 286 original 8x8 font (MIT, Tony Atkins; licence in `LICENSE-ATLAS-MIT.txt`). Drawn by hand, checked against common PC fonts during its own development (see the Atlas provenance record). Not derived from any ROM or historical font.
- Codes 80h-FFh: Dominus `d08cp437.fnt` (SIL OFL 1.1), unmodified, from `third_party/dominus/`. Interim: the Atlas font has no high half.
- Rebuild and verify: `python -I tools/font/build_font0.py fonts/font0/font8x8-atlas.txt third_party/dominus/d08cp437.fnt <out.bin>`; the output must equal the file above byte for byte (checked 2026-11-30).
- Plan: extend the Atlas family to 80h-FFh in the same visual style, then drop the Dominus half. The Atlas owner's policy (D74) favours extending its own family over importing another font. That extension is a RIPley task and does not change the Atlas project.
- Visual check on 2026-11-30: a 3x grid render was inspected. The two halves differ in style; the low half is narrower and more hand-drawn.
