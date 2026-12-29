# RIPscrip compatibility

What RIPley does with each command of RIPscrip 1.54, and where its drawing follows RIPterm 1.54 (the DOS program most RIP
art was made for). The RIP 2.0 modes have a renderer of their own; see "RIP 2.0" and "RIP 2.0 with extras" below.

If a screen looks wrong in RIPley, please open an issue and name the command letters that misbehave if you can find them.

## Commands

One row per command. Each fixture is a small file of our own in `tests/native-host/commands/`. The status is measured by
`tests/native-host/command_table.py` on the PC test build, not on a phone:

- **passed**: the expected result is there, and it is gone when the command is taken out of the fixture.
- **failed**: the expected result is not there.
- **not tested**: the result cannot be observed with the PC test build.
- **not supported**: RIPley leaves the command out on purpose.

A pass means the one thing in the "Expected result" column. It does not mean that every option of the command was tried.
`python -I tests/native-host/command_table.py <harness> --check` fails when this table, the fixtures and the measured
results disagree; `--write` brings them up to date.

<!-- command table: begin (tests/native-host/command_table.py --write) -->

| Level | Command | Name (section of the 1.54 text) | Fixture | Expected result | Status | Note |
|---|---|---|---|---|---|---|
| 0 | `\|w` | RIP_TEXT_WINDOW | `0-text-window.rip` | text lands in the window: cell 10,10 is ink, the top left is not | passed |  |
| 0 | `\|v` | RIP_VIEWPORT | `0-viewport.rip` | drawing is clipped to 100,100 to 200,200 | passed | RIPterm places coordinates relative to the viewport; RIPley clips but keeps them absolute. |
| 0 | `\|*` | RIP_RESET_WINDOWS | `0-reset-windows.rip` | the screen is black and the mouse fields are gone | passed |  |
| 0 | `\|e` | RIP_ERASE_WINDOW | `0-erase-window.rip` | the text window is empty again | passed |  |
| 0 | `\|E` | RIP_ERASE_VIEW | `0-erase-view.rip` | the viewport is black, the rest stays blue | passed |  |
| 0 | `\|g` | RIP_GOTOXY | `0-gotoxy.rip` | text starts at column 20, row 3 of the window | passed |  |
| 0 | `\|H` | RIP_HOME | `0-home.rip` | text starts again at the window's first cell | passed |  |
| 0 | `\|>` | RIP_ERASE_EOL | `0-erase-eol.rip` | the first line of the window is empty | passed |  |
| 0 | `\|c` | RIP_COLOR | `0-color.rip` | the line has colour 12 | passed |  |
| 0 | `\|Q` | RIP_SET_PALETTE | `0-set-palette.rip` | entry 1 is EGA value 36, light red: 255,0,0 | passed |  |
| 0 | `\|a` | RIP_ONE_PALETTE | `0-one-palette.rip` | entry 1 is EGA value 36: 255,0,0 | passed |  |
| 0 | `\|W` | RIP_WRITE_MODE | `0-write-mode.rip` | \|W00 draws the plain colour | not tested | RIPterm 1.54 draws \|W01 in copy mode too, and so does RIPley, so on screen the two modes look the same. |
| 0 | `\|m` | RIP_MOVE | `0-move.rip` | text starts at 200,100 | passed |  |
| 0 | `\|T` | RIP_TEXT | `0-text.rip` | text is drawn at the current position | passed |  |
| 0 | `\|@` | RIP_TEXT_XY | `0-text-xy.rip` | text is drawn at 200,100 | passed |  |
| 0 | `\|Y` | RIP_FONT_STYLE | `0-font-style.rip` | font 0 at size 4 is a 32-pixel cell | passed |  |
| 0 | `\|X` | RIP_PIXEL | `0-pixel.rip` | one pixel at 100,100 | passed |  |
| 0 | `\|L` | RIP_LINE | `0-line.rip` | a line from 10,100 to 200,100 | passed |  |
| 0 | `\|R` | RIP_RECTANGLE | `0-rectangle.rip` | four sides, empty inside | passed |  |
| 0 | `\|B` | RIP_BAR | `0-bar.rip` | filled in the fill colour, no border | passed |  |
| 0 | `\|C` | RIP_CIRCLE | `0-circle.rip` | 60 pixels across from the centre, 46 up and down, empty inside | passed |  |
| 0 | `\|O` | RIP_OVAL | `0-oval.rip` | outline through 220,150 and 300,110 | passed |  |
| 0 | `\|o` | RIP_FILLED_OVAL | `0-filled-oval.rip` | red inside a white outline | passed |  |
| 0 | `\|A` | RIP_ARC | `0-arc.rip` | the upper right quarter only | passed |  |
| 0 | `\|V` | RIP_OVAL_ARC | `0-oval-arc.rip` | the upper right quarter only | passed |  |
| 0 | `\|I` | RIP_PIE_SLICE | `0-pie-slice.rip` | a red quarter slice with a white outline | passed |  |
| 0 | `\|i` | RIP_OVAL_PIE_SLICE | `0-oval-pie-slice.rip` | a red quarter slice with a white outline | passed |  |
| 0 | `\|Z` | RIP_BEZIER | `0-bezier.rip` | ends at 100,200 and 300,200, top of the curve at row 125 | passed |  |
| 0 | `\|P` | RIP_POLYGON | `0-polygon.rip` | three sides, closed, empty inside | passed |  |
| 0 | `\|p` | RIP_FILL_POLYGON | `0-fill-polygon.rip` | red inside a white outline | passed |  |
| 0 | `\|l` | RIP_POLYLINE | `0-polyline.rip` | two sides, not closed | passed |  |
| 0 | `\|F` | RIP_FILL | `0-fill.rip` | red up to the white border | passed |  |
| 0 | `\|=` | RIP_LINE_STYLE | `0-line-style.rip` | the line is three rows thick | passed | Rectangles and polygons ignore the thickness. |
| 0 | `\|S` | RIP_FILL_STYLE | `0-fill-style.rip` | style 2: two red rows, two black rows | passed |  |
| 0 | `\|s` | RIP_FILL_PATTERN | `0-fill-pattern.rip` | every other row is red | passed |  |
| 0 | `\|#` | RIP_NO_MORE | `0-no-more.rip` | nothing changes and later commands still draw | not tested | The end of a scene has no visible effect to observe. |
| 1 | `\|1M` | RIP_MOUSE | `1-mouse.rip` | one mouse field is registered | passed |  |
| 1 | `\|1K` | RIP_KILL_MOUSE_FIELDS | `1-kill-mouse-fields.rip` | no mouse field is left | passed |  |
| 1 | `\|1T` | RIP_BEGIN_TEXT | `1-begin-text.rip` | region text starts at 100,100 | passed |  |
| 1 | `\|1t` | RIP_REGION_TEXT | `1-region-text.rip` | one line of text in the region | passed |  |
| 1 | `\|1E` | RIP_END_TEXT | `1-end-text.rip` | text after the end of the region is not drawn | passed |  |
| 1 | `\|1C` | RIP_GET_IMAGE | `1-get-image.rip` | the copied block can be put elsewhere | passed |  |
| 1 | `\|1P` | RIP_PUT_IMAGE | `1-put-image.rip` | the block appears at 200,100 | passed |  |
| 1 | `\|1W` | RIP_WRITE_ICON | `1-write-icon.rip` | the saved icon loads under its name | passed | Kept in memory for the session, not in a file. |
| 1 | `\|1I` | RIP_LOAD_ICON | `1-load-icon.rip` | the icon appears at 200,100 | passed | RIPley ships no original icon files, but you can add your own. Three WORLD icons have a stand-in in the app. A missing icon shows as an empty 32x32 box. |
| 1 | `\|1B` | RIP_BUTTON_STYLE | `1-button-style.rip` | a red button, 100 by 50 as the style says | passed |  |
| 1 | `\|1U` | RIP_BUTTON | `1-button.rip` | a button is drawn and can be tapped | passed |  |
| 1 | `\|1D` | RIP_DEFINE | `1-define.rip` | none on the host | not tested | The variable needs the user's answer, which the host harness cannot give. |
| 1 | `\|1<esc>` | RIP_QUERY | `1-query.rip` | a reply is sent | failed | No reply. RIPlib expects one argument digit more than the 1.54 text gives, and answers only for variables the stream defined itself. |
| 1 | `\|1G` | RIP_COPY_REGION | `1-copy-region.rip` | the block is copied to line 200, same columns | passed |  |
| 1 | `\|1R` | RIP_READ_SCENE | `1-read-scene.rip` | none on the host | not supported | There are no scene files on the device. |
| 1 | `\|1F` | RIP_FILE_QUERY | `1-file-query.rip` | the reply to a missing file is 0 and a return | passed |  |
| 9 | `\|9<esc>` | RIP_ENTER_BLOCK_MODE | `9-enter-block-mode.rip` | none on the host | not supported | RIP commands do not start file transfers. |

