#!/usr/bin/env python3
"""Replay decision anchors against a live Android device or emulator via adb.

App-generic: everything app-specific lives in apps/<app>/ (rules.json,
graph.json, app.json). Everything the driver does is derived from those
inputs:
  - the next state comes from the rules,
  - the concrete action comes from the graph transition: op + selector /
    text / key,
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
    python anchor_replay.py --app gmail "send an email to <to> with subject <subject> saying <body>"
    python anchor_replay.py --app gmail --resume --approve "send an email to ..."
    python anchor_replay.py --app gmail "find the email from <sender>"
"""
import argparse
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

from anchor_decisions_demo import (DecisionCase, FINISH, app_paths, load_graph,
                                   load_rules, predict, words)

HERE = os.path.dirname(os.path.abspath(__file__))
REMOTE_DUMP = "/sdcard/anchor_ui.xml"
LOCAL_DUMP = os.path.join(os.environ.get("TEMP", "/tmp"), "anchor_ui.xml")
WAIT_AFTER = {"click": 4.0, "set_text": 2.0, "press": 3.0}
KEYCODES = {"ENTER": "66", "BACK": "4", "TAB": "61"}
_VAR = re.compile(r"\$\{(\w+)\}")


def fill(text, variables):
    """Substitute ${name} placeholders with mission values."""
    return _VAR.sub(lambda m: variables.get(m.group(1), m.group(0)), text or "")

def adb(args, timeout=60):
    res = subprocess.run(["adb"] + args, capture_output=True, text=True,
                         timeout=timeout)
    if res.returncode != 0:
        raise SystemExit("adb {} failed: {}".format(" ".join(args), res.stderr.strip()))
    return res


def dump_nodes():
    last = ""
    for attempt in range(6):
        try:
            res = subprocess.run(
                ["adb", "shell", "uiautomator", "dump", REMOTE_DUMP],
                capture_output=True, text=True, timeout=20)
        except subprocess.TimeoutExpired:
            last = "uiautomator dump timed out"
            subprocess.run(["adb", "shell", "input", "keyevent", "224"],
                           capture_output=True, timeout=60)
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
        subprocess.run(["adb", "shell", "input", "keyevent", "224"],
                       capture_output=True, timeout=60)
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
        nodes.append({
            "id": elem.attrib.get("resource-id", ""),
            "text": elem.attrib.get("text", ""),
            "desc": elem.attrib.get("content-desc", ""),
            "bounds": elem.attrib.get("bounds", ""),
            "clickable": elem.attrib.get("clickable", "") == "true",
            "focused": elem.attrib.get("focused", "") == "true",
            "parent": parent_idx,
        })
        for child in elem:
            walk(child, idx)

    walk(tree.getroot(), -1)
    return nodes


def screenshot(path):
    res = subprocess.run(["adb", "exec-out", "screencap", "-p"],
                         capture_output=True)
    if res.returncode != 0:
        print("  [evidence] screenshot failed: {}".format(res.stderr.decode(
            "utf-8", "replace").strip()))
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


def resolve(find, nodes, variables):
    """Resolve a selector against the live dump; (node, error)."""
    if not find:
        return None, "transition has no selector"
    value = fill(find["value"], variables)
    field = {"resource-id": "id", "text": "text", "desc": "desc"}[find["by"]]
    match = find.get("match", "exact")
    if match == "exact":
        hits = [n for n in nodes if n[field] == value]
    elif match == "prefix":
        hits = [n for n in nodes if n[field].startswith(value)]
    elif match == "icontains":
        hits = [n for n in nodes if value and value.lower() in n[field].lower()]
    else:  # contains
        hits = [n for n in nodes if value and value in n[field]]
    within = find.get("within_ids")
    if within:  # only nodes with one of these ids (e.g. a result's sender/subject)
        hits = [n for n in hits if any(n["id"].endswith(i) for i in within)]
    idx = find.get("child_index")
    if idx is not None:
        hits = hits[idx:idx + 1] if len(hits) > idx else []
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
        name = next((n for n in nodes if n["parent"] == method["parent"]
                     and n["id"].endswith("peoplekit_listview_contact_name")), None)
        name_text = name["text"] if name else ""
        address = method["text"].strip()
        if by_email:
            if address.lower() == wanted.lower():
                hits.append((method, address))
        elif (name_text.strip().lower() == wanted.lower() and name_text != ADD_RECIPIENT
              and _EMAIL.match(address)):
            hits.append((method, address))
    distinct = sorted({a.lower() for _, a in hits})
    if not hits:
        return None, None, "no suggestion is exactly {!r}".format(wanted)
    if len(distinct) > 1:
        return None, None, "{!r} matches several addresses: {}".format(wanted, ", ".join(distinct))
    return hits[0][0], hits[0][1], None


