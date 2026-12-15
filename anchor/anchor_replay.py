#!/usr/bin/env python3
"""Replay decision anchors against a live Android device or emulator via adb.

App-generic: everything app-specific lives in apps/<app>/ (rules.json,
graph.json, app.json). Everything the driver does is derived from those
inputs:
  - the next state comes from the rules,
  - the concrete action comes from the graph transition: op + selector /
    text / key / move.delta,
  - the tap point comes from resolving the selector in the live uiautomator
    dump -- no hard-coded coordinates,
  - the actual state is identified with the graph's per-state landmarks
    ("identify") with signature overlap as fallback,
  - mission parsing (which ${vars} the prompt fills, and how each field is
    checked) comes from app.json; an ambiguous or invalid prompt is never
    acted on.

The driver never trusts the prediction: after every action it re-reads the
screen and re-plans from the actual state, stops on unrecoverable
divergence, and delegates to the model when the rules abstain.

App-configurable safety semantics (driven by app.json, used by maps):
  - "mode_cues" + "mode_terminals": the travel mode is derived from the
    'by/on <method>' clause first, then from cue words in the prompt with
    the address values masked out ('Ocean Drive' must not mean car); an
    'on <day/time>' clause is a time constraint, not a method; a method
    clause whose word is NOT a valid cue is "unsupported" and the rules'
    intent_none_by gate abstains -> the model is asked. A navigation
    mission only succeeds on a terminal screen of its own mode, and only
    after the destination was actually typed (the app's remembered route
    never qualifies).
  - "require_final_kinds": those missions (maps search) succeed only on a
    graph-final state.
  - "task_mask" + "mask_vars": the task the rules see has the variable
    values replaced by ${placeholders}, so street/place names cannot
    hijack intent or mode words; "engine_task" mission templates give the
    rules a canonical masked shape ('search for ${query}').

Outward actions: transitions marked "outward": true (tapping Send in Gmail)
run without asking, and the app's proof check (Gmail: the Sent search before
and after) must confirm them, or the run ends UNCONFIRMED.

Approval gate: transitions marked "approval": true (destructive ones, such
as deleting mail) never run without a person's approval of the screen:
  - in an interactive terminal it asks "Approve? [y/N]";
  - otherwise it stops (NEEDS_APPROVAL) and saves a checkpoint in
    apps/<app>/.runs/. After a person has looked at the draft,
    --resume --approve executes that one action, only while the same draft is
    on screen, and only once (the checkpoint then says sending/sent).
  - --approve without --resume is refused.
A send is SUCCESS only when it shows up in Sent (rows compared before and
after); otherwise UNCONFIRMED.

Exit codes: 0 SUCCESS, 1 FAILED, 3 NEEDS_MODEL, 4 NEEDS_APPROVAL,
5 NEEDS_USER, 6 UNCONFIRMED, 7 NOT_FOUND.

Usage:
    python anchor_replay.py --app maps "navigate from <src> to <dst> by car"
    python anchor_replay.py --app maps "search for Italian restaurants"
    python anchor_replay.py --app maps "find a good burger place"
    python anchor_replay.py --app maps "what's a good restaurant in Atlanta"
    python anchor_replay.py --app gmail "send an email to <to> with subject <subject> saying <body>"
    python anchor_replay.py --app gmail --resume --approve "send an email to ..."
    python anchor_replay.py --app gmail "find the email from <sender>"
"""

import argparse
import json
import os
import re
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

from anchor_decisions_demo import (
    DecisionCase,
    FINISH,
    app_paths,
    load_graph,
    load_rules,
    predict,
    words,
)

HERE = os.path.dirname(os.path.abspath(__file__))
REMOTE_DUMP = "/sdcard/anchor_ui.xml"
LOCAL_DUMP = os.path.join(os.environ.get("TEMP", "/tmp"), "anchor_ui.xml")
WAIT_AFTER = {"click": 4.0, "set_text": 2.0, "press": 3.0}
# The screen may stay on one identified state this long before the step ends
# honestly. An app that never reacts (the Enter key was never pressed, a busy
# spinner, a lost window) must not hang the replay: the same 60 s budget as
# AnchorDecisionPolicy.STATE_TIMEOUT_MS in the app.
STATE_TIMEOUT_SECONDS = 60.0
KEYCODES = {"ENTER": "66", "BACK": "4", "TAB": "61"}
# The signature fallback in identify() only names a state whose captured
# resource-ids overlap the live dump at least this much (Jaccard). Below it
# the screen is UNKNOWN, not the best guess: planning from a guessed state
# means tapping controls that are not there, forever.
SIGNATURE_FLOOR = 0.4
# Tap candidates inside a node's bounds, best first: the centre, then the
# lower/upper/right/left halves, then the corners. A control whose centre
# sits under a transparent sibling (Google Maps' swap button under the
# search box's clear button) is tapped where the tap actually lands.
_TAP_CANDIDATES = (
    (0.5, 0.5),
    (0.5, 0.75),
    (0.5, 0.25),
    (0.75, 0.5),
    (0.25, 0.5),
    (0.75, 0.75),
    (0.25, 0.75),
    (0.75, 0.25),
    (0.25, 0.25),
)
_VAR = re.compile(r"\$\{(\w+)\}")
_WEEKDAYS = (
    "Monday",
    "Tuesday",
    "Wednesday",
    "Thursday",
    "Friday",
    "Saturday",
    "Sunday",
)
_MONTHS = (
    "January",
    "February",
    "March",
    "April",
    "May",
    "June",
    "July",
    "August",
    "September",
    "October",
    "November",
    "December",
)


def date_context(now):
    """The calendar UI strings the graph templates reference, derived from
    the device date (`now`, a datetime). Capture date 2026-11-29 (Sunday).

    Pure and locale-independent: weekday and month names come from fixed
    English lists, never from strftime, so the host's locale cannot drift
    the selectors. The week starts on Sunday (the calendar's grid).
    """
    from datetime import timedelta

    def cell(day):
        return "{} {:02d} {}".format(
            _WEEKDAYS[day.weekday()], day.day, _MONTHS[day.month - 1]
        )

    def header(day):
        # day-view / week-view header desc: "Sunday 29 November 2026,"
        return "{} {:02d} {} {},".format(
            _WEEKDAYS[day.weekday()], day.day, _MONTHS[day.month - 1], day.year
        )

    today = now
    tomorrow = today + timedelta(days=1)
    day_after = today + timedelta(days=2)
    week_start = today - timedelta(days=(today.weekday() + 1) % 7)
    week_end = week_start + timedelta(days=6)
    next_week_start = week_start + timedelta(days=7)
    next_week_end = week_start + timedelta(days=13)
    first_of_month = today.replace(day=1)
    next_first = (first_of_month.replace(day=28) + timedelta(days=4)).replace(day=1)
    return {
        "current_month": _MONTHS[today.month - 1],
        "next_month": _MONTHS[next_first.month - 1],
        "prev_month": _MONTHS[(first_of_month - timedelta(days=1)).month - 1],
        "year": str(today.year),
        "next_month_header": "{} {}".format(
            _MONTHS[next_first.month - 1], next_first.year
        ),
        "first_cell_day": cell(first_of_month),
        "next_first_cell_day": cell(next_first),
        "today": cell(today),
        "today_prefix": header(today),
        "tomorrow_prefix": header(tomorrow),
        "day_after_prefix": header(day_after),
        "week_start_prefix": header(week_start),
        "week_end_prefix": header(week_end),
        "next_week_start_prefix": header(next_week_start),
        "next_week_end_prefix": header(next_week_end),
    }


def device_date():
    """The device's date as a datetime, or the host's when adb fails.

    The calendar's selectors are relative to the DEVICE date ("today" must
    mean the device's today), so the device is asked first.
    """
    from datetime import datetime

    try:
        res = subprocess.run(
            ["adb", "shell", "date", "+%Y-%m-%d"],
            capture_output=True,
            text=True,
            timeout=20,
        )
        parts = res.stdout.strip().split("\n")[-1].strip()
        year, month, day = (int(p) for p in parts.split("-"))
        return datetime(year, month, day)
    except (OSError, ValueError, subprocess.SubprocessError):
        # OSError covers FileNotFoundError: a host without adb on PATH still
        # falls back to the host date (the host tests run there).
        return datetime.now()


_DECLINE_BUTTONS = ("No thanks", "No, thanks", "Not now", "Maybe later", "Skip", "No")
# The generic promo-dialog branch below only taps the unambiguous two-word
# labels; a bare "No" or "Skip" on a legit screen must never be tapped.
_SAFE_DECLINE = ("No thanks", "No, thanks", "Not now", "Maybe later")

_DATE_SLASH = re.compile(r"^(\d{1,2})[-/](\d{1,2})[-/](\d{2,4})$")
_DATE_MONTH_FIRST = re.compile(
    r"^([A-Za-z]+)\.?\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})$"
)
_DATE_DAY_FIRST = re.compile(
    r"^(\d{1,2})(?:st|nd|rd|th)?\s+([A-Za-z]+)\.?,?\s+(\d{4})$"
)
_DATE_ISO = re.compile(r"^(\d{4})-(\d{2})-(\d{2})$")


def parse_date(value):
    """A mission date into a datetime.date, or None.

    Formats: M/D/Y or M-D-Y (D/M/Y when the first number is not a month),
    "Month D, Y" / "Month D Y", "D Month Y", ISO Y-M-D. Month names are
    matched case-insensitively against the fixed English list (the same
    locale-independent convention as date_context).
    """
    from datetime import date

    value = (value or "").strip()
    m = _DATE_SLASH.match(value)
    if m:
        a, b, year = (int(g) for g in m.groups())
        if year < 100:
            year += 2000
        month, day = a, b
        if not (1 <= month <= 12 and 1 <= day <= 31):
            month, day = b, a
        try:
            return date(year, month, day)
        except ValueError:
            return None
    m = _DATE_MONTH_FIRST.match(value)
    if m:
        month = _month_index(m.group(1))
        if month:
            try:
                return date(int(m.group(3)), month, int(m.group(2)))
            except ValueError:
                return None
    m = _DATE_DAY_FIRST.match(value)
    if m:
        month = _month_index(m.group(2))
        if month:
            try:
                return date(int(m.group(3)), month, int(m.group(1)))
            except ValueError:
                return None
    m = _DATE_ISO.match(value)
    if m:
        try:
            return date(*(int(g) for g in m.groups()))
        except ValueError:
            return None
    return None


