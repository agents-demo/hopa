"""Run a multi-app scenario on a live Android device via adb (G2).

A scenario chains anchor missions: the model's job in the app is to produce
the chain (which apps, which mission templates, which values); this driver
replays the chain on a device so the chain data can be verified without the
app. One mission per app step; the values a finished screen carried
(`collect_value`, e.g. maps' ETA) flow into the next step's mission template
through `<result:<app>.<slot>>` placeholders.

Safety, the same shape as the app's gate:

- an outward step (Gmail Send) never runs without the operator's `--approve`;
- a step whose required value is missing stops the scenario honestly instead
  of inventing it;
- the filled mission is re-parsed by the app's own mission patterns
  (`parse_mission`), so an ambiguous or invalid fill stops before any tap;
- a Send is still proven afterwards by the anchor's Sent snapshot.

Usage:

    python anchor_scenario.py --list
    python anchor_scenario.py --scenario maps-transit-to-gmail-eta \
        --prompt "Find public transport route from 'Haifa Duchifat 8' to \
'Tel-Aviv Arlozorov 22'. Send the ETA to recipient@example.com" \
        --approve

Exit codes match `anchor_replay.py`: 0 SUCCESS, 1 FAILED, 3 NEEDS_MODEL,
4 NEEDS_APPROVAL, 5 NEEDS_USER, 6 UNCONFIRMED, 7 NOT_FOUND.
"""
import argparse
import json
import os
import re
import sys

from anchor_replay import (LAST_RUN, fill, parse_mission, run_mission,
                           STATUS_CODES)

SPEC_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                        "spec", "scenarios")

_RESULT = re.compile(r"<result:([A-Za-z0-9]+)\.([A-Za-z0-9_]+)>")
_TYPABLE = str.maketrans({
    "\u2010": "-",
    "\u2011": "-",
    "\u2012": "-",
    "\u2013": "-",
    "\u2014": "-",
    "\u2015": "-",
    "\u2212": "-",
    "\u00a0": " ",
})


def typable(value):
    """Make a screen value safe for the mission's ASCII-only text contract."""
    return value.translate(_TYPABLE)


def scenario_paths():
    """{name: path} for every scenario JSON in spec/scenarios/."""
    out = {}
    for entry in os.listdir(SPEC_DIR):
        if entry.endswith(".json"):
            out[entry[:-5]] = os.path.join(SPEC_DIR, entry)
    return out


def load_scenario(name):
    """The scenario dict, resolved from a name or a path."""
    if os.path.isfile(name):
        with open(name, encoding="utf-8") as handle:
            return json.load(handle)
    path = scenario_paths().get(name)
    if path is None:
        raise SystemExit("no scenario {!r} (available: {})".format(
            name, ", ".join(sorted(scenario_paths()))))
    with open(path, encoding="utf-8") as handle:
        return json.load(handle)


def match_vars(scenario, prompt):
    """The trigger's named groups against the prompt, quotes stripped."""
    trigger = re.compile(scenario["trigger"], re.IGNORECASE)
    found = trigger.match(prompt)
    if found is None:
        return None
    out = {}
    for key, value in found.groupdict().items():
        if value is None:
            continue
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in "\"'":
            value = value[1:-1]
        out[key] = value
    return out


def fill_step(step, vars, collected, app):
    """The filled mission string for one scenario step.

    First the ${...} slots are filled from the trigger variables and the
    step's own vars, then `<result:<app>.<slot>>` placeholders are filled
    from the earlier steps' collected values. A placeholder whose value
    never arrived stays visible, so the caller can stop honestly before
    anything is tapped.
    """
    merged = dict(vars)
    merged.update(step.get("vars", {}))
    text = fill(step.get("mission", ""), merged)

    def result_value(match):
        value = collected.get(match.group(1), {}).get(match.group(2))
        return typable(value) if value else match.group(0)

    return _RESULT.sub(result_value, text)