def signature_ratio(sid, nodes, graph):
    st = graph.states[sid]
    if not st.resource_ids:
        return 0.0
    live = {n["id"] for n in nodes if n["id"]}
    return len(live & set(st.resource_ids)) / len(st.resource_ids)


def landmarks_hold(identify, nodes, variables):
    """All conditions of a state's 'identify' list must hold."""
    all_nodes = nodes
    for cond in identify:
        kind = cond["kind"]
        raw = cond["value"]
        values = [fill(v, variables) for v in (raw if isinstance(raw, list) else [raw])]
        # "id" ties a text condition to one field (e.g. the search box), so
        # the same words elsewhere on screen (recent searches) do not count
        nodes = ([n for n in all_nodes if n["id"].endswith(cond["id"])]
                 if cond.get("id") else all_nodes)
        if kind == "clickable_desc":
            ok = any(n["clickable"] and n["desc"] == v for n in nodes for v in values)
        elif kind == "desc":
            ok = any(n["desc"] == v for n in nodes for v in values)
        elif kind == "desc_prefix":
            ok = any(n["desc"].startswith(v) for n in nodes for v in values)
        elif kind == "desc_has_address":
            # the exact address, not a substring: "a@b.com" must not match
            # "dana@b.com"
            ok = any(v and v.lower() in addresses(n["desc"]) for n in nodes for v in values)
        elif kind == "exactly_one_id":
            ok = all(sum(1 for n in nodes if n["id"].endswith(v)) == 1 for v in values)
        elif kind == "text_squashed":
            ok = any(v and squash(n["text"]) == squash(v) for n in nodes for v in values)
        elif kind in ("text", "text_any"):
            ok = any(n["text"] == v for n in nodes for v in values)
        elif kind == "text_prefix":
            ok = any(n["text"].startswith(v) for n in nodes for v in values)
        elif kind == "text_contains":
            ok = any(v and v.lower() in n["text"].lower() for n in nodes for v in values)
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
            ok = any(n["id"].endswith(v) and n["focused"] for n in nodes for v in values)
        elif kind == "none_focused_id":
            ok = not any(n["id"].endswith(v) and n["focused"] for n in nodes for v in values)
        else:
            ok = False
        if not ok:
            return False
    return True


def identify(nodes, graph, variables):
    """Identify the ACTUAL state: priority-ordered graph landmarks, then
    signature overlap as fallback."""
    candidates = sorted(
        [(st.identify_priority, sid) for sid, st in graph.states.items()
         if st.identify and st.identify_priority],
        reverse=True)
    for _, sid in candidates:
        if landmarks_hold(graph.states[sid].identify, nodes, variables):
            return sid
    best, ratio = None, 0.0
    for sid in graph.states:
        r = signature_ratio(sid, nodes, graph)
        if r > ratio:
            best, ratio = sid, r
    return best


def dismiss_environment_modals(nodes):
    """One-time system dialogs are device setup, not navigation.

    Dismiss them (Play Services location consent, ANR "isn't responding")
    and return True when something was dismissed.
    """
    if any(n["id"].endswith("com.google.android.gms:id/message") for n in nodes) \
            or any(n["text"] == "Turn on" and n["clickable"] for n in nodes):
        buttons = [n for n in nodes
                   if n["text"] == "Turn on" and n["clickable"]
                   or n["desc"] == "Turn on" and n["clickable"]]
        if buttons:
            x, y = center(buttons[0]["bounds"])
            adb(["shell", "input", "tap", str(x), str(y)])
            print("  [environment] dismissed the location-consent dialog (Turn on)")
            time.sleep(3)
            return True
    if any("isn't responding" in n["text"] for n in nodes):
        buttons = [n for n in nodes if n["text"] == "Wait" and n["clickable"]]
        if buttons:
            x, y = center(buttons[0]["bounds"])
            adb(["shell", "input", "tap", str(x), str(y)])
            print("  [environment] dismissed an ANR dialog (Wait)")
            time.sleep(3)
            return True
    return False


