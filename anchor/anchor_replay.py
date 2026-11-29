#!/usr/bin/env python3
"""Replay decision anchors against a live Android emulator via adb.

Everything the driver does is derived from the anchor inputs:
  - the next state comes from the rules (anchor_navigation_rules.json),
  - the concrete action comes from the graph transition (map_tree.json):
    op + selector / text / key / move.delta,
  - the tap point comes from resolving the selector in the live
    uiautomator dump -- no hard-coded coordinates,
  - the actual state is identified with the graph's per-state landmarks
    ("identify") with signature overlap as fallback.

The driver never trusts the prediction: after every action it re-reads the
screen and stops with a report if the actual state differs from the
predicted one. On success it saves a screenshot of the route the app
produced as evidence.

Usage:
    python anchor_replay.py "navigate from <src> to <dst> by car"
    python anchor_replay.py "navigate from <src> to <dst> by bus"
    python anchor_replay.py "search for Italian restaurants"
    python anchor_replay.py "find a good burger place"
    python anchor_replay.py "what's a good restaurant in Atlanta"
"""
import argparse
import os
import re
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

from anchor_decisions_demo import (DecisionCase, FINISH, load_graph,
                                   load_rules, predict, words)

HERE = os.path.dirname(os.path.abspath(__file__))
EVIDENCE = os.path.join(HERE, "evidence")
REMOTE_DUMP = "/sdcard/anchor_ui.xml"
LOCAL_DUMP = os.path.join(os.environ.get("TEMP", "/tmp"), "anchor_ui.xml")
MAPS_PACKAGE = "com.google.android.apps.maps"
WAIT_AFTER = {"click": 4.0, "set_text": 2.0, "press": 3.0}

# Final route states that satisfy each mode (or any route state for the
# default, when no mode was mentioned).
MODE_TERMINALS = {
    "car": {"s9"},
    "transit": {"s10", "s49"},
    "walk": {"s11"},
    "bicycle": {"s50"},
    "default": {"s9", "s10", "s11", "s49", "s50"},
}

NAV_MISSION = re.compile(
    r"^.*?\bfrom (.+?) to (.+?)(?:\s+(by|at|on)\s+(.+?))?$", re.I)
SEARCH_MISSION = re.compile(
    r"^.*?\bsearch for (.+?)(?:\s+(by|at|on)\s+(.+?))?$", re.I)
FIND_MISSION = re.compile(
    r"^.*?\bfind (?:me )?(.+?)(?:\s+(by|at|on)\s+(.+?))?$", re.I)
# Conversational query phrasings: 'what's ...', 'where is ...', 'show me
# ...', 'recommend (me) ...', 'suggest (me) ...', 'looking for ...'. They
# are members of the same query family as 'search for' / 'find', NOT a
# free-form intent: only prompts matching this template (plus the
# by/at/on clause handling) are accepted.
QUERY_MISSION = re.compile(
    r"^.*?\b(?:what'?s|what is|where'?s|where is|show me|"
    r"recommend(?: me)?|suggest(?: me)?|looking for)"
    r"\s+(.+?)(?:\s+(by|at|on)\s+(.+?))?$", re.I)

# The same verb family, used to rewrite a conversational query task to the
# canonical 'search for' shape before the rule engine sees it -- the engine
# vocabulary stays minimal ("search"/"find") and query text can never leak
# new intent words in (BUG-04 class).
QUERY_VERB_RE = re.compile(
    r"\b(?:what'?s|what is|where'?s|where is|show me|"
    r"recommend(?: me)?|suggest(?: me)?|looking for)\s+", re.I)

# Trailing app-name suffixes from benchmark prompts ("... on Maps",
# "... on Google Maps", "... in Google Maps"): not part of the task.
_APP_SUFFIX = re.compile(r"\s+(?:on|in)\s+(?:google\s+)?maps\s*$", re.I)

