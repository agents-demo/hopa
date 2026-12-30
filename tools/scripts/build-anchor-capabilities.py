#!/usr/bin/env python3
"""Render the model-facing anchor capability manifest.

The planner no longer learns an app's mission shapes from regex patterns or
hand-written prompt sentences. This generator reads the shipped anchor data
(``spec/anchors/<app>/app.json`` and optional ``prompts.json``) and the
single-app task catalog (``spec/app-tasks/app-tasks.v1.json``) and writes one
clean, stable document:

  spec/anchors/capabilities.v1.json

The manifest contains app ids, mission kinds, typed slots, choices, human
mission templates/examples and the one-app tasks. Regexes stay in ``app.json``
for ``MissionParser`` validation only and never reach a model prompt.
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ANCHORS = ROOT / "spec" / "anchors"
TASKS = ROOT / "spec" / "app-tasks" / "app-tasks.v1.json"
OUTPUT = ANCHORS / "capabilities.v1.json"


def read(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def load_tasks() -> dict[str, dict]:
    if not TASKS.exists():
        return {}
    document = read(TASKS)
    return {app["id"]: app for app in document.get("apps", [])}


def mission_examples(app: str, prompts: dict) -> dict[str, list[str]]:
    examples: dict[str, list[str]] = {}
    for entry in prompts.get("prompts", []):
        if entry.get("status") != "OK":
            continue
        kind = entry.get("kind", "")
        prompt = entry.get("prompt", "")
        if not kind or not prompt:
            continue
        bucket = examples.setdefault(kind, [])
        if prompt not in bucket and len(bucket) < 3:
            bucket.append(prompt)
    return examples


def humanize(kind: str) -> str:
    text = kind.replace("_", " ").strip()
    return text[:1].upper() + text[1:] if text else ""


def clean_template(template: str, task: dict, aliases: dict[str, str]) -> str:
    """Drop derived placeholders and use the mission field names in templates."""
    derived = set(task.get("derived", {}).keys())
    for name in derived:
        template = template.replace("{" + name + "}", "")
    for name, target in aliases.items():
        template = template.replace("{" + name + "}", "{" + target + "}")
    return " ".join(template.split())


def task_summary(app_task: dict | None) -> list[dict]:
    if not app_task:
        return []
    tasks = []
    for task in app_task.get("tasks", []):
        if task.get("id") == "anchor":
            continue
        params = {}
        for name, param in task.get("params", {}).items():
            params[name] = {
                "type": param.get("type", "text"),
                "required": bool(param.get("required", True)),
                "description": param.get("description", ""),
                "values": param.get("values", []),
                "default": param.get("default", ""),
                "example": param.get("example", ""),
            }
        tasks.append(
            {
                "id": task.get("id", ""),
                "description": task.get("description", ""),
                "params": params,
            }
        )
    return tasks


def mission_entries(app_dir: Path, app: dict, app_task: dict | None) -> list[dict]:
    prompts_path = app_dir / "prompts.json"
    prompts = read(prompts_path) if prompts_path.exists() else {}
    examples_by_kind = mission_examples(app_dir.name, prompts)
    tasks_by_kind: dict[str, list[dict]] = {}
    for task in (app_task or {}).get("tasks", []):
        if task.get("id") == "anchor":
            continue
        kind = task.get("anchor", {}).get("kind", "")
        if kind:
            tasks_by_kind.setdefault(kind, []).append(task)

    merged: dict[str, dict] = {}
    aliases_by_kind: dict[str, dict[str, str]] = {}
    for mission in app.get("missions", []):
        kind = mission.get("kind", "mission")
        aliases = aliases_by_kind.setdefault(kind, {})
        entry = merged.setdefault(
            kind,
            {
                "kind": kind,
                "description": "",
                "fields": {},
                "choices": {},
                "defaults": {},
                "templates": [],
                "examples": [],
            },
        )
        fields = mission.get("fields") or {}
        for name, kind_type in fields.items():
            entry["fields"].setdefault(name, kind_type)
        for name, choices in (mission.get("choices") or {}).items():
            # MissionParser matches the lowercased mission against the choice
            # KEYS; the display labels ("All mail", "Top guest ratings") are
            # not accepted tokens, so only advertise the keys the model can
            # actually write.
            values = sorted({str(key).lower() for key in choices.keys()})
            if values:
                entry["choices"].setdefault(name, values)
        for name, value in (mission.get("defaults") or {}).items():
            if value != "":
                entry["defaults"].setdefault(name, value)
        # `fill` copies a captured field into an extra variable. A task
        # template may name that derived variable; normalize it back to the
        # field the mission fields declare. Keep this per mission kind so one
        # kind's fill mapping never rewrites another kind's placeholders.
        for target, source in (mission.get("fill") or {}).items():
            if source and source not in aliases:
                aliases[target] = source

    for kind, entry in merged.items():
        tasks = tasks_by_kind.get(kind, [])
        if tasks:
            entry["description"] = tasks[0].get("description", "")
            aliases = aliases_by_kind.get(kind, {})
            for task in tasks:
                template = task.get("anchor", {}).get("mission", "")
                if template:
                    cleaned = clean_template(template, task, aliases)
                    if cleaned and cleaned not in entry["templates"]:
                        entry["templates"].append(cleaned)
        if not entry["description"]:
            entry["description"] = humanize(kind)
        for prompt in examples_by_kind.get(kind, []):
            if prompt not in entry["examples"] and len(entry["examples"]) < 2:
                entry["examples"].append(prompt)
    return [merged[kind] for kind in sorted(merged)]


def render() -> str:
    tasks = load_tasks()
    apps = []
    for app_dir in sorted(path for path in ANCHORS.iterdir() if path.is_dir()):
        app_json = app_dir / "app.json"
        if not app_json.exists():
            continue
        app = read(app_json)
        app_task = tasks.get(app_dir.name)
        sends = bool(app.get("verify_send"))
        collect = app.get("collect_value") or {}
        values = sorted((collect.get("fields") or {}).keys())
        apps.append(
            {
                "id": app_dir.name,
                "name": app.get("name", app_dir.name),
                "package": app.get("package", ""),
                "sends": sends,
                "values": values,
                "missions": mission_entries(app_dir, app, app_task),
                "tasks": task_summary(app_task),
            }
        )
    document = {"schemaVersion": 1, "apps": apps}
    return json.dumps(document, ensure_ascii=False, indent=2) + "\n"


def main() -> int:
    text = render()
    if "--check" in sys.argv:
        if not OUTPUT.exists() or OUTPUT.read_text(encoding="utf-8") != text:
            print(
                f"{OUTPUT.relative_to(ROOT)} is stale; run tools/scripts/build-anchor-capabilities.py",
                file=sys.stderr,
            )
            return 1
        print("anchor capabilities are current")
        return 0
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT.write_text(text, encoding="utf-8", newline="\n")
    print(f"wrote {OUTPUT.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
