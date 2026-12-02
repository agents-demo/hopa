#!/usr/bin/env python3
"""Convert the captured capture.xml into the operational graph.json for Calendar.

- Drops the giant uiautomator DOMs; keeps a compact per-state signature
  (distinct resource-ids) for runtime state matching as a fallback.
- Drops <point> and <raw_adb>: transitions carry a machine-usable selector
  ("find") or a drag ("move": {"from", "to", "duration_ms"}). The calendar
  needs explicit drag endpoints (the driver starts at the screen center
  otherwise, and month/week/day drags would end off-screen) and a slow drag
  for month paging (a fast swipe does nothing in this build).
- State identification landmarks are hand-authored from the capture; the
  date-dependent strings are ${...} templates the replay driver computes
  from the device date (app.json "date_vars": true). The capture date is
  2026-11-29 (Sunday); the templates are suffix-agnostic, because the same
  week view shows headers whose suffix flips between "Open Day View" and
  "Open Schedule View" across sessions.

Usage: python apps/calandar/build_graph.py
Input:  capture.xml    (same directory)
Output: graph.json    (2-space indent)
"""
import json
import os
import sys
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "capture.xml")
DST = os.path.join(HERE, "graph.json")

SYNTHETIC = {"finish"}

# Precise state-identification landmarks, hand-authored from the capture.
# Conditions must ALL hold; higher priority wins when several match. All
# date-dependent values are ${...} templates from the driver's date context
# (device date 2026-11-29 at capture time):
#   ${first_cell_day}          "Sunday 01 November"        (Nov grid cell)
#   ${next_first_cell_day}     "Tuesday 01 December"       (Dec grid cell)
#   ${today_prefix}            "Sunday 29 November 2026,"  (day-view header)
#   ${tomorrow_prefix}         "Monday 30 November 2026,"
#   ${day_after_prefix}        "Tuesday 01 December 2026,"
#   ${week_start_prefix}       "Sunday 29 November 2026,"  (== today_prefix)
#   ${week_end_prefix}         "Saturday 05 December 2026,"
#   ${next_week_start_prefix}  "Sunday 06 December 2026,"
#   ${next_week_end_prefix}    "Saturday 12 December 2026,"
#   ${next_month_header}       "December 2026"             (schedule section)
IDENTIFY = {
    "s1": {"priority": 60, "conditions": [
        {"kind": "has_id", "value": "date_picker_button"},
        {"kind": "desc_prefix", "value": "${first_cell_day}"},
    ]},
    "s2": {"priority": 95, "conditions": [
        {"kind": "has_id", "value": "logo_lockup_container"},
    ]},
    "s3": {"priority": 60, "conditions": [
        {"kind": "has_id", "value": "date_picker_button"},
        {"kind": "desc_prefix", "value": "${next_first_cell_day}"},
        {"kind": "none_desc_prefix", "value": "${first_cell_day}"},
    ]},
    "s4": {"priority": 85, "conditions": [
        {"kind": "desc_prefix", "value": "${today_prefix}"},
        {"kind": "none_desc_prefix", "value": "${tomorrow_prefix}"},
        {"kind": "none_desc", "value": "${next_month_header}"},
    ]},
    "s5": {"priority": 85, "conditions": [
        {"kind": "desc_prefix", "value": "${tomorrow_prefix}"},
        {"kind": "none_desc_prefix", "value": "${today_prefix}"},
        {"kind": "none_desc_prefix", "value": "${day_after_prefix}"},
        {"kind": "none_desc", "value": "${next_month_header}"},
    ]},
    "s6": {"priority": 80, "conditions": [
        {"kind": "desc", "value": "${next_month_header}"},
        {"kind": "none_desc_prefix", "value": "${first_cell_day}"},
    ]},
    "s7": {"priority": 75, "conditions": [
        {"kind": "desc_prefix", "value": "${week_start_prefix}"},
        {"kind": "desc_prefix", "value": "${week_end_prefix}"},
        {"kind": "none_desc", "value": "${next_month_header}"},
    ]},
    "s8": {"priority": 75, "conditions": [
        {"kind": "desc_prefix", "value": "${next_week_start_prefix}"},
        {"kind": "desc_prefix", "value": "${next_week_end_prefix}"},
        {"kind": "none_desc", "value": "${next_month_header}"},
    ]},
    "s9": {"priority": 70, "conditions": [
        {"kind": "focused_id", "value": "search_text"},
        {"kind": "none_id", "value": "no_result_label"},
    ]},
    "s10": {"priority": 70, "conditions": [
        {"kind": "has_id", "value": "no_result_label"},
    ]},
    "s11": {"priority": 85, "conditions": [
        {"kind": "desc_prefix", "value": "Friday 25 December 2026,"},
        {"kind": "none_desc_prefix", "value": "${today_prefix}"},
        {"kind": "none_desc_prefix", "value": "Saturday 26 December 2026,"},
    ]},
    "s12": {"priority": 90, "conditions": [
        {"kind": "has_id", "value": "cancel"},
        {"kind": "has_id", "value": "title"},
    ]},
    "s13": {"priority": 70, "conditions": [
        {"kind": "text", "value": "Settings"},
        {"kind": "text", "value": "General"},
    ]},
    "s14": {"priority": 70, "conditions": [
        {"kind": "desc_prefix", "value": "${today_prefix}"},
        {"kind": "desc_prefix", "value": "${tomorrow_prefix}"},
        {"kind": "desc_prefix", "value": "${day_after_prefix}"},
        {"kind": "none_desc_prefix", "value": "${week_end_prefix}"},
        {"kind": "none_desc", "value": "${next_month_header}"},
    ]},
}

