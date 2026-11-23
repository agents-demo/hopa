#!/usr/bin/env python3
"""Host tests for the anchor replay driver's pure logic (no device needed).

Run from anchor/:
    python -m unittest test_anchor_replay -v
    python -m pytest test_anchor_replay.py
"""
import os
import unittest

from anchor_decisions_demo import load_rules
from anchor_replay import derive_mode

_HERE = os.path.dirname(os.path.abspath(__file__))
RULES = load_rules(os.path.join(_HERE, "anchor_navigation_rules.json"))
# Single source of truth: the words the rules explicitly do NOT plan for.
UNSUPPORTED = {w for rule in RULES for w in rule.intent_none}


class DeriveModeTests(unittest.TestCase):
    def test_known_cues_win(self):
        self.assertEqual(derive_mode("navigate from A to B by car", UNSUPPORTED), "car")
        self.assertEqual(derive_mode("navigate from A to B by bus", UNSUPPORTED), "transit")
        self.assertEqual(derive_mode("navigate from A to B on foot", UNSUPPORTED), "walk")
        self.assertEqual(derive_mode("navigate from A to B by bicycle", UNSUPPORTED), "bicycle")

    def test_no_mode_is_default(self):
        self.assertEqual(derive_mode("navigate from A to B", UNSUPPORTED), "default")
        self.assertEqual(
            derive_mode("plan a trip from A to B at Monday morning", UNSUPPORTED),
            "default")

    def test_unsupported_modes_are_not_default(self):
        # These must NOT map to "default": the divergence path would accept
        # any route screen without asking the model (live bug: helicopter,
        # taxi accepted a remembered transit route).
        for mode_word in ("helicopter", "taxi", "ferry", "scooter", "cab"):
            with self.subTest(mode=mode_word):
                self.assertEqual(
                    derive_mode("navigate from A to B by " + mode_word,
                                UNSUPPORTED),
                    "unsupported")

    def test_cue_beats_unsupported_word(self):
        # matches the rules' own semantics: a car task mentions a car cue,
        # so the intent_none words do not block it.
        self.assertEqual(
            derive_mode("navigate from Ferry Building to B by car", UNSUPPORTED),
            "car")


if __name__ == "__main__":
    unittest.main()
