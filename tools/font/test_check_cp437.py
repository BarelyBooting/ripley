"""Prove the CP437 checks can fail: run each on the real font (must pass), then on a planted
defect (must fail).  Run from the repository root:

    python -I -m unittest tools/font/test_check_cp437.py   (or: python -I tools/font/test_check_cp437.py)
"""
import importlib.util
import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("check_cp437", os.path.join(HERE, "check_cp437.py"))
chk = importlib.util.module_from_spec(spec)
spec.loader.exec_module(chk)


def real_sources():
    rows, heads = chk.load_sources()
    return rows, heads


def dominus_rows(code):
    with open(chk.DOMINUS, "rb") as _f:
        ref = _f.read()
    return [format(b, "08b").replace("0", ".").replace("1", "#") for b in ref[code * 8:code * 8 + 8]]


class CheckerOnRealFont(unittest.TestCase):
    def test_real_font_passes_structural_checks(self):
        rows, heads = real_sources()
        self.assertEqual(chk.check_box_join(rows)[1], chk.PASS)
        self.assertEqual(chk.check_blank(rows)[1], chk.PASS)
        self.assertEqual(chk.check_duplicate(rows)[1], chk.PASS)
        self.assertEqual(chk.check_near(rows)[1], chk.PASS)
        self.assertEqual(chk.check_box_seam(rows)[1], chk.PASS)
        self.assertEqual(chk.check_blocks(rows)[1], chk.PASS)


def set_px(rows, code, x, y, on):
    """Set one pixel of a glyph in the mutable row-string form used by the checker."""
    r = list(rows[code][y])
    r[x] = "#" if on else "."
    rows[code][y] = "".join(r)


class JunctionSeamPlantedDefects(unittest.TestCase):
    """One planted defect per junction class (straight, corner, T, cross; single, double, mixed).
    Each removes or moves one edge pixel; the seam check must FAIL. Zero seams would be COULD-NOT-RUN."""

    def setUp(self):
        self.rows, _ = real_sources()
        self.rows = {k: list(v) for k, v in self.rows.items()}

    def assertSeamFails(self):
        self.assertEqual(chk.check_box_seam(self.rows)[1], chk.FAIL)

    def test_straight_single_seam_caught(self):  # C4 horizontal single: right edge row 4
        set_px(self.rows, 0xC4, 7, 4, False)
        self.assertSeamFails()

    def test_straight_double_seam_caught(self):  # CD horizontal double: right edge row 2
        set_px(self.rows, 0xCD, 7, 2, False)
        self.assertSeamFails()

    def test_corner_double_seam_caught(self):  # C9 double corner: bottom edge column 5
        set_px(self.rows, 0xC9, 5, 7, False)
        self.assertSeamFails()

    def test_t_single_seam_caught(self):  # C2 single T: left edge row 4
        set_px(self.rows, 0xC2, 0, 4, False)
        self.assertSeamFails()

    def test_cross_single_seam_caught(self):  # C5 single cross: top edge column 4
        set_px(self.rows, 0xC5, 4, 0, False)
        self.assertSeamFails()

    def test_mixed_double_to_single_seam_caught(self):  # C6 right edge is double (rows 2, 5)
        set_px(self.rows, 0xC6, 7, 2, False)
        self.assertSeamFails()

    def test_mixed_single_to_double_seam_caught(self):  # B5 left edge is double; move row 2 to row 3
        set_px(self.rows, 0xB5, 0, 2, False)
        set_px(self.rows, 0xB5, 0, 3, True)
        self.assertSeamFails()


class BlocksAndShadesPlantedDefects(unittest.TestCase):
    def setUp(self):
        self.rows, _ = real_sources()
        self.rows = {k: list(v) for k, v in self.rows.items()}

    def test_half_block_spill_is_caught(self):  # DC lower half block with one pixel in row 3
        set_px(self.rows, 0xDC, 0, 3, True)
        self.assertEqual(chk.check_blocks(self.rows)[1], chk.FAIL)

    def test_upper_half_block_extra_row_is_caught(self):  # DF upper half block with row 4 also filled
        self.rows[0xDF] = ["########"] * 5 + ["........"] * 3
        self.assertEqual(chk.check_blocks(self.rows)[1], chk.FAIL)

    def test_shade_density_is_caught(self):  # B1 medium shade with one extra pixel (33 of 64)
        set_px(self.rows, 0xB1, 1, 0, True)
        self.assertEqual(chk.check_blocks(self.rows)[1], chk.FAIL)

    def test_shade_uneven_quadrant_is_caught(self):  # B0 light: total stays 16, quadrant (0,0) loses one
        set_px(self.rows, 0xB0, 0, 0, False)
        set_px(self.rows, 0xB0, 5, 0, True)
        self.assertEqual(chk.check_blocks(self.rows)[1], chk.FAIL)


class CheckerFailsOnPlantedDefects(unittest.TestCase):
    def setUp(self):
        self.rows, self.heads = real_sources()
        self.rows = {k: list(v) for k, v in self.rows.items()}

    def test_box_edge_break_is_caught(self):
        # remove the left-edge pixel of the single horizontal line in C4 (a line that must join W)
        self.rows[0xC4][4] = ".#######"
        self.assertEqual(chk.check_box_join(self.rows)[1], chk.FAIL)

    def test_box_line_shifted_off_junction_is_caught(self):
        # move the vertical single of B3 one column left: its top and bottom edges no longer match
        self.rows[0xB3] = ["..#....." if r == "....#..." else r for r in self.rows[0xB3]]
        self.assertEqual(chk.check_box_join(self.rows)[1], chk.FAIL)

    def test_copy_of_reference_glyph_is_caught(self):
        self.rows[0xB3] = dominus_rows(0xB3)  # identical to Dominus, same code: must fail
        self.assertEqual(chk.check_near(self.rows)[1], chk.FAIL)

    def test_glyph_within_two_pixels_of_reference_is_caught(self):
        ref = dominus_rows(0xE0)
        near = [list(r) for r in ref]
        near[0][0] = "#"  # one pixel from the reference, not identical
        near[7][7] = "#"  # two pixels from the reference
        self.rows[0xE0] = ["".join(r) for r in near]
        self.assertEqual(chk.check_near(self.rows)[1], chk.FAIL)

    def test_blank_glyph_is_caught(self):
        self.rows[0x9B] = ["........"] * 8
        self.assertEqual(chk.check_blank(self.rows)[1], chk.FAIL)

    def test_duplicate_glyph_is_caught(self):
        self.rows[0xE1] = list(self.rows[0xE0])
        self.assertEqual(chk.check_duplicate(self.rows)[1], chk.FAIL)


if __name__ == "__main__":
    unittest.main(verbosity=2)
