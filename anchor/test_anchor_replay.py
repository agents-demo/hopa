#!/usr/bin/env python3
"""Host tests for the anchor replay driver's pure logic (no device needed).

Run from anchor/:
    python -m unittest test_anchor_replay -v
    python -m pytest test_anchor_replay.py
"""
import os
import unittest

from anchor_decisions_demo import load_graph
from anchor_replay import (derive_mode, parse_mission, resolve_actual,
                           signature_ratio)

HERE = os.path.dirname(os.path.abspath(__file__))
GRAPH = load_graph(os.path.join(HERE, "map_tree.json"))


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

    def test_on_time_clause_is_default_not_unsupported(self):
        # 'on Monday' is a TIME constraint, not a travel method
        self.assertEqual(
            derive_mode("navigate from A to B on Monday", "on", "Monday"),
            "default")
        self.assertEqual(
            derive_mode("navigate from A to B on Sunday morning", "on",
                        "Sunday morning"),
            "default")

    def test_on_unknown_method_still_unsupported(self):
        self.assertEqual(
            derive_mode("navigate from A to B on spaceship", "on", "spaceship"),
            "unsupported")

    def test_clause_beats_address_cue_word(self):
        # 'Ocean Drive' must not override 'by bicycle'
        self.assertEqual(
            derive_mode("navigate from Ocean Drive to Main St by bicycle",
                        "by", "bicycle", "Ocean Drive", "Main St"),
            "bicycle")

    def test_address_words_are_masked_without_a_clause(self):
        # no method clause: address words must not trigger a mode
        self.assertEqual(
            derive_mode("navigate from Bus Station to Airport", None, None,
                        "Bus Station", "Airport"),
            "default")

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

    def test_conversational_query_templates(self):
        # 'what's ...' / 'where is ...' / 'show me ...' / 'recommend ...' /
        # 'suggest ...' / 'looking for ...' are members of the search/find
        # query family; the query fills both address slots
        self.assertEqual(
            parse_mission("What's a good restaurant in Atlanta"),
            ("a good restaurant in Atlanta", "a good restaurant in Atlanta",
             None, None))
        self.assertEqual(
            parse_mission("what is the best pizza place"),
            ("the best pizza place", "the best pizza place", None, None))
        self.assertEqual(
            parse_mission("Where's the nearest gas station"),
            ("the nearest gas station", "the nearest gas station", None, None))
        self.assertEqual(
            parse_mission("where is a cheap hotel"),
            ("a cheap hotel", "a cheap hotel", None, None))
        self.assertEqual(
            parse_mission("show me coffee shops"),
            ("coffee shops", "coffee shops", None, None))
        self.assertEqual(
            parse_mission("recommend a good burger place"),
            ("a good burger place", "a good burger place", None, None))
        self.assertEqual(
            parse_mission("recommend me a good burger place"),
            ("a good burger place", "a good burger place", None, None))
        self.assertEqual(
            parse_mission("suggest some sushi places"),
            ("some sushi places", "some sushi places", None, None))
        self.assertEqual(
            parse_mission("looking for hotels in London"),
            ("hotels in London", "hotels in London", None, None))

    def test_conversational_queries_keep_clauses(self):
        self.assertEqual(
            parse_mission("what's the weather in Boston on Monday"),
            ("the weather in Boston", "the weather in Boston", "on", "Monday"))

    def test_conversational_verb_is_canonicalized(self):
        from anchor_replay import normalize_query_verb
        self.assertEqual(normalize_query_verb("What's ${src}"),
                         "search for ${src}")
        self.assertEqual(normalize_query_verb("where is ${src}"),
                         "search for ${src}")
        self.assertEqual(normalize_query_verb("recommend me ${src}"),
                         "search for ${src}")
        self.assertEqual(normalize_query_verb("looking for ${src}"),
                         "search for ${src}")
        # canonical templates pass through untouched
        self.assertEqual(normalize_query_verb("search for ${src}"),
                         "search for ${src}")
        self.assertEqual(normalize_query_verb("find ${src}"), "find ${src}")

    def test_conversational_query_engine_trace(self):
        # the full driver normalization ('What's ...' -> masked ->
        # canonical 'search for ${src}') drives the search flow without any
        # rule changes: s1 -> s2 -> s3 -> s64 -> finish
        from anchor_decisions_demo import (FINISH, DecisionCase, load_rules,
                                           predict)
        from anchor_replay import mask_addresses, normalize_query_verb
        rules = load_rules(os.path.join(HERE, "anchor_navigation_rules.json"))
        prompt = "What's a good restaurant in Atlanta"
        src, dst, _, _ = parse_mission(prompt)
        engine_task = normalize_query_verb(mask_addresses(prompt, src, dst))
        self.assertEqual(engine_task, "search for ${src}")
        for current, options, expected in (
                ("s1", ("s2",), "s2"),
                ("s2", ("s3",), "s3"),
                ("s3", ("s4", "s64"), "s64"),
                ("s64", (FINISH,), FINISH)):
            with self.subTest(current=current):
                pred = predict(DecisionCase(engine_task, "", (current,),
                                            frozenset(options)), rules, 0.2)
                self.assertFalse(pred.ask_model)
                self.assertEqual(pred.chosen, expected)

    def test_findings_is_not_find(self):
        # 'find' must be followed by a space, so 'findings ...' does not
        # silently match the query template
        with self.assertRaises(ValueError):
            parse_mission("findings about burgers")

    def test_navigation_wins_over_search_words(self):
        self.assertEqual(
            parse_mission("search for Italian restaurants from A to B"),
            ("A", "B", None, None))

    def test_app_suffix_is_stripped(self):
        # '... on Maps' / '... on Google Maps' is an app-name suffix, not a
        # travel-method clause
        self.assertEqual(
            parse_mission("Search for Italian restaurants on Maps"),
            ("Italian restaurants", "Italian restaurants", None, None))
        self.assertEqual(
            parse_mission("Find a good burger place on Google Maps"),
            ("a good burger place", "a good burger place", None, None))
        self.assertEqual(
            parse_mission("navigate from A to B on Google Maps"),
            ("A", "B", None, None))

    def test_fill_template_single_pass(self):
        from anchor_replay import fill_template
        self.assertEqual(fill_template("${src} to ${dst}", "A", "B"), "A to B")
        # a literal '${dst}' inside src is NOT double-substituted
        self.assertEqual(fill_template("${src} ${dst}", "${dst}", "B"),
                         "${dst} B")

    def test_unknown_prompt_raises(self):
        with self.assertRaises(ValueError):
            parse_mission("play some music")