def _month_index(name):
    lowered = name.lower()
    for i, month in enumerate(_MONTHS, 1):
        if month.lower().startswith(lowered) and len(lowered) >= 3:
            return i
    return None


def mission_dates(app, variables, today=None):
    """Fill the date templating tokens for apps declaring app.json "dates".

    For each field named in "dates".fields (start, end) the mission value is
    parsed and the driver adds <field>day ("10"), <field>month ("December"),
    <field>monthyear ("December 2026") and <field>short ("Thu, Dec 10" - the
    form/picker date chip format). For the range it adds "nights" and
    "nightslabel". Returns a list of problems; each problem means the dates
    are unusable and the run must be handed to the model.

    `today` is the device date the check-in may not precede; pass it to make
    the result deterministic (the host tests do). When it is None the driver
    asks the device, falling back to the host date.
    """
    spec = app.get("dates") or {}
    if today is None:
        today = device_date().date()
    problems = []
    parsed = {}
    for name in spec.get("fields", ("start", "end")):
        if name not in variables:
            # not every mission of this app carries dates (e.g. reservations)
            continue
        d = parse_date(variables.get(name, ""))
        if d is None:
            problems.append(
                "{} {!r} is not a recognizable date".format(
                    name, variables.get(name, "")
                )
            )
            continue
        parsed[name] = d
        variables[name + "day"] = str(d.day)
        variables[name + "month"] = _MONTHS[d.month - 1]
        variables[name + "monthyear"] = "{} {}".format(_MONTHS[d.month - 1], d.year)
        variables[name + "short"] = "{}, {} {}".format(
            _WEEKDAYS[d.weekday()][:3], _MONTHS[d.month - 1][:3], d.day
        )
    if "start" in parsed and "end" in parsed:
        nights = (parsed["end"] - parsed["start"]).days
        if nights < 1:
            problems.append(
                "check-out ({}) must be after check-in ({})".format(
                    variables.get("end"), variables.get("start")
                )
            )
        else:
            variables["nights"] = str(nights)
            variables["nightslabel"] = "{} night{}".format(
                nights, "" if nights == 1 else "s"
            )
        if parsed["start"] < today:
            problems.append(
                "the check-in date {} is in the past (device date {})".format(
                    variables.get("start"), today.isoformat()
                )
            )
    return problems


def fill(text, variables):
    """Substitute ${name} placeholders with mission values."""
    return _VAR.sub(lambda m: variables.get(m.group(1), m.group(0)), text or "")


def adb(args, timeout=60):
    res = subprocess.run(
        ["adb"] + args, capture_output=True, text=True, timeout=timeout
    )
    if res.returncode != 0:
        raise SystemExit("adb {} failed: {}".format(" ".join(args), res.stderr.strip()))
    return res


def dump_nodes():
    last = ""
    for attempt in range(6):
        # `uiautomator dump` waits for an idle window. A real phone with a
        # moving map or a floating overlay never reports idle ("could not get
        # idle state"), while `--compressed` does not wait and still carries
        # every text, description and resource id the anchors use. Try the
        # normal dump first (it is richer); switch to compressed after two
        # failures so the replay does not die on a busy phone.
        compressed = attempt >= 2
        command = ["adb", "shell", "uiautomator", "dump"]
        if compressed:
            command.append("--compressed")
        command.append(REMOTE_DUMP)
        try:
            res = subprocess.run(
                command,
                capture_output=True,
                text=True,
                timeout=20,
            )
        except subprocess.TimeoutExpired:
            last = "uiautomator dump timed out"
            subprocess.run(
                ["adb", "shell", "input", "keyevent", "224"],
                capture_output=True,
                timeout=60,
            )
            time.sleep(2)
            continue
        last = (res.stdout + res.stderr).strip()
        if "dumped" in last.lower():
            break
        # known flaky right after boot / when the screen slept: wake and
        # retry; drop any stale local file so a failed dump is never read
        try:
            os.remove(LOCAL_DUMP)
        except OSError:
            pass
        subprocess.run(
            ["adb", "shell", "input", "keyevent", "224"],
            capture_output=True,
            timeout=60,
        )
        time.sleep(2)
    else:
        raise SystemExit("uiautomator dump failed after retries: {}".format(last))
    adb(["pull", REMOTE_DUMP, LOCAL_DUMP])
    return nodes_from_xml(LOCAL_DUMP)


def nodes_from_xml(path):
    """A uiautomator dump as a flat list of nodes, each with its parent index."""
    tree = ET.parse(path)
    nodes = []

    def walk(elem, parent_idx):
        idx = len(nodes)
        nodes.append(
            {
                "id": elem.attrib.get("resource-id", ""),
                "text": elem.attrib.get("text", ""),
                "desc": elem.attrib.get("content-desc", ""),
                "class": elem.attrib.get("class", ""),
                "bounds": elem.attrib.get("bounds", ""),
                "clickable": elem.attrib.get("clickable", "") == "true",
                "focused": elem.attrib.get("focused", "") == "true",
                "parent": parent_idx,
            }
        )
        for child in elem:
            walk(child, idx)

    walk(tree.getroot(), -1)
    return nodes


def screenshot(path):
    res = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True)
    if res.returncode != 0:
        print(
            "  [evidence] screenshot failed: {}".format(
                res.stderr.decode("utf-8", "replace").strip()
            )
        )
        return
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as handle:
        handle.write(res.stdout)
    print("  [evidence] screenshot saved: {}".format(path))


def center(bounds):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
    if not m:
        return None
    x1, y1, x2, y2 = (int(v) for v in m.groups())
    return (x1 + x2) // 2, (y1 + y2) // 2


def tap_point(target, nodes, find=None):
    """A point inside `target`'s bounds where the tap actually lands.

    When the selector declares `tap_point: [fx, fy]`, the tap lands at that
    fraction of the node's size (Google Maps' swap button: the centre sits
    under an invisible touch consumer, the lower half reacts).

    Otherwise the dump lists nodes in draw order, so a LATER clickable node is
    drawn above an earlier one. Tapping the centre of a control whose top half
    sits under a transparent sibling (Google Maps' swap button under the
    search box's clear button) hits the overlay and does nothing. The
    candidates are probed best-first and the first point no later clickable
    node outside the target's own subtree covers wins; the centre is the
    last resort (a node not from this dump, e.g. a fixed point, taps at its
    centre as before).
    """
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", target["bounds"])
    if not m:
        return None
    x1, y1, x2, y2 = (int(v) for v in m.groups())
    if find and find.get("tap_point"):
        fx, fy = find["tap_point"]
        return x1 + int((x2 - x1) * fx), y1 + int((y2 - y1) * fy)
    idx = next((i for i, n in enumerate(nodes) if n is target), -1)
    if idx == -1:
        return (x1 + x2) // 2, (y1 + y2) // 2

    def in_family(i):
        """The target itself, its ancestors and its descendants."""
        if i == idx:
            return True
        cur = nodes[i].get("parent", -1)
        while cur != -1:
            if cur == idx:  # i is a descendant of the target
                return True
            cur = nodes[cur].get("parent", -1)
        cur = nodes[idx].get("parent", -1)
        while cur != -1:
            if cur == i:  # i is an ancestor of the target
                return True
            cur = nodes[cur].get("parent", -1)
        return False

    covering = [
        node
        for i, node in enumerate(nodes)
        if i > idx
        and node is not target
        and node["clickable"]
        and not in_family(i)
    ]

    def covered(x, y):
        for n in covering:
            b = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n["bounds"])
            if not b:
                continue
            nx1, ny1, nx2, ny2 = (int(v) for v in b.groups())
            if nx1 <= x <= nx2 and ny1 <= y <= ny2:
                return True
        return False

    width, height = x2 - x1, y2 - y1
    if width <= 0 or height <= 0:
        return None
    for fx, fy in _TAP_CANDIDATES:
        x, y = x1 + int(width * fx), y1 + int(height * fy)
        if not covered(x, y):
            return (x, y)
    return (x1 + x2) // 2, (y1 + y2) // 2


def _bounds_area(bounds):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
    if not m:
        return 0
    x1, y1, x2, y2 = (int(v) for v in m.groups())
    return (x2 - x1) * (y2 - y1)


def _bounds_top(bounds):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
    if not m:
        return 0
    return int(m.group(2))


def _ancestors(node, nodes):
    idx = node.get("parent", -1)
    while idx != -1:
        yield idx
        idx = nodes[idx].get("parent", -1)


def resolve(find, nodes, variables):
    """Resolve a selector against the live dump; (node, error).

    Selector kinds ("by"): resource-id / text / desc / class / point.
    - "class" matches the Android widget class (match "exact" or
      "endswith"), so an invisible-to-uiautomator web input can still be
      typed into once a node of the right class exists.
    - "point" is a fixed tap point [x, y]: for controls the dump cannot see
      at all (the Agoda destination search field renders inside a WebView
      and only appears in the tree once it has focus).
    Optional filters: "class" (only nodes of exactly this widget class),
    "ancestor_text" (a node must sit under an ancestor with this text, e.g.
    the month grid of a calendar day cell). Nodes with an empty bounds area
    (off-screen webview cells collapse to a sliver) are never targeted.
    """
    if not find:
        return None, "transition has no selector"
    if find["by"] == "point":
        x, y = find["value"]
        return {
            "id": "",
            "text": "",
            "desc": "",
            "class": "",
            "bounds": "[{},{}][{},{}]".format(x - 10, y - 10, x + 10, y + 10),
            "clickable": False,
            "focused": False,
            "parent": -1,
        }, None
    value = fill(find["value"], variables)
    by = find["by"]
    match = find.get("match", "exact")
    if by == "class":
        if match == "endswith":
            hits = [n for n in nodes if n["class"].endswith(value)]
        else:
            hits = [n for n in nodes if n["class"] == value]
    else:
        field = {"resource-id": "id", "text": "text", "desc": "desc"}[by]
        if match == "exact":
            hits = [n for n in nodes if n[field] == value]
        elif match == "prefix":
            hits = [n for n in nodes if n[field].startswith(value)]
        elif match == "icontains":
            hits = [n for n in nodes if value and value.lower() in n[field].lower()]
        else:  # contains
            hits = [n for n in nodes if value and value in n[field]]
    if find.get("class"):  # only nodes of exactly this widget class
        hits = [n for n in hits if n["class"] == find["class"]]
    ancestor_text = find.get("ancestor_text")
    if ancestor_text:
        wanted = fill(ancestor_text, variables)
        hits = [
            n
            for n in hits
            if any(nodes[i]["text"] == wanted for i in _ancestors(n, nodes))
        ]
    min_y = find.get("min_y")
    if min_y is not None:
        hits = [n for n in hits if _bounds_top(n["bounds"]) >= min_y]
    max_y = find.get("max_y")
    if max_y is not None:
        hits = [n for n in hits if _bounds_top(n["bounds"]) < max_y]
    hits = [n for n in hits if _bounds_area(n["bounds"]) > 0]
    within = find.get("within_ids")
    if within:  # only nodes with one of these ids (e.g. a result's sender/subject)
        hits = [n for n in hits if any(n["id"].endswith(i) for i in within)]
    idx = find.get("child_index")
    if idx is not None:
        hits = hits[idx : idx + 1] if len(hits) > idx else []
    if len(hits) > 1:
        clickable = [n for n in hits if n["clickable"]]
        if len(clickable) == 1:
            hits = clickable
    if len(hits) == 1:
        return hits[0], None
    return None, "selector matched {} nodes".format(len(hits))


