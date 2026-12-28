"""Minimal Mode B AndroidWorld smoke test for HOPA's 3-tier CPU-only ladder.

Runs ONLY 3 focused smoke tests (NOT the full 116-task sweep):
  1. anchor_pass      - SystemWifiTurnOff resolved by Anchor (0 mmBERT, 0 VLM loads)
  2. hybrid_fallback  - Anchor -> packed mmBERT -> lazy CPU VLM (real screenshot, zero HTTP)
  3. hybrid_to_remote - Anchor -> Hybrid Tier C PREMATURE_DONE -> monotone Remote escalation

Reuses AndroidWorld env setup and AWDevice from hopa/integrations/androidworld (read-only).
"""
import argparse
import base64
import json
import os
import subprocess
import sys
import time
from pathlib import Path

HOPA_DEV = Path(__file__).resolve().parents[3]
HOPA_REPO = Path(os.environ.get("HOPA_REPO", str(HOPA_DEV.parent / "hopa")))
HOPA_PY = HOPA_REPO / "integrations/androidworld"
if HOPA_PY.is_dir():
    sys.path.insert(0, str(HOPA_PY))

from android_world import registry  # noqa: E402
from android_world.env import env_launcher  # noqa: E402
from aw_agent_mai_fallback import AWDeviceWithScreenshot  # noqa: E402
from run_task import setup_emulator_baseline  # noqa: E402


DEFAULT_BIN = Path(os.environ.get("HOPA_AWBRIDGE_BIN", str(HOPA_DEV / "apps/windows/awbridge/build/install/hopa-windows-awbridge/bin/hopa-windows-awbridge.bat")))
DEFAULT_DLL_DIR = Path(os.environ.get("HOPA_HOST_NATIVE_DIR", str(HOPA_DEV / "build/host-native")))
DEFAULT_SPEC_DIR = Path(os.environ.get("HOPA_SPEC_DIR", str(HOPA_DEV / "spec/anchors")))
DEFAULT_MMBERT = Path(os.environ.get("HOPA_MMBERT_GGUF", str(HOPA_PY / "build/models/mmbert/c1_last_f32.gguf")))
DEFAULT_VLM = Path(os.environ.get("HOPA_VLM_GGUF", str(HOPA_PY / "build/models/holo-3.1-4b/Holo-3.1-4B-q4_k_m.gguf")))
DEFAULT_MMPROJ = Path(os.environ.get("HOPA_MMPROJ_GGUF", str(HOPA_PY / "build/models/holo-3.1-4b/Holo-3.1-4B-q8_0.mmproj")))
DEFAULT_ADB = os.environ.get("HOPA_ADB", r"C:\Android\platform-tools\adb.exe")