# 'on <word>' clauses that are TIME constraints, not travel methods.
TIME_WORDS = (
    "monday", "tuesday", "wednesday", "thursday", "friday", "saturday",
    "sunday", "mon", "tue", "wed", "thu", "fri", "sat", "sun", "weekend",
    "today", "tomorrow", "tonight", "morning", "afternoon", "evening",
    "noon", "midnight",
)

_TEMPLATE_RE = re.compile(r"\$\{(src|dst)\}")

_DECLINE_BUTTONS = ("No thanks", "Not now", "Skip", "Maybe later", "No")


def fill_template(text, src, dst):
    """Replace ${src}/${dst} in ONE pass (a literal '${dst}' inside src is
    not double-substituted)."""
    return _TEMPLATE_RE.sub(
        lambda m: src if m.group(1) == "src" else dst, text)


def mask_addresses(text, src, dst):
    """Replace the address spans with ${src}/${dst} so street/place names
    cannot leak into intent or travel-mode matching (e.g. 'Ocean Drive'
    must not trigger the car mode, 'Bus Station' must not trigger
    transit)."""
    if not src and not dst:
        return text
    terms = sorted({t for t in (src, dst) if t}, key=len, reverse=True)
    pattern = "|".join(re.escape(t) for t in terms)

    def repl(match):
        return "${src}" if match.group(0) == src else "${dst}"

    return re.sub(pattern, repl, text)


def is_time_clause(clause_value):
    """'on Monday' / 'on Sunday morning' is a time constraint, not a method."""
    return all(w in TIME_WORDS for w in words(clause_value or ""))


def normalize_query_verb(text):
    """Rewrite a conversational query verb to the canonical 'search for'
    shape ('What's X' -> 'search for X'), first occurrence only. The engine
    then sees the same masked template as the search/find cases, so no rule
    changes are needed and query words cannot widen the engine vocabulary."""
    return QUERY_VERB_RE.sub("search for ", text, count=1)


def parse_mission(mission):
    """Parse a mission prompt into (src, dst, clause_kind, clause_value).

    Navigation template: 'from <src> to <dst>' with an optional
    'by/at/on ...' clause. Query templates: 'search for <query>',
    'find [me] <query>', or a conversational query ('what's <query>',
    'where is <query>', 'show me <query>', 'recommend [me] <query>',
    'suggest [me] <query>', 'looking for <query>') -- the query fills BOTH
    address slots, so the shared search-page landmarks and selectors
    (templated on ${src}/${dst}) apply unchanged; run_mission rewrites the
    conversational verbs to the canonical 'search for' shape before the
    engine sees the task. A trailing app-name suffix ('... on Maps',
    '... on Google Maps', '... in Google Maps') is stripped before
    matching so it is never parsed as a travel-method clause. The
    navigation template wins when a prompt matches multiple templates.
    """
    mission = _APP_SUFFIX.sub("", mission or "")
    m = NAV_MISSION.match(mission)
    if m:
        return m.groups()
    for template in (SEARCH_MISSION, FIND_MISSION, QUERY_MISSION):
        m = template.match(mission)
        if m:
            query, clause_kind, clause_value = m.groups()
            return query, query, clause_kind, clause_value
    raise ValueError("mission must contain 'from <src> to <dst>', "
                     "'search for <query>', 'find <query>', or a "
                     "conversational query ('what's ...', 'where's ...', "
                     "'show me ...', 'recommend ...', 'looking for ...') "
                     "(optional 'by <mode>' or 'at <time>')")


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
    tree = ET.parse(LOCAL_DUMP)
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


def resolve(find, nodes, src, dst):
    """Resolve a selector against the live dump; (node, error)."""
    if not find:
        return None, "transition has no selector"
    value = fill_template(find["value"], src, dst)
    field = {"resource-id": "id", "text": "text", "desc": "desc"}[find["by"]]
    if find.get("match", "exact") == "exact":
        hits = [n for n in nodes if n[field] == value]
    else:
        hits = [n for n in nodes if n[field].startswith(value)]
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