_ADDRESS = re.compile(r"[^\s,;<>()\"']+@[^\s,;<>()\"']+")


def addresses(text):
    """Every email address written in a text, lowercased."""
    return {a.lower().rstrip(".") for a in _ADDRESS.findall(text or "")}


def squash(text):
    """Lowercase, no whitespace: Gmail rewrites "in:sent" as "in: sent"."""
    return re.sub(r"\s+", "", text or "").lower()


ADD_RECIPIENT = "Add recipient"  # Gmail's row for "use what was typed"
REDACTED_EMAIL = "[email]"  # what the observation producer shows for an address


def resolve_recipient(nodes, wanted):
    """The one suggestion row for `wanted`; (address node, address, error).

    `wanted` is an exact address (matched against the row's address) or an
    exact contact name (matched against the row's name, never the
    "Add recipient" row, whose address is just the typed text). Rows that
    lead to the same address count once; two different addresses for the
    same name is ambiguous and nothing is picked.
    """
    by_email = bool(_EMAIL.match(wanted))
    hits = []
    for method in nodes:
        if not method["id"].endswith("peoplekit_listview_contact_method"):
            continue
        name = next(
            (
                n
                for n in nodes
                if n["parent"] == method["parent"]
                and n["id"].endswith("peoplekit_listview_contact_name")
            ),
            None,
        )
        name_text = (name["text"] or name["desc"]) if name else ""
        address = (method["text"] or method["desc"]).strip()
        if by_email:
            if address.lower() == wanted.lower():
                hits.append((method, address))
        elif (
            name_text.strip().lower() == wanted.lower()
            and name_text != ADD_RECIPIENT
            and _EMAIL.match(address)
        ):
            hits.append((method, address))
    if not hits and by_email:
        # The app redacts email addresses in the screen tree it hands to the
        # anchor ([email]), so the row's visible text can no longer prove the
        # exact address. With exactly one suggestion row for the typed address
        # the tap is still unambiguous: the person's own recipient is the one
        # row the app offered. The row's method text must be the redaction
        # placeholder itself: an unredacted tree showing one DIFFERENT address
        # is never tapped and recorded as the wanted one.
        rows = [
            method
            for method in nodes
            if method["id"].endswith("peoplekit_listview_contact_method")
            and (method["text"] or method["desc"]).strip() == REDACTED_EMAIL
            and not any(
                n["parent"] == method["parent"]
                and n["id"].endswith("peoplekit_listview_contact_name")
                and (n["text"] or n["desc"]).strip() == ADD_RECIPIENT
                for n in nodes
            )
        ]
        if len(rows) == 1:
            return rows[0], wanted, None
    distinct = sorted({a.lower() for _, a in hits})
    if not hits:
        return None, None, "no suggestion is exactly {!r}".format(wanted)
    if len(distinct) > 1:
        return (
            None,
            None,
            "{!r} matches several addresses: {}".format(wanted, ", ".join(distinct)),
        )
    return hits[0][0], hits[0][1], None


def signature_ratio(sid, nodes, graph):
    """Jaccard overlap of the state's captured resource-ids with the live
    dump. A state with an EMPTY signature scores 0.0 -- it cannot claim a
    100% match on every screen (live-discovered states may carry no
    signature at all)."""
    st = graph.states[sid]
    sig = set(st.resource_ids)
    live = {n["id"] for n in nodes if n["id"]}
    if not sig:
        return 0.0
    return len(live & sig) / len(live | sig)


def landmarks_hold(identify, nodes, variables):
    """All conditions of a state's 'identify' list must hold."""
    all_nodes = nodes
    for cond in identify:
        kind = cond["kind"]
        raw = cond["value"]
        values = [fill(v, variables) for v in (raw if isinstance(raw, list) else [raw])]
        # "id" ties a text condition to one field (e.g. the search box), so
        # the same words elsewhere on screen (recent searches) do not count
        nodes = (
            [n for n in all_nodes if n["id"].endswith(cond["id"])]
            if cond.get("id")
            else all_nodes
        )
        if kind == "clickable_desc":
            ok = any(n["clickable"] and n["desc"] == v for n in nodes for v in values)
        elif kind == "desc":
            ok = any(n["desc"] == v for n in nodes for v in values)
        elif kind == "desc_prefix":
            ok = any(n["desc"].startswith(v) for n in nodes for v in values)
        elif kind == "desc_has_address":
            # the exact address, not a substring: "a@b.com" must not match
            # "dana@b.com"
            ok = any(
                v and v.lower() in addresses(n["desc"]) for n in nodes for v in values
            )
        elif kind == "exactly_one_id":
            ok = all(sum(1 for n in nodes if n["id"].endswith(v)) == 1 for v in values)
        elif kind == "text_squashed":
            ok = any(
                v and squash(n["text"]) == squash(v) for n in nodes for v in values
            )
        elif kind in ("text", "text_any"):
            ok = any(n["text"] == v for n in nodes for v in values)
        elif kind == "focused_text":
            # the text sits in the FOCUSED node itself (e.g. the typed
            # query in the search edit field) -- a recent-history row that
            # echoes the same text below an empty box does NOT match
            ok = any(n["text"] == v and n["focused"] for n in nodes for v in values)
        elif kind == "text_prefix":
            ok = any(n["text"].startswith(v) for n in nodes for v in values)
        elif kind == "text_contains":
            ok = any(
                v and v.lower() in n["text"].lower() for n in nodes for v in values
            )
        elif kind == "none_text":
            ok = not any(n["text"] == v for n in nodes for v in values)
        elif kind == "none_desc":
            ok = not any(n["desc"] == v for n in nodes for v in values)
        elif kind == "none_desc_prefix":
            ok = not any(n["desc"].startswith(v) for n in nodes for v in values)
        elif kind == "has_id":
            ok = any(n["id"].endswith(v) for n in nodes for v in values)
        elif kind == "none_id":
            ok = not any(n["id"].endswith(v) for n in nodes for v in values)
        elif kind == "focused_id":
            ok = any(
                n["id"].endswith(v) and n["focused"] for n in nodes for v in values
            )
        elif kind == "none_focused_id":
            ok = not any(
                n["id"].endswith(v) and n["focused"] for n in nodes for v in values
            )
        else:
            ok = False
        if not ok:
            return False
    return True


def identify(nodes, graph, variables):
    """Identify the ACTUAL state: priority-ordered graph landmarks, then
    signature overlap as fallback.

    The fallback only names a state when its captured resource-ids overlap
    the live dump substantially (SIGNATURE_FLOOR); below that the screen is
    unknown and None is returned, so the caller can fail instead of
    planning from a guessed state.
    """
    candidates = sorted(
        [
            (st.identify_priority, sid)
            for sid, st in graph.states.items()
            if st.identify and st.identify_priority
        ],
        reverse=True,
    )
    for _, sid in candidates:
        if landmarks_hold(graph.states[sid].identify, nodes, variables):
            return sid
    best, ratio = None, 0.0
    for sid in graph.states:
        r = signature_ratio(sid, nodes, graph)
        if r > ratio:
            best, ratio = sid, r
    if ratio < SIGNATURE_FLOOR:
        return None
    return best


def resolve_actual(nodes, graph, tracked_id, variables):
    """Resolve the ACTUAL state for a tracked plan step.

    The tracked state wins while its landmarks hold (some live screens are
    indistinguishable, e.g. the destination search looks exactly like the
    origin search, so the plan disambiguates them) -- UNLESS a strictly
    HIGHER-priority state's landmarks also hold (e.g. a route screen
    outranks the swap form it resembles). In that case the more specific
    state wins and the driver replans from it.
    """
    tracked = graph.states.get(tracked_id)
    if (
        tracked is not None
        and tracked.identify
        and landmarks_hold(tracked.identify, nodes, variables)
    ):
        found = identify(nodes, graph, variables)
        if (
            found is not None
            and found != tracked_id
            and graph.states[found].identify_priority > tracked.identify_priority
        ):
            return found
        return tracked_id
    return identify(nodes, graph, variables)