def run_scenario(scenario, vars, threshold, max_steps, approve):
    """Run every step; the first non-success stops the scenario."""
    collected = {}

    def slot_value(slot):
        app_name, _, key = slot.partition(".")
        return collected.get(app_name, {}).get(key, "")

    for index, step in enumerate(scenario.get("steps", []), 1):
        app_name = step["app"]
        mission = fill_step(step, vars, collected, app_name)
        missing = [slot for slot in step.get("needs", []) if not slot_value(slot)]
        unresolved = sorted(".".join(pair) for pair in set(_RESULT.findall(mission)))
        if missing or unresolved:
            return result("NEEDS_USER", "step {} ({}): the value for {} never "
                          "arrived from the earlier step(s); nothing was done".format(
                              index, app_name, ", ".join(missing + unresolved)))
        print("=" * 72)
        print("SCENARIO {} | STEP {}/{} | APP: {} | MISSION: {!r}".format(
            scenario.get("name"), index, len(scenario.get("steps", [])),
            app_name, mission))
        app_path = os.path.join(SPEC_DIR, "..", "..", "anchor", "apps", app_name, "app.json")
        with open(os.path.normpath(app_path), encoding="utf-8") as handle:
            app = json.load(handle)
        status, kind, parsed_vars, spec, reason = parse_mission(app, mission)
        if status != "OK":
            return result("NEEDS_USER", "step {} ({}): the filled mission does "
                          "not parse ({}); nothing was done".format(index, app_name, reason))
        if step.get("outward") and not approve:
            return result("NEEDS_APPROVAL", "step {} ({}): the step sends "
                          "something out. Check the draft on the screen, then "
                          "re-run with --approve to let it send".format(index, app_name))
        code = run_mission(app_name, mission, threshold, max_steps,
                           resume=False, approve=False)
        if code != 0:
            return code
        collected[app_name] = dict(LAST_RUN.get("collected", {}))
        print("  step {} collected from {}: {}".format(
            index, app_name, collected[app_name] or "(nothing)"))
    print("=" * 72)
    print("SCENARIO {} finished: all {} step(s) succeeded".format(
        scenario.get("name"), len(scenario.get("steps", []))))
    for step_index, step in enumerate(scenario.get("steps", []), 1):
        print("  {}. {} -> {}".format(
            step_index, step["app"], collected.get(step["app"], {})))
    return 0


def result(status, detail):
    print("\nRESULT: {} - {}".format(status, detail))
    return STATUS_CODES[status]


def main():
    parser = argparse.ArgumentParser(description="Replay a multi-app scenario on a live device")
    parser.add_argument("--scenario", help="scenario name or JSON path")
    parser.add_argument("--list", action="store_true", help="list the scenarios")
    parser.add_argument("--prompt", help="the natural-language prompt the scenario trigger matches")
    parser.add_argument("--var", action="append", default=[], metavar="K=V",
                        help="one trigger variable, e.g. --var to=recipient@example.com")
    parser.add_argument("--approve", action="store_true",
                        help="consent for outward steps (sends); nothing sends without it")
    parser.add_argument("--threshold", type=float, default=0.2)
    parser.add_argument("--max-steps", type=int, default=25)
    args = parser.parse_args()

    if args.list:
        for name in sorted(scenario_paths()):
            scenario = load_scenario(name)
            print("{} - {}".format(name, scenario.get("description", "")))
        return 0
    if not args.scenario:
        parser.error("--scenario is required (or --list)")
    scenario = load_scenario(args.scenario)
    if args.prompt:
        vars = match_vars(scenario, args.prompt)
        if vars is None:
            return result("NEEDS_USER", "the prompt does not match the "
                          "scenario trigger {!r}".format(scenario["trigger"]))
    else:
        vars = {}
    for item in args.var:
        key, _, value = item.partition("=")
        vars[key] = value
    print("SCENARIO: {} | vars: {}".format(scenario.get("name"), vars))
    return run_scenario(scenario, vars, args.threshold, args.max_steps, args.approve)


if __name__ == "__main__":
    sys.exit(main())
