# RIPley font 0: 8x8 CP437

## Status (2026-11-30): reviewed by engineering; owner review optional

Engineering review of the complete atlas, 2026-11-30. Current state:

- All checks in `tools/font/check_cp437.py` pass (12 checks; `control` is report-only). Count and result:
  `python -I tools/font/check_cp437.py | tail -1` (RESULT line) and `... | grep -c -E '^(PASS|FAIL|COULD-NOT-RUN) '` (12).
- The planted-defect tests pass: 18 tests, of which 17 plant a defect that must be caught
  (`python -I tools/font/test_check_cp437.py`, last line `OK`, `Ran 18 tests`).
- The `near_ref` check passes with the listed exemptions (DBh-DFh, FFh). Minimum Hamming distance to the Dominus
  reference over the 122 checked glyphs is 4.
- The build is reproducible: two fresh builds and the checked-in file are byte-identical.
- The atlas (`docs/font0-atlas.png`, `docs/font0-atlas.txt`, `docs/font0-samples.png`) was re-rendered and
  re-inspected at 8x after the redraws. Every glyph in the decisions table below has a recorded decision.
- Owner review is optional. The weakest glyph is 91h (ae ligature); see the decisions table.

Dominus is **no longer used for glyphs** in the built font. It is still in the repository as the
reference the checks compare against, so its attribution stays below until that reference is removed.

<details>
<summary>Superseded status, 2026-11-30 (earlier in the same day, before the engineering review)</summary>

"Qualified against the stated bar, pending owner review of the glyphs listed under 'Unsure'." That review
found two real defects (F2h and F3h were swapped; see the decisions table) and several glyphs that were not
legible at 8x. The checker had 10 checks then; the built file had SHA-256 `3af75f55...935`.
</details>

## Files

- `font0-cp437-8x8.bin`: 256 glyphs, 8x8, 2048 bytes.
  **SHA-256 `6820ec4b12eab4d509c87a4e8f29589886642f59d18edd4cded45089839820b5`** (current, 2026-11-30 engineering review).
  Verify: `python -I tools/font/build_font0_cp437.py <out.bin>` prints this hash; two builds are byte-identical.
- Superseded: SHA-256 `3af75f55fd2c203398302db57d4b68aa019d7c93f77968a4e1bc530681daf935` (the built file before the
  2026-11-30 engineering review; it differs only in the glyphs listed in the decisions table).
- The interim font (Dominus for 80h-FFh) had SHA-256 `8229f2a7e652b4167415c6ab1e05884dd3c1b462681afde9f6ea635c8b4cc77b`.
  It is reproduced by the old script `tools/font/build_font0.py` and is kept in git history. It is no longer the built file.
- `font8x8-atlas.txt`: codes 00h-7Fh (the Atlas 286 original 8x8 font, MIT, Tony Atkins; licence in `LICENSE-ATLAS-MIT.txt`).
  Reviewed at 8x on 2026-11-30: no change.

## Build and check (run from the repository root)

    python -I tools/font/build_font0_cp437.py fonts/font0/font0-cp437-8x8.bin   # prints the SHA-256
    python -I tools/font/gen_cp437.py fonts/font0/font8x8-atlas.txt tools/font/glyphs-cp437-gen.txt
    python -I tools/font/check_cp437.py                                          # 12 checks (see the count command above)
    python -I tools/font/test_check_cp437.py                                     # planted defects must be caught (18 tests)
    python -I tools/font/render_atlas.py fonts/font0/font0-cp437-8x8.bin docs/font0-atlas.png docs/font0-atlas.txt docs/font0-samples.png

Checks (`check_cp437.py` docstring is the full text): coverage, mapping, atlas, rebuild, regen, blank, duplicate,
box_join, box_seam, blocks, near_ref, control.

Source files:

| File | What it holds |
|---|---|
| `font8x8-atlas.txt` | 00h-7Fh (Atlas) |
| `cp437-unicode.txt` | reference mapping, all 256 codes, from Python's `cp437` codec |
| `glyphs-cp437-gen.txt` | 79 generated glyphs: shades, blocks, box drawing, composed accented letters. Written by `gen_cp437.py`; do not edit |
| `glyphs-cp437-hand.txt` | 49 hand-drawn glyphs (91h, 92h, 9Bh-9Fh, A6h-AFh, E0h-FFh) |

Counts, derived from the sources by the checker (`check_cp437.py`, `coverage` line): 256 positions,
each in exactly one source. The split by kind is in the headers: `grep -c '^@' tools/font/glyphs-cp437-gen.txt`
(79) and `grep -c '^@' tools/font/glyphs-cp437-hand.txt` (49).

## Coverage and mapping

- 80h-FFh follow the CP437 mapping in `tools/font/cp437-unicode.txt`. The `mapping` check fails if that table
  differs from Python's codec, or if a glyph header's `U+` value differs from it.