def _forest_to_obs_tree(forest):
    """Convert AndroidWorld's raw Accessibility forest to full ObservationNode JSON.

    Unlike AWDevice's mmbert-filtered candidate list (which drops non-clickable
    containers like `settings_homepage_container`), AnchorDecisionPolicy expects
    the full AccessibilityNodeInfo hierarchy just like Android production.
    """
    counter = [0]

    def convert(node):
        idx = counter[0]
        counter[0] += 1
        b = getattr(node, "bounds_in_screen", None)
        bounds = (
            [int(b.left), int(b.top), int(b.right), int(b.bottom)]
            if b is not None
            else None
        )
        kids = []
        for child in getattr(node, "children", ()) or ():
            kids.append(convert(child))
        return {
            "ref": f"n{idx}",
            "type": getattr(node, "class_name", "") or "",
            "text": getattr(node, "text", "") or "",
            "description": getattr(node, "content_description", "") or "",
            "id": getattr(node, "view_id_resource_name", "") or "",
            "bounds": bounds,
            "clickable": bool(getattr(node, "is_clickable", False) or getattr(node, "is_long_clickable", False)),
            "enabled": getattr(node, "is_enabled", True) is not False,
            "checked": bool(getattr(node, "is_checked", False)),
            "scrollable": bool(getattr(node, "is_scrollable", False)),
            "visible": getattr(node, "is_visible_to_user", True) is not False,
            "focused": bool(getattr(node, "is_focused", False)),
            "children": kids,
        }

    roots = []
    for w in getattr(forest, "windows", ()) or ():
        # Build parent->children map from flat window.tree.nodes.
        tree = getattr(w, "tree", None)
        nodes = list(getattr(tree, "nodes", ()) or ()) if tree is not None else []
        if not nodes:
            continue
        by_id = {getattr(n, "unique_id", i): n for i, n in enumerate(nodes)}

        def build(n, depth=0):
            if depth > 40:
                return None
            idx = counter[0]
            counter[0] += 1
            b = getattr(n, "bounds_in_screen", None)
            bounds = (
                [int(b.left), int(b.top), int(b.right), int(b.bottom)]
                if b is not None
                else None
            )
            kids = []
            for cid in getattr(n, "child_ids", ()) or ():
                cn = by_id.get(cid)
                if cn is not None:
                    ck = build(cn, depth + 1)
                    if ck is not None:
                        kids.append(ck)
            return {
                "ref": f"n{idx}",
                "type": getattr(n, "class_name", "") or "",
                "text": getattr(n, "text", "") or "",
                "description": getattr(n, "content_description", "") or "",
                "id": getattr(n, "view_id_resource_name", "") or "",
                "bounds": bounds,
                "clickable": bool(getattr(n, "is_clickable", False) or getattr(n, "is_long_clickable", False)),
                "enabled": getattr(n, "is_enabled", True) is not False,
                "checked": bool(getattr(n, "is_checked", False)),
                "scrollable": bool(getattr(n, "is_scrollable", False)),
                "visible": getattr(n, "is_visible_to_user", True) is not False,
                "focused": bool(getattr(n, "is_focused", False)),
                "children": kids,
            }

        root_node = build(nodes[0])
        if root_node is not None:
            roots.append(root_node)

    return {
        "ref": "root",
        "type": "android.widget.FrameLayout",
        "text": "",
        "description": "",
        "id": "",
        "bounds": None,
        "clickable": False,
        "enabled": True,
        "checked": False,
        "scrollable": False,
        "visible": True,
        "focused": False,
        "children": roots,
    }


