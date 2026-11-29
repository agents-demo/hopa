"""Offline tests for anchor_replay.py: no phone, no adb.

    python -m unittest test_anchor_replay -v

Covers prompt parsing (apps/<app>/app.json missions and prompts.json), the
maps travel-mode derivation and query templates, state resolution, exact
recipient matching, result selection, the approval checkpoint and the proof
of sending.
"""
import glob
import json
import os
import unittest

import anchor_replay as ar
from anchor_decisions_demo import load_graph

HERE = os.path.dirname(os.path.abspath(__file__))

MAPS_APP = json.load(open(os.path.join(HERE, "apps", "maps", "app.json"),
                          encoding="utf-8"))
MAPS_GRAPH = load_graph(os.path.join(HERE, "apps", "maps", "graph.json"))


def parse(app, prompt):
    """Parse a prompt; the tests expect OK."""
    status, kind, variables, spec, reason = ar.parse_mission(app, prompt)
    assert status == "OK", "{}: {}".format(prompt, reason)
    return kind, variables, spec


def mode_of(prompt):
    """The travel mode the merged driver derives for a maps prompt."""
    _, variables, _ = parse(MAPS_APP, prompt)
    return ar.derive_mode(MAPS_APP, prompt, variables)


class DeriveModeTests(unittest.TestCase):
    def test_known_cues_win(self):
        self.assertEqual(mode_of("navigate from A to B by car"), "car")
        self.assertEqual(mode_of("navigate from A to B by bus"), "transit")
        self.assertEqual(mode_of("navigate from A to B on foot"), "walk")
        self.assertEqual(mode_of("navigate from A to B by bicycle"), "bicycle")

    def test_no_mode_is_default(self):
        self.assertEqual(mode_of("navigate from A to B"), "default")
        self.assertEqual(
            mode_of("plan a trip from A to B at Monday morning"), "default")

    def test_invalid_method_clauses_are_unsupported(self):
        # ANY 'by <method>' whose method is not a valid cue is unsupported -
        # nothing is enumerated anywhere (rules use intent_none_by)
        for mode_word in ("helicopter", "taxi", "ferry", "scooter", "cab",
                          "spaceship", "rocket"):
            with self.subTest(mode=mode_word):
                self.assertEqual(
                    mode_of("navigate from A to B by " + mode_word),
                    "unsupported")

    def test_method_template_token_is_unsupported(self):
        # the ${method} case template: 'by ${method}' has no valid cue
        self.assertEqual(
            mode_of("navigate from ${src} to ${dst} by ${method}"),
            "unsupported")

    def test_on_time_clause_is_default_not_unsupported(self):
        # 'on Monday' is a TIME constraint, not a travel method
        self.assertEqual(mode_of("navigate from A to B on Monday"), "default")
        self.assertEqual(mode_of("navigate from A to B on Sunday morning"),
                         "default")

    def test_on_unknown_method_still_unsupported(self):
        self.assertEqual(mode_of("navigate from A to B on spaceship"),
                         "unsupported")

    def test_clause_beats_address_cue_word(self):
        # 'Ocean Drive' must not override 'by bicycle'
        self.assertEqual(
            mode_of("navigate from Ocean Drive to Main St by bicycle"),
            "bicycle")

    def test_address_words_are_masked_without_a_clause(self):
        # no method clause: address words must not trigger a mode
        self.assertEqual(
            mode_of("navigate from Bus Station to Airport"), "default")

    def test_time_clause_stays_default(self):
        # 'at <time>' is a time constraint, not a method clause
        self.assertEqual(
            mode_of("navigate from A to B at Monday morning"), "default")

    def test_valid_clause_still_wins(self):
        self.assertEqual(mode_of("navigate from A to B by train"), "transit")
        self.assertEqual(mode_of("navigate from A to B on foot"), "walk")

    def test_cue_beats_other_words(self):
        # a valid cue anywhere in the prompt drives the mode, even when the
        # addresses contain other words (e.g. a 'Ferry' street name)
        self.assertEqual(
            mode_of("navigate from Ferry Building to B by car"), "car")


