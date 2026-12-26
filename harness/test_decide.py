"""python3 -m unittest harness/test_decide.py

The one-step command end to end, with a stubbed reader: a fake `claude` on the PATH returns a fixed reading, so no model is
called. The Kotlin build and the decision are real, so it needs Java.
"""
import json, os, subprocess, sys, tempfile, unittest

HERE = os.path.dirname(os.path.abspath(__file__))

STUB = """#!{python}
import json, os, sys
second = "unusual order" in sys.argv[2]
with open(os.environ["STUB_READINGS"]) as f:
    print(json.dumps({{"structured_output": json.load(f)[second]}}))
"""


def reading(*players):
    holes = [{"n": n, "par": par} for n, par in enumerate([4, 3, 5, 4, 4, 3, 5, 4, 4], 1)]
    return {"id": "card", "course": {"name": "Stub", "holes": holes}, "imageQuality": {"legibility": "GOOD"},
            "players": [{"name": name, "strokes": strokes, "out": out, "total": out} for name, strokes, out in players]}


CLEAN = [4] * 9
MISREAD = [4] * 8 + [5]


@unittest.skipIf(os.name == "nt", "the stub reader is a script with a shebang")
class DecideCommandTest(unittest.TestCase):
    def run_decide(self, first, second, *flags):
        with tempfile.TemporaryDirectory() as tmp:
            stub, readings, photo = (os.path.join(tmp, n) for n in ("claude", "readings.json", "card.jpg"))
            with open(stub, "w") as f:
                f.write(STUB.format(python=sys.executable))
            os.chmod(stub, 0o755)
            with open(readings, "w") as f:
                json.dump([first, second], f)
            open(photo, "w").close()
            env = dict(os.environ, PATH=tmp + os.pathsep + os.environ["PATH"], EXTRACT_BACKEND="claude-cli",
                       STUB_READINGS=readings)
            done = subprocess.run([sys.executable, os.path.join(HERE, "decide.py"), *flags, photo],
                                  env=env, capture_output=True, encoding="utf-8")
        self.assertEqual(done.returncode, 0, done.stderr)
        return done.stdout

    def test_one_decision_per_player_and_the_question_names_the_hole(self):
        first = reading(("Añ", CLEAN, 36), ("Bo", CLEAN, 36))
        second = reading(("Añ", CLEAN, 36), ("Bo", MISREAD, 36))
        out = self.run_decide(first, second)
        self.assertIn("Añ: ACCEPT\nBo: ASK\n", out)
        self.assertIn("ask: hole 9:", out)
        self.assertIn("Options: 4 or 5", out)

    def test_a_sum_that_does_not_add_up_is_asked_and_the_score_is_left_as_read(self):
        card = reading(("Bo", MISREAD, 36))
        response = json.loads(self.run_decide(card, card, "--json"))
        self.assertEqual(response["decisions"][0]["decision"], "ASK")
        self.assertEqual(response["decisions"][0]["strokes"], MISREAD)
        self.assertEqual(response["card"]["players"][0]["strokes"], MISREAD)


class MissingPhotoTest(unittest.TestCase):
    def test_stops_before_building_or_reading(self):
        done = subprocess.run([sys.executable, os.path.join(HERE, "decide.py"), "no-such.jpg"], capture_output=True, text=True)
        self.assertEqual(done.returncode, 1)
        self.assertIn("No such photo", done.stderr)


if __name__ == "__main__":
    unittest.main()
