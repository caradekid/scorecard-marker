"""python3 -m unittest harness/synth/test_make_cards.py  (needs pillow and numpy)

The generator must be deterministic (same seed, same card and truth) and its truth must be internally consistent,
otherwise an accuracy number measured on it would mean nothing.
"""
import os, random, sys, unittest

sys.path.insert(0, os.path.dirname(__file__))
import make_cards as mc  # noqa: E402


class SynthTest(unittest.TestCase):
    def data(self, k):
        rng = random.Random(f"t-{k}")
        return mc.make_data(rng, k)

    def test_same_seed_same_data(self):
        self.assertEqual(self.data(3), self.data(3))

    def test_printed_totals_match_strokes(self):
        for k in range(50):
            pars, si, players = self.data(k)
            self.assertEqual(sum(pars), 72)
            self.assertEqual(sorted(si), list(range(1, 19)))
            for p in players:
                self.assertEqual(p["out"], sum(p["strokes"][:9]))
                self.assertEqual(p["in"], sum(p["strokes"][9:]))
                self.assertEqual(p["total"], p["out"] + p["in"])
                self.assertTrue(all(1 <= s <= 10 for s in p["strokes"]))

    def test_every_layout_renders_and_is_deterministic(self):
        for layout in ("vertical", "stacked", "wide"):
            imgs = []
            for _ in range(2):
                rng = random.Random(f"layout-{layout}")
                pars, si, players = mc.make_data(rng, 0)
                opts = {"marks": True, "net": True, "si": True, "wrong": False, "fix": 0.0}
                for p in players:
                    p["handicap"], p["net"] = 10, p["total"] - 10
                card = mc.render_card(rng, layout, pars, si, players, opts, 1.0, ((25, 25, 35), 2.6))
                imgs.append(mc.photo(card, rng, "medium").tobytes())
            self.assertEqual(imgs[0], imgs[1])

    def test_truth_marks_follow_convention(self):
        rng = random.Random("m")
        pars, si, players = mc.make_data(rng, 1)
        t = mc.build_truth("x", rng, pars, si, players, {"marks": True, "net": False, "si": False})
        for p in t["players"]:
            for s, par, m in zip(p["strokes"], pars, p["marks"]):
                self.assertEqual(m, "CIRCLE" if s < par else "SQUARE" if s >= par + 2 else None)


if __name__ == "__main__":
    unittest.main()
