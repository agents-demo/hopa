#!/usr/bin/env python3
"""Validate the single-app task catalog (ADR-0037).

The file is the one source of truth the single-app task tool reads. This check
proves it is well formed and internally consistent:

- the document validates against `spec/schemas/app-tasks.schema.json`;
- app and task ids are unique, and every app names a shipped anchor app;
- every landing/progress state exists in that anchor's graph.json;
- every template placeholder is a declared parameter, a derived value, or a
  built-in date token;
- every anchor fallback template can be filled from the parameter examples and
  parses as the declared mission kind against the anchor's app.json patterns;
- every URL-bearing channel uses an allowed scheme and adheres to its declared
  URL prefixes.
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CATALOG = ROOT / "spec" / "app-tasks" / "app-tasks.v1.json"
SCHEMA = ROOT / "spec" / "schemas" / "app-tasks.schema.json"
ANCHORS = ROOT / "spec" / "anchors"

BUILTINS = {"today_slash", "tomorrow_slash", "date_ymd", "event_start", "two_weeks_date", "day_date"}
ALLOWED_SCHEMES = ("https:", "http:", "mailto:", "whatsapp:")
PLACEHOLDER = re.compile(r"\{([A-Za-z_][A-Za-z0-9_]*)\}")


def load(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def placeholders(template: str) -> set[str]:
    return set(PLACEHOLDER.findall(template))


def fill(template: str, values: dict[str, str]) -> str:
    return PLACEHOLDER.sub(lambda m: values.get(m.group(1), "{" + m.group(1) + "}"), template)


def example_values(task: dict, today: str, tomorrow: str, compact: str) -> dict[str, str]:
    values = {name: spec.get("example", "") for name, spec in task.get("params", {}).items()}
    values["today_slash"] = today
    values["tomorrow_slash"] = tomorrow
    if "date" in values and values["date"]:
        # The examples are M/D/Y; the calendar links use yyyyMMdd.
        parts = values["date"].split("/")
        if len(parts) == 3:
            month, day, year = (int(p) for p in parts)
            values["date_ymd"] = f"{year:04d}{month:02d}{day:02d}"
            values["event_start"] = f"{year:04d}-{month:02d}-{day:02d}T09:00"
    values.setdefault("date_ymd", compact)
    values.setdefault("event_start", "2027-02-07T09:00")
    values.setdefault("two_weeks_date", "2026-12-13")
    asked = values.get("dayofweek", "")
    weekdays = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    if asked in weekdays:
        # The check date 2026/11/29 is a Sunday; "this Monday" is the next day.
        values["day_date"] = "2026-11-" + f"{30 + weekdays.index(asked):02d}"
    else:
        values.setdefault("day_date", "2026-11-30")
    for name, derived in task.get("derived", {}).items():
        source = derived["source"]
        values[name] = derived["values"].get(values.get(source, ""), "")
    return values


def check() -> list[str]:
    problems: list[str] = []
    if not CATALOG.exists():
        return [f"missing {CATALOG.relative_to(ROOT)}"]
    document = load(CATALOG)
    try:
        from jsonschema import Draft202012Validator

        schema = load(SCHEMA)
        for error in Draft202012Validator(schema).iter_errors(document):
            problems.append(f"schema: {error.message}")
    except ImportError:
        problems.append("jsonschema is not installed")
    if problems:
        return problems

    seen_apps: set[str] = set()
    for app in document["apps"]:
        app_id = app["id"]
        if app_id in seen_apps:
            problems.append(f"duplicate app id {app_id}")
        seen_apps.add(app_id)
        anchor_dir = ANCHORS / app["anchor"]
        app_json = anchor_dir / "app.json"
        graph_json = anchor_dir / "graph.json"
        if not app_json.exists() or not graph_json.exists():
            problems.append(f"{app_id}: anchor '{app['anchor']}' has no app.json/graph.json")
            continue
        anchor_app = load(app_json)
        graph = load(graph_json)
        states = {state["id"] for state in graph["states"]}
        missions = anchor_app.get("missions", [])
        kinds = {m.get("kind", "mission") for m in missions}
        if app["package"] != anchor_app.get("package"):
            problems.append(f"{app_id}: package {app['package']} != anchor package {anchor_app.get('package')}")
        seen_tasks: set[str] = set()
        for task in app["tasks"]:
            task_id = task["id"]
            label = f"{app_id}.{task_id}"
            if task_id in seen_tasks:
                problems.append(f"{label}: duplicate task id")
            seen_tasks.add(task_id)
            params = task.get("params", {})
            derived = task.get("derived", {})
            values = example_values(task, "2026/11/29", "2026/11/30", "20261129")
            available = set(params) | set(derived) | BUILTINS
            for name in params:
                spec = params[name]
                if spec["type"] == "enum" and not spec.get("values"):
                    problems.append(f"{label}: enum parameter {name} has no values")
            for name, spec in derived.items():
                if spec["source"] not in params:
                    problems.append(f"{label}: derived {name} reads unknown parameter {spec['source']}")
                for source_value in params.get(spec["source"], {}).get("values", []):
                    if source_value not in spec["values"]:
                        problems.append(f"{label}: derived {name} misses enum value {source_value}")
            anchor = task["anchor"]
            kind = anchor.get("kind", "")
            if kind and kind not in kinds:
                problems.append(f"{label}: anchor kind '{kind}' is not in {app['anchor']}/app.json")
            mission = anchor["mission"]
            if mission != "{request}":
                for name in sorted(placeholders(mission) - available):
                    problems.append(f"{label}: anchor mission uses unknown placeholder {{{name}}}")
                filled = fill(mission, values)
                matched = next(
                    (
                        m
                        for m in missions
                        if m.get("kind", "mission") == (kind or m.get("kind", "mission"))
                        and re.match(m["pattern"], filled, re.IGNORECASE)
                    ),
                    None,
                )
                if matched is None:
                    problems.append(
                        f"{label}: anchor mission {filled!r} matches no {kind or 'anchor'} pattern"
                    )
            for index, channel in enumerate(task.get("channels", [])):
                cid = f"{label}.channels[{index}]"
                if channel["type"] == "api" and channel["action"] in ("api.call", "app.function"):
                    if channel["action"] == "api.call" and (
                        not channel.get("provider") or not channel.get("operation")
                    ):
                        problems.append(f"{cid}: api.call needs provider and operation")
                    if channel["action"] == "app.function" and not channel.get("function"):
                        problems.append(f"{cid}: app.function needs a function id")
                for name, kind in channel.get("requires", {}).items():
                    if name not in params:
                        problems.append(f"{cid}: requires names unknown parameter {name}")
                    elif params[name]["type"] != kind and not (
                        kind == "email" and params[name]["type"] in ("email", "recipient")
                    ):
                        problems.append(
                            f"{cid}: requires {name} to be {kind}, but it is {params[name]['type']}"
                        )
                for name in channel.get("raw_args", []):
                    if name not in params:
                        problems.append(f"{cid}: raw_args names unknown parameter {name}")
                for field in ("url", "text", "android_action"):
                    template = channel.get(field, "")
                    if not template:
                        continue
                    for name in sorted(placeholders(template) - available):
                        problems.append(f"{cid}: {field} uses unknown placeholder {{{name}}}")
                    if field == "url":
                        filled = fill(template, values)
                        if filled.startswith("{"):
                            problems.append(f"{cid}: url starts with an unfilled placeholder")
                        elif not filled.startswith(ALLOWED_SCHEMES):
                            problems.append(f"{cid}: url {filled!r} uses a disallowed scheme")
                        prefixes = channel.get("url_prefixes", [])
                        if prefixes and not any(filled.startswith(prefix) for prefix in prefixes):
                            problems.append(
                                f"{cid}: url {filled!r} does not start with any of {prefixes!r}"
                            )
                states_to_check = list(channel.get("landing", [])) + list(channel.get("progress", []))
                for mode_states in channel.get("landing_by_mode", {}).values():
                    states_to_check += mode_states
                for state in states_to_check:
                    if state not in states:
                        problems.append(f"{cid}: unknown anchor state {state}")
                for mode in channel.get("landing_by_mode", {}):
                    if mode not in params.get("mode", {}).get("values", []):
                        problems.append(f"{cid}: landing_by_mode names unknown mode {mode}")
    return problems


def main() -> int:
    problems = check()
    for problem in problems:
        print(f"FAIL  {problem}")
    print(f"{len(problems)} app task catalog problem(s)")
    return 1 if problems else 0


if __name__ == "__main__":
    raise SystemExit(main())
