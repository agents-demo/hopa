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
from datetime import date

import anchor_replay as ar
import anchor_scenario as scenario
from anchor_decisions_demo import load_graph

HERE = os.path.dirname(os.path.abspath(__file__))

MAPS_APP = json.load(open(os.path.join(HERE, "apps", "maps", "app.json"),
                          encoding="utf-8"))
MAPS_GRAPH = load_graph(os.path.join(HERE, "apps", "maps", "graph.json"))

CALENDAR_APP = json.load(open(os.path.join(HERE, "apps", "calendar", "app.json"),
                              encoding="utf-8"))
CALENDAR_GRAPH = load_graph(os.path.join(HERE, "apps", "calendar", "graph.json"))

AGODA_APP = json.load(open(os.path.join(HERE, "apps", "agoda", "app.json"),
                             encoding="utf-8"))
AGODA_GRAPH = load_graph(os.path.join(HERE, "apps", "agoda", "graph.json"))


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
        nodes = (
            self._nodes(desc="Swap start and destination", clickable=True)
            + self._nodes(text="Choose start location")
            + self._nodes(
                id="com.google.android.apps.maps:id/directions_mode_tabs")
            + self._nodes(desc="Driving mode: 1 hour 20 minutes")
        )
        self.assertEqual(ar.resolve_actual(nodes, MAPS_GRAPH, "s5",
                                           {"src": "A", "dst": "B"}), "s9")

    def test_equal_priority_keeps_tracked_state(self):
        # the empty search page and the destination picker share the edit
        # field; the focused text disambiguates them, and the plan keeps
        # the tracked state while its own landmarks hold
        search = self._nodes(
            id="com.google.android.apps.maps:id/search_omnibox_edit_text",
            text="Search here", focused=True)
        self.assertEqual(ar.resolve_actual(search, MAPS_GRAPH, "s2",
                                           {"src": "A", "dst": "B"}), "s2")
        picker = self._nodes(
            id="com.google.android.apps.maps:id/search_omnibox_edit_text",
            text="Choose destination", focused=True)
        self.assertEqual(ar.resolve_actual(picker, MAPS_GRAPH, "s63",
                                           {"src": "A", "dst": "B"}), "s63")

    def test_tracked_state_wins_while_its_landmarks_hold(self):
        # s9's own landmarks hold on a car route screen (the current UI
        # names the mode tab by description, not by a "Drive" text)
        nodes = (
            self._nodes(
                id="com.google.android.apps.maps:id/directions_mode_tabs")
            + self._nodes(desc="Driving mode: 1 hour 20 minutes")
        )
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

    def test_identify_is_none_below_the_signature_floor(self):
        # a screen sharing nothing with any captured state is UNKNOWN, not
        # the best Jaccard guess: the driver must fail instead of planning
        # from a guessed state and re-tapping controls that are not there
        nodes = self._nodes(id="some.other.app:id/thing")
        self.assertIsNone(ar.identify(nodes, MAPS_GRAPH,
                                      {"src": "A", "dst": "B"}))

    def test_identify_falls_back_to_a_strong_signature(self):
        # s1 captured 36 resource ids; a screen carrying all of them still
        # identifies as s1 even when no landmark state matched
        sig = MAPS_GRAPH.states["s1"].resource_ids
        nodes = [self._nodes(id=sid)[0] for sid in sig]
        self.assertEqual(ar.identify(nodes, MAPS_GRAPH,
                                     {"src": "A", "dst": "B"}), "s1")