- 00h-1Fh and 7Fh decode to C0 controls in the codec. **Renderer rule:** font lookup treats every
  byte as a graphic glyph (as CP437 does). Terminal control handling (ESC, BEL, CR, LF and the rest)
  is a separate layer that decides what a byte does to the screen. A control byte is drawn only
  where the terminal layer has decided to draw it. The 00h-1Fh and 7Fh glyphs are checked (`control` line):
  all are non-blank except 00h (NUL), which is blank by definition.
- **What the checks cannot see.** They compare shapes with the Dominus reference and with the sources. They do not
  know what a glyph means. The F2h/F3h swap passed every check and was found only by looking at the atlas at 8x.
  Meaning is checked by eye, and that is what the decisions table records.

## Box-drawing junctions (checked 2026-11-30)

- `box_join`: each of the 40 box glyphs has on each cell edge exactly the pixels of its arm type.
- `box_seam` (added 2026-11-30): for every pair of glyphs that meet across an edge (E against W, S against N), the
  edge pixels are identical on both sides. The seam count per line type and the junction classes present are in
  the check's output line. Classes: straight, corner, T and cross, each single, double or mixed.
- Junction tests: `test_check_cp437.py` class `JunctionSeamPlantedDefects` plants one edge defect in a glyph of each
  class (straight single, straight double, corner double, T single, cross single, mixed double-to-single,
  mixed single-to-double) and requires `box_seam` to FAIL.

## Blocks and shading (checked 2026-11-30)

- Shades B0h, B1h, B2h light, medium, dark: 16, 32, 48 of 64 pixels lit (25%, 50%, 75%), and the same share
  in each 4x4 quadrant, so the dither is uniform across the cell.
- Blocks DBh full, DCh lower half, DDh left half, DEh right half, DFh upper half: each pixel matches its
  Unicode definition, so each half block fills the correct edge.
- `blocks` check; planted-defect tests in class `BlocksAndShadesPlantedDefects`.

## Provenance of the 80h-FFh glyphs

Drawn by Claude for the RIPley project, in this repository, in 2026-11-30. Three methods:

1. **Generated** (`gen_cp437.py`): box drawing B3h-DAh (40 glyphs) from the arms of each Unicode box
   character (single, double or none on each side); shades B0h-B2h (25%, 50%, 75% dither patterns); block
   elements DBh-DFh; and composed letters (31 glyphs). Composed letters are an Atlas base letter with a
   diacritic drawn in rows 0-1 above the x-height. Capitals with an accent above are shifted down one row
   to free row 0. Where a base letter has a dot (i), the dot is removed when a diacritic replaces it.
2. **Hand-drawn** (`glyphs-cp437-hand.txt`): ASCII art from the identity of each character, in the Atlas style
   (cap height 7 rows, columns 0-4, descenders on row 7). No font file, ROM or screenshot was open.
   The 2026-11-30 redraws were also drawn from identity, not traced from any bitmap.
3. **Checked and redrawn**: each glyph in 80h-FFh was compared with the reference glyph of the same code in
   `third_party/dominus/d08cp437.fnt` (Hamming distance over 64 pixels). The brief allows only Dominus and Atlas
   as references, and Atlas has no 80h-FFh glyphs, so Dominus is the only comparison set.
   Results of the first redraw: box single lines were moved from column 3 and row 3 to column 4 and row 4, because
   all of them were identical to the reference. The middle dot (FAh) was redrawn because its one-pixel form
   was one pixel from the reference.
   Results of the 2026-11-30 redraw: the redrawn hand glyphs (listed below) were checked the same way. None is within
   2 pixels of its reference; the minimum distance is still 4.

### Exemptions (listed, not silent)

- **DBh-DFh (full block, lower/left/right/upper half block):** the Unicode definition fixes these exactly.
  Their Dominus glyphs are identical, and no drawing choice would move them off the reference. They are
  excluded from the near-reference check by name in `check_cp437.py` (`EXEMPT_DEFINITIONAL`).
  They are instead checked against the Unicode definition by `blocks`.
- **FFh (no-break space):** blank by definition; excluded from the blank and near-reference checks.

### Decisions on the uncertain glyphs (2026-11-30 engineering review)

Each glyph was inspected at 8x (one pixel = 8x8 screen pixels) and at 1x in the atlas. "Keep" means the
glyph reads as its code point at 8x and no better form was found. "Redraw" replaces the bitmap in
`glyphs-cp437-hand.txt`. "Fix" corrects a wrong glyph.