def dismiss_environment_modals(nodes):
    """One-time system dialogs are device setup, not navigation.

    Dismiss them WITHOUT changing device behavior: declining the Play
    Services location-consent dialog (or backing out of it) keeps Location
    Services OFF, so Google Maps shows the captured directions form with an
    empty start field instead of auto-filling 'Your location' and computing
    a route on its own. Returns True when something was dismissed.
    """
    if any(n["id"].endswith("com.google.android.gms:id/message") for n in nodes) or any(
        n["text"] == "Turn on" and n["clickable"] for n in nodes
    ):
        decline = [
            n
            for n in nodes
            if n["text"] in _DECLINE_BUTTONS or n["desc"] in _DECLINE_BUTTONS
        ]
        if decline:
            point = center(decline[0]["bounds"])
            if point is not None:
                x, y = point
                adb(["shell", "input", "tap", str(x), str(y)])
                print(
                    "  [environment] declined the location-consent dialog ({})".format(
                        decline[0]["text"] or decline[0]["desc"]
                    )
                )
                time.sleep(3)
                return True
        # No decline affordance: back out instead of enabling location.
        adb(["shell", "input", "keyevent", "4"])
        print("  [environment] backed out of the location-consent dialog")
        time.sleep(3)
        return True
    # One-time app promo dialogs may use a non-clickable decline label (the
    # tap reaches the row's handler anyway): decline without changing app
    # behavior.
    decline = [
        n for n in nodes if n["text"] in _SAFE_DECLINE or n["desc"] in _SAFE_DECLINE
    ]
    if decline:
        point = center(decline[0]["bounds"])
        if point is not None:
            x, y = point
            adb(["shell", "input", "tap", str(x), str(y)])
            print(
                "  [environment] dismissed a one-time promo dialog ({})".format(
                    decline[0]["text"] or decline[0]["desc"]
                )
            )
            time.sleep(3)
            return True
    # One-time coach-mark tutorials (e.g. Agoda's first-search steps) offer
    # a close label that ends the whole tutorial.
    close_tutorial = [n for n in nodes if n["text"] == "Close tutorial"]
    if close_tutorial:
        point = center(close_tutorial[0]["bounds"])
        if point is not None:
            x, y = point
            adb(["shell", "input", "tap", str(x), str(y)])
            print("  [environment] closed a one-time tutorial overlay")
            time.sleep(3)
            return True
    # Periodic promo overlays (e.g. Agoda's cusco "TODAY'S OFFER") close via
    # a btn-close affordance; the promo's own CTA is never tapped.
    close_btn = [
        n
        for n in nodes
        if n["clickable"] and (n["desc"] == "btn-close" or n["text"] == "btn-close")
    ]
    if close_btn:
        point = center(close_btn[0]["bounds"])
        if point is not None:
            x, y = point
            adb(["shell", "input", "tap", str(x), str(y)])
            print("  [environment] closed a promo overlay (btn-close)")
            time.sleep(3)
            return True
    # The one-time price-display sheet ('What you see is what you pay') has
    # a clickable 'Close sheet' scrim; only dismissed for THAT sheet, never
    # for the sort sheet the mission itself opens.
    if any("What you see is what you pay" in n["text"] for n in nodes):
        close_sheet = [
            n for n in nodes if n["clickable"] and n["desc"] == "Close sheet"
        ]
        if close_sheet:
            point = center(close_sheet[0]["bounds"])
            if point is not None:
                x, y = point
                adb(["shell", "input", "tap", str(x), str(y)])
                print("  [environment] closed the one-time price-display sheet")
                time.sleep(3)
                return True
    # One-time app promo cards (e.g. Calendar's "Add birthdays" card) carry
    # a secondary 'Not now' button; decline without changing app behavior.
    not_now = [
        n
        for n in nodes
        if n["clickable"]
        and n["text"] in _DECLINE_BUTTONS
        and n["id"].endswith(":id/secondary_button")
    ]
    if not_now:
        point = center(not_now[0]["bounds"])
        if point is not None:
            x, y = point
            adb(["shell", "input", "tap", str(x), str(y)])
            print(
                "  [environment] dismissed a one-time app card ({})".format(
                    not_now[0]["text"]
                )
            )
            time.sleep(3)
            return True
    if any("isn't responding" in n["text"] for n in nodes):
        buttons = [n for n in nodes if n["text"] == "Wait" and n["clickable"]]
        if buttons:
            point = center(buttons[0]["bounds"])
            if point is None:
                return False
            x, y = point
            adb(["shell", "input", "tap", str(x), str(y)])
            print("  [environment] dismissed an ANR dialog (Wait)")
            time.sleep(3)
            return True
    return False


def _tap(tr, el, nodes, variables):
    """The tap part of execute(): returns a log line."""
    target = el
    if tr.find and tr.find.get("tap") == "clickable_ancestor":
        idx = el.get("parent", -1)
        while idx != -1:
            anc = nodes[idx]
            if anc["clickable"]:
                target = anc
                break
            idx = anc.get("parent", -1)
    point = tap_point(target, nodes, tr.find)
    if point is None:
        raise SystemExit(
            "FAIL: node bounds {!r} cannot be parsed; cannot tap".format(
                target.get("bounds")
            )
        )
    x, y = point
    adb(["shell", "input", "tap", str(x), str(y)])
    return "tap ({}, {})".format(x, y)


def go_home_via(
    app,
    graph,
    variables,
    home,
    drawer_state,
    back_states,
    drawer_button,
    home_row,
    today_button,
):
    """App-driven reset (calendar): every content view has the drawer
    button; the drawer has a home row; search/settings/event screens go
    BACK first. Returns the home nodes, or None when it gives up."""
    import types

    tr_click = types.SimpleNamespace(op="click", find=drawer_button)
    for _ in range(10):
        nodes = dump_nodes()
        if dismiss_environment_modals(nodes):
            nodes = dump_nodes()
        state = identify(nodes, graph, variables)
        if state == home:
            print("[setup] at {}".format(home))
            return nodes
        if state in back_states:
            adb(["shell", "input", "keyevent", "4"])
            time.sleep(2)
            continue
        if state == drawer_state:
            el, _ = resolve(home_row, nodes, variables)
            if el is None:
                break
            _tap(tr_click, el, nodes, variables)
            time.sleep(3)
            nodes = dump_nodes()
            el2, _ = resolve(today_button, nodes, variables)
            if el2 is not None:
                _tap(tr_click, el2, nodes, variables)
                time.sleep(3)
            continue
        el, err = resolve(drawer_button, nodes, variables)
        if el is None:
            print("[setup] home_via: drawer button not on screen ({})".format(err))
            break
        _tap(tr_click, el, nodes, variables)
        time.sleep(2)
    return None


def ensure_home(app, graph, variables):
    """Get the app to its home state, resetting the app if needed."""
    home = app["home_state"]
    nodes = dump_nodes()
    if identify(nodes, graph, variables) == home:
        print("[setup] at {}".format(home))
        return nodes
    home_via = app.get("home_via")
    if home_via:
        got = go_home_via(
            app,
            graph,
            variables,
            home,
            home_via.get("drawer_state", ""),
            home_via.get("back_states", ()),
            home_via.get("drawer_button"),
            home_via.get("home_row"),
            home_via.get("today_button"),
        )
        if got is not None:
            return got
        print("[setup] home_via failed; resetting {} the hard way".format(app["name"]))
    print(
        "[setup] screen identified as {}; resetting {}".format(
            identify(nodes, graph, variables), app["name"]
        )
    )
    adb(["shell", "am", "force-stop", app["package"]])
    time.sleep(2)
    adb(
        [
            "shell",
            "monkey",
            "-p",
            app["package"],
            "-c",
            "android.intent.category.LAUNCHER",
            "1",
        ]
    )
    time.sleep(8)
    in_app = app["package"] + ":id/"
    for _ in range(6):  # the app may restore its last screen; back out of it
        nodes = dump_nodes()
        if dismiss_environment_modals(nodes):
            nodes = dump_nodes()
        if identify(nodes, graph, variables) == home:
            print("[setup] at {}".format(home))
            return nodes
        if not any(n["id"].startswith(in_app) for n in nodes):
            # still loading, or BACK left the app: (re)launch it, never back
            # out of whatever else is on screen
            adb(
                [
                    "shell",
                    "monkey",
                    "-p",
                    app["package"],
                    "-c",
                    "android.intent.category.LAUNCHER",
                    "1",
                ]
            )
            time.sleep(4)
            continue
        adb(["shell", "input", "keyevent", "4"])
        time.sleep(2)
    raise SystemExit(
        "[setup] FAIL: could not reach {} home (identified {}); "
        "discuss how to reset manually".format(
            app["name"], identify(nodes, graph, variables)
        )
    )


def execute(tr, node, nodes, variables):
    if tr.op == "click":
        target = node
        if tr.find and tr.find.get("tap") == "clickable_ancestor":
            # the selector matched an icon/label inside a row; tap the row
            idx = node.get("parent", -1)
            while idx != -1:
                anc = nodes[idx]
                if anc["clickable"]:
                    target = anc
                    break
                idx = anc.get("parent", -1)
        point = tap_point(target, nodes, tr.find)
        if point is None:
            raise SystemExit(
                "FAIL: node bounds {!r} cannot be parsed; cannot tap".format(
                    target.get("bounds")
                )
            )
        x, y = point
        adb(["shell", "input", "tap", str(x), str(y)])
        return "tap ({}, {})".format(x, y)
    if tr.op == "set_text":
        text = fill(tr.text, variables)
        # Shell-quote the text for the on-device `sh -c` that `adb shell`
        # spawns: `input text` then receives ONE argument (spaces included),
        # so apostrophes ("Macy's") and shell metacharacters in addresses,
        # subjects or queries can neither crash the shell nor execute
        # commands.
        adb(["shell", "input", "text", shlex.quote(text)])
        return "input text {!r}".format(text)
    if tr.op == "press":
        keycode = KEYCODES.get(tr.key, tr.key)
        adb(["shell", "input", "keyevent", str(keycode)])
        return "keyevent {}".format(tr.key)
    if tr.op in ("swipe", "drag"):
        # The graph may pin explicit endpoints ("from"/"to": the calendar's
        # month/week/day paging needs full-width drags that a center-anchored
        # delta cannot produce) and a duration ("duration_ms": month paging
        # only reacts to a slow drag). Otherwise the captured delta is
        # applied from the resolved node's center, or the screen center.
        move = tr.move or {}
        duration = move.get("duration_ms") or (1000 if tr.op == "drag" else 300)
        if move.get("from"):
            x, y = move["from"]
            x2, y2 = move["to"]
        else:
            if node is not None:
                point = center(node["bounds"])
                if point is None:
                    raise SystemExit(
                        "FAIL: node bounds {!r} cannot be parsed; cannot {}".format(
                            node.get("bounds"), tr.op
                        )
                    )
                x, y = point
            else:
                x, y = 540, 1200
            dx, dy = move.get("delta", [0, 0])
            x2, y2 = x + dx, y + dy
        adb(
            ["shell", "input", "swipe", str(x), str(y), str(x2), str(y2), str(duration)]
        )
        return "{} ({},{})->({},{}) ({} ms)".format(tr.op, x, y, x2, y2, duration)
    raise SystemExit("FAIL: op {!r} not handled by this replay".format(tr.op))


_EMAIL = re.compile(r"^[A-Za-z0-9._+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}$")
_NAME = re.compile(r"^[A-Za-z][A-Za-z .'-]{0,59}$")
# adb `input text` can type printable ASCII only, and turns "%s" into a space
_TYPABLE = re.compile(r"^[ -~]*$")


