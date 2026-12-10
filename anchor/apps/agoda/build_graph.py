#!/usr/bin/env python3
"""Convert the captured capture.xml into the operational graph.json for Agoda.

- Drops the giant uiautomator DOMs; keeps a compact per-state signature
  (distinct resource-ids) for runtime state matching as a fallback.
- Transitions carry a machine-usable selector ("find") or a template text;
  taps land on the node the selector matched (no hard-coded coordinates).
  The destination search field is an exception: it renders inside the app's
  WebView and is invisible to uiautomator until it has focus, so the driver
  taps its fixed overlay position first (find "by": "point") - the picker is
  a full-screen sheet, the position is layout-stable.
- State identification landmarks are hand-authored from the capture; the
  mission-dependent strings are ${...} templates the replay driver fills:
    ${dst}              the destination (typed text, suggestion rows)
    ${name}             the hotel name (result card / details header)
    ${startday}/${endday}          the day-of-month cells in the date picker
    ${startmonthyear}/${endmonthyear}  "December 2026" (the month GridView)
    ${startshort}/${endshort}       "Thu, Dec 10" (the picker/form date chips)
    ${criteria}         the chosen sort row ("Lowest price", ...) - the
                        mission's criteria, mapped by app.json choices
  These are derived by the driver from the mission's start/end fields
  (app.json "dates": true).

Loop avoidance: every state is visited once; an action whose result is an
already-recorded state is a graph edge to that state (the picker's day taps
are the only within-screen edits and are modeled as s4 -> s4a -> s4b).

Usage: python apps/agoda/build_graph.py
Input:  capture.xml    (same directory)
Output: graph.json    (2-space indent)
"""
import json
import os
import re
import sys
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "capture.xml")
DST = os.path.join(HERE, "graph.json")

SYNTHETIC = {"finish"}

# Universal shell ids present on every Agoda screen (and on loading
# screens): they must not count towards a state's signature, or a screen
# that is still loading matches whichever state captured the least content.
SIGNATURE_DROP = {
    "android:id/content",
    "com.agoda.mobile.consumer:id/action_bar_root",
    "com.agoda.mobile.consumer:id/child_fragment_container",
    "com.agoda.mobile.consumer:id/fragment_container",
    "com.agoda.mobile.consumer:id/fragment_container_view",
    "com.agoda.mobile.consumer:id/root_layout",
    "com.agoda.mobile.consumer:id/navigation-root",
    "com.agoda.mobile.consumer:id/agoda-spa",
    "com.agoda.mobile.consumer:id/baymax-stamp",
    "com.agoda.mobile.consumer:id/cuscoNotification",
    "com.agoda.mobile.consumer:id/cuscoOverlay",
    "com.agoda.mobile.consumer:id/cuscoContent",
    "com.agoda.mobile.consumer:id/cuscoMainArea",
    "com.agoda.mobile.consumer:id/webview",
}

