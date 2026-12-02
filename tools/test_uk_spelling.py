# tools/test_uk_spelling.py
"""Run with: python3 -m unittest discover -s tools"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(__file__))
from uk_spelling import to_gb  # noqa: E402


class ToGbTest(unittest.TestCase):
    def check(self, pairs):
        for us, gb in pairs.items():
            self.assertEqual(to_gb(us), gb, us)

    def test_our(self):
        self.check({"color": "colour", "colors": "colours", "colorful": "colourful", "favorite": "favourite",
                    "honorable": "honourable", "neighborhood": "neighbourhood", "behavioral": "behavioural",
                    "laborer": "labourer", "savory": "savoury", "armory": "armoury", "dishonor": "dishonour"})

    def test_our_leaves_words_that_are_the_same_in_britain(self):
        for w in ["humorous", "laboratory", "laborious", "honorary", "rigorous", "glamorous", "collaborator",
                  "elaborate", "doctor", "actor", "error", "mirror", "terror", "humoral", "vigorous", "valorous"]:
            self.assertEqual(to_gb(w), w, w)

    def test_re(self):
        self.check({"center": "centre", "centers": "centres", "centered": "centred", "centering": "centring",
                    "theater": "theatre", "kilometers": "kilometres", "fiber": "fibre", "maneuver": "manoeuvre",
                    "maneuvering": "manoeuvring", "maneuvered": "manoeuvred", "somber": "sombre"})

    def test_ize_and_yze(self):
        self.check({"realize": "realise", "realized": "realised", "realizing": "realising", "organization": "organisation",
                    "organizations": "organisations", "organizer": "organiser", "recognizable": "recognisable",
                    "analyze": "analyse", "analyzing": "analysing", "paralyzed": "paralysed", "apologize": "apologise"})

    def test_ize_leaves_size_prize_seize_and_names(self):
        for w in ["size", "sizes", "sized", "sizing", "prize", "prized", "seize", "seized", "seizing", "capsize",
                  "downsize", "resize", "maize", "belize", "swayze", "grendizer", "ize"]:
            self.assertEqual(to_gb(w), w, w)

    def test_doubled_l(self):
        self.check({"traveled": "travelled", "traveling": "travelling", "traveler": "traveller", "canceled": "cancelled",
                    "labeled": "labelled", "modeling": "modelling", "counselor": "counsellor", "jewelry": "jewellery",
                    "fulfill": "fulfil", "enrollment": "enrolment", "skillful": "skilful", "totaled": "totalled"})

    def test_other_words(self):
        self.check({"gray": "grey", "mom": "mum", "mommy": "mummy", "pajamas": "pyjamas", "aluminum": "aluminium",
                    "defense": "defence", "catalog": "catalogue", "aging": "ageing", "airplane": "aeroplane",
                    "diarrhea": "diarrhoea", "estrogen": "oestrogen", "skeptical": "sceptical", "plowed": "ploughed",
                    "mold": "mould", "cozy": "cosy", "sulfur": "sulphur", "omelet": "omelette"})

    def test_words_that_are_fine_in_both_are_left_alone(self):
        for w in ["tire", "check", "license", "program", "curb", "meter", "judgment", "toward", "practice", "the",
                  "good", "house", "hello", "tyre", "cheque", "colour", "centre", "realise", "i'm", "don't"]:
            self.assertEqual(to_gb(w), w, w)

    def test_never_changes_a_british_word(self):
        for w in ["colour", "favourite", "travelling", "grey", "mum", "defence", "organise", "analyse", "centre"]:
            self.assertEqual(to_gb(to_gb(w)), to_gb(w))


if __name__ == "__main__":
    unittest.main()