class TapPointTests(unittest.TestCase):
    def _node(self, **fields):
        node = {"id": "", "text": "", "desc": "", "bounds": "[0,0][10,10]",
                "class": "", "clickable": False, "focused": False, "parent": -1}
        node.update(fields)
        return node

    def test_center_wins_when_nothing_covers_it(self):
        target = self._node(bounds="[100,100][200,200]", clickable=True)
        self.assertEqual(ar.tap_point(target, [target]), (150, 150))

    def test_covered_center_moves_to_a_reachable_point_inside_the_node(self):
        # Google Maps' swap button: its centre sits under a LATER clickable
        # sibling (the search box's clear button), so a centre tap hits the
        # overlay and the screen does not react
        target = self._node(bounds="[902,147][1028,273]", clickable=True)
        overlay = self._node(bounds="[923,84][1049,210]", clickable=True)
        x, y = ar.tap_point(target, [target, overlay])
        self.assertEqual((x, y), (965, 241))
        self.assertTrue(902 <= x <= 1028 and 147 <= y <= 273)

    def test_own_subtree_does_not_count_as_covering(self):
        # a clickable row around the target is part of the same control;
        # its centre stays the tap point even though the row covers it
        row = self._node(bounds="[0,0][300,300]", clickable=True)
        target = self._node(bounds="[100,100][200,200]", clickable=True,
                            parent=0)
        self.assertEqual(ar.tap_point(target, [row, target]), (150, 150))

    def test_node_not_in_the_dump_taps_its_centre(self):
        # a fixed "point" selector synthesizes a node outside the list
        target = self._node(bounds="[90,100][110,120]")
        self.assertEqual(ar.tap_point(target, [self._node()]), (100, 110))

    def test_tap_point_fraction_overrides_the_centre(self):
        # the graph's "tap_point": [fx, fy] taps at a fraction of the node's
        # bounds (Google Maps' swap button: the centre is dead, the lower
        # half reacts) even when no covering node exists in the dump
        target = self._node(bounds="[902,147][1028,273]", clickable=True)
        find = {"tap_point": [0.5, 0.75]}
        self.assertEqual(ar.tap_point(target, [target], find), (965, 241))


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

    def test_redacted_single_row_is_still_unambiguous(self):
        # The app redacts addresses in the tree the anchor sees. One suggestion
        # row for the typed address is still the recipient.
        nodes = suggestion_rows([("[email]", "[email]")])
        el, address, err = ar.resolve_recipient(nodes, "a@b.com")
        self.assertIsNotNone(el)
        self.assertIsNone(err)
        self.assertEqual(address, "a@b.com")

    def test_redacted_two_rows_are_ambiguous(self):
        nodes = suggestion_rows([("[email]", "[email]"), ("[email]", "[email]")])
        el, _, err = ar.resolve_recipient(nodes, "a@b.com")
        self.assertIsNone(el)
        self.assertIn("no suggestion", err)

    def test_unredacted_mismatched_address_is_rejected(self):
        # An unredacted tree showing one DIFFERENT address is never tapped and
        # recorded as the wanted one: the fallback needs the redaction
        # placeholder itself as proof that the address cannot be read.
        nodes = suggestion_rows([("Bob Wrong", "bob@wrong.com")])
        el, address, err = ar.resolve_recipient(nodes, "alice@example.com")
        self.assertIsNone(el)
        self.assertIsNone(address)
        self.assertIn("no suggestion", err)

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
        return ar.sent_rows(
            nodes,
            {"row_text_id": G + "subject", "row_text": "Anchor test"},
            {},
        )

    def merged_rows(self, *texts):
        # Current Gmail: one merged text on the clickable conversation row and
        # no subject resource id.
        nodes = [node("root")]
        for text in texts:
            nodes.append(node("", text, parent=0, clickable=True))
        return ar.sent_rows(
            nodes,
            {"row_text_contains": "Anchor test"},
            {},
        )

    def test_new_row_is_proof(self):
        self.assertTrue(ar.send_proven([], self.rows("me, Anchor test, hi, 9:01")))

    def test_updated_conversation_is_proof(self):
        before = self.rows("me, Anchor test, hi, 8:40")
        after = self.rows("me (2), Anchor test, hi, 9:01")
        self.assertTrue(ar.send_proven(before, after))

    def test_merged_conversation_row_is_proof(self):
        before = self.merged_rows("To: , me, Anchor test, hi, 8:40")
        after = self.merged_rows("To: , me, Anchor test, hi, 9:01")
        self.assertTrue(ar.send_proven(before, after))
        self.assertFalse(ar.send_proven(before, list(before)))

    def test_nothing_changed_is_not_proof(self):
        before = self.rows("me, Anchor test, hi, 8:40")
        self.assertFalse(ar.send_proven(before, list(before)))
        self.assertFalse(ar.send_proven(None, before))
        self.assertFalse(ar.send_proven([], []))


class DateContextTests(unittest.TestCase):
    """The calendar's date-derived selectors, pinned to the capture date
    (2026-11-29, a Sunday) and locale-independent (fixed English lists)."""

    def test_capture_date_templates(self):
        from datetime import datetime
        ctx = ar.date_context(datetime(2026, 11, 29))
        self.assertEqual(ctx["current_month"], "November")
        self.assertEqual(ctx["next_month"], "December")
        self.assertEqual(ctx["prev_month"], "October")
        self.assertEqual(ctx["next_month_header"], "December 2026")
        self.assertEqual(ctx["first_cell_day"], "Sunday 01 November")
        self.assertEqual(ctx["next_first_cell_day"], "Tuesday 01 December")
        self.assertEqual(ctx["today"], "Sunday 29 November")
        self.assertEqual(ctx["today_prefix"], "Sunday 29 November 2026,")
        self.assertEqual(ctx["tomorrow_prefix"], "Monday 30 November 2026,")
        self.assertEqual(ctx["day_after_prefix"], "Tuesday 01 December 2026,")
        self.assertEqual(ctx["week_start_prefix"], "Sunday 29 November 2026,")
        self.assertEqual(ctx["week_end_prefix"], "Saturday 05 December 2026,")
        self.assertEqual(ctx["next_week_start_prefix"], "Sunday 06 December 2026,")
        self.assertEqual(ctx["next_week_end_prefix"], "Saturday 12 December 2026,")

    def test_midweek_and_year_boundary(self):
        from datetime import datetime
        # Wednesday: the week still starts on the previous Sunday
        ctx = ar.date_context(datetime(2026, 12, 2))
        self.assertEqual(ctx["current_month"], "December")
        self.assertEqual(ctx["week_start_prefix"], "Sunday 29 November 2026,")
        self.assertEqual(ctx["week_end_prefix"], "Saturday 05 December 2026,")
        self.assertEqual(ctx["next_month"], "January")
        self.assertEqual(ctx["next_month_header"], "January 2027")
        self.assertEqual(ctx["first_cell_day"], "Tuesday 01 December")
        self.assertEqual(ctx["next_first_cell_day"], "Friday 01 January")