def landmarks_hold(identify, nodes, src, dst):
    """All conditions of a state's 'identify' list must hold."""
    for cond in identify:
        kind = cond["kind"]
        raw = cond["value"]
        values = raw if isinstance(raw, list) else [raw]
        values = [fill_template(v, src, dst) for v in values]
        if kind == "clickable_desc":
            ok = any(n["clickable"] and n["desc"] == v for n in nodes
                     for v in values)
        elif kind == "desc":
            ok = any(n["desc"] == v for n in nodes for v in values)
        elif kind == "desc_prefix":
            ok = any(n["desc"].startswith(v) for n in nodes for v in values)
        elif kind == "text":
            ok = any(n["text"] == v for n in nodes for v in values)
        elif kind == "text_any":
            ok = any(n["text"] == v for n in nodes for v in values)
        elif kind == "focused_text":
            # the text sits in the FOCUSED node itself (e.g. the typed
            # query in the search edit field) -- a recent-history row that
            # echoes the same text below an empty box does NOT match
            ok = any(n["text"] == v and n["focused"] for n in nodes
                     for v in values)
        elif kind == "none_text":
            ok = not any(n["text"] == v for n in nodes for v in values)
        elif kind == "none_desc":
            ok = not any(n["desc"] == v for n in nodes for v in values)
        elif kind == "none_desc_prefix":
            ok = not any(n["desc"].startswith(v) for n in nodes for v in values)
        elif kind == "has_id":
            ok = any(n["id"].endswith(v) for n in nodes for v in values)
        elif kind == "focused_id":
            ok = any(n["id"].endswith(v) and n["focused"] for n in nodes
                     for v in values)
        elif kind == "none_focused_id":
            ok = not any(n["id"].endswith(v) and n["focused"] for n in nodes
                         for v in values)
        else:
            ok = False
        if not ok:
            return False
    return True


def identify(nodes, graph, src, dst):
    """Identify the ACTUAL state: priority-ordered graph landmarks, then
    signature overlap as fallback."""
    candidates = sorted(
        [(st.identify_priority, sid) for sid, st in graph.states.items()
         if st.identify and st.identify_priority],
        reverse=True)
    for _, sid in candidates:
        if landmarks_hold(graph.states[sid].identify, nodes, src, dst):
            return sid
    best, ratio = None, 0.0
    for sid in graph.states:
        r = signature_ratio(sid, nodes, graph)
        if r > ratio:
            best, ratio = sid, r
    return best


def resolve_actual(nodes, graph, tracked_id, src, dst):
    """Resolve the ACTUAL state for a tracked plan step.

    The tracked state wins while its landmarks hold (some live screens are
    indistinguishable, e.g. the destination search looks exactly like the
    origin search, so the plan disambiguates them) -- UNLESS a strictly
    HIGHER-priority state's landmarks also hold (e.g. a route screen
    outranks the swap form it resembles). In that case the more specific
    state wins and the driver replans from it.
    """
    tracked = graph.states[tracked_id]
    if tracked.identify and landmarks_hold(tracked.identify, nodes, src, dst):
        found = identify(nodes, graph, src, dst)
        if (found is not None and found != tracked_id
                and graph.states[found].identify_priority
                > tracked.identify_priority):
            return found
        return tracked_id
    return identify(nodes, graph, src, dst)