def ensure_home(app, graph, variables):
    """Get the app to its home state, resetting the app if needed."""
    home = app["home_state"]
    nodes = dump_nodes()
    if identify(nodes, graph, variables) == home:
        print("[setup] at {}".format(home))
        return nodes
    print("[setup] screen identified as {}; resetting {}".format(
        identify(nodes, graph, variables), app["name"]))
    adb(["shell", "am", "force-stop", app["package"]])
    time.sleep(2)
    adb(["shell", "monkey", "-p", app["package"],
         "-c", "android.intent.category.LAUNCHER", "1"])
    time.sleep(8)
    in_app = app["package"] + ":id/"
    for _ in range(5):  # the app may restore its last screen; back out of it
        nodes = dump_nodes()
        if dismiss_environment_modals(nodes):
            nodes = dump_nodes()
        if identify(nodes, graph, variables) == home:
            print("[setup] at {}".format(home))
            return nodes
        if not any(n["id"].startswith(in_app) for n in nodes):
            # still loading, or BACK left the app: (re)launch it, never back
            # out of whatever else is on screen
            adb(["shell", "monkey", "-p", app["package"],
                 "-c", "android.intent.category.LAUNCHER", "1"])
            time.sleep(4)
            continue
        adb(["shell", "input", "keyevent", "4"])
        time.sleep(2)
    raise SystemExit(
        "[setup] FAIL: could not reach {} home (identified {}); "
        "discuss how to reset manually".format(app["name"], identify(nodes, graph, variables)))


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
        x, y = center(target["bounds"])
        adb(["shell", "input", "tap", str(x), str(y)])
        return "tap ({}, {})".format(x, y)
    if tr.op == "set_text":
        text = fill(tr.text, variables)
        # adb input text: spaces as %s; shell metacharacters escaped
        escaped = re.sub(r"([\\'\"`$&|;<>()!*?~#])", r"\\\1", text).replace(" ", "%s")
        adb(["shell", "input", "text", escaped])
        return "input text {!r}".format(text)
    if tr.op == "press":
        keycode = KEYCODES.get(tr.key, tr.key)
        adb(["shell", "input", "keyevent", str(keycode)])
        return "keyevent {}".format(tr.key)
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
        return "{} {!r} is neither an email address nor a contact name".format(name, value)
    if '"' in value:
        return "{} contains a double quote".format(name)
    if kind in ("text", "email", "recipient"):
        if not _TYPABLE.match(value):
            return "{} has characters that cannot be typed (English text only)".format(name)
        if "%" in value:
            return "{} contains '%', which adb typing changes".format(name)
        if len(value) > 500:
            return "{} is longer than 500 characters".format(name)
    return None


def parse_mission(app, mission):
    """Read the prompt with the app's mission patterns.

    Returns (status, kind, variables, reason), never raises:
      - OK          the prompt matched one pattern and every field is valid;
      - NEEDS_USER  it matched, but a value is ambiguous or invalid: the anchors
                    do not act on a guess. run_mission hands it to the model
                    first (anchor -> model -> person); only the model asks;
      - NEEDS_MODEL no pattern matched: the rules do not cover this prompt.
    A pattern may list "unique_words": each must appear exactly once outside
    quoted text, otherwise the split between fields is ambiguous (e.g. the
    subject itself contains "saying").
    """
    # tabs and runs of spaces are layout, not content (AitW prompts carry tabs)
    text = " ".join(mission.split())
    if not _TYPABLE.match(text):
        return "NEEDS_USER", None, {}, "only English text is supported"
    for spec in app["missions"]:
        m = re.match(spec["pattern"], text, re.I)
        if not m:
            continue
        kind = spec.get("kind", "mission")
        unquoted = re.sub(r'"[^"]*"', " ", text)
        tokens = words(unquoted)
        for word in spec.get("unique_words", []):
            count = tokens.count(word)
            if count != 1:
                return ("NEEDS_USER", kind, {},
                        "the word {!r} appears {} times, so the fields cannot be "
                        "split safely; put the values in quotes".format(word, count))
        variables = {k: v.strip() for k, v in m.groupdict().items() if v is not None}
        problems = [p for p in (check_field(k, variables.get(k, ""), t)
                                for k, t in spec.get("fields", {}).items()) if p]
        # a "choice" field names one of a few screens (e.g. a folder): map the
        # words of the prompt to the name the app shows
        for field, choices in spec.get("choices", {}).items():
            said = variables.get(field, "").lower()
            if said:
                if said in choices:
                    variables[field] = choices[said]
                else:
                    problems.append("{} {!r} is not one of {}".format(
                        field, variables[field], ", ".join(sorted(set(choices.values())))))
        if problems:
            return "NEEDS_USER", kind, variables, "; ".join(problems)
        return "OK", kind, variables, ""
    return ("NEEDS_MODEL", None, {},
            "the prompt matches none of the {} patterns".format(app["name"]))