class CalendarParseTests(unittest.TestCase):
    def test_prompt_kinds(self):
        for prompt, kind in (
                ("Show me the second week of next month", "show_month"),
                ("Show me the fourth week of next month", "show_month"),
                ("Show me the first week of next month", "show_month"),
                ("Open calendar and show me the third week of next month",
                 "show_month"),
                ("Do I have any events today?", "events_today"),
                ("What's on my calendar today?", "events_today"),
                ("Do I have any events tomorrow?", "events_tomorrow"),
                ("What's on my calendar tomorrow?", "events_tomorrow"),
                ("Do I have any events this weekend?", "events_weekend"),
                ("Show me this week's events?", "events_this_week"),
                ("Show me events next week", "events_next_week"),
                ("When is my next appointment?", "next_event"),
                ("When is my next meeting?", "next_event")):
            with self.subTest(prompt=prompt):
                status, kind_out, _, _, reason = ar.parse_mission(
                    CALENDAR_APP, prompt)
                self.assertEqual(status, "OK", "{}: {}".format(prompt, reason))
                self.assertEqual(kind_out, kind, prompt)

    def test_week_number_is_captured(self):
        _, _, variables, _, _ = ar.parse_mission(
            CALENDAR_APP, "Show me the third week of next month")
        self.assertEqual(variables["week"], "third")

    def test_unknown_prompts_need_model(self):
        for prompt in ("Show me the fifth week of next month",
                       "Show me next month's first week",
                       "Play some music"):
            with self.subTest(prompt=prompt):
                status, _, _, _, _ = ar.parse_mission(CALENDAR_APP, prompt)
                self.assertEqual(status, "NEEDS_MODEL")

    def test_kind_terminals_gate(self):
        graph = CALENDAR_GRAPH
        self.assertTrue(ar.finish_accepted(
            CALENDAR_APP, graph, "s4", {}, ("s1", "s2", "s4"), "events_today"))
        # the day view of today must not satisfy a tomorrow/next-week mission
        self.assertFalse(ar.finish_accepted(
            CALENDAR_APP, graph, "s4", {}, ("s1", "s2", "s4"), "events_tomorrow"))
        self.assertFalse(ar.finish_accepted(
            CALENDAR_APP, graph, "s7", {}, ("s1", "s2", "s7"), "events_next_week"))
        self.assertTrue(ar.finish_accepted(
            CALENDAR_APP, graph, "s8", {}, ("s1", "s2", "s7", "s8"),
            "events_next_week"))
        self.assertTrue(ar.finish_accepted(
            CALENDAR_APP, graph, "s3", {}, ("s1", "s3"), "show_month"))


