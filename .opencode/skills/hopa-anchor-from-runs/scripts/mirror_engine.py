"""Dry-run a HOPA anchor against the live app, without a model.

This is a Python MIRROR of the Kotlin anchor engine (`MissionParser`,
`ScreenMatcher`, `AnchorEngine.predict` and the scenario-step part of
`AnchorDecisionPolicy.decide` in `core/decision` and `core/agent`), not the
engine itself. It reads `spec/anchors/<app>/` from this repository, plays the
part of the scenario step (launch the app, then identify the screen, vote the
next state, resolve the selector, act) through adb on the AndroidWorld
emulator, and reports every action. `DONE on <state>` means the anchor's
states, rules and selectors walked the real app to a final state the mission
kind accepts; it does not replace running the Kotlin engine once the anchor is
wired in.

Usage, from the repository root:

    python3 .opencode/skills/hopa-anchor-from-runs/scripts/mirror_engine.py \
        --app contacts --serial emulator-5554 \
        "Create a new contact for Li Wei. Their number is +8613800138000."

Run it from the state the benchmark task starts in (for AndroidWorld Contacts
that is an empty contacts provider). Reading screens with `uiautomator dump`
makes AndroidWorld's accessibility forwarder crash on rebind, so the script
switches that one service off around the run and switches it back as found.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

ADB: list[str] = []
HOPA_SERVICE = "com.hopa.android/com.hopa.capabilities.accessibility.state.HopaAccessibilityService"
FORWARDER_SERVICE = (
    "com.google.androidenv.accessibilityforwarder/"
    "com.google.androidenv.accessibilityforwarder.AccessibilityForwarder"
)
FORWARDER_APP = "com.google.androidenv.accessibilityforwarder"

LAUNCH_WAIT_ROUNDS = 4  # AnchorDecisionPolicy.LAUNCH_WAIT_ROUNDS
HOME_BACK_ROUNDS = 4  # AnchorDecisionPolicy.HOME_BACK_ROUNDS
THRESHOLD = 0.2  # AnchorEngine.DEFAULT_THRESHOLD
SETTLE_POLLS = 5
TYPABLE = re.compile(r"^[ -~]*$")


def sh(*args: str, binary: bool = False) -> str | bytes:
    result = subprocess.run(ADB + list(args), capture_output=True)
    return result.stdout if binary else result.stdout.decode("utf-8", "replace")


def dump() -> ET.Element:
    for _ in range(4):
        raw = sh("exec-out", "uiautomator", "dump", "/dev/tty", binary=True)
        start = raw.find(b"<?xml")
        end = raw.find(b"</hierarchy>")
        if start >= 0 and end > 0:
            return ET.fromstring(raw[start : end + len(b"</hierarchy>")])
        time.sleep(1.5)
    raise SystemExit("uiautomator returned no hierarchy")


def normalize(text: str) -> str:
    return text.replace("\u00a0", " ").strip()  # ScreenMatcher.normalize


def fill(text: str, variables: dict[str, str]) -> str:
    return re.sub(r"\$\{(\w+)\}", lambda m: variables.get(m.group(1), m.group(0)), text)


class Anchor:
    """One spec/anchors/<app> anchor, read the way AnchorLoader reads it."""

    def __init__(self, directory: Path):
        self.dir = directory
        self.app = json.loads((directory / "app.json").read_text())
        self.graph = json.loads((directory / "graph.json").read_text())
        self.rules = json.loads((directory / "rules.json").read_text())["rules"]
        self.states = {state["id"]: state for state in self.graph["states"]}
        self.package = self.app["package"]

    def parse(self, mission: str) -> tuple[str | None, dict[str, str]]:
        """Mirror of MissionParser.parse (patterns, whitespace, prefix/suffix strips)."""
        text = " ".join(mission.strip().split())
        if not TYPABLE.match(text):
            return None, {}
        stripped = text
        for prefix in sorted(self.app.get("strip_app_prefix", []), key=len, reverse=True):
            stripped = re.sub(r"^" + re.escape(prefix) + r"\s+", "", stripped, count=1, flags=re.I)
        for suffix in self.app.get("strip_app_suffix", []):
            stripped = re.sub(r"\s+" + re.escape(suffix) + r"\s*$", "", stripped, count=1, flags=re.I)
        for spec in self.app["missions"]:
            match = re.fullmatch(spec["pattern"], stripped, re.IGNORECASE)
            if not match:
                continue
            variables = {k: v.strip() for k, v in match.groupdict().items() if v is not None}
            for field, default in spec.get("defaults", {}).items():
                if not variables.get(field, "").strip():
                    variables[field] = default
            # A matched pattern with a bad field is NEEDS_USER: the person is
            # asked; MissionParser never falls through to another pattern.
            for field, kind in spec.get("fields", {}).items():
                if not check_field(field, variables.get(field, ""), kind):
                    return None, {}
            # "choice" fields map the prompt's words to the name the app shows.
            for field, choices in spec.get("choices", {}).items():
                said = variables.get(field, "").lower()
                shown = {k.lower(): v for k, v in choices.items()}.get(said)
                if shown is not None:
                    variables[field] = shown
            return spec.get("kind", "mission"), variables
        return None, {}

    def holds(self, condition: dict, nodes: list[dict], variables: dict[str, str]) -> bool:
        """Mirror of ScreenMatcher.holds for the condition kinds anchors use."""
        raw_value = condition["value"]
        raw_values = raw_value if isinstance(raw_value, list) else [raw_value]
        values = [fill(v, variables) for v in raw_values]
        scoped = [n for n in nodes if not condition.get("id") or n["id"].endswith(condition["id"])]
        kind = condition["kind"]
        squash = lambda text: re.sub(r"\s+", "", normalize(text)).lower()
        if kind == "has_id":
            return any(n["id"].endswith(v) for n in scoped for v in values)
        if kind == "none_id":
            return not any(n["id"].endswith(v) for n in scoped for v in values)
        if kind == "clickable_desc":
            return any(n["clickable"] and n["desc"] == v for n in scoped for v in values)
        if kind == "desc":
            return any(n["desc"] == v for n in scoped for v in values)
        if kind == "desc_prefix":
            return any(n["desc"].startswith(v) for n in scoped for v in values)
        if kind == "none_desc":
            return not any(n["desc"] == v for n in scoped for v in values)
        if kind == "none_desc_prefix":
            return not any(n["desc"].startswith(v) for n in scoped for v in values)
        if kind == "exactly_one_id":
            return all(sum(1 for n in nodes if n["id"].endswith(v)) == 1 for v in values)
        if kind in ("text", "text_any"):
            return any(normalize(n["text"]) == normalize(v) for n in scoped for v in values)
        if kind == "text_prefix":
            return any(normalize(n["text"]).startswith(normalize(v)) for n in scoped for v in values)
        if kind == "text_contains":
            return any(v and normalize(v).lower() in normalize(n["text"]).lower() for n in scoped for v in values)
        if kind == "text_squashed":
            return any(v and squash(n["text"]) == squash(v) for n in scoped for v in values)
        if kind == "focused_text":
            return any(n["focused"] and normalize(n["text"]) == normalize(v) for n in scoped for v in values)
        if kind == "none_text":
            return not any(normalize(n["text"]) == normalize(v) for n in scoped for v in values)
        if kind == "checked_id":
            return any(n["checked"] and n["id"].endswith(v) for n in scoped for v in values)
        if kind == "unchecked_id":
            return any(not n["checked"] and n["id"].endswith(v) for n in scoped for v in values)
        if kind == "focused_id":
            return any(n["focused"] and n["id"].endswith(v) for n in scoped for v in values)
        if kind == "none_focused_id":
            return not any(n["focused"] and n["id"].endswith(v) for n in scoped for v in values)
        return False

    def identify(self, nodes: list[dict], variables: dict[str, str]) -> str | None:
        """Mirror of ScreenMatcher.identify: highest priority whose landmarks all hold."""
        ordered = sorted(self.states.values(), key=lambda s: -s["identify"]["priority"])
        for state in ordered:
            conditions = state["identify"]["conditions"]
            if state["identify"]["priority"] > 0 and conditions:
                if all(self.holds(c, nodes, variables) for c in conditions):
                    return state["id"]
        return None

    def predict(self, calls: list[str], options: set[str], kind: str) -> str:
        """Mirror of AnchorEngine.predict for mission_kind rules."""
        raw: dict[str, float] = {}
        for rule in self.rules:
            if rule["intent_kind"] != "mission_kind" or kind not in rule["intent_value"]:
                continue
            progress = rule["progress_kind"]
            if progress == "last_call":
                matched = bool(calls) and calls[-1] == rule["progress_value"]
            elif progress == "history_has":
                matched = rule["progress_value"] in calls
            elif progress == "no_calls":
                matched = not calls
            else:
                matched = False
            if matched and rule["decision"] in options:
                raw[rule["decision"]] = max(raw.get(rule["decision"], -1.0), rule["probability"])
        top = max(raw.values(), default=0.0)
        leaders = [decision for decision, vote in raw.items() if vote == top]
        return "ask_model" if len(leaders) != 1 or top < THRESHOLD else leaders[0]


def check_field(field: str, value: str, kind: str) -> bool:
    """Mirror of MissionParser.checkField for the kinds anchors declare."""
    if not value.strip():
        return False
    if kind == "phone":
        return bool(re.fullmatch(r"[0-9]{7,15}", value))
    if kind in ("text", "email", "recipient", "username"):
        if not TYPABLE.match(value) or "%" in value or len(value) > 500 or '"' in value:
            return False
    return True


def resolve(selector: dict, nodes: list[dict], variables: dict[str, str]) -> dict | None:
    """Mirror of ScreenMatcher.resolve + tapAncestor: exactly one node, never a guess."""
    if selector["by"] == "point" or isinstance(selector.get("value"), list):
        x, y = selector["value"]
        return {
            "cls": "View", "id": "", "text": "", "desc": "", "clickable": True,
            "checked": False, "focused": False, "bounds": [x - 10, y - 10, x + 10, y + 10], "pkg": "",
        }
    field = {"resource-id": "id", "text": "text", "desc": "desc"}[selector["by"]]
    value = fill(selector["value"], variables)
    match = selector.get("match", "exact")
    def matches(node: dict) -> bool:
        value_at = node[field]
        if match == "exact":
            return value_at == value
        if match == "prefix":
            return value_at.startswith(value)
        if match == "endswith":
            return value_at.endswith(value)
        if match == "icontains":
            return bool(value) and value.lower() in value_at.lower()
        return bool(value) and value in value_at
    hits = [
        n
        for n in nodes
        if matches(n) and n["bounds"][2] > n["bounds"][0] and n["bounds"][3] > n["bounds"][1]
    ]
    if selector.get("min_y") is not None:
        hits = [n for n in hits if n["bounds"][1] >= selector["min_y"]]
    if selector.get("max_y") is not None:
        hits = [n for n in hits if n["bounds"][1] < selector["max_y"]]
    within = selector.get("within_ids") or []
    if within:
        hits = [n for n in hits if any(n["id"].endswith(w) for w in within)]
    if selector.get("child_index") is not None:
        i = selector["child_index"]
        hits = [hits[i]] if len(hits) > i else []
    if len(hits) > 1:
        clickable = [n for n in hits if n["clickable"]]
        if len(clickable) == 1:
            hits = clickable
    if len(hits) != 1:
        return None
    hit = hits[0]
    if selector.get("tap") == "clickable_ancestor" and not hit["clickable"]:
        containing = [
            n
            for n in nodes
            if n["clickable"]
            and n["bounds"][0] <= hit["bounds"][0]
            and n["bounds"][1] <= hit["bounds"][1]
            and n["bounds"][2] >= hit["bounds"][2]
            and n["bounds"][3] >= hit["bounds"][3]
        ]
        if containing:
            # The innermost clickable container is the row.
            hit = min(containing, key=lambda n: (n["bounds"][2] - n["bounds"][0]) * (n["bounds"][3] - n["bounds"][1]))
    return hit


def observe(ui_packages: set[str], notes: list[str]) -> list[dict]:
    """The flattened tree, reduced to the anchor's own UI packages."""
    for _ in range(4):
        nodes: list[dict] = []

        def walk(element: ET.Element) -> None:
            x1, y1, x2, y2 = (int(v) for v in re.findall(r"\d+", element.get("bounds", "")))
            nodes.append(
                {
                    "cls": element.get("class", "").rsplit(".", 1)[-1],
                    "id": element.get("resource-id", ""),
                    "text": element.get("text", ""),
                    "desc": element.get("content-desc", ""),
                    "clickable": element.get("clickable") == "true",
                    "checked": element.get("checked") == "true",
                    "focused": element.get("focused") == "true",
                    "bounds": [x1, y1, x2, y2],
                    "pkg": element.get("package", ""),
                }
            )
            for child in element:
                walk(child)

        for child in dump():
            walk(child)
        close = next((n for n in nodes if n["id"].endswith("aerr_close")), None)
        if close is None:
            return nodes
        notes.append("    (dismissed a stray crash dialog of the AndroidWorld forwarder)")
        x = (close["bounds"][0] + close["bounds"][2]) // 2
        y = (close["bounds"][1] + close["bounds"][3]) // 2
        sh("shell", "input", "tap", str(x), str(y))
        time.sleep(2)
    return nodes