def dismiss_environment_modals(nodes):
    """One-time system dialogs are device setup, not navigation.

    Dismiss them WITHOUT changing device behavior: declining the Play
    Services location-consent dialog (or backing out of it) keeps Location
    Services OFF, so Google Maps shows the captured directions form with an
    empty start field instead of auto-filling 'Your location' and computing
    a route on its own. Returns True when something was dismissed.
    """
    if any(n["id"].endswith("com.google.android.gms:id/message") for n in nodes) \
            or any(n["text"] == "Turn on" and n["clickable"] for n in nodes):
        decline = [n for n in nodes
                   if n["clickable"]
                   and (n["text"] in _DECLINE_BUTTONS
                        or n["desc"] in _DECLINE_BUTTONS)]
        if decline:
            point = center(decline[0]["bounds"])
            if point is not None:
                x, y = point
                adb(["shell", "input", "tap", str(x), str(y)])
                print("  [environment] declined the location-consent dialog "
                      "({})".format(decline[0]["text"] or decline[0]["desc"]))
                time.sleep(3)
                return True
        # No decline affordance: back out instead of enabling location.
        adb(["shell", "input", "keyevent", "4"])
        print("  [environment] backed out of the location-consent dialog")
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


def ensure_home(graph, src, dst):
    """Get Google Maps to the map home (s1), resetting the app if needed."""
    nodes = dump_nodes()
    if identify(nodes, graph, src, dst) == "s1":
        print("[setup] at s1 ({} {:.0%})".format(
            "s1", signature_ratio("s1", nodes, graph)))
        return nodes
    print("[setup] screen identified as {}; resetting Maps".format(
        identify(nodes, graph, src, dst)))
    adb(["shell", "am", "force-stop", MAPS_PACKAGE])
    time.sleep(2)
    adb(["shell", "monkey", "-p", MAPS_PACKAGE,
         "-c", "android.intent.category.LAUNCHER", "1"])
    time.sleep(8)
    for _ in range(6):  # Maps may restore the last route; back out of it
        nodes = dump_nodes()
        if dismiss_environment_modals(nodes):
            nodes = dump_nodes()
        if identify(nodes, graph, src, dst) == "s1":
            print("[setup] at s1")
            return nodes
        adb(["shell", "input", "keyevent", "4"])
        time.sleep(2)
    raise SystemExit(
        "[setup] FAIL: could not reach map home (identified {}); "
        "discuss how to reset manually".format(identify(nodes, graph, src, dst)))


def execute(tr, node, nodes, src, dst):
    if tr.op == "click":
        target = node
        if tr.find and tr.find.get("tap") == "clickable_ancestor":
            # the selector matched an icon inside a row; tap the row itself
            idx = node.get("parent", -1)
            while idx != -1:
                anc = nodes[idx]
                if anc["clickable"]:
                    target = anc
                    break
                idx = anc.get("parent", -1)
        point = center(target["bounds"])
        if point is None:
            raise SystemExit(
                "FAIL: node bounds {!r} cannot be parsed; cannot tap".format(
                    target.get("bounds")))
        x, y = point
        adb(["shell", "input", "tap", str(x), str(y)])
        return "tap ({}, {})".format(x, y)
    if tr.op == "set_text":
        text = fill_template(tr.text, src, dst)
        # Shell-quote the text for the on-device `sh -c` that `adb shell`
        # spawns: `input text` then receives ONE argument (spaces included),
        # so apostrophes ("Macy's") and shell metacharacters in addresses or
        # queries can neither crash the shell nor execute commands.
        adb(["shell", "input", "text", shlex.quote(text)])
        return "input text {!r}".format(text)
    if tr.op == "press":
        keycode = {"ENTER": "66"}.get(tr.key, tr.key)
        adb(["shell", "input", "keyevent", str(keycode)])
        return "keyevent {}".format(tr.key)
    if tr.op in ("swipe", "drag"):
        # The graph stores move.delta from the captured points; apply it
        # from the resolved node's center, or the screen center when the
        # transition carries no selector.
        if node is not None:
            point = center(node["bounds"])
            if point is None:
                raise SystemExit(
                    "FAIL: node bounds {!r} cannot be parsed; cannot {}".format(
                        node.get("bounds"), tr.op))
            x, y = point
        else:
            x, y = 540, 1200
        dx, dy = (tr.move or {}).get("delta", [0, 0])
        duration = 1000 if tr.op == "drag" else 300
        adb(["shell", "input", "swipe", str(x), str(y),
             str(x + dx), str(y + dy), str(duration)])
        return "{} delta {} ({} ms)".format(tr.op, (dx, dy), duration)
    raise SystemExit("FAIL: op {!r} not handled by this replay".format(tr.op))