class CalendarStateTests(unittest.TestCase):
    """State identification against synthetic dumps; the week view's header
    suffix flips between 'Open Day View' and 'Open Schedule View' across
    sessions, so the conditions only anchor on the date prefix."""

    def _nodes(self, *fields):
        out = []
        for f in fields:
            n = {"id": "", "text": "", "desc": "", "bounds": "[0,0][10,10]",
                 "clickable": False, "focused": False, "parent": -1}
            n.update(f)
            out.append(n)
        return out

    def test_month_grids_are_distinct(self):
        ctx = ar.date_context(__import__("datetime").datetime(2026, 11, 29))
        nov = self._nodes(
            {"id": "com.google.android.calendar:id/date_picker_button"},
            {"desc": ctx["first_cell_day"] + ": 0 items"})
        self.assertEqual(ar.identify(nov, CALENDAR_GRAPH, ctx), "s1")
        dec = self._nodes(
            {"id": "com.google.android.calendar:id/date_picker_button"},
            {"desc": ctx["next_first_cell_day"] + ": 0 items"})
        self.assertEqual(ar.identify(dec, CALENDAR_GRAPH, ctx), "s3")

    def test_week_view_suffix_agnostic(self):
        import datetime
        ctx = ar.date_context(datetime.datetime(2026, 11, 29))
        for suffix in ("Open Day View", "Open Schedule View"):
            nodes = self._nodes(
                {"desc": ctx["week_start_prefix"] + " " + suffix},
                {"desc": ctx["tomorrow_prefix"] + " " + suffix},
                {"desc": ctx["day_after_prefix"] + " " + suffix},
                {"desc": ctx["week_end_prefix"] + " " + suffix})
            self.assertEqual(ar.identify(nodes, CALENDAR_GRAPH, ctx), "s7",
                             suffix)

    def test_schedule_is_not_the_week_view(self):
        import datetime
        ctx = ar.date_context(datetime.datetime(2026, 11, 29))
        # the fresh-launch schedule shows today's row, the Dec 5 row and the
        # month section header; it must be the schedule, not the week view
        nodes = self._nodes(
            {"desc": ctx["week_start_prefix"] + " Open Day View"},
            {"desc": ctx["week_end_prefix"] + " Open Day View"},
            {"desc": ctx["next_month_header"]})
        self.assertEqual(ar.identify(nodes, CALENDAR_GRAPH, ctx), "s6")

    def test_day_today_is_not_the_three_days_view(self):
        import datetime
        ctx = ar.date_context(datetime.datetime(2026, 11, 29))
        today = self._nodes(
            {"desc": ctx["today_prefix"] + " Open Schedule View"})
        self.assertEqual(ar.identify(today, CALENDAR_GRAPH, ctx), "s4")
        three = self._nodes(
            {"desc": ctx["today_prefix"] + " Open Schedule View"},
            {"desc": ctx["tomorrow_prefix"] + " Open Schedule View"},
            {"desc": ctx["day_after_prefix"] + " Open Schedule View"})
        self.assertEqual(ar.identify(three, CALENDAR_GRAPH, ctx), "s14")

    def test_schedule_cannot_be_mistaken_for_todays_day_view(self):
        import datetime
        ctx = ar.date_context(datetime.datetime(2026, 11, 29))
        # today's row + the month header: the schedule, not the day view
        nodes = self._nodes(
            {"desc": ctx["today_prefix"] + " Open Day View"},
            {"desc": ctx["next_month_header"]})
        self.assertEqual(ar.identify(nodes, CALENDAR_GRAPH, ctx), "s6")