def _dispatch(method, params, device, use_full_tree=False):
    if method == "device.observe":
        if use_full_tree:
            try:
                st = device.env.get_state(wait_to_stabilize=True)
                # Populate screenshot cache so lazy VLM fallback in full_tree mode receives live pixels.
                device.last_pixels = getattr(st, "pixels", None)
                device._last_png_bytes = None
                device.els = list(getattr(st, "ui_elements", None) or ())
                w, h = device.env.logical_screen_size
                tree = _forest_to_obs_tree(st.forest)
                centers = {}
                def _index_centers(n):
                    b = n.get("bounds")
                    r = n.get("ref")
                    if r and b and len(b) == 4:
                        centers[r] = ((int(b[0]) + int(b[2])) // 2, (int(b[1]) + int(b[3])) // 2)
                    for c in n.get("children") or ():
                        _index_centers(c)
                _index_centers(tree)
                device._full_tree_centers = centers
                fg = device.foreground()
                if not fg:
                    fg = next(
                        (
                            getattr(el, "package_name", "")
                            for el in (st.ui_elements or ())
                            if getattr(el, "package_name", "") not in ("", "com.android.systemui")
                        ),
                        "",
                    )
                # Compact diagnostic summary for anchor state matching.
                cues = []
                def _walk(n):
                    nid = n.get("id") or ""
                    ntxt = n.get("text") or ""
                    if any(k in nid for k in ("settings_homepage_container", "homepage_title", "search_action_bar", "action_bar", "switch_widget", "title")):
                        if ntxt or "switch_widget" in nid or "container" in nid or "action_bar" in nid:
                            tag = f"{nid.split('/')[-1]}={ntxt!r}" if ntxt else nid.split("/")[-1]
                            if n.get("checked"):
                                tag += "[checked]"
                            cues.append(tag)
                    for c in n.get("children") or ():
                        _walk(c)
                _walk(tree)
                print(f"      [obs-full] app={fg!r} cues={cues[:10]}", flush=True)
                return {
                    "width": int(w),
                    "height": int(h),
                    "app": fg,
                    "focus": "",
                    "text": "",
                    "tree": tree,
                }
            except Exception as exc:
                print(f"    [warn] full_tree fallback: {exc}", flush=True)
        return device.observe()
    if method == "device.tap":
        if use_full_tree:
            print(f"      [tap] {params}", flush=True)
        device.tap(params.get("ref"), params.get("x"), params.get("y"))
        return {}
    if method == "device.double_tap":
        device.double_tap(params.get("ref"), params.get("x"), params.get("y"))
        return {}
    if method == "device.long_press":
        device.long_press(params.get("ref"), params.get("x"), params.get("y"))
        return {}
    if method == "device.type":
        ref = params.get("ref")
        x, y = params.get("x"), params.get("y")
        if (x is None or y is None) and ref:
            xy = getattr(device, "_full_tree_centers", {}).get(ref)
            if xy is not None:
                x, y = xy
        if x is not None and y is not None and not (isinstance(ref, str) and ref.startswith("i")):
            device._pending_vlm_type_coord = (int(x), int(y))
            ref = None
        if use_full_tree:
            print(f"      [type] ref={params.get('ref')} xy=({x},{y}) len={len(params['text'])}", flush=True)
        device.type(params["text"], ref)
        return {}
    if method == "device.swipe":
        device.swipe(params["x1"], params["y1"], params["x2"], params["y2"])
        return {}
    if method == "device.back":
        device.back()
        return {}
    if method == "device.home":
        device.home()
        return {}
    if method == "device.key":
        device.press_key(params.get("key", ""))
        return {}
    if method == "device.launch":
        device.launch(params["app"])
        return {}
    if method == "device.stop":
        device.stop(params["app"])
        return {}
    if method == "device.foreground":
        return {"app": device.foreground()}
    if method == "device.apps":
        return {"apps": device.apps()}
    if method == "device.screenshot":
        shot = device.screenshot()
        if shot is None:
            return {"b64": None}
        if isinstance(shot, (bytes, bytearray)):
            return {"b64": base64.b64encode(bytes(shot)).decode("ascii")}
        return {"b64": str(shot)}
    raise ValueError(f"unknown RPC method: {method}")


def run_bridge_case(bin_path, dll_dir, cmd, device, wall_s=180, use_full_tree=False):
    import queue
    import threading

    env = os.environ.copy()
    existing_opts = env.get("JAVA_TOOL_OPTIONS", "").strip()
    lib_opt = f"-Djava.library.path={dll_dir}"
    env["JAVA_TOOL_OPTIONS"] = f"{existing_opts} {lib_opt}".strip()
    p = subprocess.Popen(
        [str(bin_path)],
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
        env=env,
    )
    stderr_lines = []

    def _drain_stderr():
        for ln in p.stderr:
            stderr_lines.append(ln)
            if len(stderr_lines) > 200:
                del stderr_lines[:100]

    out_q = queue.Queue()

    def _drain_stdout():
        for ln in p.stdout:
            out_q.put(ln)
        out_q.put(None)

    t_err = threading.Thread(target=_drain_stderr, daemon=True)
    t_out = threading.Thread(target=_drain_stdout, daemon=True)
    t_err.start()
    t_out.start()

    events = []
    done = None
    t0 = time.time()
    p.stdin.write(json.dumps(cmd) + "\n")
    p.stdin.flush()
    try:
        while True:
            rem = wall_s - (time.time() - t0)
            if rem <= 0:
                p.kill()
                return {
                    "done": None,
                    "events": events,
                    "error": f"wall_timeout>{wall_s}s",
                    "stderr": "".join(stderr_lines),
                    "wall_s": round(time.time() - t0, 2),
                }
            try:
                line = out_q.get(timeout=min(1.0, rem))
            except queue.Empty:
                continue
            if line is None:
                break
            line_s = line.strip()
            if not line_s.startswith("{"):
                stderr_lines.append(f"[stdout-nonjson] {line}")
                continue
            msg = json.loads(line_s)
            if "event" in msg:
                events.append(msg)
                print(f"    [ev] {msg['event']}: {json.dumps(msg['body'], ensure_ascii=False)[:260]}", flush=True)
                if msg["event"] == "done":
                    done = msg["body"]
                    break
                continue
            mid = msg["id"]
            method = msg["method"]
            params = msg.get("params") or {}
            try:
                res = _dispatch(method, params, device, use_full_tree=use_full_tree)
                reply = {"id": mid, "result": res}
            except Exception as exc:
                reply = {"id": mid, "error": f"{type(exc).__name__}: {exc}"}
            print(f"    [rpc] {method} -> {'err' if 'error' in reply else 'ok'}", flush=True)
            p.stdin.write(json.dumps(reply) + "\n")
            p.stdin.flush()
    finally:
        try:
            p.stdin.close()
        except Exception:
            pass
        try:
            p.wait(timeout=30)
        except Exception:
            p.kill()
        t_err.join(timeout=2)
    stderr_txt = "".join(stderr_lines)
    return {"done": done, "events": events, "stderr": stderr_txt, "rc": p.returncode, "wall_s": round(time.time() - t0, 2)}


def make_task(task_name, seed=11):
    reg = registry.TaskRegistry().get_registry(registry.TaskRegistry.ANDROID_WORLD_FAMILY)
    cls = reg[task_name]
    params = cls.generate_random_params()
    if hasattr(params, "seed"):
        params.seed = seed
    return cls(params)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--bin", type=Path, default=DEFAULT_BIN)
    ap.add_argument("--dll-dir", type=Path, default=DEFAULT_DLL_DIR)
    ap.add_argument("--spec-dir", type=Path, default=DEFAULT_SPEC_DIR)
    ap.add_argument("--mmbert", type=Path, default=DEFAULT_MMBERT)
    ap.add_argument("--vlm", type=Path, default=DEFAULT_VLM)
    ap.add_argument("--mmproj", type=Path, default=DEFAULT_MMPROJ)
    ap.add_argument("--adb", default=DEFAULT_ADB)
    ap.add_argument("--console-port", type=int, default=5554)
    ap.add_argument("--out", type=Path, default=HOPA_DEV / "build/modeb_smoke_results.json")
    ap.add_argument("--cases", default="anchor_pass,hybrid_fallback,hybrid_to_remote")
    ap.add_argument("--auto-approve", action="store_true", help="Explicitly auto-approve non-send benchmark prompts (deny by default).")
    ap.add_argument("--min-top-logit", type=float, default=-15.0)
    args = ap.parse_args()

    selected = [c.strip() for c in args.cases.split(",") if c.strip()]
    print(f"Connecting to emulator console_port={args.console_port} ...", flush=True)
    env = env_launcher.load_and_setup_env(
        console_port=args.console_port,
        emulator_setup=False,
        adb_path=args.adb,
    )
    setup_emulator_baseline(env)
    device = AWDeviceWithScreenshot(env)

    base_cmd = {
        "spec_dir": str(args.spec_dir),
        "anchor_apps": ["settings"],
        "mmbert_gguf": str(args.mmbert),
        "vlm_gguf": str(args.vlm),
        "mmproj_gguf": str(args.mmproj),
        "auto_approve": bool(args.auto_approve),
        "allow_anchor_launch": True,
        "image_max_tokens": 512,
        "vlm_max_tokens": 128,
        "min_top_logit": float(args.min_top_logit),
        "threads": 6,
    }

    cases = {
        "anchor_pass": {
            "task": "SystemWifiTurnOff",
            "goal_override": "Turn wifi off.",
            "cmd_extra": {
                "run_id": "smoke-anchor-pass",
                "max_steps": 15,
                "force_hybrid": False,
                "has_remote_fallback": False,
            },
            "wall_s": 120,
            "eval_aw": True,
            "full_tree": True,
        },
        "anchor_bt": {
            "task": "SystemBluetoothTurnOff",
            "goal_override": "Turn bluetooth off.",
            "cmd_extra": {
                "run_id": "smoke-anchor-bt",
                "max_steps": 15,
                "force_hybrid": False,
                "has_remote_fallback": False,
            },
            "wall_s": 120,
            "eval_aw": True,
            "full_tree": True,
        },
        "hybrid_fallback": {
            "task": "SystemWifiTurnOff",
            "goal_override": "Turn wifi off.",
            "cmd_extra": {
                "run_id": "smoke-hybrid-fallback",
                "max_steps": 1,
                "force_hybrid": True,
                "force_mmbert_miss": True,
                "has_remote_fallback": False,
            },
            "wall_s": 240,
            "eval_aw": False,
            "full_tree": False,
        },
        "hybrid_home_gbnf": {
            "task": "SystemWifiTurnOff",
            "goal_override": "Turn wifi off.",
            "start_home": True,
            "cmd_extra": {
                "run_id": "smoke-hybrid-home-gbnf",
                "max_steps": 1,
                "force_hybrid": True,
                "force_mmbert_miss": True,
                "has_remote_fallback": False,
            },
            "wall_s": 240,
            "eval_aw": False,
            "full_tree": False,
        },
        "hybrid_to_remote": {
            "task": "SystemWifiTurnOff",
            "goal_override": "Turn wifi off.",
            "cmd_extra": {
                "run_id": "smoke-hybrid-to-remote",
                "max_steps": 4,
                "force_hybrid": True,
                "force_mmbert_miss": True,
                "force_premature_done": True,
                "has_remote_fallback": True,
            },
            "wall_s": 120,
            "eval_aw": False,
            "full_tree": False,
        },
        # Real end-to-end ladder cases (no force_hybrid / no force_mmbert_miss / no force_premature_done).
        "wifi_on": {
            "task": "SystemWifiTurnOn",
            "cmd_extra": {
                "run_id": "ladder-wifi-on",
                "anchor_apps": ["settings", "clock"],
                "max_steps": 15,
                "hybrid_max_steps": 3,
                "has_remote_fallback": True,
            },
            "wall_s": 180,
            "eval_aw": True,
            "full_tree": True,
        },
        "bt_on": {
            "task": "SystemBluetoothTurnOn",
            "cmd_extra": {
                "run_id": "ladder-bt-on",
                "anchor_apps": ["settings", "clock"],
                "max_steps": 15,
                "hybrid_max_steps": 3,
                "has_remote_fallback": True,
            },
            "wall_s": 180,
            "eval_aw": True,
            "full_tree": True,
        },
        "clock_sw": {
            "task": "ClockStopWatchRunning",
            "cmd_extra": {
                "run_id": "ladder-clock-sw",
                "anchor_apps": ["settings", "clock"],
                "max_steps": 15,
                "hybrid_max_steps": 3,
                "has_remote_fallback": True,
            },
            "wall_s": 180,
            "eval_aw": True,
            "full_tree": True,
        },
        "brightness_max": {
            "task": "SystemBrightnessMax",
            "cmd_extra": {
                "run_id": "ladder-brightness-max",
                "anchor_apps": ["settings", "clock"],
                "max_steps": 18,
                "hybrid_max_steps": 2,
                "has_remote_fallback": True,
            },
            "wall_s": 240,
            "eval_aw": True,
            "full_tree": True,
        },
        "markor_escalate": {
            "task": "MarkorCreateNote",
            "cmd_extra": {
                "run_id": "ladder-markor-escalate",
                "anchor_apps": ["settings", "clock"],
                "max_steps": 6,
                "hybrid_max_steps": 2,
                "has_remote_fallback": True,
            },
            "wall_s": 240,
            "eval_aw": True,
            "full_tree": True,
        },
    }

    results = {}
    try:
        for name in selected:
            spec = cases[name]
            print(f"\n=== CASE: {name} ({spec['task']}) ===", flush=True)
            task = make_task(spec["task"], seed=11)
            task.initialize_task(env)
            goal = spec.get("goal_override") or task.goal
            if spec.get("full_tree") or spec.get("start_home"):
                # Reset to home before running so anchor launches Settings (or VLM sees home screen).
                device.home()
                time.sleep(1.0)
            else:
                # Open Settings so packed mmBERT + VLM see a real live app screen.
                device.launch("com.android.settings")
                time.sleep(2.0)

            cmd = dict(base_cmd)
            cmd.update(spec["cmd_extra"])
            cmd["goal"] = goal
            out = run_bridge_case(
                args.bin,
                args.dll_dir,
                cmd,
                device,
                wall_s=spec["wall_s"],
                use_full_tree=bool(spec.get("full_tree")),
            )
            if spec.get("eval_aw"):
                try:
                    aw_score = float(task.is_successful(env))
                except Exception as exc:
                    aw_score = f"err:{exc}"
                out["aw_score"] = aw_score
            try:
                task.tear_down(env)
            except Exception:
                pass
            results[name] = {
                "goal": goal,
                "aw_score": out.get("aw_score"),
                "wall_s": out.get("wall_s"),
                "rc": out.get("rc"),
                "done": out.get("done"),
                "events_count": len(out.get("events", [])),
                "stderr_tail": (out.get("stderr") or "")[-800:],
            }
            print(f"  RESULT {name}: resolved_by={out.get('done', {}).get('resolved_by') if out.get('done') else None} "
                  f"aw_score={out.get('aw_score')} wall_s={out.get('wall_s')}", flush=True)
    finally:
        try:
            env.close()
        except Exception:
            pass

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(results, indent=2), encoding="utf-8")
    print(f"\nSaved smoke results to {args.out}", flush=True)


if __name__ == "__main__":
    main()