def check_field(name, value, kind):
    """Problem with one mission value, or None when it is fine."""
    if not value.strip():
        return "{} is empty".format(name)
    if kind == "email" and not _EMAIL.match(value):
        return "{} {!r} is not an email address".format(name, value)
    if kind == "recipient" and "@" in value and not _EMAIL.match(value):
        return "{} {!r} is not an email address".format(name, value)
    if kind == "recipient" and "@" not in value and not _NAME.match(value):
        return "{} {!r} is neither an email address nor a contact name".format(
            name, value
        )
    if '"' in value:
        return "{} contains a double quote".format(name)
    if kind == "date" and parse_date(value) is None:
        return "{} {!r} is not a date like 12/10/2026 or Dec 10, 2026".format(
            name, value
        )
    if kind in ("text", "email", "recipient"):
        if not _TYPABLE.match(value):
            return "{} has characters that cannot be typed (English text only)".format(
                name
            )
        if "%" in value:
            return "{} contains '%', which adb typing changes".format(name)
        if len(value) > 500:
            return "{} is longer than 500 characters".format(name)
    return None


def mask_variables(text, variables, names):
    """Replace the values of the named variables with their ${name}
    placeholders (longest first), so street/place names cannot leak into
    intent or travel-mode matching (e.g. 'Ocean Drive' must not trigger
    the car mode, 'Bus Station' must not trigger transit)."""
    pairs = sorted(
        (
            (n, variables.get(n))
            for n in names
            if variables.get(n) and "{" not in variables[n]
        ),
        key=lambda kv: len(kv[1]),
        reverse=True,
    )
    for name, value in pairs:
        text = text.replace(value, "${" + name + "}")
    return text


def derive_mode(app, mission, variables):
    """App-driven travel-mode derivation (maps): "car"/"walk"/"transit"/
    "bicycle"/"default"/"unsupported", or None for apps without mode_cues.

    The explicit 'by <method>' / 'on <method>' clause is the most specific
    signal and is checked FIRST: an address word ('Drive' in 'Ocean Drive')
    must not override 'by bicycle'. Without a method clause, known cue
    words anywhere in the prompt decide, with the address values masked so
    a street or place named 'Bus Station' does not trigger transit.
    'on <day/time>' clauses are time constraints (like 'at <time>'), not
    methods -- 'on foot' is the method. Returns "unsupported" for a
    'by/on <method>' clause whose method word is not a valid cue (the
    ${method} template token included): the rules block the no-mode default
    for such clauses via intent_none_by, so the mission must not be
    auto-accepted as the app's default on the divergence path.
    """
    cues = app.get("mode_cues")
    if not cues:
        return None

    def scan(tokens):
        for mode, mode_cues in cues.items():
            if any(c in tokens for c in mode_cues):
                return mode
        return None

    # The group names are Java-legal (no underscores): the SAME app.json is
    # read by the Kotlin port, and Java's named groups only allow
    # [A-Za-z][A-Za-z0-9]*.
    by_word = variables.get("bymode")
    on_word = variables.get("onword")
    if by_word:
        return scan(set(words(by_word))) or "unsupported"
    if on_word:
        time_words = set(app.get("time_words", ()))
        if all(w in time_words for w in words(on_word)):
            variables["time"] = on_word  # a time constraint, not a method
            return "default"
        return scan(set(words(on_word))) or "unsupported"
    masked = mask_variables(mission, variables, app.get("mask_vars", ()))
    return scan(set(words(masked))) or "default"


def parse_mission(app, mission):
    """Read the prompt with the app's mission patterns.

    Returns (status, kind, variables, spec, reason), never raises:
      - OK          the prompt matched one pattern and every field is valid;
      - NEEDS_USER  it matched, but a value is ambiguous or invalid: the anchors
                    do not act on a guess. run_mission hands it to the model
                    first (anchor -> model -> person); only the model asks;
      - NEEDS_MODEL no pattern matched: the rules do not cover this prompt.
    A pattern may list "unique_words": each must appear exactly once outside
    quoted text, otherwise the split between fields is ambiguous (e.g. the
    subject itself contains "saying"). A leading launch clause listed in
    app.json "strip_app_prefix" ("open agoda and ...", longest first) and a
    trailing app-name suffix listed in "strip_app_suffix" ("... on Maps") are
    stripped before matching, so the launch words are never parsed as part of
    the mission.
    """
    # tabs and runs of spaces are layout, not content (AitW prompts carry tabs)
    text = " ".join(mission.split())
    if not _TYPABLE.match(text):
        return "NEEDS_USER", None, {}, None, "only English text is supported"
    stripped = text
    for prefix in sorted(app.get("strip_app_prefix", ()), key=len, reverse=True):
        stripped = re.sub(
            r"^\s*" + re.escape(prefix) + r"\s+", "", stripped, flags=re.I, count=1
        )
    for suffix in app.get("strip_app_suffix", ()):
        stripped = re.sub(
            r"\s+" + re.escape(suffix) + r"\s*$", "", stripped, flags=re.I
        )
    for spec in app["missions"]:
        m = re.match(spec["pattern"], stripped, re.I)
        if not m:
            continue
        kind = spec.get("kind", "mission")
        unquoted = re.sub(r'"[^"]*"', " ", stripped)
        tokens = words(unquoted)
        for word in spec.get("unique_words", []):
            count = tokens.count(word)
            if count != 1:
                return (
                    "NEEDS_USER",
                    kind,
                    {},
                    None,
                    "the word {!r} appears {} times, so the fields cannot be "
                    "split safely; put the values in quotes".format(word, count),
                )
        variables = {k: v.strip() for k, v in m.groupdict().items() if v is not None}
        # "fill": copy one captured field into others (a search query fills
        # BOTH ${src} and ${dst}, so the shared templated landmarks and
        # selectors apply unchanged)
        for target, source in spec.get("fill", {}).items():
            if source in variables:
                variables[target] = variables[source]
        problems = [
            p
            for p in (
                check_field(k, variables.get(k, ""), t)
                for k, t in spec.get("fields", {}).items()
            )
            if p
        ]
        # a "choice" field names one of a few screens (e.g. a folder): map the
        # words of the prompt to the name the app shows
        for field, choices in spec.get("choices", {}).items():
            said = variables.get(field, "").lower()
            if said:
                if said in choices:
                    variables[field] = choices[said]
                else:
                    problems.append(
                        "{} {!r} is not one of {}".format(
                            field,
                            variables[field],
                            ", ".join(sorted(set(choices.values()))),
                        )
                    )
        if problems:
            return "NEEDS_USER", kind, variables, spec, "; ".join(problems)
        return "OK", kind, variables, spec, ""
    return (
        "NEEDS_MODEL",
        None,
        {},
        None,
        "the prompt matches none of the {} patterns".format(app["name"]),
    )


def engine_task(app, spec, mission, variables):
    """The task string the rules see: masked and canonicalized.

    A mission's "engine_task" template is used verbatim (placeholders kept,
    e.g. 'search for ${query}'): query text can never leak new intent
    words into the engine (BUG-04 class). Otherwise, when app.json declares
    "task_mask", the variable values named in "mask_vars" are replaced by
    their ${placeholders} so street/place names cannot hijack intent or
    mode words, and an 'on <day/time>' clause is rewritten as 'at <time>'
    so the rules' by_/on_ method check does not treat it as a travel
    method.
    """
    if spec.get("engine_task"):
        return spec["engine_task"]
    task = mission
    if app.get("task_mask"):
        task = mask_variables(task, variables, app.get("mask_vars", ()))
        time_words = app.get("time_words")
        if time_words:
            on_word = variables.get("onword")
            if on_word and all(w in set(time_words) for w in words(on_word)):
                task = re.sub(
                    r"\bon\s+" + re.escape(on_word) + r"\b",
                    "at " + on_word,
                    task,
                    count=1,
                    flags=re.I,
                )
    return task


def mission_label(app, mission, kind):
    tokens = set(words(mission))
    for label, cues in app.get("label_cues", {}).items():
        if any(c in tokens for c in cues):
            return label
    return kind


def finish_accepted(app, graph, state, variables, calls, kind):
    """A terminal screen only counts as mission success when the mission's
    data actually made it onto that screen.

    - "requires_typed": the named state must appear in the call history
      (maps navigate: s8, the destination was typed) -- a route restored
      from the app's memory (or auto-filled from 'Your location') never
      qualifies.
    - "require_final_kinds": those missions must end on a graph-final state
      (maps search: s64 results list).
    - "mode_terminals": a navigation mission must end on a terminal of its
      own derived mode.
    - "kind_terminals": a mission kind must end on one of its own terminal
      states (calendar: today at the day view, next week at the next-week
      view, ...); no kind ever qualifies on another kind's screen.
    Apps without these keys keep the plain finish_states/final gate.
    """
    requires = app.get("requires_typed", {})
    if kind in requires and requires[kind] not in calls:
        return False
    if kind in app.get("require_final_kinds", ()) and not graph.states[state].final:
        return False
    kind_terminals = app.get("kind_terminals")
    if kind_terminals:
        return state in kind_terminals.get(kind, ())
    mode_terminals = app.get("mode_terminals")
    if mode_terminals and kind in app.get("mode_terminal_kinds", ("navigate",)):
        return state in mode_terminals.get(variables.get("mode", "default"), ())
    return state in app.get("finish_states", ()) or graph.states[state].final


def on_screen_summary(nodes, limit=12):
    seen, out = set(), []
    for n in nodes:
        for value in (n["text"], n["desc"]):
            value = value.strip()
            if value and value not in seen:
                seen.add(value)
                out.append(value)
    return out[:limit]


# ---------------------------------------------------------------------------
# Results: every run ends with one explicit status (and its exit code)
# ---------------------------------------------------------------------------

STATUS_CODES = {
    "SUCCESS": 0,  # goal reached and, for a send, proven in Sent
    "FAILED": 1,  # the app did something unexpected; see the message
    "NEEDS_MODEL": 3,  # the rules have no confident plan: hand over to a model
    "NEEDS_APPROVAL": 4,  # stopped before an outward action; nothing was sent
    "NEEDS_USER": 5,  # an approval cannot go ahead (no checkpoint): the person decides
    "UNCONFIRMED": 6,  # Send was tapped but Sent does not show it (yet)
    "NOT_FOUND": 7,  # e.g. the search has no matches
}


def result(status, detail):
    """Print one RESULT line, keep the last outcome for scenario drivers, and
    return the process exit code."""
    LAST_RUN["status"] = status
    LAST_RUN["detail"] = detail
    LAST_RUN["collected"] = dict(_COLLECTED)
    print("\nRESULT: {} - {}".format(status, detail))
    return STATUS_CODES[status]


# The outcome of the last run_mission call, filled by result(); a scenario
# driver reads the collected values from here to hand them to the next step.
LAST_RUN = {}

# The scalar values the finished screen carried (collect_value); reset per
# mission and filled by reached().
_COLLECTED = {}


# ---------------------------------------------------------------------------
# Approval checkpoint: one reviewed draft, one send
# ---------------------------------------------------------------------------