class AgodaParseTests(unittest.TestCase):
    def test_prompt_kinds(self):
        for prompt, kind in (
                ("Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026", "book_hotel"),
                ("List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026", "list_hotels"),
                ("List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price", "list_hotels_sorted"),
                ("List my hotel reservations", "list_reservations"),
                ("Show me my hotel reservations", "list_reservations"),
                ("Cancel the Maggie reservation", "cancel_reservation")):
            with self.subTest(prompt=prompt):
                status, kind_out, _, _, reason = ar.parse_mission(
                    AGODA_APP, prompt)
                self.assertEqual(status, "OK", "{}: {}".format(prompt, reason))
                self.assertEqual(kind_out, kind, prompt)

    def test_book_fields(self):
        _, _, variables, _, _ = ar.parse_mission(
            AGODA_APP, "Book me hotel The Maggie Home in Tel Aviv from 12/10/2026 to 12/12/2026")
        self.assertEqual(variables["name"], "The Maggie Home")
        self.assertEqual(variables["dst"], "Tel Aviv")
        self.assertEqual(variables["start"], "12/10/2026")
        self.assertEqual(variables["end"], "12/12/2026")

    def test_launch_clause_is_stripped(self):
        # "open agoda and ..." is a launch, not part of the mission: the rest
        # of the prompt must parse against the mission patterns.
        cases = (
            ("Open Agoda and book me hotel The Maggie Home in Tel Aviv "
             "from 12/10/2026 to 12/12/2026", "book_hotel"),
            ("open agoda and list available hotels in Tel Aviv "
             "from 12/10/2026 to 12/12/2026", "list_hotels"),
            ("Launch agoda to list available hotels in Haifa from 12/15/2026 "
             "to 12/18/2026 sort by price", "list_hotels_sorted"),
            ("Open agoda and show me my hotel reservations", "list_reservations"),
            ("Open the Agoda app and list my hotel reservations", "list_reservations"),
        )
        for prompt, kind in cases:
            with self.subTest(prompt=prompt):
                status, kind_out, _, _, reason = ar.parse_mission(AGODA_APP, prompt)
                self.assertEqual(status, "OK", "{}: {}".format(prompt, reason))
                self.assertEqual(kind_out, kind, prompt)

    def test_launch_clause_and_suffix_both_strip(self):
        status, kind, variables, _, reason = ar.parse_mission(
            AGODA_APP,
            "Open agoda and book me hotel The Maggie Home in Tel Aviv "
            "from 12/10/2026 to 12/12/2026 on Agoda")
        self.assertEqual(status, "OK", reason)
        self.assertEqual(kind, "book_hotel")
        self.assertEqual(variables["dst"], "Tel Aviv")

    def test_launch_clause_alone_is_not_a_mission(self):
        for prompt in ("open agoda", "Open agoda and play some music"):
            with self.subTest(prompt=prompt):
                status, _, _, _, _ = ar.parse_mission(AGODA_APP, prompt)
                self.assertEqual(status, "NEEDS_MODEL")

    def test_criteria_mapped_to_sort_label(self):
        _, _, variables, _, _ = ar.parse_mission(
            AGODA_APP, "List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by price")
        self.assertEqual(variables["criteria"], "Lowest price")
        _, _, variables, _, _ = ar.parse_mission(
            AGODA_APP, "List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by rating")
        self.assertEqual(variables["criteria"], "Top guest ratings")

    def test_unknown_criteria_needs_user(self):
        status, _, _, _, reason = ar.parse_mission(
            AGODA_APP, "List available hotels in Tel Aviv from 12/10/2026 to 12/12/2026 sort by size")
        self.assertEqual(status, "NEEDS_USER")
        self.assertIn("size", reason)

    def test_date_tokens(self):
        variables = {"start": "12/10/2026", "end": "12/12/2026"}
        problems = ar.mission_dates(AGODA_APP, variables, today=date(2026, 12, 3))
        self.assertEqual(problems, [])
        self.assertEqual(variables["startday"], "10")
        self.assertEqual(variables["startmonth"], "December")
        self.assertEqual(variables["startmonthyear"], "December 2026")
        self.assertEqual(variables["startshort"], "Thu, Dec 10")
        self.assertEqual(variables["endshort"], "Sat, Dec 12")
        self.assertEqual(variables["nights"], "2")
        self.assertEqual(variables["nightslabel"], "2 nights")

    def test_date_formats(self):
        for start, short in (("12/10/2026", "Thu, Dec 10"),
                             ("12-10-2026", "Thu, Dec 10"),
                             ("Dec 10, 2026", "Thu, Dec 10"),
                             ("10 Dec 2026", "Thu, Dec 10"),
                             ("2026-12-10", "Thu, Dec 10")):
            with self.subTest(start=start):
                variables = {"start": start, "end": "12/12/2026"}
                self.assertEqual(
                    ar.mission_dates(AGODA_APP, variables, today=date(2026, 12, 3)), [])
                self.assertEqual(variables["startshort"], short)

    def test_day_month_first_date(self):
        # 13/1/2027 is January 13 (the first number cannot be a month)
        variables = {"start": "1/5/2027", "end": "1/8/2027"}
        self.assertEqual(
            ar.mission_dates(AGODA_APP, variables, today=date(2026, 12, 3)), [])
        self.assertEqual(variables["startshort"], "Tue, Jan 5")
        self.assertEqual(variables["startmonthyear"], "January 2027")

    def test_range_must_be_positive(self):
        variables = {"start": "12/12/2026", "end": "12/10/2026"}
        problems = ar.mission_dates(AGODA_APP, variables, today=date(2026, 12, 3))
        self.assertTrue(problems)
        self.assertIn("after check-in", problems[0])

    def test_check_in_in_the_past_is_refused(self):
        variables = {"start": "12/1/2026", "end": "12/3/2026"}
        problems = ar.mission_dates(AGODA_APP, variables, today=date(2026, 12, 3))
        self.assertTrue(problems)
        self.assertIn("in the past", problems[0])

    def test_dates_absent_when_mission_has_none(self):
        self.assertEqual(
            ar.mission_dates(AGODA_APP, {"x": "Maggie"}, today=date(2026, 12, 3)), [])

    def test_sorted_finish_requires_the_sort_sheet(self):
        # a sorted-list mission may only finish once the sort sheet ran
        # (s6 in the calls): the results list alone is not enough, or the
        # driver would claim success without sorting
        graph = AGODA_GRAPH
        self.assertFalse(ar.finish_accepted(AGODA_APP, graph, "s5", {},
                                            ("s1", "s5"), "list_hotels_sorted"))
        self.assertTrue(ar.finish_accepted(AGODA_APP, graph, "s5", {},
                                           ("s1", "s5", "s6", "s5"),
                                           "list_hotels_sorted"))
        # the unsorted kind has no such requirement
        self.assertTrue(ar.finish_accepted(AGODA_APP, graph, "s5", {},
                                           ("s1", "s5"), "list_hotels"))