def derive_mode(text, clause_kind=None, clause_value=None, src=None, dst=None):
    """Derive the travel mode from the prompt.

    The explicit 'by <method>' / 'on <method>' clause is the most specific
    signal and is checked FIRST: an address word ('Drive' in 'Ocean Drive')
    must not override 'by bicycle'. Without a method clause, known cue
    words anywhere in the prompt decide, with the address spans masked so a
    street or place named 'Bus Station' does not trigger transit.
    'on <day/time>' clauses are time constraints (like 'at <time>'), not
    methods -- 'on foot' is the method. Returns "unsupported" for a
    'by/on <method>' clause whose method word is not a valid cue (the
    ${method} template token included): the rules block the no-mode default
    for such clauses via intent_none_by, so the mission must not be
    auto-accepted as the app's default on the divergence path.
    """
    cues = {
        "car": ("car", "drive", "driving"),
        "walk": ("walk", "walking", "foot"),
        "transit": ("train", "bus", "transit", "public", "transportation",
                    "metro"),
        "bicycle": ("bicycle", "bicycling", "bike", "cycling"),
    }

    def scan(tokens):
        for mode, mode_cues in cues.items():
            if any(c in tokens for c in mode_cues):
                return mode
        return None

    text = _APP_SUFFIX.sub("", text or "")
    if clause_kind in ("by", "on") and clause_value:
        clause_mode = scan(set(words(clause_value)))
        if clause_mode is not None:
            return clause_mode
    masked = mask_addresses(text, src, dst) if (src or dst) else text
    text_mode = scan(set(words(masked)))
    if text_mode is not None:
        return text_mode
    if clause_kind == "by" and clause_value:
        # a method clause was given but no valid cue matched -> unsupported
        # (covers words no rule enumerates, e.g. 'spaceship')
        return "unsupported"
    if clause_kind == "on" and clause_value:
        if is_time_clause(clause_value):
            return "default"  # 'on Monday': a time constraint, not a method
        return "unsupported"
    return "default"  # no mode mentioned: Google Maps' default applies


def terminal_accepted(state_id, mode, calls, is_query, graph):
    """A terminal screen only counts as mission success when the mission's
    data actually made it onto that screen: query missions must be on a
    final state (s64), navigation missions must be on a mode terminal AND
    the destination must have been typed (s8 in the history) -- a route
    restored from the app's memory (or auto-filled from 'Your location')
    never qualifies.
    """
    if is_query:
        return state_id in graph.states and graph.states[state_id].final
    return ("s8" in calls
            and state_id in MODE_TERMINALS.get(mode, set()))