# State-identification landmarks, hand-authored from the capture. Conditions
# must ALL hold; the priority-ordered scan picks the highest-priority match.
# The destination picker (s3/s3t) and the date picker (s4) are full-screen
# overlays: the search form (s2) behind them stays in the dump, so the
# overlay states need a higher priority than s2 to win. s3t is dump-identical
# to s3 (the webview field is invisible): the plan disambiguates them.
# s4a (start tapped) must be distinguishable from s4b (range selected) even
# for a 1-night stay, so s4a requires the end label to be ABSENT and s4b
# outranks it once the end label shows (a 1-night range then correctly
# identifies as s4b).
IDENTIFY = {
    "s1": {"priority": 50, "conditions": [
        {"kind": "text", "value": "Hotels"},
        {"kind": "text", "value": "My Trips"},
        {"kind": "text", "value": "Deals"},
        {"kind": "text", "value": "More"},
    ]},
    "s2": {"priority": 70, "conditions": [
        {"kind": "text", "value": "Book your stay"},
        {"kind": "text", "value": "Occupancy"},
        {"kind": "text", "value": "Search"},
    ]},
    "s3": {"priority": 72, "conditions": [
        {"kind": "text", "value": "Select destination"},
    ]},
    "s3t": {"priority": 72, "conditions": [
        {"kind": "text", "value": "Select destination"},
    ]},
    "s3b": {"priority": 75, "conditions": [
        {"kind": "text", "value": "Select destination"},
        {"kind": "focused_text", "value": "${dst}"},
    ]},
    "s4": {"priority": 72, "conditions": [
        {"kind": "text", "value": "Select dates"},
    ]},
    "s4a": {"priority": 88, "conditions": [
        {"kind": "text", "value": "Select dates"},
        {"kind": "text", "value": "Confirm (1 night)"},
        {"kind": "text", "value": "${startshort}"},
        {"kind": "none_text", "value": "${endshort}"},
    ]},
    "s4b": {"priority": 90, "conditions": [
        {"kind": "text", "value": "Select dates"},
        {"kind": "text", "value": "${startshort}"},
        {"kind": "text", "value": "${endshort}"},
    ]},
    "s5": {"priority": 70, "conditions": [
        {"kind": "has_id", "value": "HotelListItem_container"},
    ]},
    "s6": {"priority": 80, "conditions": [
        {"kind": "text", "value": "Sort by:"},
    ]},
    "s8": {"priority": 80, "conditions": [
        {"kind": "has_id", "value": "property-bottom-bar"},
        {"kind": "text", "value": "Choose my room"},
    ]},
    "s9": {"priority": 78, "conditions": [
        {"kind": "has_id", "value": "roomGridContent"},
        {"kind": "has_id", "value": "room-filter-title"},
    ]},
    "s10": {"priority": 75, "conditions": [
        {"kind": "text", "value": "Guest details"},
        {"kind": "text", "value": "NEXT: FINAL STEP"},
    ]},
    "s11": {"priority": 75, "conditions": [
        {"kind": "text", "value": "Payment details"},
        {"kind": "text_prefix", "value": "BOOK NOW"},
    ]},
    "s12": {"priority": 70, "conditions": [
        {"kind": "has_id", "value": "trip-page-header-title"},
        {"kind": "text", "value": "All bookings"},
    ]},
    "s13": {"priority": 75, "conditions": [
        {"kind": "text", "value": "Select rooms and guests"},
    ]},
    "s14": {"priority": 75, "conditions": [
        {"kind": "text", "value": "Star rating"},
        {"kind": "text", "value": "Show list"},
    ]},
}

# The find selectors for every transition (keyed (state, op, to)). All taps
# land on the matched node itself: text labels inside the Compose form are
# not clickable, but a tap on them reaches the row's handler.
FINDS = {
    ("s1", "click", "s2"): {"by": "text", "value": "Hotels"},
    ("s1", "click", "s12"): {"by": "text", "value": "My Trips"},
    ("s2", "click", "s3"): {"by": "text", "value": "Text search"},
    ("s2", "click", "s4"): {"by": "text", "value": "Check-in"},
    ("s2", "click", "s5"): {"by": "text", "value": "Search"},
    ("s2", "click", "s13"): {"by": "text", "value": "Occupancy"},
    ("s3", "click", "s2"): {"by": "text", "value": "Close"},
    # The webview search field is invisible until it has focus: tap its
    # fixed overlay position, then type.
    ("s3", "click", "s3t"): {"by": "point", "value": [540, 250]},
    ("s3b", "click", "s2"): {"by": "text", "value": "${dst}",
                             "match": "icontains",
                             "class": "android.view.View", "child_index": 0},
    ("s4", "click", "s4a"): {"by": "text", "value": "${startday}",
                             "class": "android.widget.Button",
                             "ancestor_text": "${startmonthyear}"},
    ("s4a", "click", "s4b"): {"by": "text", "value": "${endday}",
                              "class": "android.widget.Button",
                              "ancestor_text": "${endmonthyear}"},
    ("s4b", "click", "s2"): {"by": "text", "value": "Confirm",
                             "match": "prefix"},
    ("s5", "click", "s6"): {"by": "text", "value": "Sort"},
    ("s5", "click", "s8"): {"by": "text", "value": "${name}",
                            "match": "icontains"},
    ("s5", "click", "s14"): {"by": "text", "value": "Filters"},
    ("s6", "click", "s5"): {"by": "text", "value": "${criteria}",
                            "min_y": 1400},
    ("s8", "click", "s9"): {"by": "text", "value": "Choose my room"},
    ("s9", "click", "s10"): {"by": "text", "value": "Book", "match": "prefix"},
    ("s10", "click", "s11"): {"by": "text", "value": "NEXT: FINAL STEP"},
    ("s13", "click", "s2"): {"by": "text", "value": "Confirm"},
    ("s14", "click", "s5"): {"by": "text", "value": "Show list"},
}

