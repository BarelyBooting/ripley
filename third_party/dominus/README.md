# Dominus CP437 fonts (font 0)

## Current: `d16cp437.fnt` (bitmap font 0, 8x16 cell), added 2026-11-30

- File: `d16cp437.fnt`, unmodified. 256 glyphs, 16-row cells, 4096 bytes. Row 0 is the top row, bit 7 the left column.
- SHA-256: `3d3f79e5112783586f9c090e3aa844b861ff2be9e654480e47ad5d98bbf4628b`
- Source: https://github.com/mos-8502/Dominus , commit `3000baf80ed701eac407207d2fda48369cd1af48`, the same commit as the 8x8 file below. Fetched with the GitHub raw URL for that commit; the file is the upstream file, byte for byte.
- Licence: SIL Open Font License 1.1 (`LICENSE-OFL-1.1.txt`; this copy is byte-identical to the upstream `copying.txt` at that commit, SHA-256 `c14f8d795784a547ea35e69c51dee2957bb71a1cdb492ec5321e4b61d3d97630`).
- Checks run on 2026-11-30 (scripts in the font-metrics session, not committed): 11 single-line box glyphs (B3, C4, DA, BF, C0, D9, C3, B4, C2, C1, C5) have the arms they should, reaching the cell edges (horizontal arms on row 8, vertical arms in column 3). 0xC4 is one row, row 8, across columns 0 to 7. 0xDB is a full cell and 0xDC/0xDF are the lower and upper halves. 00h, 20h and FFh are blank. The 0xC4 rule fixture (`evidence/font-metrics/fixtures/rule-c4-text.rip`) renders pixel-identical to the pinned RIPlib build (internal engineering record, not published, section 10).

## Previous: `d08cp437.fnt` (8x8, no longer built)

- File: `d08cp437.fnt`, unmodified. 256 glyphs, 8x8 cells, 2048 bytes.
- SHA-256: `decc7d58b340a766781b6df9d192032723d874519abd14866ed457a979f492c8`
- Source: https://github.com/mos-8502/Dominus , commit `3000baf80ed701eac407207d2fda48369cd1af48` (2021-06-08).
- Author: Dimitar Toshkov Zhekov. Based on the Terminus font design (also by Zhekov).
- Licence: SIL Open Font License 1.1 (`LICENSE-OFL-1.1.txt`, copied from the upstream `copying.txt`, which includes the Reserved Font Name notice for "Terminus Font").
- This font is distributed unmodified under its own name "Dominus". It does not use the reserved name.
- Checks run on 2026-11-30: box-drawing, shading and block glyphs are continuous at cell edges; all 48 glyphs in 80h-AFh are populated; 00h, 20h and FFh are blank as expected. A 3x grid render was inspected visually. The upstream readme says the 8x8 accented letters are dropped, but the file contains them, so the file was judged by its content.
- Not verified: the OFL full text as published on openfontlicense.org (the copy here is the upstream copy).
