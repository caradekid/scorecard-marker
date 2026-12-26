"""python3 -m unittest harness/test_extract.py

The reader's `imageQuality` must reach the Kotlin core in a shape it accepts, whatever the model wrote.
"""
import os, sys, unittest

sys.path.insert(0, os.path.dirname(__file__))
from extract import normalise, TOOL  # noqa: E402


class NormaliseTest(unittest.TestCase):
    def test_clean_value_is_kept(self):
        c = normalise({"imageQuality": {"legibility": "POOR", "issues": ["BLUR", "ANGLE"]}})
        self.assertEqual(c["imageQuality"], {"legibility": "POOR", "issues": ["BLUR", "ANGLE"]})

    def test_case_spaces_duplicates_and_unknown_issues(self):
        c = normalise({"imageQuality": {"legibility": " fair ", "issues": ["blur", "Low resolution", "blur", "coffee stain"]}})
        self.assertEqual(c["imageQuality"], {"legibility": "FAIR", "issues": ["BLUR", "LOW_RESOLUTION"]})

    def test_unknown_legibility_drops_the_field(self):
        for bad in ({"legibility": "MEDIUM"}, {}, "POOR", {"legibility": None}):
            self.assertNotIn("imageQuality", normalise({"id": "x", "imageQuality": bad}))

    def test_missing_field_and_missing_issues(self):
        self.assertEqual(normalise({"id": "x"}), {"id": "x"})
        self.assertEqual(normalise({"imageQuality": {"legibility": "GOOD"}})["imageQuality"], {"legibility": "GOOD", "issues": []})

    def test_the_schema_asks_for_it(self):
        self.assertIn("imageQuality", TOOL["input_schema"]["required"])


if __name__ == "__main__":
    unittest.main()