| Code | Glyph | Decision | Reason |
|---|---|---|---|
| 91h | ae ligature | Redraw | The earlier form read as an e with a bar. The new form has two bowls and a joined bar. Still the weakest glyph in the set: it reads as a ligature at 3x, but at 1x it is a blob. Owner may replace. |
| 92h | AE ligature | Keep | A and E are separate and clear at 8x. |
| 9Eh | peseta sign | Keep | The P with two bars reads as peseta at 8x. |
| 9Fh | florin | Keep | Descender form reads as f with a hook at 8x. |
| A6h, A7h | feminine, masculine ordinal | Keep | Small a and o over an underline. |
| A8h, ADh | inverted question mark, inverted exclamation | Keep | Dot and stem placement checked at 8x. |
| AAh | not sign | Keep | Bar with a leg down the right. |
| ABh | one half | Redraw | The earlier form read as scattered pixels. The new form is a "1" at top left, a slash, and a "2" at bottom right. At 8x8 the numerals are the limit. |
| ACh | one quarter | Redraw | Same layout as ABh with a "4". |
| AEh, AFh | guillemets | Redraw | The earlier dotted form was not legible. The new form uses one-pixel chevrons. |
| E1h | sharp s | Keep | Reads as ß at 8x. |
| E4h | capital sigma | Keep | Vertex points right; reads as Σ. |
| E5h | small sigma | Redraw | The earlier form was a rounded box that read as "o". The new form is open on the right with top and bottom bars. |
| EEh | epsilon | Keep | Reads as ε at 8x. |
| ECh | infinity | Keep | Reads as ∞ at 8x. |
| F2h | greater-than or equal to | **Fix** | The shape was the less-than-or-equal glyph. F2h and F3h had their bodies swapped. The swap was found at 8x, not by any check. |
| F3h | less-than or equal to | **Fix** | Same swap, the other way round. |
| F4h, F5h | top and bottom half integral | Keep | Hook and stem join at the row boundary. |
| F7h | almost equal | Redraw | The earlier form was a dotted pattern. The new form is two stacked tildes. |
| F8h | degree sign | Keep | Small ring at the top of the cell. |
| F9h, FAh | bullet operator, middle dot | Keep | Both are 2x2 squares. They differ by one row (rows 3-4 for F9h, rows 2-3 for FAh). That is inherent to the two code points at 8x8. |
| FBh | square root | Redraw | The earlier form had no overbar and read as a check mark. The overbar is added. |
| FCh | superscript n | Redraw | The earlier arch had a gap. The new form is a closed four-wide arch. |
| 8Eh, 8Fh, 90h, 99h, 9Ah, A5h | capital accents (A umlaut, A ring, E acute, O umlaut, U umlaut, N tilde) | Keep | The capital shifts down one row to free row 0. Reads correctly at 8x. |
| 8Bh, 8Ch, 8Dh, A1h | i with diaeresis, circumflex, grave, acute | Keep | The dot is removed where the accent replaces it. |

Everything else in 80h-FFh was reviewed at 8x and kept without a recorded change.

<details>
<summary>Superseded "Unsure" list, 2026-11-30 (before the engineering review; kept for the record)</summary>

These were drawn by hand, read as recognisable at 3x, but not measured against any other source:
91h ae, 92h AE, 9Eh peseta (Pt), 9Fh florin, A6h and A7h ordinals, A8h inverted question mark, AAh (not sign),
ABh and ACh fractions, E1h sharp s, E4h capital sigma, E5h sigma, EEh epsilon, ECh infinity, F4h and F5h integrals,
F7h almost equal, F8h degree, FBh root, FCh superscript n. Capital accented letters 8Eh, 8Fh, 90h, 99h, 9Ah and A5h
(shifted, one row of accent) and the composed i-accents are the least typical in the set.
</details>

## Licence

MIT, as the Atlas font (the owner may decide otherwise). The generated and hand-drawn glyphs and the tools in
`tools/font/` are the RIPley project's own work; no vendor or historical bitmap was traced, copied or derived from.

## Dominus (SIL OFL 1.1), attribution kept while Dominus material remains

`third_party/dominus/` contains `d08cp437.fnt` (Dominus, SIL Open Font License 1.1, licence in
`third_party/dominus/LICENSE-OFL-1.1.txt`). It is not in the built font any more. It is kept only as the reference
for the near-reference check and for the old interim builder `build_font0.py`. Remove it, and this paragraph, when
the check no longer needs it.

## Visual check

- `docs/font0-atlas.png`: 16x16 grid of all 256 glyphs at 3x, with code numbers.
- `docs/font0-atlas.txt`: the same grid as `#`/`.` text.
- `docs/font0-samples.png`: sample text (ASCII and accented), a box frame, a shade bar and a double-line frame.
  Re-inspected 2026-11-30 after the redraw: the box frame and the double frame join at their corners, the shade bar
  runs full, 75%, 50%, 25%, full (DBh, B2h, B1h, B0h, DBh), and the text is evenly spaced. The sample encoder writes "?" for characters CP437
  does not have (for example the curly apostrophe and beta); that is the sample script, not a glyph.
