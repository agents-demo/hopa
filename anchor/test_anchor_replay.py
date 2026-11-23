"""Offline tests for anchor_replay.py: no phone, no adb.

    python -m unittest test_anchor_replay -v

Covers prompt parsing (apps/<app>/prompts.json), exact recipient matching,
result selection, the approval checkpoint and the proof of sending.
"""
import glob
import json
import os
import unittest

import anchor_replay as ar

HERE = os.path.dirname(os.path.abspath(__file__))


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
                    status, kind, variables, reason = ar.parse_mission(app, case["prompt"])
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