class StateResolutionTests(unittest.TestCase):
    def _nodes(self, **fields):
        node = {"id": "", "text": "", "desc": "", "bounds": "[0,0][10,10]",
                "clickable": False, "focused": False, "parent": -1}
        node.update(fields)
        return [node]

    def test_empty_signature_scores_zero(self):
        # live-discovered states (s62/s63) carry no signature; they must
        # not claim a 100% match on every screen
        self.assertEqual(
            signature_ratio("s62", self._nodes(id="android:id/content"),
                            GRAPH), 0.0)

    def test_higher_priority_state_beats_tracked_state(self):
        # a route screen (priority 90) matches the swap-form landmarks of
        # s5 (priority 70); the driver must follow the more specific state
        # instead of pretending it is still on the swap form
        nodes = (self._nodes(desc="Swap start and destination", clickable=True)
                 + self._nodes(desc="Drive", clickable=True))
        self.assertEqual(resolve_actual(nodes, GRAPH, "s5", "A", "B"), "s9")

    def test_equal_priority_keeps_tracked_state(self):
        # the destination search (s63) and the origin search (s2) share the
        # same landmarks and priority; the plan disambiguates them
        nodes = self._nodes(
            id="com.google.android.apps.maps:id/search_omnibox_edit_text",
            focused=True)
        self.assertEqual(resolve_actual(nodes, GRAPH, "s2", "A", "B"), "s2")
        self.assertEqual(resolve_actual(nodes, GRAPH, "s63", "A", "B"), "s63")

    def test_tracked_state_wins_while_its_landmarks_hold(self):
        # s9's own landmarks hold on a car route screen
        nodes = self._nodes(desc="Drive", clickable=True)
        self.assertEqual(resolve_actual(nodes, GRAPH, "s9", "A", "B"), "s9")

    def test_typed_no_suggestion_requires_focused_text(self):
        # s62 = "Typed, no suggestion": the query text must sit in the
        # FOCUSED edit field itself
        from anchor_replay import identify
        typed = self._nodes(
            id="com.google.android.apps.maps:id/search_omnibox_edit_text",
            text="A", focused=True)
        self.assertEqual(identify(typed, GRAPH, "A", "A"), "s62")

    def test_recent_suggestion_row_is_not_typed_no_suggestion(self):
        # a recent-history row below an empty (hint-only) focused search box
        # echoes the query text; that must NOT be identified as s62, or the
        # driver abstains before typing anything
        from anchor_replay import identify
        nodes = (self._nodes(
                     id="com.google.android.apps.maps:id/search_omnibox_edit_text",
                     text="Search here", focused=True)
                 + self._nodes(text="A"))
        self.assertNotEqual(identify(nodes, GRAPH, "A", "A"), "s62")


if __name__ == "__main__":
    unittest.main()