def run_mission(mission, threshold, max_steps):
    try:
        src, dst, clause_kind, clause_value = parse_mission(mission)
    except ValueError as exc:
        raise SystemExit(str(exc))
    rules = load_rules(os.path.join(HERE, "anchor_navigation_rules.json"))
    graph = load_graph(os.path.join(HERE, "map_tree.json"))
    mode = derive_mode(mission, clause_kind, clause_value, src, dst)
    print("=" * 72)
    print("MISSION: {!r}".format(mission))
    print("  src={!r} dst={!r} mode={!r} | threshold={:.0%} | max steps={}".format(
        src, dst, mode, threshold, max_steps))
    stripped = _APP_SUFFIX.sub("", mission)
    is_query = (not NAV_MISSION.match(stripped)
                and any(t.match(stripped) for t in (
                    SEARCH_MISSION, FIND_MISSION, QUERY_MISSION)))
    # The engine matches on the masked task: real addresses are replaced by
    # ${src}/${dst} so street/place names cannot hijack intent or mode
    # words, and 'on <day/time>' clauses are rewritten as 'at <time>' so
    # the engine's by_/on_ method check does not treat them as travel
    # methods. The engine then sees the same shape as the case templates.
    engine_task = mask_addresses(stripped, src, dst)
    # Conversational query verbs are rewritten to the canonical 'search
    # for' shape so the rules see the same masked template as the
    # search/find cases ('What's ${src}' -> 'search for ${src}').
    if is_query and QUERY_MISSION.match(stripped):
        engine_task = normalize_query_verb(engine_task)
    if clause_kind == "on" and clause_value and is_time_clause(clause_value):
        engine_task = re.sub(r"\bon\s+" + re.escape(clause_value) + r"\b",
                             "at " + clause_value, engine_task, count=1)
    screenshot_tag = mode
    if is_query:
        screenshot_tag = ("search" if SEARCH_MISSION.match(stripped)
                          else "find" if FIND_MISSION.match(stripped)
                          else "query")
        print("  NOTE: {} template; query={!r} (fills both address "
              "slots)".format(screenshot_tag, src))
    if (clause_kind == "at"
            or (clause_kind == "on" and is_time_clause(clause_value))) \
            and clause_value:
        print("  NOTE: time constraint {!r} detected; out of scope for now "
              "(the route is planned without a departure time)".format(
                  clause_value))

    nodes = ensure_home(graph, src, dst)
    current = identify(nodes, graph, src, dst)
    calls = [current]
    actions = 0
    repeat_guard = {"signature": None, "count": 0}
    for step in range(1, max_steps + 1):
        nodes = dump_nodes()  # fresh dump: the app may have moved on its own
        if dismiss_environment_modals(nodes):
            nodes = dump_nodes()
        # The tracked state wins while its landmarks hold (some live
        # screens are indistinguishable from others, e.g. the destination
        # search looks exactly like the origin search) -- unless a strictly
        # higher-priority state also matches, in which case the more
        # specific state wins and the driver replans from it.
        actual = resolve_actual(nodes, graph, current, src, dst)
        if actual is None:
            screenshot(os.path.join(EVIDENCE,
                                    "failure_step{}_{}.png".format(step, screenshot_tag)))
            raise SystemExit(
                "[step {}] FAIL: the screen matches no known state; "
                "discuss".format(step))
        print("\n[step {}] actual state: {} ({})".format(
            step, actual, graph.states[actual].label if actual in graph.states else "?"))
        if actual != current:
            print("  NOTE: app state changed to {} (tracked {}); replanning "
                  "from actual".format(actual, current))
            current = actual
            calls.append(actual)
        options = {t.to for t in graph.states[current].transitions} | {FINISH}
        case = DecisionCase(task=engine_task, question="", calls=tuple(calls),
                            options=frozenset(options))
        pred = predict(case, rules, threshold)
        matched = ", ".join("{} p={:.0%}".format(r.rule_id, r.probability)
                            for r in pred.matched) or "(none)"
        print("  engine from {}: matched {} -> {}".format(current, matched,
                                                          pred.chosen))
        if pred.ask_model:
            print("\nDELEGATED TO MODEL: engine abstained at {} ({}) - the "
                  "rules have no confident plan for this state; the "
                  "model/SLM is asked instead".format(
                      current, graph.states[current].label))
            screenshot(os.path.join(EVIDENCE, "delegated_{}.png".format(screenshot_tag)))
            return 0
        nxt = pred.chosen
        print("  predicted next: {} ({:.0%})".format(nxt, pred.confidence))
        if nxt == FINISH:
            if terminal_accepted(current, mode, calls, is_query, graph):
                print("\nSUCCESS: route shown at {} ({})".format(
                    current, graph.states[current].label))
                print("  {} actions executed, all derived from the anchor "
                      "inputs (rules + map_tree.json)".format(actions))
                screenshot(os.path.join(EVIDENCE, "route_{}.png".format(screenshot_tag)))
                return 0
            if is_query:
                raise SystemExit(
                    "FAIL: finish decided at non-final state {} ({})".format(
                        current, graph.states[current].label))
            if current not in MODE_TERMINALS.get(mode, set()):
                raise SystemExit(
                    "FAIL: finish decided at unexpected state {} for mode "
                    "{}".format(current, mode))
            raise SystemExit(
                "FAIL: route terminal {} reached but the destination was "
                "never typed (calls: {}) - the route on screen is not the "
                "requested one; discuss".format(current, calls))
        tr = next(t for t in graph.states[current].transitions if t.to == nxt)
        print("  action: {} | {}".format(tr.op, tr.target[:64]))
        if tr.needs_review:
            raise SystemExit(
                "FAIL: transition {} -> {} flagged needs_review ({})".format(
                    current, nxt, tr.review_reason))
        el = None
        if tr.find:
            # resolve the selector for every op that carries one; click and
            # set_text REQUIRE it (the edit field must be on screen before
            # typing), swipe/drag only use it when present
            el, err = resolve(tr.find, nodes, src, dst)
            if el is None and tr.op in ("click", "set_text"):
                raise SystemExit(
                    "[step {}] FAIL: cannot resolve selector for {} -> {} ({}); "
                    "discuss".format(step, current, nxt, err))
        note = execute(tr, el, nodes, src, dst)
        actions += 1
        print("  executed: {}".format(note))
        time.sleep(WAIT_AFTER.get(tr.op, 2.5))
        nodes = dump_nodes()
        if dismiss_environment_modals(nodes):
            nodes = dump_nodes()
        if any(n["text"] == "Something went wrong" for n in nodes):
            screenshot(os.path.join(EVIDENCE,
                                    "failure_step{}_{}.png".format(step, screenshot_tag)))
            raise SystemExit(
                "[step {}] FAIL: app error dialog on screen (network/geocode "
                "failure); discuss".format(step))
        # verify the EXPECTED state: accept it while its landmarks hold
        # (identical-looking screens are disambiguated by the plan, not by
        # the pixels alone); a strictly higher-priority match wins
        actual_next = resolve_actual(nodes, graph, nxt, src, dst)
        if actual_next != nxt and tr.op == "set_text":
            # the suggestion list can lag the typed text; give it one more
            # chance before treating it as a divergence
            time.sleep(2.5)
            nodes = dump_nodes()
            if dismiss_environment_modals(nodes):
                nodes = dump_nodes()
            actual_next = resolve_actual(nodes, graph, nxt, src, dst)
        if actual_next != nxt and tr.op == "click":
            # the screen can still be settling when the selector was
            # resolved; retry once -- but ONLY when the fresh dump still
            # shows the pre-click state. A screen that already moved
            # somewhere else must not be blindly re-clicked (re-tapping a
            # toggle like 'Swap start and destination' would undo it).
            time.sleep(2.5)
            nodes = dump_nodes()
            if dismiss_environment_modals(nodes):
                nodes = dump_nodes()
            if resolve_actual(nodes, graph, current, src, dst) == current:
                retry_node, retry_err = resolve(tr.find, nodes, src, dst)
                if retry_node is not None:
                    note = execute(tr, retry_node, nodes, src, dst)
                    actions += 1
                    print("  retried: {}".format(note))
                    time.sleep(WAIT_AFTER.get(tr.op, 4.0))
                    nodes = dump_nodes()
                    if dismiss_environment_modals(nodes):
                        nodes = dump_nodes()
                    actual_next = resolve_actual(nodes, graph, nxt, src, dst)
        if actual_next != nxt:
            sig = (current, nxt, note)
            if repeat_guard["signature"] == sig:
                repeat_guard["count"] += 1
            else:
                repeat_guard["signature"] = sig
                repeat_guard["count"] = 1
            if repeat_guard["count"] >= 2:
                screenshot(os.path.join(EVIDENCE,
                                        "failure_step{}_{}.png".format(step, screenshot_tag)))
                raise SystemExit(
                    "[step {}] FAIL: same action repeated with no state "
                    "change ({}); discuss".format(step, sig))
            if (actual_next in graph.states
                    and terminal_accepted(actual_next, mode, calls,
                                          is_query, graph)):
                print("\nSUCCESS: route shown at {} ({})".format(
                    actual_next, graph.states[actual_next].label))
                print("  {} actions executed, all derived from the anchor "
                      "inputs (rules + map_tree.json)".format(actions))
                screenshot(os.path.join(EVIDENCE, "route_{}.png".format(screenshot_tag)))
                return 0
            probe = None
            if actual_next in graph.states:
                probe = predict(
                    DecisionCase(task=engine_task, question="",
                                 calls=tuple(calls + [actual_next]),
                                 options=frozenset(
                                     {t.to for t in graph.states[actual_next].transitions}
                                     | {FINISH})),
                    rules, threshold)
            if probe is not None and not probe.ask_model:
                print("  NOTE: actual state {} differs from predicted {}; "
                      "continuing from actual (engine can plan from it: "
                      "{})".format(actual_next, nxt, probe.chosen))
                if terminal_accepted(actual_next, mode, calls, is_query,
                                     graph):
                    print("\nSUCCESS: terminal route state {} reached ({})".format(
                        actual_next, graph.states[actual_next].label))
                    print("  {} actions executed, all derived from the anchor "
                          "inputs (rules + map_tree.json)".format(actions))
                    screenshot(os.path.join(EVIDENCE, "route_{}.png".format(screenshot_tag)))
                    return 0
                current = actual_next
                calls.append(actual_next)
                continue
            if probe is not None and probe.ask_model:
                print("\nDELEGATED TO MODEL: engine abstained at actual "
                      "state {}; the model/SLM is asked instead".format(
                          actual_next))
                screenshot(os.path.join(EVIDENCE,
                                        "delegated_{}.png".format(screenshot_tag)))
                return 0
            screenshot(os.path.join(EVIDENCE,
                                    "failure_step{}_{}.png".format(step, screenshot_tag)))
            raise SystemExit(
                "[step {}] FAIL: actual state {} differs from predicted {} and "
                "the engine cannot plan from it; discuss".format(
                    step, actual_next, nxt))
        print("  verified: actual state matches predicted {}".format(nxt))
        repeat_guard["signature"] = None
        repeat_guard["count"] = 0
        # A VERIFIED transition only ends the mission at a final state
        # (s49 trip card, s64 results list) -- non-final route screens keep
        # the plan running (e.g. s10 -> r15 -> s49). The endpoint gate
        # still applies: a navigation mission whose destination was never
        # typed is never accepted.
        if graph.states[nxt].final and (is_query or "s8" in calls):
            print("\nSUCCESS: terminal route state {} reached ({})".format(
                nxt, graph.states[nxt].label))
            print("  {} actions executed, all derived from the anchor "
                  "inputs (rules + map_tree.json)".format(actions))
            screenshot(os.path.join(EVIDENCE, "route_{}.png".format(screenshot_tag)))
            return 0
        current = nxt
        calls.append(current)
    raise SystemExit("FAIL: max steps ({}) reached".format(max_steps))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mission", help="'navigate from <src> to <dst> by <mode>'")
    parser.add_argument("--threshold", type=float, default=0.2)
    parser.add_argument("--max-steps", type=int, default=20)
    args = parser.parse_args()
    if not 0.0 <= args.threshold <= 1.0:
        parser.error("--threshold must be in [0, 1]")
    raise SystemExit(run_mission(args.mission, args.threshold, args.max_steps))


if __name__ == "__main__":
    main()