class AgodaStateTests(unittest.TestCase):
    """State identification against synthetic dumps: the overlays (s3/s4)
    keep the search form (s2) in the tree, so the overlay states must
    outrank it; the date picker's s4a/s4b split must hold for 1-night
    stays and for a stale previous range."""

    def _nodes(self, *fields):
        out = []
        for i, f in enumerate(fields):
            n = {"id": "", "text": "", "desc": "", "class": "android.view.View",
                 "bounds": "[0,0][10,10]", "clickable": False, "focused": False,
                 "parent": -1}
            n.update(f)
            out.append(n)
        return out

    def _dates(self, start="12/10/2026", end="12/12/2026"):
        variables = {"start": start, "end": end}
        ar.mission_dates(AGODA_APP, variables, today=date(2026, 12, 3))
        return variables

    def test_form_behind_destination_picker_is_the_picker(self):
        variables = self._dates()
        nodes = self._nodes(
            {"text": "Book your stay"}, {"text": "Occupancy"}, {"text": "Search"},
            {"text": "Select destination"})
        # s3 and s3t are dump-identical (equal priority): the plan
        # disambiguates them; the form (s2) must never win over the overlay
        self.assertIn(ar.identify(nodes, AGODA_GRAPH, variables), ("s3", "s3t"))

    def test_form_behind_date_picker_is_the_picker(self):
        variables = self._dates()
        nodes = self._nodes(
            {"text": "Book your stay"}, {"text": "Occupancy"}, {"text": "Search"},
            {"text": "Select dates"})
        self.assertEqual(ar.identify(nodes, AGODA_GRAPH, variables), "s4")

    def test_typed_destination_beats_the_open_picker(self):
        variables = self._dates()
        variables["dst"] = "Tel Aviv"
        nodes = self._nodes(
            {"text": "Book your stay"}, {"text": "Occupancy"}, {"text": "Search"},
            {"text": "Select destination"},
            {"text": "Tel Aviv", "class": "android.widget.EditText", "focused": True})
        self.assertEqual(ar.identify(nodes, AGODA_GRAPH, variables), "s3b")

    def test_start_tapped_is_s4a(self):
        variables = self._dates()
        nodes = self._nodes(
            {"text": "Select dates"}, {"text": "Confirm (1 night)"},
            {"text": variables["startshort"]})
        self.assertEqual(ar.identify(nodes, AGODA_GRAPH, variables), "s4a")

    def test_range_selected_is_s4b(self):
        variables = self._dates()
        nodes = self._nodes(
            {"text": "Select dates"}, {"text": "Confirm (2 nights)"},
            {"text": variables["startshort"]}, {"text": variables["endshort"]})
        self.assertEqual(ar.identify(nodes, AGODA_GRAPH, variables), "s4b")

    def test_one_night_range_is_s4b_not_s4a(self):
        variables = self._dates(end="12/11/2026")
        nodes = self._nodes(
            {"text": "Select dates"}, {"text": "Confirm (1 night)"},
            {"text": variables["startshort"]}, {"text": variables["endshort"]})
        self.assertEqual(ar.identify(nodes, AGODA_GRAPH, variables), "s4b")

    def test_stale_range_at_open_is_s4_not_s4a(self):
        # the picker opens on the PREVIOUS range (Dec 5 - Dec 17): even when
        # that range is one night with the right start, the missing end label
        # keeps it out of s4a/s4b
        variables = self._dates(start="12/10/2026", end="12/11/2026")
        nodes = self._nodes(
            {"text": "Select dates"}, {"text": "Confirm (2 nights)"},
            {"text": "Sat, Dec 5"}, {"text": "Thu, Dec 17"})
        self.assertEqual(ar.identify(nodes, AGODA_GRAPH, variables), "s4")

    def test_results_with_sort_chip_is_s5(self):
        nodes = self._nodes(
            {"id": "com.agoda.mobile.consumer:id/HotelListItem_container"},
            {"text": "Sort"})
        self.assertEqual(ar.identify(nodes, AGODA_GRAPH, {}), "s5")

    def test_results_list_is_s5_with_or_without_the_header(self):
        # the results list is one state: the header (destination line and
        # the Sort chip) is not always exposed by the webview, and the
        # sorted list's chip label must not matter for identification
        for texts in (["Sort"], ["Lowest price"], []):
            nodes = self._nodes(
                {"id": "com.agoda.mobile.consumer:id/HotelListItem_container"},
                *[{"text": t} for t in texts])
            self.assertEqual(ar.identify(nodes, AGODA_GRAPH,
                                         {"criteria": "Lowest price"}), "s5",
                             texts)

    def test_day_cell_resolves_within_its_month(self):
        # the "10" cells of December 2026 and January 2027 both exist; the
        # ancestor month grid text picks the right one
        nodes = self._nodes(
            {"text": "10", "class": "android.widget.Button",
             "bounds": "[600,500][770,650]"},
            {"text": "10", "class": "android.widget.Button",
             "bounds": "[0,1300][150,1480]"},
            {"text": "December 2026", "class": "android.widget.GridView",
             "bounds": "[0,400][1080,990]"},
            {"text": "January 2027", "class": "android.widget.GridView",
             "bounds": "[0,1100][1080,1800]"})
        # wire parents: Dec cell 0 -> Dec grid 2; Jan cell 1 -> Jan grid 3
        nodes[0]["parent"] = 2
        nodes[1]["parent"] = 3
        find = {"by": "text", "value": "${startday}",
                "class": "android.widget.Button",
                "ancestor_text": "${startmonthyear}"}
        variables = {"startday": "10", "startmonthyear": "December 2026"}
        el, err = ar.resolve(find, nodes, variables)
        self.assertIsNone(err)
        self.assertEqual(el["bounds"], "[600,500][770,650]")

    def test_collapsed_off_screen_cells_are_never_targeted(self):
        # an off-screen month's cells collapse to a zero-area sliver
        nodes = self._nodes(
            {"text": "10", "class": "android.widget.Button",
             "bounds": "[600,2339][770,2339]"},
            {"text": "March 2027", "class": "android.widget.GridView",
             "bounds": "[0,2339][1080,2339]"})
        nodes[0]["parent"] = 1
        find = {"by": "text", "value": "10",
                "class": "android.widget.Button",
                "ancestor_text": "March 2027"}
        el, err = ar.resolve(find, nodes, {})
        self.assertIsNone(el)
        self.assertIn("0 nodes", err)

    def test_point_selector_is_a_fixed_tap(self):
        el, err = ar.resolve({"by": "point", "value": [540, 250]},
                             self._nodes(), {})
        self.assertIsNone(err)
        self.assertEqual(ar.center(el["bounds"]), (540, 250))

    def test_suggestion_row_picks_the_first_city_row(self):
        # the typed EditText and the underlying form's destination label both
        # contain the destination text; the class filter keeps only the
        # suggestion rows and child_index 0 picks the first one
        nodes = self._nodes(
            {"text": "Tel Aviv", "class": "android.widget.EditText",
             "focused": True},
            {"text": "Tel Aviv", "class": "android.widget.TextView"},
            {"text": "Tel Aviv City in Israel"},
            {"text": "Tel Aviv City Center Area in Tel Aviv"})
        find = {"by": "text", "value": "${dst}", "match": "icontains",
                "class": "android.view.View", "child_index": 0}
        el, err = ar.resolve(find, nodes, {"dst": "Tel Aviv"})
        self.assertIsNone(err)
        self.assertEqual(el["text"], "Tel Aviv City in Israel")


