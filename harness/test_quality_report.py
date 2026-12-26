"""python3 -m unittest harness/test_quality_report.py"""
import os, sys, unittest

sys.path.insert(0, os.path.dirname(__file__))
from quality_report import tally  # noqa: E402

COURSE = {"holes": [{"n": i + 1, "par": 4} for i in range(18)]}


def row(name, strokes=None):
    s = strokes or [5] * 18
    return {"name": name, "strokes": s, "out": sum(s[:9]), "in": sum(s[9:]), "total": sum(s)}


def card(quality, *rows):
    c = {"course": COURSE, "players": list(rows)}
    if quality:
        c["imageQuality"] = {"legibility": quality, "issues": []}
    return c


def dec(name, decision, *codes):
    return {"player": name, "decision": decision, "questions": [{"code": c} for c in codes]}


class TallyTest(unittest.TestCase):
    def test_rows_are_grouped_by_legibility_and_doubt_only_asks_are_split(self):
        truth = card(None, row("A"), row("B"), row("C"))
        wrong_b = row("B", [6] + [5] * 17)
        g = tally([
            (truth, card("POOR", row("A"), wrong_b, row("C")),
             [dec("A", "ASK", "ROW_DOUBTED"), dec("B", "ASK", "ROW_DOUBTED"), dec("C", "ASK", "ROW_DOUBTED", "SUM_MISMATCH")]),
            (truth, card("GOOD", row("A"), wrong_b, row("C")),
             [dec("A", "ACCEPT"), dec("B", "ACCEPT"), dec("C", "ACCEPT_WITH_FLAG")]),
            (truth, card(None, row("A"), row("B"), row("C")), [dec("A", "ACCEPT"), dec("B", "ACCEPT"), dec("C", "ACCEPT")]),
        ])
        self.assertEqual((g["POOR"]["rows"], g["POOR"]["wrong"], g["POOR"]["ASK"]), (3, 1, 3))
        self.assertEqual((g["POOR"]["doubt_only_wrong"], g["POOR"]["doubt_only_right"]), (1, 1))  # C has a second reason
        self.assertEqual((g["GOOD"]["silent"], g["GOOD"]["ACCEPT"], g["GOOD"]["ACCEPT_WITH_FLAG"]), (1, 2, 1))
        self.assertEqual(g["none"]["rows"], 3)


if __name__ == "__main__":
    unittest.main()
