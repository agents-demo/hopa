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
  - mission parsing (which ${vars} the prompt fills) comes from app.json.

The driver never trusts the prediction: after every action it re-reads the
screen and re-plans from the actual state, stops on unrecoverable
divergence, and delegates to the model when the rules abstain.

Approval gate: transitions marked "approval": true in the graph (e.g.
tapping Send in Gmail) are outward-facing. Before executing one the driver
saves a screenshot and prints what is on screen, then:
  - with --approve it executes the action;
  - in an interactive terminal it asks "Approve? [y/N]";
  - otherwise it stops and leaves the screen as is. Re-run the same mission
    with --resume --approve after a person has looked at it.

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
    for _ in range(6):
        res = subprocess.run(
            ["adb", "shell", "uiautomator", "dump", REMOTE_DUMP],
            capture_output=True, text=True, timeout=60)
        last = (res.stdout + res.stderr).strip()
        if "dumped" in last.lower():
            break
        # known flaky right after boot / when the screen slept: wake and retry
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
    else:  # contains
        hits = [n for n in nodes if value and value in n[field]]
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
    st = graph.states[sid]
    if not st.resource_ids:
        return 0.0
    live = {n["id"] for n in nodes if n["id"]}
    return len(live & set(st.resource_ids)) / len(st.resource_ids)


def landmarks_hold(identify, nodes, variables):
    """All conditions of a state's 'identify' list must hold."""
    for cond in identify:
        kind = cond["kind"]
        raw = cond["value"]
        values = [fill(v, variables) for v in (raw if isinstance(raw, list) else [raw])]
        if kind == "clickable_desc":
            ok = any(n["clickable"] and n["desc"] == v for n in nodes for v in values)
        elif kind == "desc":
            ok = any(n["desc"] == v for n in nodes for v in values)
        elif kind == "desc_prefix":
            ok = any(n["desc"].startswith(v) for n in nodes for v in values)
        elif kind == "desc_contains":
            ok = any(v and v.lower() in n["desc"].lower() for n in nodes for v in values)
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
    """One-time system consent dialogs are device setup, not navigation.

    Dismiss them (e.g. the Play Services location-consent dialog) and
    return True when something was dismissed.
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
    time.sleep(6)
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


def parse_mission(app, mission):
    """Match the prompt against the app's mission patterns -> (kind, vars)."""
    for spec in app["missions"]:
        m = re.match(spec["pattern"], mission, re.I)
        if m:
            variables = {k: v.strip() for k, v in m.groupdict().items() if v}
            return spec.get("kind", "mission"), variables
    raise SystemExit("mission does not match any {} pattern:\n  {}".format(
        app["name"], "\n  ".join(s["pattern"] for s in app["missions"])))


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


def ask_approval(tr, nodes, approve_flag):
    """Return True if the outward-facing action may run."""
    print("\n  APPROVAL NEEDED before: {} ({})".format(tr.op, tr.target))
    print("  On screen now:")
    for value in on_screen_summary(nodes, limit=40):
        print("    - {}".format(value[:200]))
    if approve_flag:
        print("  approved by --approve")
        return True
    if sys.stdin is not None and sys.stdin.isatty():
        try:
            answer = input("  Approve? [y/N] ").strip().lower()
        except EOFError:  # no person at the keyboard: not approved
            return False
        return answer in ("y", "yes")
    return False


def run_mission(app_name, mission, threshold, max_steps, resume, approve):
    paths = app_paths(app_name)
    with open(paths["app"], encoding="utf-8") as handle:
        app = json.load(handle)
    rules = load_rules(paths["rules"])
    graph = load_graph(paths["graph"])
    evidence = os.path.join(os.path.dirname(paths["app"]), "evidence")
    kind, variables = parse_mission(app, mission)
    label = mission_label(app, mission, kind)
    prefix = app.get("evidence_prefix", "result")

    print("=" * 72)
    print("APP: {} | MISSION: {!r}".format(app["name"], mission))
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
    current = identify(nodes, graph, variables)
    calls = [current]
    actions = 0
    repeat_guard = {"signature": None, "count": 0}

    def success(state, how):
        print("\nSUCCESS: {} at {} ({})".format(how, state, graph.states[state].label))
        print("  {} actions executed, all derived from the anchor inputs "
              "(apps/{}/rules.json + graph.json)".format(actions, app_name))
        screenshot(os.path.join(evidence, "{}_{}.png".format(prefix, label)))
        return 0

    def delegated(state):
        print("\nDELEGATED TO MODEL: engine abstained at {} ({}) - the rules have "
              "no confident plan for this state; the model/SLM is asked "
              "instead".format(state, graph.states[state].label if state in graph.states else "?"))
        screenshot(os.path.join(evidence, "delegated_{}.png".format(label)))
        return 0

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
                            options=frozenset(options))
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
                return success(current, "goal reached")
            raise SystemExit("FAIL: finish decided at unexpected state {}".format(current))
        tr = next(t for t in graph.states[current].transitions if t.to == nxt)
        print("  action: {} | {}".format(tr.op, fill(tr.target, variables)[:64]))
        if tr.needs_review:
            raise SystemExit("FAIL: transition {} -> {} flagged needs_review ({})".format(
                current, nxt, tr.review_reason))
        el = None
        if tr.op == "click":
            el, err = resolve(tr.find, nodes, variables)
            if el is None:
                raise SystemExit("[step {}] FAIL: cannot resolve selector for {} -> {} "
                                 "({}); discuss".format(step, current, nxt, err))
        if tr.approval:
            screenshot(os.path.join(evidence, "approval_{}.png".format(label)))
            if not ask_approval(tr, nodes, approve):
                print("\nSTOPPED FOR APPROVAL at {} ({}): nothing was sent. Look at the "
                      "screen, then re-run with --resume --approve to execute "
                      "it.".format(current, graph.states[current].label))
                return 0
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
        if actual_next != nxt:
            sig = (current, nxt, note)
            if repeat_guard["signature"] == sig:
                repeat_guard["count"] += 1
            else:
                repeat_guard["signature"] = sig
                repeat_guard["count"] = 1
            if repeat_guard["count"] >= 2:
                screenshot(os.path.join(evidence, "failure_step{}_{}.png".format(step, label)))
                raise SystemExit("[step {}] FAIL: same action repeated with no state "
                                 "change ({}); discuss".format(step, sig))
            probe = None
            if actual_next in graph.states:
                probe = predict(
                    DecisionCase(task=mission, question="",
                                 calls=tuple(calls + [actual_next]),
                                 options=frozenset(
                                     {t.to for t in graph.states[actual_next].transitions}
                                     | {FINISH})),
                    rules, threshold)
            if probe is not None and not probe.ask_model:
                print("  NOTE: actual state {} differs from predicted {}; continuing "
                      "from actual (engine can plan from it: {})".format(
                          actual_next, nxt, probe.chosen))
                if graph.states[actual_next].final:
                    return success(actual_next, "terminal state reached")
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
        repeat_guard["signature"] = None
        repeat_guard["count"] = 0
        if graph.states[nxt].final:
            return success(nxt, "terminal state reached")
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
                        help="a person has approved outward-facing actions (e.g. Send)")
    args = parser.parse_args()
    if not 0.0 <= args.threshold <= 1.0:
        parser.error("--threshold must be in [0, 1]")
    raise SystemExit(run_mission(args.app, args.mission, args.threshold,
                                 args.max_steps, args.resume, args.approve))


if __name__ == "__main__":
    main()