class ParseMissionTests(unittest.TestCase):
    def test_navigation_template(self):
        kind, variables, _ = parse(MAPS_APP, "navigate from A to B by car")
        self.assertEqual(kind, "navigate")
        self.assertEqual(variables["src"], "A")
        self.assertEqual(variables["dst"], "B")
        self.assertEqual(variables["bymode"], "car")
        kind, variables, _ = parse(MAPS_APP, "navigate from A to B")
        self.assertNotIn("bymode", variables)

    def test_search_template_fills_both_slots(self):
        # the query fills both address slots so the shared ${src}/${dst}
        # landmarks and selectors apply unchanged
        for prompt in ("search for Italian restaurants",
                       "search for pizza near me"):
            with self.subTest(prompt=prompt):
                kind, variables, spec = parse(MAPS_APP, prompt)
                self.assertEqual(kind, "search")
                self.assertEqual(variables["query"], variables["src"])
                self.assertEqual(variables["query"], variables["dst"])
                self.assertEqual(spec.get("engine_task"), "search for ${query}")

    def test_find_template_fills_both_slots(self):
        for prompt in ("Find a good burger place",
                       "find me a good burger place"):
            with self.subTest(prompt=prompt):
                kind, variables, _ = parse(MAPS_APP, prompt)
                self.assertEqual(kind, "search")
                self.assertEqual(variables["query"], "a good burger place")
                self.assertEqual(variables["query"], variables["src"])
                self.assertEqual(variables["query"], variables["dst"])

    def test_conversational_query_templates(self):
        # 'what's ...' / 'where is ...' / 'show me ...' / 'recommend ...' /
        # 'suggest ...' / 'looking for ...' are members of the search/find
        # query family; the query fills both address slots
        for prompt in (
                "What's a good restaurant in Atlanta",
                "what is the best pizza place",
                "Where's the nearest gas station",
                "where is a cheap hotel",
                "show me coffee shops",
                "recommend a good burger place",
                "recommend me a good burger place",
                "suggest some sushi places",
                "looking for hotels in London"):
            with self.subTest(prompt=prompt):
                kind, variables, _ = parse(MAPS_APP, prompt)
                self.assertEqual(kind, "search")
                self.assertEqual(variables["query"], variables["src"])
                self.assertEqual(variables["query"], variables["dst"])

    def test_conversational_queries_keep_clauses(self):
        _, variables, _ = parse(MAPS_APP,
                                "what's the weather in Boston on Monday")
        self.assertEqual(variables["query"], "the weather in Boston")
        self.assertEqual(variables["onword"], "Monday")

    def test_conversational_verb_is_canonicalized(self):
        # the engine_task template canonicalizes the whole conversational
        # query family to 'search for ${query}' -- the rules see the same
        # masked shape as the search/find cases, so query text can never
        # widen the engine vocabulary (BUG-04 class)
        for prompt in ("What's ${query}", "where is ${query}",
                       "recommend me ${query}", "looking for ${query}",
                       "search for ${query}", "find ${query}"):
            with self.subTest(prompt=prompt):
                _, variables, spec = parse(MAPS_APP, prompt)
                self.assertEqual(spec.get("engine_task"), "search for ${query}")

    def test_conversational_query_engine_trace(self):
        # the engine task for a conversational prompt ('What's ...' ->
        # 'search for ${query}') drives the search flow without any rule
        # changes: s1 -> s2 -> s3 -> s64 -> finish
        from anchor_decisions_demo import (FINISH, DecisionCase, load_rules,
                                           predict)
        rules = load_rules(os.path.join(HERE, "apps", "maps", "rules.json"))
        prompt = "What's a good restaurant in Atlanta"
        _, variables, spec = parse(MAPS_APP, prompt)
        engine_task = ar.engine_task(MAPS_APP, spec, prompt, variables)
        self.assertEqual(engine_task, "search for ${query}")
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
        status, _, _, _, _ = ar.parse_mission(MAPS_APP, "findings about burgers")
        self.assertEqual(status, "NEEDS_MODEL")

    def test_navigation_wins_over_search_words(self):
        kind, variables, _ = parse(MAPS_APP,
                                   "search for Italian restaurants from A to B")
        self.assertEqual(kind, "navigate")
        self.assertEqual(variables["src"], "A")
        self.assertEqual(variables["dst"], "B")

    def test_app_suffix_is_stripped(self):
        # '... on Maps' / '... on Google Maps' is an app-name suffix, not a
        # travel-method clause
        kind, variables, _ = parse(MAPS_APP,
                                   "Search for Italian restaurants on Maps")
        self.assertEqual(kind, "search")
        self.assertEqual(variables["query"], "Italian restaurants")
        kind, variables, _ = parse(MAPS_APP,
                                   "Find a good burger place on Google Maps")
        self.assertEqual(kind, "search")
        self.assertEqual(variables["query"], "a good burger place")
        kind, variables, _ = parse(MAPS_APP, "navigate from A to B on Google Maps")
        self.assertEqual(kind, "navigate")
        self.assertNotIn("bymode", variables)
        self.assertNotIn("onword", variables)

    def test_fill_single_pass(self):
        # a literal '${dst}' inside src is NOT double-substituted
        self.assertEqual(ar.fill("${src} to ${dst}",
                                 {"src": "A", "dst": "B"}), "A to B")
        self.assertEqual(ar.fill("${src} ${dst}",
                                 {"src": "${dst}", "dst": "B"}), "${dst} B")

    def test_unknown_prompt_needs_model(self):
        status, _, _, _, _ = ar.parse_mission(MAPS_APP, "play some music")
        self.assertEqual(status, "NEEDS_MODEL")

    def test_mode_derivation_reaches_variables(self):
        # the driver records the derived mode and time constraint on the
        # variables the gates read
        _, variables, _ = parse(MAPS_APP, "navigate from A to B by bicycle")
        mode = ar.derive_mode(MAPS_APP, "navigate from A to B by bicycle",
                              variables)
        self.assertEqual(mode, "bicycle")
        _, variables, _ = parse(MAPS_APP, "navigate from A to B on Monday")
        mode = ar.derive_mode(MAPS_APP, "navigate from A to B on Monday",
                              variables)
        self.assertEqual(mode, "default")
        self.assertEqual(variables.get("time"), "Monday")

    def test_finish_gate_requires_typed_destination(self):
        # a navigation mission only succeeds when the destination was typed
        # (s8 in the history) AND the screen is a terminal of its mode
        graph = MAPS_GRAPH
        variables = {"mode": "car"}
        self.assertTrue(ar.finish_accepted(MAPS_APP, graph, "s9", variables,
                                           ("s1", "s8", "s9"), "navigate"))
        self.assertFalse(ar.finish_accepted(MAPS_APP, graph, "s9", variables,
                                            ("s1", "s9"), "navigate"))
        self.assertFalse(ar.finish_accepted(MAPS_APP, graph, "s10", variables,
                                            ("s1", "s8", "s10"), "navigate"))

    def test_finish_gate_query_requires_final_state(self):
        graph = MAPS_GRAPH
        self.assertTrue(ar.finish_accepted(MAPS_APP, graph, "s64", {}, ("s64",),
                                           "search"))
        self.assertFalse(ar.finish_accepted(MAPS_APP, graph, "s3", {},
                                            ("s3",), "search"))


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
            ar.signature_ratio("s62", self._nodes(id="android:id/content"),
                               MAPS_GRAPH), 0.0)

    def test_higher_priority_state_beats_tracked_state(self):
        # a route screen (priority 90) matches the swap-form landmarks of
        # s5 (priority 70); the driver must follow the more specific state
        # instead of pretending it is still on the swap form
        nodes = (self._nodes(desc="Swap start and destination", clickable=True)
                 + self._nodes(desc="Drive", clickable=True))
        self.assertEqual(ar.resolve_actual(nodes, MAPS_GRAPH, "s5",
                                           {"src": "A", "dst": "B"}), "s9")

    def test_equal_priority_keeps_tracked_state(self):
        # the destination search (s63) and the origin search (s2) share the
        # same landmarks and priority; the plan disambiguates them
        nodes = self._nodes(
            id="com.google.android.apps.maps:id/search_omnibox_edit_text",
            focused=True)
        self.assertEqual(ar.resolve_actual(nodes, MAPS_GRAPH, "s2",
                                           {"src": "A", "dst": "B"}), "s2")
        self.assertEqual(ar.resolve_actual(nodes, MAPS_GRAPH, "s63",
                                           {"src": "A", "dst": "B"}), "s63")

    def test_tracked_state_wins_while_its_landmarks_hold(self):
        # s9's own landmarks hold on a car route screen
        nodes = self._nodes(desc="Drive", clickable=True)
        self.assertEqual(ar.resolve_actual(nodes, MAPS_GRAPH, "s9",
                                           {"src": "A", "dst": "B"}), "s9")

    def test_typed_no_suggestion_requires_focused_text(self):
        # s62 = "Typed, no suggestion": the query text must sit in the
        # FOCUSED edit field itself
        typed = self._nodes(
            id="com.google.android.apps.maps:id/search_omnibox_edit_text",
            text="A", focused=True)
        self.assertEqual(ar.identify(typed, MAPS_GRAPH,
                                     {"src": "A", "dst": "A"}), "s62")

    def test_recent_suggestion_row_is_not_typed_no_suggestion(self):
        # a recent-history row below an empty (hint-only) focused search box
        # echoes the query text; that must NOT be identified as s62, or the
        # driver abstains before typing anything
        nodes = (self._nodes(
                     id="com.google.android.apps.maps:id/search_omnibox_edit_text",
                     text="Search here", focused=True)
                 + self._nodes(text="A"))
        self.assertNotEqual(ar.identify(nodes, MAPS_GRAPH,
                                        {"src": "A", "dst": "A"}), "s62")


