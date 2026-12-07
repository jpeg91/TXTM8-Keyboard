# tools/test_build_dictionary.py
"""Run with: python3 -m unittest discover -s tools"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(__file__))
from build_dictionary import combine, select  # noqa: E402


class CombineTest(unittest.TestCase):
    def test_same_score_is_one_plain_line_and_different_scores_are_tagged(self):
        us = {"the": 900, "color": 700, "gray": 650, "good": 800}
        gb = {"the": 900, "colour": 700, "grey": 650, "good": 805}
        lines = combine(us, gb, {})
        self.assertIn("the 900", lines)
        self.assertIn("color 700 @us", lines)
        self.assertIn("colour 700 @gb", lines)
        self.assertIn("good 800 @us", lines)
        self.assertIn("good 805 @gb", lines)
        self.assertNotIn("color 700", lines)  # a tagged word is never also a plain line

    def test_capital_form_rides_on_the_same_line(self):
        lines = combine({"london": 500, "monday": 600}, {"london": 500, "monday": 610}, {"london": "London", "monday": "Monday"})
        self.assertIn("london 500 London", lines)
        self.assertIn("monday 600 Monday @us", lines)
        self.assertIn("monday 610 Monday @gb", lines)

    def test_most_common_first(self):
        lines = combine({"a": 1, "b": 5}, {"a": 1, "b": 5}, {})
        self.assertEqual(lines, ["b 5", "a 1"])

    def test_select_keeps_must_words_past_the_size_limit(self):
        counts = {"aaa": 1000, "bbb": 900, "ccc": 800, "rare": 3}
        out = select(counts, None, {"rare"}, 2)
        self.assertEqual(set(out), {"aaa", "bbb", "rare"})


if __name__ == "__main__":
    unittest.main()