class CollectValueTests(unittest.TestCase):
    """The scalar values a finished screen carries (maps' collect_value):
    slot name -> the matched node's text (or desc for a desc selector).
    Missing slots are absent, never guessed."""

    def _nodes(self, *fields):
        out = []
        for i, f in enumerate(fields):
            n = {"id": "", "text": "", "desc": "", "class": "android.view.View",
                 "bounds": "[0,0][10,10]", "clickable": False, "focused": False,
                 "parent": -1}
            n.update(f)
            out.append(n)
        return out

    def test_eta_summary_and_departure_are_collected(self):
        spec = MAPS_APP["collect_value"]
        nodes = self._nodes(
            {"id": "com.google.android.apps.maps:id/trip_card_primary_detail",
             "text": "1 hr 11 min", "bounds": "[0,0][100,50]"},
            {"id": "com.google.android.apps.maps:id/trip_card_trip_summary",
             "text": "3:43 PM \u2013 5:51 PM", "bounds": "[0,60][200,110]"})
        values = ar.collect_values(spec, nodes, {})
        self.assertEqual(values["eta"], "1 hr 11 min")
        self.assertEqual(values["departure"], "3:43 PM \u2013 5:51 PM")

    def test_a_missing_slot_is_absent(self):
        spec = MAPS_APP["collect_value"]
        nodes = self._nodes({"text": "Directions"})
        self.assertEqual(ar.collect_values(spec, nodes, {}), {})

    def test_blank_text_is_not_a_value(self):
        spec = MAPS_APP["collect_value"]
        nodes = self._nodes(
            {"id": "com.google.android.apps.maps:id/trip_card_primary_detail",
             "text": "  ", "bounds": "[0,0][100,50]"})
        self.assertEqual(ar.collect_values(spec, nodes, {}), {})

    def test_a_slot_falls_back_to_its_next_selector(self):
        # the old-UI trip list carries the ETA as the first trip row's
        # "Duration ..." description, not as the new trip card id
        spec = MAPS_APP["collect_value"]
        nodes = self._nodes(
            {"id": "com.google.android.apps.maps:id/consistent_trip_card_eta_summary",
             "text": "2:31 PM \u2013 4:28 PM", "bounds": "[0,60][200,110]"},
            {"desc": "Duration 1 hr 57 min", "bounds": "[0,0][100,50]"})
        values = ar.collect_values(spec, nodes, {})
        self.assertEqual(values["eta"], "Duration 1 hr 57 min")
        self.assertEqual(values["departure"], "2:31 PM \u2013 4:28 PM")