def node(id_="", text="", desc="", parent=-1, clickable=False, focused=False):
    return {"id": id_, "text": text, "desc": desc, "bounds": "[0,0][10,10]",
            "clickable": clickable, "focused": focused, "parent": parent}


G = "com.google.android.gm:id/"


def suggestion_rows(rows):
    """A suggestion list: each row is (contact name, address)."""
    nodes = [node("root")]
    for name, address in rows:
        nodes.append(node(G + "peoplekit_listview_flattened_row", parent=0, clickable=True))
        row = len(nodes) - 1
        nodes.append(node(G + "peoplekit_listview_contact_name", name, parent=row))
        nodes.append(node(G + "peoplekit_listview_contact_method", address, parent=row))
    return nodes


class PromptCases(unittest.TestCase):
    def test_every_app_prompts_file(self):
        files = glob.glob(os.path.join(HERE, "apps", "*", "prompts.json"))
        self.assertTrue(files)
        for path in files:
            with open(os.path.join(os.path.dirname(path), "app.json"), encoding="utf-8") as h:
                app = json.load(h)
            with open(path, encoding="utf-8") as h:
                cases = json.load(h)["prompts"]
            for case in cases:
                with self.subTest(prompt=case["prompt"]):
                    status, kind, variables, _, reason = ar.parse_mission(app, case["prompt"])
                    self.assertEqual(status, case["status"], reason)
                    if status == "OK":
                        self.assertEqual(kind, case["kind"])
                        self.assertEqual(variables, case["vars"])