def mission_label(app, mission, kind):
    tokens = set(words(mission))
    for label, cues in app.get("label_cues", {}).items():
        if any(c in tokens for c in cues):
            return label
    return kind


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
    "SUCCESS": 0,         # goal reached and, for a send, proven in Sent
    "FAILED": 1,          # the app did something unexpected; see the message
    "NEEDS_MODEL": 3,     # the rules have no confident plan: hand over to a model
    "NEEDS_APPROVAL": 4,  # stopped before an outward action; nothing was sent
    "NEEDS_USER": 5,      # an approval cannot go ahead (no checkpoint): the person decides
    "UNCONFIRMED": 6,     # Send was tapped but Sent does not show it (yet)
    "NOT_FOUND": 7,       # e.g. the search has no matches
}


def result(status, detail):
    print("\nRESULT: {} - {}".format(status, detail))
    return STATUS_CODES[status]


# ---------------------------------------------------------------------------
# Approval checkpoint: one reviewed draft, one send
# ---------------------------------------------------------------------------

def checkpoint_path(app_name, mission):
    import hashlib
    key = hashlib.sha1("{}|{}".format(app_name, " ".join(mission.lower().split()))
                       .encode("utf-8")).hexdigest()[:16]
    return os.path.join(os.path.dirname(app_paths(app_name)["app"]), ".runs", key + ".json")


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
        return False, ("no draft was reviewed for this mission: run it without "
                       "--approve first, look at the draft, then approve")
    if checkpoint.get("status") != "awaiting_approval":
        return False, ("this mission's draft is already '{}' (since {}); nothing was "
                       "done. Start a new run to send again".format(
                           checkpoint.get("status"), checkpoint.get("updated")))
    if checkpoint.get("state") != current_state:
        return False, ("the screen is {}, not the reviewed draft ({}); nothing was "
                       "done".format(current_state, checkpoint.get("state")))
    return True, ""


# ---------------------------------------------------------------------------
# Send proof: compare the matching rows in Sent before and after
# ---------------------------------------------------------------------------

def sent_rows(nodes, row_text_id, row_text):
    """Fingerprint of the result rows whose subject is exactly `row_text`.

    Gmail groups same-subject mails into one conversation, so a new send may
    update a row (time, snippet, count) instead of adding one: compare the
    rows' whole text, not their number.
    """
    rows = []
    for n in nodes:
        if n["id"].endswith(row_text_id) and n["text"] == row_text:
            idx = n["parent"]
            while idx != -1 and not nodes[idx]["clickable"]:
                idx = nodes[idx]["parent"]
            if idx != -1:
                rows.append(nodes[idx]["text"] or nodes[idx]["desc"])
    return sorted(rows)


def send_proven(before, after):
    return before is not None and bool(after) and after != before


def search_snapshot(app, graph, spec, variables):
    """From the inbox: search Sent, read the matching rows, go back. None on failure."""
    query = fill(spec["query"], variables)
    local = dict(variables, query=query)
    path = spec.get("path", ["s1", "s10", "s11"])
    results_state = spec.get("results", "s12")
    empty_state = spec.get("empty", "s14")
    nodes = dump_nodes()
    if identify(nodes, graph, local) != path[0]:
        adb(["shell", "input", "keyevent", "4"])
        time.sleep(2)
        nodes = dump_nodes()
        if identify(nodes, graph, local) != path[0]:
            return None
    for here, there in zip(path, path[1:] + [results_state]):
        tr = next((t for t in graph.states[here].transitions if t.to == there), None)
        if tr is None:
            return None
        el = None
        if tr.op == "click":
            el, _ = resolve(tr.find, nodes, local)
            if el is None:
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
        print("  [verify] search ended on {}, not results".format(found))
        return None
    rows = (sent_rows(nodes, spec["row_text_id"], fill(spec["row_text"], variables))
            if found == results_state else [])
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
            adb(["shell", "monkey", "-p", app["package"],
                 "-c", "android.intent.category.LAUNCHER", "1"])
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