def run(anchor: Anchor, mission: str, notes: list[str]) -> tuple[str, list[tuple[str, str]]]:
    """One scenario step: launch the app, then decide/act until a final state."""
    kind, variables = anchor.parse(mission)
    if kind is None:
        return "FAIL: the mission matches no pattern", []
    ui_packages = {anchor.package, *anchor.app.get("ui_packages", [])}
    home = set(anchor.app.get("home_states", [])) | {anchor.app["home_state"]}
    calls: list[str] = []
    current: str | None = None
    home_reached = False
    launch_waits = 0
    back_home_rounds = 0
    expected: str | None = None
    tracked: str | None = None
    failed_moves = 0
    steps: list[tuple[str, str]] = []

    def resolve_actual(nodes: list[dict]) -> str | None:
        """Mirror of AnchorDecisionPolicy's resolve_actual: a tracked state holds while its
        landmarks match, unless a strictly higher-priority state clearly wins."""
        found = anchor.identify(nodes, variables)
        current = anchor.states.get(tracked) if tracked else None
        if current and all(anchor.holds(c, nodes, variables) for c in current["identify"]["conditions"]):
            if found and found != tracked and anchor.states[found]["identify"]["priority"] > current["identify"]["priority"]:
                actual = found
            else:
                actual = tracked
        else:
            actual = found
        # Indistinguishable terminal states (a photo mode after the shot looks like the
        # photo mode before it): once the move's target landmarks hold, the target is the
        # state the transition landed in.
        if expected is not None and expected != actual:
            target = anchor.states.get(expected)
            if target and all(anchor.holds(c, nodes, variables) for c in target["identify"]["conditions"]):
                actual = expected
        return actual

    sh("shell", "monkey", "-p", anchor.package, "-c", "android.intent.category.LAUNCHER", "1")  # the step's ui.launch
    time.sleep(3.5)
    for _ in range(60):
        nodes = [n for n in observe(ui_packages, notes) if n["pkg"] in ui_packages]
        if not nodes:
            if launch_waits < LAUNCH_WAIT_ROUNDS:
                launch_waits += 1
                time.sleep(1.5)
                continue
            return "FAIL: the app is not in front", steps
        actual = resolve_actual(nodes)
        for _poll in range(SETTLE_POLLS):
            if expected is None or actual == expected:
                break
            time.sleep(1.5)
            nodes = [n for n in observe(ui_packages, notes) if n["pkg"] in ui_packages]
            actual = resolve_actual(nodes)
        if expected is not None and actual != expected:
            failed_moves += 1
            notes.append(f"    (the move to {expected} did not land; the screen is {actual})")
            if failed_moves >= 2:
                return f"FAIL: the same step failed twice before {expected}", steps
        expected = None
        tracked = actual
        if actual is None:
            if launch_waits < LAUNCH_WAIT_ROUNDS:
                launch_waits += 1
                time.sleep(1.5)
                continue
            if back_home_rounds < HOME_BACK_ROUNDS:
                back_home_rounds += 1
                current = None
                sh("shell", "input", "keyevent", "KEYCODE_BACK")
                notes.append("    (unknown screen: Back)")
                time.sleep(1.5)
                continue
            return "FAIL: unknown screen", steps
        state = anchor.states[actual]
        # Like AnchorDecisionPolicy.finishAccepted: a final state ends the mission only
        # when it is a terminal of this mission kind; otherwise the rules keep going
        # (Clock's paused stopwatch is terminal for pause_stopwatch, not run_stopwatch).
        required = anchor.app.get("requires_typed", {}).get(kind)
        if state["final"] and actual in anchor.app.get("kind_terminals", {}).get(kind, []) and (
            required is None or required in calls or required == actual
        ):
            steps.append((actual, "finish"))
            return f"DONE on {actual} after {len(steps)} actions", steps
        if not home_reached and actual not in home:
            if back_home_rounds < HOME_BACK_ROUNDS:
                back_home_rounds += 1
                current = None
                sh("shell", "input", "keyevent", "KEYCODE_BACK")
                notes.append("    (home prelude: Back)")
                time.sleep(1.5)
                continue
            return "FAIL: cannot drive the app to its home state", steps
        home_reached = True
        if actual != current:
            current = actual
            calls.append(actual)
        options = {t["to"] for t in state["transitions"]} | {"finish"}
        following = anchor.predict(calls, options, kind)
        if following == "ask_model":
            return f"FAIL: the rules abstain at {actual}", steps
        acted = False
        for transition in [t for t in state["transitions"] if t["to"] == following]:
            if transition["op"] in ("click", "long_press"):
                hit = resolve(transition["find"], nodes, variables)
                if hit is None:
                    continue
                x = (hit["bounds"][0] + hit["bounds"][2]) // 2
                y = (hit["bounds"][1] + hit["bounds"][3]) // 2
                if transition["op"] == "long_press":
                    sh("shell", "input", "swipe", str(x), str(y), str(x), str(y), "800")
                    steps.append((actual, f"long-press {str(transition['find']['value']).split('/')[-1]} at {x},{y}"))
                else:
                    sh("shell", "input", "tap", str(x), str(y))
                    steps.append((actual, f"click {str(transition['find']['value']).split('/')[-1]} at {x},{y}"))
            elif transition["op"] == "set_text":
                focused = next((n for n in nodes if n["focused"] and n["cls"].endswith("EditText")), None)
                if focused is None:
                    continue
                template = transition["text"]
                text = fill(template, {**variables, "current_text": focused["text"]})
                # HOPA's ui.type uses ACTION_SET_TEXT (replaces the whole value); `input text`
                # appends, so clear the focused field first to mirror the replacement.
                sh("shell", "input", "keyevent", "KEYCODE_MOVE_END")
                for _ in range(len(focused["text"])):
                    sh("shell", "input", "keyevent", "KEYCODE_DEL")
                parts = text.split("\n")
                for i, part in enumerate(parts):
                    if part:
                        sh("shell", "input", "text", part.replace(" ", "%s"))
                    if i < len(parts) - 1:
                        sh("shell", "input", "keyevent", "KEYCODE_ENTER")
                steps.append((actual, f"type {text!r} into the focused field"))
            elif transition["op"] == "press":
                key = transition.get("key", "BACK")
                sh("shell", "input", "keyevent", f"KEYCODE_{key}")
                steps.append((actual, f"press {key}"))
            elif transition["op"] == "swipe":
                move = transition.get("move") or {}
                if move.get("from") and move.get("to"):
                    (x1, y1), (x2, y2) = move["from"], move["to"]
                else:
                    x1, y1, x2, y2 = 540, 1800, 540, 900
                duration = int(move.get("duration_ms", 600))
                sh("shell", "input", "swipe", str(x1), str(y1), str(x2), str(y2), str(duration))
                steps.append((actual, f"swipe {x1},{y1} -> {x2},{y2}"))
            if transition.get("then"):
                steps.append((actual, "finish (" + transition["then"] + ")"))
                return f"DONE on {actual} after {len(steps)} actions", steps
            expected = transition["to"]
            acted = True
            time.sleep(1.2)
            break
        if not acted:
            return f"FAIL: cannot reach {following} from {actual} on this screen", steps
    return "FAIL: step budget", steps


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--app", default="contacts", help="anchor id under spec/anchors/ (default: contacts)")
    parser.add_argument("--serial", default="emulator-5554", help="adb device serial")
    parser.add_argument("--anchor-dir", help="anchor directory (default: <repo>/spec/anchors/<app>)")
    parser.add_argument("missions", nargs="+", help="mission lines, as the planner would write them")
    args = parser.parse_args()
    repo = Path(__file__).resolve().parents[4]
    anchor_dir = Path(args.anchor_dir) if args.anchor_dir else repo / "spec" / "anchors" / args.app
    if not (anchor_dir / "app.json").exists():
        print(f"no anchor at {anchor_dir}", file=sys.stderr)
        return 2
    ADB.extend(["adb", "-s", args.serial])
    anchor = Anchor(anchor_dir)
    failures = 0
    try:
        sh("shell", "am", "force-stop", FORWARDER_APP)
        sh("shell", "settings", "put", "secure", "enabled_accessibility_services", HOPA_SERVICE)
        time.sleep(2)
        for mission in args.missions:
            sh("shell", "am", "force-stop", anchor.package)
            time.sleep(1.5)
            notes: list[str] = []
            result, steps = run(anchor, mission, notes)
            failures += not result.startswith("DONE")
            print(f"\n=== {mission}\n    parsed as: {anchor.parse(mission)}")
            for index, (state, action) in enumerate(steps, 1):
                print(f"    {index:2d}. {anchor.states[state]['label'][:56]:56s} -> {action}")
            for note in notes:
                print(note)
            print(f"    RESULT: {result}")
        if args.app == "contacts":
            rows = sh(
                "shell", "content", "query", "--uri", "content://contacts/phones/", "--projection", "display_name:number"
            )
            print("\ncontacts on the device afterwards:")
            print("   ", rows.strip() or "(none)")
    finally:
        sh("shell", "settings", "put", "secure", "enabled_accessibility_services", f"{HOPA_SERVICE}:{FORWARDER_SERVICE}")
        time.sleep(8)
        if "accessibilityforwarder" in sh("shell", "dumpsys", "window"):
            sh("shell", "am", "force-stop", FORWARDER_APP)
            time.sleep(4)
        enabled = sh("shell", "settings", "get", "secure", "enabled_accessibility_services").strip()
        services = sh("shell", "dumpsys", "accessibility")
        bound = "accessibilityforwarder" in services.split("Bound services")[1].split("Enabled services")[0]
        print(f"\nforwarder service restored: enabled={enabled == f'{HOPA_SERVICE}:{FORWARDER_SERVICE}'} bound={bound}")
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