class Recipient(unittest.TestCase):
    def test_address_is_exact_not_substring(self):
        self.assertEqual(ar.addresses("Dana, dana@b.com"), {"dana@b.com"})
        self.assertNotIn("a@b.com", ar.addresses("Dana, dana@b.com"))
        nodes = [node(G + "peoplekit_chip", desc="Dana, dana@b.com")]
        self.assertFalse(ar.landmarks_hold([{"kind": "desc_has_address", "value": "a@b.com"}], nodes, {}))
        self.assertTrue(ar.landmarks_hold([{"kind": "desc_has_address", "value": "DANA@b.com"}], nodes, {}))

    def test_exactly_one_recipient(self):
        two = [node(G + "peoplekit_chip"), node(G + "peoplekit_chip")]
        cond = [{"kind": "exactly_one_id", "value": G + "peoplekit_chip"}]
        self.assertFalse(ar.landmarks_hold(cond, two, {}))
        self.assertTrue(ar.landmarks_hold(cond, two[:1], {}))

    def test_pick_by_exact_address(self):
        nodes = suggestion_rows([("Dana", "dana@b.com"), ("Add recipient", "a@b.com")])
        el, address, err = ar.resolve_recipient(nodes, "a@b.com")
        self.assertIsNone(err)
        self.assertEqual(address, "a@b.com")

    def test_pick_by_exact_contact_name(self):
        nodes = suggestion_rows([("Dana Cohen", "dana@b.com"), ("Dana Levi", "levi@b.com")])
        _, address, err = ar.resolve_recipient(nodes, "dana cohen")
        self.assertIsNone(err)
        self.assertEqual(address, "dana@b.com")

    def test_name_never_picks_the_typed_text_row(self):
        nodes = suggestion_rows([("Add recipient", "Dana")])
        el, _, err = ar.resolve_recipient(nodes, "Dana")
        self.assertIsNone(el)
        self.assertIn("no suggestion", err)

    def test_partial_name_is_not_a_match(self):
        nodes = suggestion_rows([("Dana Cohen", "dana@b.com")])
        el, _, _ = ar.resolve_recipient(nodes, "Dana")
        self.assertIsNone(el)

    def test_same_name_two_addresses_is_ambiguous(self):
        nodes = suggestion_rows([("Dana Cohen", "dana@b.com"), ("Dana Cohen", "dana@work.com")])
        el, _, err = ar.resolve_recipient(nodes, "Dana Cohen")
        self.assertIsNone(el)
        self.assertIn("several", err)