# Extra selectors for one target: the driver tries them in order and takes
# the first whose control is on screen (e.g. the Sort chip is exposed by the
# results header in some sessions and invisible to uiautomator in others,
# where its fixed position still opens the sheet).
ALT_FINDS = {
    ("s5", "click", "s6"): [
        {"by": "text", "value": "Sort"},
        {"by": "point", "value": [636, 455]},
    ],
}

TEXTS = {
    ("s3t", "set_text", "s3b"): "${dst}",
}

# Extra settling time for slow webview navigations (ms); the driver polls
# for the expected state within this budget instead of a fixed sleep, and
# breaks as soon as the state shows. The budgets are generous because the
# app shows long Loading phases under load; a fresh device settles faster.
WAITS = {
    ("s1", "click", "s2"): 90000,    # the app shows a Loading phase before the form
    ("s1", "click", "s12"): 90000,   # My Trips renders its webview very lazily
    ("s2", "click", "s5"): 90000,    # the results list loads over the web
    ("s3b", "click", "s2"): 8000,    # the suggestion tap closes the picker
    ("s4b", "click", "s2"): 8000,    # Confirm (N nights) closes the picker
    ("s5", "click", "s6"): 5000,
    ("s5", "click", "s8"): 90000,    # hotel details load over the web
    ("s6", "click", "s5"): 8000,     # the list re-sorts
    ("s8", "click", "s9"): 90000,    # room selection is a fresh web page
    ("s9", "click", "s10"): 90000,   # guest details is a fresh web page
    ("s10", "click", "s11"): 90000,  # payment page is a fresh web page
}

# set_text transitions still carry the selector the driver checks before
# typing: for the destination field that is the fixed overlay point.
SET_TEXT_FIND = {
    ("s3t", "set_text", "s3b"): {"by": "point", "value": [540, 250]},
}


