#!/usr/bin/env python3
"""Host tests for the anchor replay driver's pure logic (no device needed).

Run from anchor/:
    python -m unittest test_anchor_replay -v
    python -m pytest test_anchor_replay.py
"""
import unittest

from anchor_replay import derive_mode, parse_mission


class DeriveModeTests(unittest.TestCase):
    def test_known_cues_win(self):
        self.assertEqual(derive_mode("navigate from A to B by car"), "car")
        self.assertEqual(derive_mode("navigate from A to B by bus"), "transit")
        self.assertEqual(derive_mode("navigate from A to B on foot"), "walk")
        self.assertEqual(derive_mode("navigate from A to B by bicycle"), "bicycle")

    def test_no_mode_is_default(self):
        self.assertEqual(derive_mode("navigate from A to B"), "default")
        self.assertEqual(
            derive_mode("plan a trip from A to B at Monday morning"), "default")

    def test_invalid_method_clauses_are_unsupported(self):
        # ANY 'by <method>' whose method is not a valid cue is unsupported -
        # nothing is enumerated anywhere (rules use intent_none_by)
        for mode_word in ("helicopter", "taxi", "ferry", "scooter", "cab",
                          "spaceship", "rocket"):
            with self.subTest(mode=mode_word):
                self.assertEqual(
                    derive_mode("navigate from A to B by " + mode_word,
                                "by", mode_word),
                    "unsupported")

    def test_method_template_token_is_unsupported(self):
        # the ${method} case template: 'by ${method}' has no valid cue
        self.assertEqual(
            derive_mode("navigate from ${src} to ${dst} by ${method}",
                        "by", "${method}"),
            "unsupported")

    def test_on_clause_without_cue_is_unsupported(self):
        self.assertEqual(
            derive_mode("navigate from A to B on Monday", "on", "Monday"),
            "unsupported")

    def test_time_clause_stays_default(self):
        # 'at <time>' is a time constraint, not a method clause
        self.assertEqual(
            derive_mode("navigate from A to B at Monday morning",
                        "at", "Monday morning"),
            "default")

    def test_valid_clause_still_wins(self):
        self.assertEqual(
            derive_mode("navigate from A to B by train", "by", "train"),
            "transit")
        self.assertEqual(
            derive_mode("navigate from A to B on foot", "on", "foot"),
            "walk")

    def test_cue_beats_other_words(self):
        # a valid cue anywhere in the prompt drives the mode, even when the
        # addresses contain other words (e.g. a 'Ferry' street name)
        self.assertEqual(
            derive_mode("navigate from Ferry Building to B by car", "by", "car"),
            "car")


class ParseMissionTests(unittest.TestCase):
    def test_navigation_template(self):
        self.assertEqual(
            parse_mission("navigate from A to B by car"),
            ("A", "B", "by", "car"))
        self.assertEqual(
            parse_mission("navigate from A to B"),
            ("A", "B", None, None))

    def test_search_template_fills_both_slots(self):
        # the query fills both address slots so the shared ${src}/${dst}
        # landmarks and selectors apply unchanged
        self.assertEqual(
            parse_mission("search for Italian restaurants"),
            ("Italian restaurants", "Italian restaurants", None, None))
        self.assertEqual(
            parse_mission("search for pizza near me"),
            ("pizza near me", "pizza near me", None, None))

    def test_find_template_fills_both_slots(self):
        self.assertEqual(
            parse_mission("Find a good burger place"),
            ("a good burger place", "a good burger place", None, None))
        # 'find me X' is stripped to the bare query
        self.assertEqual(
            parse_mission("find me a good burger place"),
            ("a good burger place", "a good burger place", None, None))

    def test_findings_is_not_find(self):
        # 'find' must be followed by a space, so 'findings ...' does not
        # silently match the query template
        with self.assertRaises(ValueError):
            parse_mission("findings about burgers")

    def test_navigation_wins_over_search_words(self):
        self.assertEqual(
            parse_mission("search for Italian restaurants from A to B"),
            ("A", "B", None, None))

    def test_unknown_prompt_raises(self):
        with self.assertRaises(ValueError):
            parse_mission("play some music")


if __name__ == "__main__":
    unittest.main()
