"""python3 -m unittest harness/test_eval.py

A wrong printed figure registered without asking must count as a silent error, exactly like a wrong stroke.
"""
import os, sys, unittest

sys.path.insert(0, os.path.dirname(__file__))
from eval import wrong_cells  # noqa: E402

COURSE = {"holes": [{"n": i + 1, "par": 4} for i in range(18)]}


def row(handicap=24, net=57, strokes=None):
    s = strokes or [5] * 18
    return {"name": "R", "strokes": s, "out": sum(s[:9]), "in": sum(s[9:]), "total": sum(s), "handicap": handicap, "net": net}


class WrongCellsTest(unittest.TestCase):
    def test_identical_rows_have_no_wrong_cells(self):
        self.assertEqual(wrong_cells(row(), row(), COURSE, COURSE), [])

    def test_wrong_handicap_counts(self):
        self.assertEqual(wrong_cells(row(), row(handicap=29), COURSE, COURSE), ["handicap"])

    def test_wrong_stroke_counts(self):
        s = [5] * 18
        s[17] = 6
        self.assertEqual(wrong_cells(row(), row(strokes=s), COURSE, COURSE), ["strokes[18]", "in", "total"])

    def test_cells_the_truth_does_not_have_are_ignored(self):
        t = row()
        del t["handicap"], t["net"]
        self.assertEqual(wrong_cells(t, row(handicap=1, net=1), COURSE, COURSE), [])


if __name__ == "__main__":
    unittest.main()
