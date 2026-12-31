"""Tests for the generated model-facing anchor capability manifest."""

from __future__ import annotations

import importlib.util
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "tools" / "scripts" / "build-anchor-capabilities.py"
OUTPUT = ROOT / "spec" / "anchors" / "capabilities.v1.json"


def _module():
    spec = importlib.util.spec_from_file_location("build_anchor_capabilities", SCRIPT)
    assert spec and spec.loader
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def test_manifest_is_current() -> None:
    module = _module()
    assert OUTPUT.read_text(encoding="utf-8") == module.render()


def test_manifest_has_clean_mission_shapes_and_no_regexes() -> None:
    text = OUTPUT.read_text(encoding="utf-8")
    document = json.loads(text)
    assert "(?P<" not in text
    apps = {app["id"]: app for app in document["apps"]}
    assert {"camera", "gemini", "whatsapp", "gmail", "maps"} <= set(apps)
    gemini = {mission["kind"]: mission for mission in apps["gemini"]["missions"]}
    share = gemini["share_generated_picture"]
    assert share["templates"] == ["Share generated picture on {app} to {contact}"]
    assert share["fields"] == {"app": "text", "contact": "recipient"}
    assert "whatsapp" in share["choices"]["app"]
    assert "WhatsApp" not in share["choices"]["app"]
    assert apps["gemini"]["sends"] is True
    assert apps["camera"]["sends"] is False
    assert "eta" in apps["maps"]["values"]
    files = {mission["kind"]: mission for mission in apps["files"]["missions"]}
    assert files["delete_file"]["templates"] == [
        "Delete the file {filename} from the Android filesystem located in the {subfolder} folder"
    ]
    assert files["move_file"]["templates"] == [
        "Move the file {file_name} from {source_folder} to {destination_folder}"
    ]
    assert files["move_file"]["fields"] == {
        "filename": "text",
        "source": "text",
        "destination": "text",
    }
    assert "Move the file sample_pdf.pdf from Documents to Downloads" in files["move_file"]["examples"]
    camera_video = next(task for task in apps["camera"]["tasks"] if task["id"] == "take_video")
    assert camera_video["params"]["seconds"]["default"] == "30"
    maps = {mission["kind"]: mission for mission in apps["maps"]["missions"]}
    assert maps["navigate"]["templates"] == ["navigate from {src} to {dst}"]
    osmand = {mission["kind"]: mission for mission in apps["osmand"]["missions"]}
    assert all(mission["choices"] == {} for mission in osmand.values())
    assert all(mission["fields"] == {"location": "text"} for mission in osmand.values())
    tasks = {mission["kind"]: mission for mission in apps["tasks"]["missions"]}
    assert all(mission["choices"] == {} for mission in tasks.values())
    assert tasks["tasks_due_on_date"]["fields"] == {"date": "date"}
    assert tasks["tasks_completed_for_date"]["fields"] == {"date": "date"}