53 commands: 47 passed, 1 failed, 3 not tested, 2 not supported.

<!-- command table: end -->

## RIP 2.0

Made from the 2.00 draft text and from measured pictures of RIPterm 2.30, using scenes of our own (`tests/rip2/`). Where the
two differ, RIPley mostly follows the program. RIPley answers the board's question with `RIPSCRIP020000`. There is no
table for each command yet.

## RIP 2.0 with extras (unofficial)

A separate choice for each board. It is RIP 2.0 plus the commands below, and it answers `RIPSCRIP020091`. That answer is our
own: no original program is known to send it. The extras are off in the other modes, where these commands do nothing.

| Command | What it draws | Where it comes from |
|---|---|---|
| `\|28` | gradient from one colour to another: across, down or from the centre | unofficial, from RIPlib |
| `\|29` | see-through fill in 36 strengths | unofficial, from RIPlib |
| `\|^` `\|~` | save and restore colours, styles, viewport and text position, 8 deep | unofficial, from RIPlib |
| `\|&` `\|-` | rotated oval, outline and filled | RIPscrip 3.0, reconstructed |
| `\|]` `\|[` `\|+` | rotated arc, pie slice and chord | RIPscrip 3.0, reconstructed |
| `\|_` | filled chord, not rotated | RIPscrip 3.0, reconstructed |
| `\|<` | polygon with holes | RIPscrip 3.0, reconstructed |
| `\|j` | one point | RIPscrip 3.0, reconstructed |