def run_mission(app_name, mission, threshold, max_steps, resume, approve):
    paths = app_paths(app_name)
    with open(paths["app"], encoding="utf-8") as handle:
        app = json.load(handle)
    rules = load_rules(paths["rules"])
    graph = load_graph(paths["graph"])
    evidence = os.path.join(os.path.dirname(paths["app"]), "evidence")
    status, kind, variables, reason = parse_mission(app, mission)
    print("=" * 72)
    print("APP: {} | MISSION: {!r}".format(app["name"], mission))
    if status == "NEEDS_USER":
        # Ambiguity goes to the model first; the model may ask the person.
        return result("NEEDS_MODEL", "ambiguous prompt ({}); hand it to the model".format(reason))
    if status != "OK":
        return result(status, reason)
    label = mission_label(app, mission, kind)
    prefix = app.get("evidence_prefix", "result")
    if "to" in variables and _EMAIL.match(variables["to"]):
        variables["to_address"] = variables["to"]
    sends = "send" in words(mission)
    verify = app.get("verify_send") if sends else None
    ckpt_path = checkpoint_path(app_name, mission)
    checkpoint = load_checkpoint(ckpt_path) if approve else None
    before = None

    print("  kind={} label={} vars={} | threshold={:.0%} | max steps={}".format(
        kind, label, variables, threshold, max_steps))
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
        print("[setup] reading Sent before anything is written (proof of sending later)")
        before = search_snapshot(app, graph, verify, variables)
        if before is None:
            return result("FAILED", "could not read the Sent search before composing")
        print("  {} matching row(s) in Sent now".format(len(before)))
        nodes = dump_nodes()
    current = identify(nodes, graph, variables)
    calls = [current]
    actions = 0
    repeats = {}  # (from, to, action) -> times it did not lead where expected

    def reached(state, how):
        outcome = app.get("outcomes", {}).get(state)
        screenshot(os.path.join(evidence, "{}_{}.png".format(prefix, label)))
        if outcome:
            return result(outcome, "{} at {} ({})".format(how, state, graph.states[state].label))
        print("  {} actions executed, all derived from the anchor inputs "
              "(apps/{}/rules.json + graph.json)".format(actions, app_name))
        spec = app.get("collect")
        if spec and state in spec.get("states", []):
            rows, capped = collect_list(spec, dump_nodes())
            print("  {} item(s){}:".format(len(rows), " (the first {})".format(len(rows)) if capped else ""))
            for i, row in enumerate(rows, 1):
                print("   {:>2}. {}".format(i, " | ".join(row.get(f, "") for f in spec["fields"])))
            return result("SUCCESS", "{} at {} ({}); listed {} item(s){}".format(
                how, state, graph.states[state].label, len(rows), ", more not read" if capped else ""))
        return result("SUCCESS", "{} at {} ({})".format(how, state, graph.states[state].label))

    def delegated(state, why="the rules have no confident plan for this state"):
        screenshot(os.path.join(evidence, "delegated_{}.png".format(label)))
        return result("NEEDS_MODEL", "engine abstained at {} ({}): {}; hand this step to "
                      "the model".format(state, graph.states[state].label
                                         if state in graph.states else "?", why))

    for step in range(1, max_steps + 1):
        nodes = dump_nodes()  # fresh dump: the app may have moved on its own
        if dismiss_environment_modals(nodes):
            nodes = dump_nodes()
        # Trust the tracked state while its landmarks still hold (some screens
        # look alike); identify globally only when it no longer fits.
        tracked = graph.states.get(current)
        actual = current
        if not (tracked and tracked.identify
                and landmarks_hold(tracked.identify, nodes, variables)):
            actual = identify(nodes, graph, variables)
        print("\n[step {}] actual state: {} ({})".format(
            step, actual, graph.states[actual].label if actual in graph.states else "?"))
        if actual != current:
            print("  NOTE: app state changed to {} (tracked {}); replanning "
                  "from actual".format(actual, current))
            current = actual
            calls.append(actual)
        if current not in graph.states:
            return delegated(current)
        options = {t.to for t in graph.states[current].transitions} | {FINISH}
        case = DecisionCase(task=mission, question="", calls=tuple(calls),
                            options=frozenset(options), kind=kind)
        pred = predict(case, rules, threshold)
        matched = ", ".join("{} p={:.0%}".format(r.rule_id, r.probability)
                            for r in pred.matched) or "(none)"
        print("  engine from {}: matched {} -> {}".format(current, matched, pred.chosen))
        if pred.ask_model:
            return delegated(current)
        nxt = pred.chosen
        print("  predicted next: {} ({:.0%})".format(nxt, pred.confidence))
        if nxt == FINISH:
            if current in app.get("finish_states", []) or graph.states[current].final:
                return reached(current, "goal reached")
            raise SystemExit("FAIL: finish decided at unexpected state {}".format(current))
        # Several transitions may lead to the chosen state (e.g. tap the
        # suggestion, else press Enter): try them in the graph's order and take
        # the first whose control is on screen.
        candidates = [t for t in graph.states[current].transitions if t.to == nxt]
        tr, el, misses = None, None, []
        for cand in candidates:
            if cand.needs_review:
                raise SystemExit("FAIL: transition {} -> {} flagged needs_review ({})".format(
                    current, nxt, cand.review_reason))
            if cand.op == "click" and cand.find and cand.find.get("by") == "recipient":
                el, address, err = resolve_recipient(nodes, fill(cand.find["value"], variables))
                if el is None:
                    return delegated(current, "recipient is ambiguous: {}".format(err))
                variables["to_address"] = address
                print("  recipient resolved to {}".format(address))
            elif cand.op == "click":
                el, err = resolve(cand.find, nodes, variables)
                if el is None:
                    misses.append("{} ({})".format(fill(cand.target, variables)[:40], err))
                    continue
            tr = cand
            break
        if tr is None:
            return delegated(current, "no way to reach {} is on screen: {}".format(
                nxt, "; ".join(misses)))
        if misses:
            print("  not on screen, skipped: {}".format("; ".join(misses)))
        print("  action: {} | {}".format(tr.op, fill(tr.target, variables)[:64]))
        if tr.approval:
            # destructive (e.g. delete): never without a person's yes
            screenshot(os.path.join(evidence, "approval_{}.png".format(label)))
            if not ask_approval(tr, nodes, approve):
                save_checkpoint(ckpt_path, {"app": app_name, "mission": mission,
                                            "state": current, "status": "awaiting_approval",
                                            "to_address": variables.get("to_address"),
                                            "sent_before": before})
                return result("NEEDS_APPROVAL", "stopped at {} ({}); nothing was done. Look at "
                              "the screen, then re-run with --resume --approve".format(
                                  current, graph.states[current].label))
        if tr.outward:
            # outward (e.g. Send): runs without asking, but must be proven
            if verify and before is None:
                return result("NEEDS_USER", "no Sent snapshot from before the draft, so a "
                              "send could not be proven; start a fresh run")
            ckpt = save_checkpoint(ckpt_path, {"app": app_name, "mission": mission,
                                               "state": current, "status": "sending",
                                               "to_address": variables.get("to_address"),
                                               "sent_before": before})
            note = execute(tr, el, nodes, variables)
            actions += 1
            print("  executed: {}".format(note))
            if not verify:
                save_checkpoint(ckpt_path, dict(ckpt, status="done"))
                return result("UNCONFIRMED", "outward action executed; this app has no proof check")
            time.sleep(4)
            deadline = time.time() + verify.get("timeout_s", 30)
            while time.time() < deadline:
                after = search_snapshot(app, graph, verify, variables)
                print("  Sent check: {} matching row(s)".format(len(after or [])))
                if send_proven(before, after):
                    save_checkpoint(ckpt_path, dict(ckpt, status="sent"))
                    screenshot(os.path.join(evidence, "{}_{}.png".format(prefix, label)))
                    return result("SUCCESS", "sent, and the mail is in Sent")
                time.sleep(3)
            save_checkpoint(ckpt_path, dict(ckpt, status="unconfirmed"))
            return result("UNCONFIRMED", "Send was tapped, but Sent does not show the mail; "
                          "check the Outbox before trying again (nothing will be re-sent)")
        note = execute(tr, el, nodes, variables)
        actions += 1
        print("  executed: {}".format(note))
        time.sleep(WAIT_AFTER.get(tr.op, 2.5))
        nodes = dump_nodes()
        if dismiss_environment_modals(nodes):
            nodes = dump_nodes()
        if any(n["text"] in app.get("error_texts", []) for n in nodes):
            screenshot(os.path.join(evidence, "failure_step{}_{}.png".format(step, label)))
            raise SystemExit("[step {}] FAIL: app error dialog on screen; discuss".format(step))
        # verify the EXPECTED state: accept it while its landmarks hold
        expected = graph.states[nxt]
        actual_next = nxt
        if not (expected.identify and landmarks_hold(expected.identify, nodes, variables)):
            actual_next = identify(nodes, graph, variables)
        if actual_next != nxt and tr.op == "set_text":
            # the suggestion list can lag the typed text; give it one more
            # chance before treating it as a divergence
            time.sleep(2.5)
            nodes = dump_nodes()
            if dismiss_environment_modals(nodes):
                nodes = dump_nodes()
            actual_next = nxt
            if not (expected.identify and landmarks_hold(expected.identify, nodes, variables)):
                actual_next = identify(nodes, graph, variables)
        if actual_next != nxt and tr.op == "click" and tr.find and tr.find.get("by") != "recipient":
            # the screen can still be settling when the selector was
            # resolved; re-resolve against a fresh dump and retry once
            time.sleep(2.5)
            nodes = dump_nodes()
            if dismiss_environment_modals(nodes):
                nodes = dump_nodes()
            retry_node, _ = resolve(tr.find, nodes, variables)
            if retry_node is not None:
                note = execute(tr, retry_node, nodes, variables)
                actions += 1
                print("  retried: {}".format(note))
                time.sleep(WAIT_AFTER.get(tr.op, 4.0))
                nodes = dump_nodes()
                if dismiss_environment_modals(nodes):
                    nodes = dump_nodes()
                actual_next = nxt
                if not (expected.identify and landmarks_hold(expected.identify, nodes, variables)):
                    actual_next = identify(nodes, graph, variables)
        if actual_next != nxt:
            if actual_next in graph.states and graph.states[actual_next].final:
                return reached(actual_next, "terminal state reached")
            # count across the whole run: an A -> B -> A loop repeats too
            sig = (current, nxt, note)
            repeats[sig] = repeats.get(sig, 0) + 1
            if repeats[sig] >= 2:
                screenshot(os.path.join(evidence, "failure_step{}_{}.png".format(step, label)))
                raise SystemExit("[step {}] FAIL: same action repeated with no state "
                                 "change ({}); discuss".format(step, sig))
            probe = None
            if actual_next in graph.states:
                probe = predict(
                    DecisionCase(task=mission, question="", kind=kind,
                                 calls=tuple(calls + [actual_next]),
                                 options=frozenset(
                                     {t.to for t in graph.states[actual_next].transitions}
                                     | {FINISH})),
                    rules, threshold)
            if probe is not None and not probe.ask_model:
                print("  NOTE: actual state {} differs from predicted {}; continuing "
                      "from actual (engine can plan from it: {})".format(
                          actual_next, nxt, probe.chosen))
                current = actual_next
                calls.append(actual_next)
                continue
            if probe is not None and probe.ask_model:
                return delegated(actual_next)
            screenshot(os.path.join(evidence, "failure_step{}_{}.png".format(step, label)))
            raise SystemExit("[step {}] FAIL: actual state {} differs from predicted {} "
                             "and the engine cannot plan from it; discuss".format(
                                 step, actual_next, nxt))
        print("  verified: actual state matches predicted {}".format(nxt))
        if graph.states[nxt].final:
            return reached(nxt, "terminal state reached")
        current = nxt
        calls.append(current)
    raise SystemExit("FAIL: max steps ({}) reached".format(max_steps))


def main():
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("mission", help="the user prompt, e.g. 'navigate from A to B by car'")
    parser.add_argument("--app", default="maps", help="app data folder under apps/")
    parser.add_argument("--threshold", type=float, default=0.2)
    parser.add_argument("--max-steps", type=int, default=25)
    parser.add_argument("--resume", action="store_true",
                        help="do not reset the app; continue from the current screen")
    parser.add_argument("--approve", action="store_true",
                        help="a person has looked at the draft this mission stopped on and "
                             "approves that one action (needs --resume)")
    args = parser.parse_args()
    if not 0.0 <= args.threshold <= 1.0:
        parser.error("--threshold must be in [0, 1]")
    if args.approve and not args.resume:
        parser.error("--approve only approves a draft a person has already seen: run the "
                     "mission first, look at the draft, then use --resume --approve")
    raise SystemExit(run_mission(args.app, args.mission, args.threshold,
                                 args.max_steps, args.resume, args.approve))


if __name__ == "__main__":
    main()