def checkpoint_path(app_name, mission):
    import hashlib

    key = hashlib.sha1(
        "{}|{}".format(app_name, " ".join(mission.lower().split())).encode("utf-8")
    ).hexdigest()[:16]
    return os.path.join(
        os.path.dirname(app_paths(app_name)["app"]), ".runs", key + ".json"
    )


def load_checkpoint(path):
    try:
        with open(path, encoding="utf-8") as handle:
            return json.load(handle)
    except (OSError, ValueError):
        return None


def save_checkpoint(path, data):
    data = dict(data, updated=time.strftime("%Y-%m-%d %H:%M:%S"))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as handle:
        json.dump(data, handle, indent=2)
    return data


def approval_allowed(checkpoint, current_state):
    """May --approve run the outward action now? (allowed, reason)

    Only for the exact draft a person already saw: the run that stopped for
    approval saved a checkpoint, the screen is still that draft, and the
    checkpoint was not used before (no second send of the same draft).
    """
    if checkpoint is None:
        return False, (
            "no draft was reviewed for this mission: run it without "
            "--approve first, look at the draft, then approve"
        )
    if checkpoint.get("status") != "awaiting_approval":
        return False, (
            "this mission's draft is already '{}' (since {}); nothing was "
            "done. Start a new run to send again".format(
                checkpoint.get("status"), checkpoint.get("updated")
            )
        )
    if checkpoint.get("state") != current_state:
        return False, (
            "the screen is {}, not the reviewed draft ({}); nothing was done".format(
                current_state, checkpoint.get("state")
            )
        )
    return True, ""


# ---------------------------------------------------------------------------
# Send proof: compare the matching rows in Sent before and after
# ---------------------------------------------------------------------------


def sent_rows(nodes, spec, variables):
    """Fingerprint of the Sent rows that match the proof spec.

    Two shapes of the same list are supported:

    - `row_text_id` + `row_text`: older Gmail builds have a subject node with
      its own resource id;
    - `row_text_contains`: current Gmail builds merge the recipient, subject,
      snippet and date into ONE text on the clickable conversation row and
      expose no subject id.

    Gmail groups same-subject mails into one conversation, so a new send may
    update a row (time, snippet, count) instead of adding one: compare the
    rows' whole text, not their number.
    """
    row_text = fill(spec.get("row_text", ""), variables)
    contains = fill(spec.get("row_text_contains", ""), variables).lower()
    row_text_id = spec.get("row_text_id")
    rows = []
    for n in nodes:
        matches_id = bool(row_text_id) and n["id"].endswith(row_text_id) and n["text"] == row_text
        matches_contains = bool(contains) and contains in (n["text"] or "").lower()
        if not (matches_id or matches_contains):
            continue
        idx = n["parent"]
        while idx != -1 and not nodes[idx]["clickable"]:
            idx = nodes[idx]["parent"]
        row = idx if idx != -1 else next(
            (i for i, other in enumerate(nodes) if other is n), -1
        )
        if row != -1:
            value = nodes[row]["text"] or nodes[row]["desc"]
            if value and value not in rows:
                rows.append(value)
    return sorted(rows)


def send_proven(before, after):
    return before is not None and bool(after) and after != before


def search_snapshot(app, graph, spec, variables):
    """From the inbox: read the proof rows in Sent, go back. None on failure.

    Two button flows, chosen by the spec: a `query` (inbox -> search box ->
    typed query -> results) or a `folder` (inbox -> drawer -> the folder row;
    the folder list itself is the results screen, so the last path step is
    skipped when it equals the results state).
    """
    folder = spec.get("folder")
    query = fill(spec.get("query", ""), variables)
    local = dict(variables, folder=fill(folder, variables) if folder else None)
    path = spec.get("path") or (["s1", "s15", "s16"] if folder else ["s1", "s10", "s11"])
    results_state = spec.get("results") or ("s16" if folder else "s12")
    empty_state = spec.get("empty") or ("s17" if folder else "s14")
    nodes = dump_nodes()
    if identify(nodes, graph, local) != path[0]:
        adb(["shell", "input", "keyevent", "4"])
        time.sleep(2)
        nodes = dump_nodes()
        if identify(nodes, graph, local) != path[0]:
            return None
    moves = list(zip(path, path[1:] + [results_state]))
    for here, there in moves:
        if here == there:
            # the folder flow: the last step IS the results screen
            continue
        candidates = [t for t in graph.states[here].transitions if t.to == there]
        tr, el = None, None
        for cand in candidates:
            # Several transitions may lead to the same state (tap the
            # suggestion, else press Enter): take the first whose control is
            # on screen, the same rule the mission loop uses.
            if cand.op in ("click", "set_text"):
                el, _ = resolve(cand.find, nodes, local)
                if el is None:
                    continue
            tr = cand
            break
        if tr is None:
            return None
        execute(tr, el, nodes, local)
        time.sleep(WAIT_AFTER.get(tr.op, 2.5))
        nodes = dump_nodes()
    found = identify(nodes, graph, local)
    for _ in range(5):  # results can take a few seconds to load
        if found in (results_state, empty_state):
            break
        time.sleep(2)
        nodes = dump_nodes()
        found = identify(nodes, graph, local)
    if found not in (results_state, empty_state):
        print("  [verify] snapshot ended on {}, not results".format(found))
        return None
    rows = sent_rows(nodes, spec, local) if found == results_state else []
    back_to(app, graph, path[0], local)
    return rows


def back_to(app, graph, home, variables):
    """Return to `home` after a side trip: Back while inside the app, reopen
    the app if Back left it (Gmail sometimes closes from search results)."""
    in_app = app["package"] + ":id/"
    for _ in range(4):
        adb(["shell", "input", "keyevent", "4"])
        time.sleep(2)
        nodes = dump_nodes()
        if identify(nodes, graph, variables) == home:
            return True
        if not any(n["id"].startswith(in_app) for n in nodes):
            adb(
                [
                    "shell",
                    "monkey",
                    "-p",
                    app["package"],
                    "-c",
                    "android.intent.category.LAUNCHER",
                    "1",
                ]
            )
            time.sleep(5)
            if identify(dump_nodes(), graph, variables) == home:
                return True
    return False


def ask_approval(tr, nodes, approve_flag):
    """Return True if the outward-facing action may run."""
    print("\n  APPROVAL NEEDED before: {} ({})".format(tr.op, tr.target))
    print("  On screen now:")
    for value in on_screen_summary(nodes, limit=40):
        print("    - {}".format(value[:200]))
    if approve_flag:
        print("  approved by --approve (for this reviewed draft only)")
        return True
    if sys.stdin is not None and sys.stdin.isatty():
        try:
            answer = input("  Approve? [y/N] ").strip().lower()
        except EOFError:  # no person at the keyboard: not approved
            return False
        return answer in ("y", "yes")
    return False


def list_rows(nodes, spec):
    """The rows of a mail list on this screen: [{field: text}], top to bottom.

    A row is the nearest clickable ancestor of a node carrying the spec's key
    field (e.g. the subject); its other fields are read from its descendants.
    """
    fields = spec["fields"]
    key = fields[spec.get("key", "subject")]
    rows, order = {}, []
    for i, n in enumerate(nodes):
        if not n["id"].endswith(key):
            continue
        row = n["parent"]
        while row != -1 and not nodes[row]["clickable"]:
            row = nodes[row]["parent"]
        if row == -1 or row in rows:
            continue
        rows[row] = {}
        order.append(row)
    for i, n in enumerate(nodes):
        up = n["parent"]
        while up != -1 and up not in rows:
            up = nodes[up]["parent"]
        if up == -1:
            continue
        for name, field_id in fields.items():
            if n["id"].endswith(field_id) and n["text"].strip():
                rows[up].setdefault(name, n["text"].strip())
    return [rows[r] for r in order]


def collect_list(spec, nodes):
    """Every row of the list, scrolling until no new row shows (or the cap)."""
    limit = spec.get("max", 50)
    seen, out = set(), []
    for page in range(spec.get("max_scrolls", 10) + 1):
        fresh = 0
        for row in list_rows(nodes, spec):
            sig = tuple(row.get(f, "") for f in spec["fields"])
            if sig not in seen:
                seen.add(sig)
                out.append(row)
                fresh += 1
        if len(out) >= limit or (page and not fresh):
            break
        x, y1, y2 = spec.get("swipe", [540, 1900, 800])
        adb(["shell", "input", "swipe", str(x), str(y1), str(x), str(y2), "400"])
        time.sleep(1.5)
        nodes = dump_nodes()
    return out[:limit], len(out) >= limit


def collect_values(spec, nodes, variables):
    """The scalar values a finished screen carries (maps' ETA): slot name ->
    the matched node's text, or its description for a desc selector. A slot's
    selector may be a LIST: the first that resolves wins (the same slot reads
    both interface generations of an app - maps' ETA on the new trip cards and
    the old trip list). When the matched node's own text is blank, the first
    non-blank text among its descendants is the value (the trip card's id
    sits on a container). Missing slots are absent, never guessed. Same
    semantics as the Kotlin port in core/decision
    (ScreenMatcher.collectValues)."""
    out = {}
    for name, find in spec.get("fields", {}).items():
        selectors = find if isinstance(find, list) else [find]
        for one in selectors:
            el, err = resolve(one, nodes, variables)
            if el is None:
                print("  collect '{}': {}".format(name, err))
                continue
            el_idx = next((i for i, n in enumerate(nodes) if n is el), -1)
            if one.get("by") == "desc":
                value = el["desc"]
            else:
                value = el["text"]
                if not value.strip():
                    # the id may sit on a container: the value is in a descendant
                    for other in nodes:
                        up = other.get("parent", -1)
                        while up != -1 and up != el_idx:
                            up = nodes[up].get("parent", -1)
                        if up == el_idx and other["text"].strip():
                            value = other["text"]
                            break
            if value and value.strip():
                out[name] = value.strip()
                break
    return out