"Reconstructed" means that no text of RIPscrip 3.0 was published. The arguments were worked out by others from demo files, and
we could not compare our pictures with the original program. Details that are our own choice:

- Colours are mixed with 8 bits for red, green and blue, and each pixel then takes the nearest colour of the 256 in use. A
  long gradient in the standard palette shows bands; a board can load a palette for it.
- The see-through fill is a fixed pattern of 8 by 8 dots, not a mix of colours.
- Angles are degrees, counterclockwise. A rotated arc's angles are counted from the oval's own axis.
- Limits: a polygon with holes has at most 4096 points, and saving a ninth state does nothing.

## Where RIPley follows RIPterm, and why

Rule (2026-12-27): follow RIPterm 1.54 where more than one independent screen shows the behaviour, or a direct measurement
does. Where one screen shows it and nothing else supports it, RIPley keeps what it had. "Own document" is a test file we
wrote and ran in RIPterm; "screens" are other RIP files compared privately, which are not in this repository.

| Behaviour | Evidence | Decision |
|---|---|---|
| Draw colour at the start is 7 | Own document: line, circle, oval and text without a colour command | Followed |
| Fill colour at the start is 7 | Three screens | Followed |
| After `\|*` and before a `\|c`, lines and outlines draw nothing | Own document (line and oval) and two screens | Followed. Text and pixels in that state were not measured and stay visible in colour 7 |
| `\|W01` draws in copy mode, where the 1.54 text says XOR | Own document: line, rectangle and polygon. A `\|c` follows the `\|W01` each time, so a colour command ending XOR mode is not ruled out | Followed |
| `\|W0\|`, one digit short | One screen, unclear | Not changed |
| Fill patterns 2 to 11, and their phase | Own document with every style as a bar; every pixel fits an 8x8 cell. Eight screens agree | Followed |
| Lines run from the upper end to the lower end | Own document and many screens | Followed. This closed the leaks through curved outlines |
| A fill does not enter a gap one pixel wide at the left or right screen edge | Two screens, one for each side | Followed |
| How a fill gets from one row to the next | Own documents, 700 small chambers in RIPterm 1.54 (2026-12-28), with every fill style: a touching row is entered only if a pixel where the two rows touch differs from what the pattern puts there. Rows the pattern leaves empty are always entered, and the row the fill starts in is always painted. This settles the patterned fill over solid pixels of its own colour, where two screens seemed to disagree | Followed |
| A fill in the background colour does not turn round a corner | Own documents: nine shapes with seven styles and borders, and one screen | Followed |
| Circles are 0.775 times as high as wide | Own documents: radius 40 is 31 high, radius 30 is 23 high; 10 of 11 screens with circles moved closer and the other did not change | Followed |
| Shape of circles, ovals and arcs | Own documents: 316 outlines with radii from 1 to 310 match pixel for pixel (2026-12-28; before that, six shapes). RIPterm keeps the ratio of the squared radii as a whole number of hundredths. A radius of 0 counts as 1 | Followed |
| Points of a curve (`\|Z`) | Own documents: 272 curves match pixel for pixel (2026-12-28). RIPterm rounds in the way of an x87 processor, and RIPley repeats that with whole numbers | Followed |
| Straight sides of a pie slice | Own document, 30 sides: both offsets are rounded down | Followed. The filling still differs by a pixel along some slanted sides |
| Filled polygons | Own documents: 140 random polygons with 3 to 30 points match pixel for pixel (2026-12-28). The filling follows the outline from the upper end of each edge and may stand one pixel outside it | Followed |
| Polygons with many points | Own documents: RIPterm draws up to 255 points and reads past its buffer from 256 on. The 1.54 text allows 512, and pictures with up to 495 exist | Up to 255 as RIPterm; 256 to 512 are drawn whole |
| Bars and rectangles with swapped corners | Own document: drawn like the others | Followed |
| Empty lines between the commands of a picture | Own document sent over the line: each moves the cursor of the text window by 8 rows, and at the bottom the window scrolls by 8 | Followed until the window shows its first character. From then on a line is as high as our letters, 14 rows |
| Filled slices (`\|I`, `\|i`) whose start angle is larger than the end angle | Own document with nine pairs of angles, sent over the line and played from a file, and one screen: the two angles are swapped, so 180 to 0 is the upper half. Arcs are not swapped. RIPterm 2.30 does not swap either, so RIP 2.0 stays as it was | Followed |
| Screen nothing has been drawn on is colour 0 | Own documents: it stops a fill with border 0, and a new colour 0 changes it | Followed |
| Button faces are solid whatever the fill style | Several screens | Followed |
| Size and frame of buttons | Own documents: a button made from an icon or from the copied picture has the size of that picture, whatever the style and the corners say. Bevel and recess lie around the box, chisel and sunken edge inside it | Followed |
| The last number of `\|c`, `\|S`, `\|X`, `\|C` and `\|F` one digit short | One login screen, run in RIPterm 1.54: `\|c1` is colour 1 | Followed |
| Bottom edge of bars ends on its own row | Three screens | Followed |
| Advance widths of the stroke fonts | Own documents: A to P and a to p measured, Q to Z and q to z follow the same rule but were not measured | Followed within 2 percent for Small, European and Bold. The other fonts keep approximate widths, mostly within 9 percent, so that our data does not repeat the original font files |