def main() -> int:
    tree = ET.parse(SRC)
    root = tree.getroot()
    meta = dict(root.find("meta").attrib)
    meta["generated_from"] = "capture.xml"
    meta["capture_task"] = meta.get("task", "")
    meta["task"] = ("Agoda hotel flow: search by destination and dates, "
                    "the results list and its sort options, hotel details, "
                    "room selection, guest details up to the payment page, "
                    "and the My Trips (bookings) tab")
    meta["note"] = (meta.get("note", "")
                    + " Mission-dependent values in identify conditions and "
                      "selectors use ${...} templates the replay driver fills "
                      "from the mission (app.json \"dates\"): ${dst}, "
                      "${name}, ${startday}/${endday}, "
                      "${startmonthyear}/${endmonthyear}, "
                      "${startshort}/${endshort}, ${criteria}. The "
                      "destination search field is invisible to uiautomator "
                      "until focused; the driver taps its fixed overlay "
                      "position (find by point) before typing.")
    meta["templating"] = ("${dst} typed destination and suggestion rows; "
                          "${name} the hotel name on the result card and "
                          "details header; ${startday}/${endday} day cells "
                          "within their ${startmonthyear}/${endmonthyear} "
                          "month grids; ${startshort}/${endshort} the "
                          "\"Thu, Dec 10\"-style date chips; ${criteria} "
                          "the chosen sort row label")
    meta["synthetic_states"] = sorted(SYNTHETIC)

    states_out = []
    reviews = []
    for state in root.findall("state"):
        sid = state.attrib["id"]
        dom = state.find("dom")
        parent_nodes = list(dom.iter("node")) if dom is not None else []
        signature = sorted({n.attrib.get("resource-id")
                            for n in parent_nodes
                            if n.attrib.get("resource-id")} - SIGNATURE_DROP)
        record = {
            "id": sid,
            "label": state.attrib.get("label", ""),
            "final": state.find("final") is not None,
            "identify": IDENTIFY.get(sid, {"priority": 0, "conditions": []}),
            "signature": {"resource_ids": signature},
            "transitions": [],
            "explored": [e.text or "" for e in state.findall("explored")],
        }
        for tr in state.findall("transition"):
            to = tr.attrib["to"]
            op = tr.attrib["op"]
            action = (tr.findtext("action") or "").strip()
            target = re_strip(tr.findtext("target") or "")
            key = (sid, op, to)
            wait = WAITS.get(key)
            items = []
            if op == "click" and key in ALT_FINDS:
                # several selectors lead to the same state: the driver tries
                # them in order and takes the first control on screen
                for find in ALT_FINDS[key]:
                    items.append({"to": to, "op": op, "action": action,
                                  "target": target, "find": find})
            else:
                item = {"to": to, "op": op, "action": action, "target": target}
                if op == "click":
                    item["find"] = FINDS.get(key)
                    if item["find"] is None:
                        item.update({"needs_review": True,
                                     "review_reason": "no hand-authored selector"})
                        reviews.append((sid, op, to))
                elif op == "set_text":
                    item["text"] = TEXTS.get(key, "")
                    item["find"] = SET_TEXT_FIND.get(key)
                    if item["find"] is None:
                        item.update({"needs_review": True,
                                     "review_reason": "no hand-authored selector"})
                        reviews.append((sid, op, to))
                else:
                    item["needs_review"] = True
                    item["review_reason"] = "op not used by this app"
                    reviews.append((sid, op, to))
                items.append(item)
            for item in items:
                if wait:
                    item["wait_ms"] = wait
                record["transitions"].append(item)
        states_out.append(record)

    meta["states"] = str(len(states_out))
    meta["transitions"] = str(sum(len(s["transitions"]) for s in states_out))

    ids = {s["id"] for s in states_out}
    problems = []
    for tr in [t for s in states_out for t in s["transitions"]]:
        if tr["to"] not in ids:
            problems.append("transition target {!r} does not exist".format(tr["to"]))
    for s in states_out:
        if s["final"] and s["transitions"]:
            problems.append("final state {} has transitions".format(s["id"]))
    if problems:
        print("PROBLEMS:")
        for p in problems:
            print("  - " + p)
        return 1

    out = {"meta": meta, "states": states_out}
    with open(DST, "w", encoding="utf-8") as handle:
        json.dump(out, handle, indent=2, ensure_ascii=False)
        handle.write("\n")
    print("wrote {}: {} states, {} transitions".format(
        DST, len(states_out),
        sum(len(s["transitions"]) for s in states_out)))
    print("needs_review: {} transitions".format(len(reviews)))
    for sid, op, to in reviews:
        print("  {} {}->{}".format(sid, op, to))
    return 0


def re_strip(text):
    return re.sub(r"\s*\(bounds=\[[0-9,\]\[]+\]\)", "", text or "").strip()


if __name__ == "__main__":
    sys.exit(main())