def run_mission(app_name, mission, threshold, max_steps, resume, approve):
    paths = app_paths(app_name)
    with open(paths["app"], encoding="utf-8") as handle:
        app = json.load(handle)
    rules = load_rules(paths["rules"])
    graph = load_graph(paths["graph"])
    evidence = os.path.join(os.path.dirname(paths["app"]), "evidence")
    _COLLECTED.clear()
    status, kind, variables, spec, reason = parse_mission(app, mission)
    print("=" * 72)
    print("APP: {} | MISSION: {!r}".format(app["name"], mission))
    if status == "NEEDS_USER":
        # Ambiguity goes to the model first; the model may ask the person.
        return result(
            "NEEDS_MODEL", "ambiguous prompt ({}); hand it to the model".format(reason)
        )
    if status != "OK":
        return result(status, reason)
    mode = derive_mode(app, mission, variables)
    if mode is not None:
        variables["mode"] = mode
        if mode == "unsupported":
            print(
                "  NOTE: the method clause is not a valid mode; the rules "
                "abstain and the model is asked"
            )
    if app.get("date_vars"):
        # The calendar's selectors are relative to the device date: fill the
        # ${...} templates the graph's identify/selectors reference.
        now = device_date()
        variables.update(
            {k: v for k, v in date_context(now).items() if k not in variables}
        )
        print("  date context: device date {}".format(now.isoformat()))
    if app.get("dates"):
        # The mission itself carries the dates: derive the templating tokens
        # the graph references (${startshort}, ${endmonthyear}, ...) and
        # refuse impossible ranges (end <= start, check-in in the past).
        problems = mission_dates(app, variables)
        if problems:
            return result(
                "NEEDS_MODEL",
                "unusable dates ({}); hand it to the model".format("; ".join(problems)),
            )
    task = engine_task(app, spec, mission, variables)
    # The label comes from the ENGINE task (masked): an address word like
    # 'Drive' in 'Ocean Drive' must not name the car mode on the evidence.
    label = mission_label(app, task, kind)
    prefix = app.get("evidence_prefix", "result")
    if "to" in variables and _EMAIL.match(variables["to"]):
        variables["to_address"] = variables["to"]
    sends = "send" in words(mission)
    verify = app.get("verify_send") if sends else None
    ckpt_path = checkpoint_path(app_name, mission)
    checkpoint = load_checkpoint(ckpt_path) if approve else None
    before = None

    print(
        "  kind={} label={} vars={} | threshold={:.0%} | max steps={}".format(
            kind, label, variables, threshold, max_steps
        )
    )
    print("  engine task: {!r}".format(task))
    for var, note in app.get("out_of_scope_vars", {}).items():
        if variables.get(var):
            print("  NOTE: {}={!r} detected; {}".format(var, variables[var], note))

    if resume:
        nodes = dump_nodes()
        print("[setup] --resume: continuing from the current screen")
    else:
        nodes = ensure_home(app, graph, variables)
    if approve:
        if checkpoint and checkpoint.get("to_address"):
            variables["to_address"] = checkpoint["to_address"]
        ok, why = approval_allowed(checkpoint, identify(nodes, graph, variables))
        if not ok:
            return result("NEEDS_USER", why)
        before = checkpoint.get("sent_before")
    elif verify and not resume:
        print(
            "[setup] reading Sent before anything is written (proof of sending later)"
        )
        before = search_snapshot(app, graph, verify, variables)
        if before is None:
            return result("FAILED", "could not read the Sent search before composing")
        print("  {} matching row(s) in Sent now".format(len(before)))
        nodes = dump_nodes()
    # The mission starts from the ACTUAL screen, never from an assumed root:
    # identify the current state before planning the first step. An unknown
    # screen (one matching no state in the graph) fails the run outright --
    # planning from a guessed state only re-taps controls that are not there.
    current = identify(nodes, graph, variables)
    if current is None:
        raise SystemExit(
            "[setup] FAIL: the current screen matches no state in the {} "
            "graph; the mission cannot start (reset the app or capture the "
            "screen first)".format(app["name"])
        )
    print(
        "[setup] starting from state {} ({})".format(
            current, graph.states[current].label
        )
    )
    calls = [current]
    actions = 0
    repeats = {}  # (from, to, action) -> times it did not lead where expected
    state_seen = None
    state_since = time.time()

    def reached(state, how):
        outcome = app.get("outcomes", {}).get(state)
        screenshot(os.path.join(evidence, "{}_{}.png".format(prefix, label)))
        if outcome:
            return result(
                outcome, "{} at {} ({})".format(how, state, graph.states[state].label)
            )
        print(
            "  {} actions executed, all derived from the anchor inputs "
            "(apps/{}/rules.json + graph.json)".format(actions, app_name)
        )
        spec = app.get("collect")
        if spec and state in spec.get("states", []):
            rows, capped = collect_list(spec, dump_nodes())
            print(
                "  {} item(s){}:".format(
                    len(rows), " (the first {})".format(len(rows)) if capped else ""
                )
            )
            for i, row in enumerate(rows, 1):
                print(
                    "   {:>2}. {}".format(
                        i, " | ".join(row.get(f, "") for f in spec["fields"])
                    )
                )
            return result(
                "SUCCESS",
                "{} at {} ({}); listed {} item(s){}".format(
                    how,
                    state,
                    graph.states[state].label,
                    len(rows),
                    ", more not read" if capped else "",
                ),
            )
        values = app.get("collect_value")
        if values and state in values.get("states", []):
            found = collect_values(values, dump_nodes(), variables)
            _COLLECTED.update(found)
            if found:
                print(
                    "  collected: {}".format(
                        ", ".join(
                            "{}={}".format(k, v) for k, v in sorted(found.items())
                        )
                    )
                )
            return result(
                "SUCCESS",
                "{} at {} ({}); collected {}".format(
                    how,
                    state,
                    graph.states[state].label,
                    " + ".join("{}={}".format(k, v) for k, v in sorted(found.items()))
                    or "nothing",
                ),
            )
        return result(
            "SUCCESS", "{} at {} ({})".format(how, state, graph.states[state].label)
        )

    def delegated(state, why="the rules have no confident plan for this state"):
        screenshot(os.path.join(evidence, "delegated_{}.png".format(label)))
        return result(
            "NEEDS_MODEL",
            "engine abstained at {} ({}): {}; hand this step to the model".format(
                state, graph.states[state].label if state in graph.states else "?", why
            ),
        )

    for step in range(1, max_steps + 1):
        nodes = dump_nodes()  # fresh dump: the app may have moved on its own
        if dismiss_environment_modals(nodes):
            nodes = dump_nodes()
        # Trust the tracked state while its landmarks still hold (some screens
        # look alike); a strictly higher-priority match wins.
        actual = resolve_actual(nodes, graph, current, variables)
        print(
            "\n[step {}] actual state: {} ({})".format(
                step,
                actual,
                graph.states[actual].label if actual in graph.states else "?",
            )
        )
        if actual != current:
            print(
                "  NOTE: app state changed to {} (tracked {}); replanning "
                "from actual".format(actual, current)
            )
            current = actual
            calls.append(actual)
        if current not in graph.states:
            raise SystemExit(
                "[step {}] FAIL: the screen matches no state in the {} graph "
                "(identified {}); the anchors must not plan from an unknown "
                "screen; discuss".format(step, app["name"], current)
            )
        # One state may not stay on screen forever. A control that was never
        # pressed (Enter), a spinner, or a window that never appeared would
        # otherwise sit here until the step budget runs out. The clock starts
        # when the state is first seen and resets as soon as it changes.
        if current != state_seen:
            state_seen = current
            state_since = time.time()
        elif time.time() - state_since >= STATE_TIMEOUT_SECONDS:
            screenshot(
                os.path.join(evidence, "timeout_step{}_{}.png".format(step, label))
            )
            raise SystemExit(
                "[step {}] FAIL: state {} ({}) stayed on screen for {:.0f} "
                "seconds with no progress; the anchor stopped instead of "
                "waiting. Look at the screenshot and the screen: a control "
                "that needs Enter (or a different action) was probably never "
                "pressed".format(
                    step, current, graph.states[current].label,
                    STATE_TIMEOUT_SECONDS,
                )
            )
        options = {t.to for t in graph.states[current].transitions} | {FINISH}
        case = DecisionCase(
            task=task,
            question="",
            calls=tuple(calls),
            options=frozenset(options),
            kind=kind,
        )
        pred = predict(case, rules, threshold)
        matched = (
            ", ".join(
                "{} p={:.0%}".format(r.rule_id, r.probability) for r in pred.matched
            )
            or "(none)"
        )
        print(
            "  engine from {}: matched {} -> {}".format(current, matched, pred.chosen)
        )
        if pred.ask_model:
            return delegated(current)
        nxt = pred.chosen
        print("  predicted next: {} ({:.0%})".format(nxt, pred.confidence))
        if nxt == FINISH:
            if finish_accepted(app, graph, current, variables, calls, kind):
                return reached(current, "goal reached")
            if kind in app.get("require_final_kinds", ()):
                raise SystemExit(
                    "FAIL: finish decided at non-final state {} ({})".format(
                        current, graph.states[current].label
                    )
                )
            mode_terminals = app.get("mode_terminals")
            if mode_terminals and kind in app.get("mode_terminal_kinds", ("navigate",)):
                if current not in mode_terminals.get(
                    variables.get("mode", "default"), ()
                ):
                    raise SystemExit(
                        "FAIL: finish decided at unexpected state {} for mode "
                        "{}".format(current, variables.get("mode", "default"))
                    )
                raise SystemExit(
                    "FAIL: route terminal {} reached but the destination was "
                    "never typed (calls: {}) - the route on screen is not the "
                    "requested one; discuss".format(current, calls)
                )
            raise SystemExit(
                "FAIL: finish decided at unexpected state {}".format(current)
            )
        # Several transitions may lead to the chosen state (e.g. tap the
        # suggestion, else press Enter): try them in the graph's order and take
        # the first whose control is on screen.
        candidates = [t for t in graph.states[current].transitions if t.to == nxt]
        tr, el, misses = None, None, []
        for cand in candidates:
            if cand.needs_review:
                raise SystemExit(
                    "FAIL: transition {} -> {} flagged needs_review ({})".format(
                        current, nxt, cand.review_reason
                    )
                )
            if cand.op == "click" and cand.find and cand.find.get("by") == "recipient":
                el, address, err = resolve_recipient(
                    nodes, fill(cand.find["value"], variables)
                )
                if el is None:
                    return delegated(current, "recipient is ambiguous: {}".format(err))
                variables["to_address"] = address
                print("  recipient resolved to {}".format(address))
            elif cand.op == "set_text" and not cand.find:
                # the field is focused on open (Gmail's To/Subject/Body): type
                # into it directly, no selector to resolve
                el = None
            elif cand.op in ("click", "set_text"):
                el, err = resolve(cand.find, nodes, variables)
                if el is None:
                    misses.append(
                        "{} ({})".format(fill(cand.target, variables)[:40], err)
                    )
                    continue
            tr = cand
            break
        if tr is None and misses:
            # the screen can still be settling right after the previous step
            # (a form mid-load): poll briefly and retry the candidates before
            # handing the step over
            deadline = time.time() + 10.0
            while tr is None and time.time() < deadline:
                time.sleep(2.5)
                nodes = dump_nodes()
                if dismiss_environment_modals(nodes):
                    nodes = dump_nodes()
                misses = []
                for cand in candidates:
                    if cand.needs_review:
                        continue
                    if (
                        cand.op == "click"
                        and cand.find
                        and cand.find.get("by") == "recipient"
                    ):
                        el, address, err = resolve_recipient(
                            nodes, fill(cand.find["value"], variables)
                        )
                        if el is None:
                            continue
                        variables["to_address"] = address
                    elif cand.op == "set_text" and not cand.find:
                        # the field is focused on open: type into it directly
                        el = None
                    elif cand.op in ("click", "set_text"):
                        el, err = resolve(cand.find, nodes, variables)
                        if el is None:
                            misses.append(
                                "{} ({})".format(fill(cand.target, variables)[:40], err)
                            )
                            continue
                    tr = cand
                    break
        if tr is None:
            return delegated(
                current,
                "no way to reach {} is on screen: {}".format(nxt, "; ".join(misses)),
            )
        if misses:
            print("  not on screen, skipped: {}".format("; ".join(misses)))
        print("  action: {} | {}".format(tr.op, fill(tr.target, variables)[:64]))
        if tr.approval:
            # destructive (e.g. delete): never without a person's yes
            screenshot(os.path.join(evidence, "approval_{}.png".format(label)))
            if not ask_approval(tr, nodes, approve):
                save_checkpoint(
                    ckpt_path,
                    {
                        "app": app_name,
                        "mission": mission,
                        "state": current,
                        "status": "awaiting_approval",
                        "to_address": variables.get("to_address"),
                        "sent_before": before,
                    },
                )
                return result(
                    "NEEDS_APPROVAL",
                    "stopped at {} ({}); nothing was done. Look at "
                    "the screen, then re-run with --resume --approve".format(
                        current, graph.states[current].label
                    ),
                )
        if tr.outward:
            # outward (e.g. Send): never without a person's yes - the draft on
            # screen is what the person reviews - and the send must be proven
            # by the Sent snapshot afterwards (same as the Kotlin anchor).
            screenshot(os.path.join(evidence, "send_ask_{}.png".format(label)))
            if not ask_approval(tr, nodes, approve):
                save_checkpoint(
                    ckpt_path,
                    {
                        "app": app_name,
                        "mission": mission,
                        "state": current,
                        "status": "awaiting_approval",
                        "to_address": variables.get("to_address"),
                        "sent_before": before,
                    },
                )
                return result(
                    "NEEDS_APPROVAL",
                    "stopped at {} ({}); the send was not approved, nothing "
                    "was sent. Look at the draft, then re-run with --resume "
                    "--approve".format(current, graph.states[current].label),
                )
            if verify and before is None:
                return result(
                    "NEEDS_USER",
                    "no Sent snapshot from before the draft, so a "
                    "send could not be proven; start a fresh run",
                )
            ckpt = save_checkpoint(
                ckpt_path,
                {
                    "app": app_name,
                    "mission": mission,
                    "state": current,
                    "status": "sending",
                    "to_address": variables.get("to_address"),
                    "sent_before": before,
                },
            )
            note = execute(tr, el, nodes, variables)
            actions += 1
            print("  executed: {}".format(note))
            if not verify:
                save_checkpoint(ckpt_path, dict(ckpt, status="done"))
                return result(
                    "UNCONFIRMED",
                    "outward action executed; this app has no proof check",
                )
            time.sleep(4)
            deadline = time.time() + verify.get("timeout_s", 30)
            while time.time() < deadline:
                after = search_snapshot(app, graph, verify, variables)
                print("  Sent check: {} matching row(s)".format(len(after or [])))
                if send_proven(before, after):
                    save_checkpoint(ckpt_path, dict(ckpt, status="sent"))
                    screenshot(
                        os.path.join(evidence, "{}_{}.png".format(prefix, label))
                    )
                    return result("SUCCESS", "sent, and the mail is in Sent")
                time.sleep(3)
            save_checkpoint(ckpt_path, dict(ckpt, status="unconfirmed"))
            return result(
                "UNCONFIRMED",
                "Send was tapped, but Sent does not show the mail; "
                "check the Outbox before trying again (nothing will be re-sent)",
            )
        note = execute(tr, el, nodes, variables)
        actions += 1
        print("  executed: {}".format(note))
        if tr.wait_ms:
            # slow screens (webviews) settle lazily: poll until the expected
            # state's landmarks hold or the transition's budget is spent
            deadline = time.time() + tr.wait_ms / 1000.0
            while time.time() < deadline:
                time.sleep(min(3.0, max(0.2, deadline - time.time())))
                nodes = dump_nodes()
                if dismiss_environment_modals(nodes):
                    nodes = dump_nodes()
                if resolve_actual(nodes, graph, nxt, variables) == nxt:
                    break
        else:
            time.sleep(WAIT_AFTER.get(tr.op, 2.5))
            nodes = dump_nodes()
            if dismiss_environment_modals(nodes):
                nodes = dump_nodes()
        if any(n["text"] in app.get("error_texts", []) for n in nodes):
            screenshot(
                os.path.join(evidence, "failure_step{}_{}.png".format(step, label))
            )
            raise SystemExit(
                "[step {}] FAIL: app error dialog on screen; discuss".format(step)
            )
        # verify the EXPECTED state: accept it while its landmarks hold
        # (identical-looking screens are disambiguated by the plan, not by
        # the pixels alone); a strictly higher-priority match wins
        actual_next = resolve_actual(nodes, graph, nxt, variables)
        if actual_next != nxt and tr.op == "set_text":
            # the suggestion list can lag the typed text; give it one more
            # chance before treating it as a divergence
            time.sleep(2.5)
            nodes = dump_nodes()
            if dismiss_environment_modals(nodes):
                nodes = dump_nodes()
            actual_next = resolve_actual(nodes, graph, nxt, variables)
        if (
            actual_next != nxt
            and tr.op == "click"
            and tr.find
            and tr.find.get("by") != "recipient"
        ):
            # the screen can still be settling when the selector was
            # resolved; retry once -- but ONLY when the fresh dump still
            # shows the pre-click state. A screen that already moved
            # somewhere else must not be blindly re-clicked (re-tapping a
            # toggle like 'Swap start and destination' would undo it).
            time.sleep(2.5)
            nodes = dump_nodes()
            if dismiss_environment_modals(nodes):
                nodes = dump_nodes()
            if resolve_actual(nodes, graph, current, variables) == current:
                retry_node, _ = resolve(tr.find, nodes, variables)
                if retry_node is not None:
                    note = execute(tr, retry_node, nodes, variables)
                    actions += 1
                    print("  retried: {}".format(note))
                    time.sleep((tr.wait_ms / 1000.0 if tr.wait_ms else 4.0))
                    nodes = dump_nodes()
                    if dismiss_environment_modals(nodes):
                        nodes = dump_nodes()
                    actual_next = resolve_actual(nodes, graph, nxt, variables)
        if actual_next != nxt:
            if actual_next in graph.states and finish_accepted(
                app, graph, actual_next, variables, calls, kind
            ):
                return reached(actual_next, "terminal state reached")
            # count across the whole run: an A -> B -> A loop repeats too
            sig = (current, nxt, note)
            repeats[sig] = repeats.get(sig, 0) + 1
            if repeats[sig] >= 2:
                screenshot(
                    os.path.join(evidence, "failure_step{}_{}.png".format(step, label))
                )
                raise SystemExit(
                    "[step {}] FAIL: same action repeated with no state "
                    "change ({}); discuss".format(step, sig)
                )
            probe = None
            if actual_next in graph.states:
                probe = predict(
                    DecisionCase(
                        task=task,
                        question="",
                        kind=kind,
                        calls=tuple(calls + [actual_next]),
                        options=frozenset(
                            {t.to for t in graph.states[actual_next].transitions}
                            | {FINISH}
                        ),
                    ),
                    rules,
                    threshold,
                )
            if probe is not None and not probe.ask_model:
                print(
                    "  NOTE: actual state {} differs from predicted {}; continuing "
                    "from actual (engine can plan from it: {})".format(
                        actual_next, nxt, probe.chosen
                    )
                )
                current = actual_next
                calls.append(actual_next)
                continue
            if probe is not None and probe.ask_model:
                return delegated(actual_next)
            screenshot(
                os.path.join(evidence, "failure_step{}_{}.png".format(step, label))
            )
            raise SystemExit(
                "[step {}] FAIL: actual state {} differs from predicted {} "
                "and the engine cannot plan from it; discuss".format(
                    step, actual_next, nxt
                )
            )
        print("  verified: actual state matches predicted {}".format(nxt))
        # A VERIFIED transition only ends the mission at a state the gate
        # accepts (maps: s49 trip card, s64 results list; the s8-typed and
        # per-mode gates still apply) -- non-final route screens keep the
        # plan running (e.g. s10 -> r15 -> s49).
        if graph.states[nxt].final and finish_accepted(
            app, graph, nxt, variables, calls, kind
        ):
            return reached(nxt, "terminal state reached")
        current = nxt
        calls.append(current)
    raise SystemExit("FAIL: max steps ({}) reached".format(max_steps))


def main():
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument(
        "mission", help="the user prompt, e.g. 'navigate from A to B by car'"
    )
    parser.add_argument("--app", default="maps", help="app data folder under apps/")
    parser.add_argument("--threshold", type=float, default=0.2)
    parser.add_argument("--max-steps", type=int, default=25)
    parser.add_argument(
        "--resume",
        action="store_true",
        help="do not reset the app; continue from the current screen",
    )
    parser.add_argument(
        "--approve",
        action="store_true",
        help="a person has looked at the draft this mission stopped on and "
        "approves that one action (needs --resume)",
    )
    args = parser.parse_args()
    if not 0.0 <= args.threshold <= 1.0:
        parser.error("--threshold must be in [0, 1]")
    if args.approve and not args.resume:
        parser.error(
            "--approve only approves a draft a person has already seen: run the "
            "mission first, look at the draft, then use --resume --approve"
        )
    raise SystemExit(
        run_mission(
            args.app,
            args.mission,
            args.threshold,
            args.max_steps,
            args.resume,
            args.approve,
        )
    )


if __name__ == "__main__":
    main()