## Known differences

- The stroke fonts are our own or free data, so letter shapes differ from RIPterm's, and some widths differ by a few percent.
- A button whose icon is missing shows a grey box with its label. RIPterm shows a dashed box that names the file, and no label.
- A copied picture that is put back at another height can be one row off.
- Rectangles and polygons ignore the line thickness.
- Coordinates are not relative to the viewport.

## Your own fonts and icons

RIPley contains no historical font or icon files, does not download any and does not say where to get them. Someone who
has them can add copies in About, "Your RIP fonts and icons". They replace RIPley's own fonts, and `|1I` and `|1U` find the
icons by name. Details that matter for compatibility:

- Fonts are recognised by their original names: TRIP, LITT, SANS, GOTH, SCRI, SIMP, TSCR, LCOM, EURO and BOLD (.CHR).
- Icons are found by name. Without an extension the name means .ICN. A .HIC or .MSK file is used only when a screen asks for
  it with its extension: RIPley shows no pressed state, so it does not switch to the .HIC picture by itself.
- `WORLD-1.ICN`, `WORLD-2.ICN` and `WORLD-3.ICN` have a stand-in: many MajorBBS and Worldgroup boards use them as one
  background picture. It is a world map of our own, drawn from Natural Earth data, and does not try to look like the
  original. A file of yours with the same name is used instead.
- RIP 2.0 uses your icons for `|1I`, `|1b` and `|1U`, but only .ICN, .HIC and .MSK files, not BMP. Your fonts are used in
  RIP 1.54 only.
- `|1F` (file query) answers as if the files were not there, so a board does not learn what you have.
- `tests/native-host/check_user_files.py` tests the parser and the drawing with files made by the script.
  `tests/fuzz/user_files_fuzz.c` damages files at random under address and undefined-behaviour checks.