class Search(unittest.TestCase):
    def test_result_must_match_sender_or_subject(self):
        nodes = [node("root"),
                 node("", "row1", parent=0, clickable=True),
                 node(G + "senders", "Bank", parent=1), node(G + "subject", "Offer", parent=1),
                 node("", "row2", parent=0, clickable=True),
                 node(G + "senders", "Google", parent=4), node(G + "subject", "Alert", parent=4)]
        find = {"by": "text", "value": "${query}", "match": "icontains",
                "within_ids": [G + "senders", G + "subject"], "child_index": 0}
        el, err = ar.resolve(find, nodes, {"query": "google"})
        self.assertIsNone(err)
        self.assertEqual(el["text"], "Google")
        el, err = ar.resolve(find, nodes, {"query": "nobody"})
        self.assertIsNone(el)

    def test_query_compared_without_spaces(self):
        nodes = [node(G + "open_search", 'in: sent subject: "Anchor test"')]
        cond = [{"kind": "text_squashed", "value": "${query}"}]
        self.assertTrue(ar.landmarks_hold(cond, nodes, {"query": 'in:sent subject:"Anchor test"'}))


class Approval(unittest.TestCase):
    def test_needs_a_reviewed_draft(self):
        ok, why = ar.approval_allowed(None, "s8")
        self.assertFalse(ok)

    def test_only_on_the_same_screen(self):
        ok, _ = ar.approval_allowed({"status": "awaiting_approval", "state": "s8"}, "s1")
        self.assertFalse(ok)
        ok, _ = ar.approval_allowed({"status": "awaiting_approval", "state": "s8"}, "s8")
        self.assertTrue(ok)

    def test_one_draft_one_send(self):
        for used in ("sending", "sent", "unconfirmed", "done"):
            ok, why = ar.approval_allowed({"status": used, "state": "s8"}, "s8")
            self.assertFalse(ok, used)
            self.assertIn("nothing was done", why)

    def test_checkpoint_round_trip(self):
        import tempfile
        path = os.path.join(tempfile.mkdtemp(), ".runs", "x.json")
        ar.save_checkpoint(path, {"status": "awaiting_approval", "state": "s8"})
        self.assertEqual(ar.load_checkpoint(path)["status"], "awaiting_approval")


class SendProof(unittest.TestCase):
    def rows(self, *texts):
        nodes = [node("root")]
        for text in texts:
            nodes.append(node("", text, parent=0, clickable=True))
            nodes.append(node(G + "subject", "Anchor test", parent=len(nodes) - 1))
        return ar.sent_rows(nodes, G + "subject", "Anchor test")

    def test_new_row_is_proof(self):
        self.assertTrue(ar.send_proven([], self.rows("me, Anchor test, hi, 9:01")))

    def test_updated_conversation_is_proof(self):
        before = self.rows("me, Anchor test, hi, 8:40")
        after = self.rows("me (2), Anchor test, hi, 9:01")
        self.assertTrue(ar.send_proven(before, after))

    def test_nothing_changed_is_not_proof(self):
        before = self.rows("me, Anchor test, hi, 8:40")
        self.assertFalse(ar.send_proven(before, list(before)))
        self.assertFalse(ar.send_proven(None, before))
        self.assertFalse(ar.send_proven([], []))


if __name__ == "__main__":
    unittest.main()
