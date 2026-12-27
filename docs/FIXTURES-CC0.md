# Synthetic RIP test fixtures: CC0 1.0 dedication

Tony approved this on 2026-12-13. The fixture files listed below are dedicated to the public domain under CC0 1.0 Universal. The full legal code is in `LICENSES/CC0-1.0-test-fixtures.txt`.

## Dedication

To the extent possible under law, Tony Atkins has waived all copyright and related or neighboring rights to the synthetic RIP test fixtures listed in this file. They are published from the United States.

## Covered files (and only these)

These are the RIPscrip byte streams we wrote ourselves, by script or by hand, to test RIPley's renderer. Each one is plain RIP commands drawing lines, shapes, palettes and the word "Hello" or a row of "I" characters.

| Folder | Files | How they were made | Provenance check, 2026-12-13 |
|---|---|---|---|
| `evidence/font-metrics/fixtures/` | 65 `.rip` | `evidence/font-metrics/scripts/mkfx.py` | regenerated: 65 of 65 byte-identical |
| `evidence/golden-rebaseline/synthetic/fixtures/` | 6 `.rip` | `evidence/golden-rebaseline/synthetic/make_golden_fixtures.py` | regenerated: 6 of 6 byte-identical |
| same folder | `stroke-slots.rip` | written by hand, commit 78171eb | read: our own commands only |
| `tests/native-host/synthetic/` | 11 `.rip` | `tests/native-host/make_synthetic.py` | regenerated: 11 of 11 byte-identical |
| same folder | `fill-bezier.rip`, `fill-edge.rip` (added 2026-12-27) | `tests/native-host/make_synthetic.py` | regenerated 2026-12-27: byte-identical |
| `tests/native-host/commands/` (added 2026-12-27) | 53 files, one for each RIPscrip 1.54 command | `tests/native-host/command_table.py --write` | `--check` compares every file with the script |
| same folder | `text.rip` | written by hand, commit fd2d3ca | read: our own commands only |
| `tests/fuzz/regress/` | `.rip` and `.expect` files | written by hand, commit 1bb38de | read: our own commands only |
| `tests/ripterm-ref/docs/` | `.rip` files | written by hand, commit 95d046c; its README says they are our own synthetic documents | read: our own commands only |
| `evidence/patch-riplib/` | `markers-synthetic.rip` | written by hand, commit e6387a8 | read: our own commands only |
| `app/src/test/resources/fixtures/` | `synthetic-login-rip.bin` (added 2026-12-14, replaces the private capture `board-login-rip-20261213.bin`) | `tools/fixtures/make_synthetic_login.py` | regenerated 2026-12-14: byte-identical, sha256 13084101d3bce8871f86095199420cd3debf92f5ce6631c9b4c7ae8956b12344; text, art and scene are made up |

How the check was run: each generator was run into an empty scratch folder and its output compared byte for byte with the committed files (`cmp`). Every hand-written file was traced to the commit that added it, and its content was read.

## Not covered

- RIPley itself: the app, the patched RIPlib layer and all other source keep their own licences.
- Test harness source: the generators, `rip_harness.c`, the measurement and comparison scripts, and their Kotlin, C and Python test code.
- Third-party material: corpus RIP files (none are tracked; `docs/corpus-manifest-*.txt` lists names only), golden hash tables taken from third-party renders (`tests/native-host/golden-somerips*.tsv`), fonts (the DosWorld dwbgi fonts carry their own CC0 dedication from their author, in `app/src/main/assets/licences/`), RIPterm screenshots and captures, and anything under `baseline-archive/`.
- Any fixture added after 2026-12-13. A new fixture is added to this table once it passes the same provenance check.