# The find selectors for every transition (keyed (state, op, to)), plus the
# drag move parameters. All hand-resolved from the live dumps.
FINDS = {
    ("s1", "click", "s2"): {"by": "desc",
                            "value": "Show Calendar List and Settings drawer"},
    ("s1", "click", "s9"): {"by": "desc", "value": "Search"},
    ("s2", "click", "s1"): {"by": "desc", "value": "Month view"},
    ("s2", "click", "s4"): {"by": "desc", "value": "Day view"},
    ("s2", "click", "s6"): {"by": "desc", "value": "Schedule view"},
    ("s2", "click", "s7"): {"by": "desc", "value": "Week view"},
    ("s2", "click", "s13"): {"by": "desc", "value": "Settings"},
    ("s2", "click", "s14"): {"by": "desc", "value": "3-days view"},
    ("s3", "click", "s1"): {"by": "desc", "value": "Jump to Today"},
    ("s3", "click", "s11"): {"by": "desc", "value": "Friday 25 December",
                             "match": "prefix"},
    ("s4", "click", "s2"): {"by": "desc",
                            "value": "Show Calendar List and Settings drawer"},
    ("s5", "click", "s2"): {"by": "desc",
                            "value": "Show Calendar List and Settings drawer"},
    ("s6", "click", "s2"): {"by": "desc",
                            "value": "Show Calendar List and Settings drawer"},
    ("s6", "click", "s12"): {"by": "desc", "value": "Hanukkah (Day 1)",
                             "match": "prefix"},
    ("s7", "click", "s2"): {"by": "desc",
                            "value": "Show Calendar List and Settings drawer"},
    ("s8", "click", "s2"): {"by": "desc",
                            "value": "Show Calendar List and Settings drawer"},
    ("s11", "click", "s2"): {"by": "desc",
                             "value": "Show Calendar List and Settings drawer"},
    ("s11", "click", "s12"): {"by": "desc",
                              "value": "Catholic/Protestant Christmas Day",
                              "match": "prefix"},
    ("s14", "click", "s2"): {"by": "desc",
                             "value": "Show Calendar List and Settings drawer"},
}

# Drags: the calendar needs explicit endpoints (a center-anchored delta would
# end off-screen) and, for month paging, a slow drag.
DRAGS = {
    ("s1", "drag", "s3"): {"from": [1000, 1000], "to": [100, 1000],
                           "duration_ms": 1000},
    ("s4", "drag", "s5"): {"from": [900, 1200], "to": [150, 1200],
                           "duration_ms": 400},
    ("s5", "drag", "s4"): {"from": [150, 1200], "to": [900, 1200],
                           "duration_ms": 400},
    ("s7", "drag", "s8"): {"from": [900, 1200], "to": [150, 1200],
                           "duration_ms": 400},
    ("s8", "drag", "s7"): {"from": [150, 1200], "to": [900, 1200],
                           "duration_ms": 400},
}

TEXTS = {
    ("s9", "set_text", "s10"): "meeting",
}

KEYS = {
    ("s9", "press", "s1"): "BACK",
    ("s10", "press", "s1"): "BACK",
    ("s12", "press", "s6"): "BACK",
    ("s13", "press", "s1"): "BACK",
}


def main() -> int:
    tree = ET.parse(SRC)
    root = tree.getroot()
    meta = dict(root.find("meta").attrib)
    meta["generated_from"] = "capture.xml"
    meta["capture_task"] = meta.get("task", "")
    meta["task"] = ("Calendar navigation: show the month grid (a month shows "
                    "every week at once, so 'the Nth week of next month' "
                    "resolves to the next-month grid), the day view for "
                    "today/tomorrow, the week view for this week / next week "
                    "/ this weekend, the schedule for the next appointment "
                    "or meeting")
    meta["note"] = (meta.get("note", "")
                    + " Date-dependent identify conditions use ${...} "
                      "templates computed by the replay driver from the "
                      "device date (app.json date_vars); capture date "
                      "2026-11-29 (Sunday).")
    meta["templating"] = ("${first_cell_day}/${next_first_cell_day} month "
                          "grid cells; ${today_prefix}/${tomorrow_prefix}/"
                          "${day_after_prefix} day-view headers; "
                          "${week_start_prefix}/${week_end_prefix} and "
                          "${next_week_start_prefix}/${next_week_end_prefix} "
                          "week-view headers; ${next_month_header} the "
                          "schedule's month section header")
    meta["synthetic_states"] = sorted(SYNTHETIC)

    states_out = []
    reviews = []
    for state in root.findall("state"):
        sid = state.attrib["id"]
        dom = state.find("dom")
        parent_nodes = list(dom.iter("node")) if dom is not None else []
        signature = sorted({n.attrib.get("resource-id")
                            for n in parent_nodes
                            if n.attrib.get("resource-id")})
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
            item = {"to": to, "op": op, "action": action, "target": target}
            if op == "click":
                item["find"] = FINDS.get(key)
                if item["find"] is None:
                    item.update({"needs_review": True,
                                 "review_reason": "no hand-authored selector"})
                    reviews.append((sid, op, to))
            elif op in ("drag", "swipe"):
                move = DRAGS.get(key)
                if move is None:
                    item.update({"needs_review": True,
                                 "review_reason": "no hand-authored drag"})
                    reviews.append((sid, op, to))
                else:
                    item["move"] = move
            elif op == "set_text":
                item["text"] = TEXTS.get(key, "")
                item["find"] = {"by": "resource-id",
                                "value": "com.google.android.calendar:id/search_text"}
            elif op == "press":
                item["key"] = KEYS.get(key, "")
            else:
                item["needs_review"] = True
                reviews.append((sid, op, to))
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
    import re as _re
    return _re.sub(r"\s*\(bounds=\[[0-9,\]\[]+\]\)", "", text or "").strip()


if __name__ == "__main__":
    sys.exit(main())