class ScenarioTests(unittest.TestCase):
    """The scenario driver's offline logic: trigger matching, template
    filling, result handoff and the missing-value stop (no adb)."""

    PROMPT = ("Find public transport route from 'Haifa Duchifat 8' to "
              "'Tel-Aviv Arlozorov 22'. Send the ETA to recipient@example.com")

    @classmethod
    def setUpClass(cls):
        cls.scenario = scenario.load_scenario("maps-transit-to-gmail-eta")

    def test_trigger_matches_the_test_prompt_and_strips_quotes(self):
        vars = scenario.match_vars(self.scenario, self.PROMPT)
        self.assertIsNotNone(vars)
        self.assertEqual(vars["src"], "Haifa Duchifat 8")
        self.assertEqual(vars["dst"], "Tel-Aviv Arlozorov 22")
        self.assertEqual(vars["to"], "recipient@example.com")

    def test_trigger_matches_a_natural_arrival_time_email_prompt(self):
        vars = scenario.match_vars(
            self.scenario,
            'Find public transport route from "Haifa Duchifat 8" to '
            '"Tel-Aviv Arlozorov 22". Send the an email message to '
            "recipient@example.com and indicate my arrivel time.")
        self.assertIsNotNone(vars)
        self.assertEqual(vars["src"], "Haifa Duchifat 8")
        self.assertEqual(vars["dst"], "Tel-Aviv Arlozorov 22")
        self.assertEqual(vars["to"], "recipient@example.com")

    def test_trigger_rejects_a_route_without_the_send(self):
        self.assertIsNone(scenario.match_vars(
            self.scenario,
            "Find a public transport route from A to B"))

    def test_trigger_matches_the_plan_documents_quoted_line(self):
        vars = scenario.match_vars(
            self.scenario,
            '7. As a test case try "Find public transport route from '
            '"Haifa Duchifat 8" to "Tel-Aviv Arlozorov 22". '
            'Send the ETA to recipient@example.com"')
        self.assertIsNotNone(vars)
        self.assertEqual(vars["src"], "Haifa Duchifat 8")
        self.assertEqual(vars["dst"], "Tel-Aviv Arlozorov 22")
        self.assertEqual(vars["to"], "recipient@example.com")

    def test_step_missions_fill_from_the_trigger(self):
        vars = scenario.match_vars(self.scenario, self.PROMPT)
        step = self.scenario["steps"][0]
        mission = scenario.fill_step(step, vars, {}, "maps")
        self.assertEqual(mission,
                         "navigate from Haifa Duchifat 8 to "
                         "Tel-Aviv Arlozorov 22 by public transport")

    def test_result_values_flow_into_the_next_step(self):
        vars = scenario.match_vars(self.scenario, self.PROMPT)
        step = self.scenario["steps"][1]
        collected = {"maps": {"eta": "1 hr 11 min",
                              "departure": "7:14 AM \u2013 8:20 AM"}}
        mission = scenario.fill_step(step, vars, collected, "gmail")
        self.assertEqual(
            mission,
            "send an email to recipient@example.com with subject "
            "\"Public transport ETA\" saying \"1 hr 11 min. "
            "Departure and arrival: 7:14 AM - 8:20 AM.\"")

    def test_a_missing_result_stays_visible_for_the_stop(self):
        vars = scenario.match_vars(self.scenario, self.PROMPT)
        step = self.scenario["steps"][1]
        mission = scenario.fill_step(step, vars, {}, "gmail")
        self.assertIn("<result:maps.eta>", mission)
        self.assertIn("<result:maps.departure>", mission)

    def test_the_filled_missions_parse_against_the_anchor_apps(self):
        vars = scenario.match_vars(self.scenario, self.PROMPT)
        first = scenario.fill_step(self.scenario["steps"][0], vars, {}, "maps")
        status, _, _, _, reason = ar.parse_mission(MAPS_APP, first)
        self.assertEqual(status, "OK", reason)
        second = scenario.fill_step(
            self.scenario["steps"][1], vars,
            {"maps": {"eta": "1 hr 11 min", "departure": "7:14 AM"}}, "gmail")
        with open(os.path.join(HERE, "apps", "gmail", "app.json"),
                  encoding="utf-8") as handle:
            gmail_app = json.load(handle)
        status, _, _, _, reason = ar.parse_mission(gmail_app, second)
        self.assertEqual(status, "OK", reason)


if __name__ == "__main__":
    unittest.main()
