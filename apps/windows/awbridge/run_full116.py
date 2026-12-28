"""Resumable full 116-task AndroidWorld Mode B ladder sweep.

Loads ALL anchors in spec/anchors/ (production behavior) and runs the real
Anchor -> Hybrid (packed mmBERT + lazy CPU VLM w/ GBNF, zero HTTP) -> Remote
escalation ladder. Persists every completed task immediately to JSONL so the
sweep is safely resumable after any emulator wedge or interruption.

Usage:
    python apps/windows/awbridge/run_full116.py [--start 0] [--limit 116] [--resume]
"""
import argparse
import json
import os
import statistics
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import run_smoke as rs  # noqa: E402
from android_world import registry  # noqa: E402
from android_world.env import env_launcher  # noqa: E402
from aw_agent_mai_fallback import AWDeviceWithScreenshot  # noqa: E402
from run_task import setup_emulator_baseline  # noqa: E402


def _adb_alive(adb_path: str, port: int) -> bool:
    serial = f"emulator-{port}"
    try:
        out = subprocess.check_output(
            [adb_path, "-s", serial, "shell", "getprop", "sys.boot_completed"],
            stderr=subprocess.DEVNULL,
            text=True,
            timeout=10,
        )
        return out.strip() == "1"
    except Exception:
        return False


def _load_completed(jsonl_path: Path):
    done = {}
    if not jsonl_path.is_file():
        return done
    for line in jsonl_path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line:
            continue
        try:
            row = json.loads(line)
            if "task" in row:
                done[row["task"]] = row
        except Exception:
            continue
    return done


def _summarize(rows, min_top_logit: float, out_summary: Path):
    all_logits = []
    mmbert_acted = 0
    mmbert_missed = 0
    escalation_counts = {}
    anchor_triggers = {}
    resolved_counts = {}
    tier_steps = {"anchor": 0, "hybrid": 0, "remote": 0}
    wall_by_tier = {"anchor": 0.0, "hybrid": 0.0, "remote": 0.0, "none": 0.0}
    false_done_total = 0
    leaked_vlm = 0
    pass_count = 0
    err_count = 0
    anchor_pass = 0
    anchor_total = 0

    for r in rows:
        by = r.get("resolved_by") or "none"
        resolved_counts[by] = resolved_counts.get(by, 0) + 1
        wall = float(r.get("wall_s") or 0.0)
        wall_by_tier[by] = round(wall_by_tier.get(by, 0.0) + wall, 2)
        if r.get("aw_score") == 1.0:
            pass_count += 1
        if r.get("error"):
            err_count += 1
        if by == "anchor":
            anchor_total += 1
            if r.get("aw_score") == 1.0:
                anchor_pass += 1
        logits = r.get("mmbert_top_logits") or []
        all_logits.extend(logits)
        acted = int(r.get("mmbert_acted") or 0)
        mmbert_acted += acted
        mmbert_missed += max(0, len(logits) - acted)
        false_done_total += int(r.get("false_done_blocked") or 0)
        if r.get("vlm_is_loaded_after_turn") is True:
            leaked_vlm += 1
        sbt = r.get("steps_by_tier") or {}
        for k in ("anchor", "hybrid", "remote"):
            tier_steps[k] += int(sbt.get(k) or 0)
        for msg in r.get("route_log") or []:
            if msg.startswith("hybrid:"):
                trig = msg.split(" ", 1)[0].replace("hybrid:", "")
                anchor_triggers[trig] = anchor_triggers.get(trig, 0) + 1
            elif msg.startswith("escalate:"):
                reason = msg.split(" ", 1)[0].replace("escalate:", "")
                escalation_counts[reason] = escalation_counts.get(reason, 0) + 1

    total_mm = mmbert_acted + mmbert_missed
    summary = {
        "tasks_completed": len(rows),
        "aw_pass": pass_count,
        "aw_pass_pct": round(100.0 * pass_count / len(rows), 2) if rows else 0.0,
        "anchor_pass": anchor_pass,
        "anchor_resolved": anchor_total,
        "resolved_by_counts": resolved_counts,
        "tasks_with_error": err_count,
        "wall_s_total": round(sum(float(r.get("wall_s") or 0.0) for r in rows), 2),
        # Approximate per-task wall attributed to the final resolver (not per-step tier timing).
        "wall_s_by_tier": wall_by_tier,
        "steps_by_tier_total": tier_steps,
        "min_top_logit": min_top_logit,
        "mmbert_calls_total": total_mm,
        "mmbert_acted": mmbert_acted,
        "mmbert_missed": mmbert_missed,
        "mmbert_miss_rate": round(mmbert_missed / total_mm, 3) if total_mm else 0.0,
        "mmbert_logits_min": round(min(all_logits), 3) if all_logits else None,
        "mmbert_logits_median": round(statistics.median(all_logits), 3) if all_logits else None,
        "mmbert_logits_max": round(max(all_logits), 3) if all_logits else None,
        "anchor_triggers": anchor_triggers,
        "escalation_counts": escalation_counts,
        "false_done_blocked_total": false_done_total,
        "leaked_vlm_after_turn": leaked_vlm,
    }
    out_summary.parent.mkdir(parents=True, exist_ok=True)
    out_summary.write_text(json.dumps(summary, indent=2), encoding="utf-8")
    return summary


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--bin", type=Path, default=rs.DEFAULT_BIN)
    ap.add_argument("--dll-dir", type=Path, default=rs.DEFAULT_DLL_DIR)
    ap.add_argument("--spec-dir", type=Path, default=rs.DEFAULT_SPEC_DIR)
    ap.add_argument("--mmbert", type=Path, default=rs.DEFAULT_MMBERT)
    ap.add_argument("--vlm", type=Path, default=rs.DEFAULT_VLM)
    ap.add_argument("--mmproj", type=Path, default=rs.DEFAULT_MMPROJ)
    ap.add_argument("--adb", default=rs.DEFAULT_ADB)
    ap.add_argument("--console-port", type=int, default=5554)
    ap.add_argument("--start", type=int, default=0)
    ap.add_argument("--limit", type=int, default=116)
    ap.add_argument("--max-steps", type=int, default=25)
    ap.add_argument("--hybrid-max-steps", type=int, default=12)
    ap.add_argument("--hybrid-max-wall-s", type=int, default=720)
    ap.add_argument("--min-top-logit", type=float, default=-15.0)
    ap.add_argument("--wall-s", type=int, default=840)
    ap.add_argument("--seed", type=int, default=11)
    ap.add_argument("--resume", action="store_true")
    ap.add_argument("--results-jsonl", type=Path, default=rs.HOPA_DEV / "build/modeb_full116.results.jsonl")
    ap.add_argument("--summary-json", type=Path, default=rs.HOPA_DEV / "build/modeb_full116.summary.json")
    args = ap.parse_args()

    reg = registry.TaskRegistry().get_registry(registry.TaskRegistry.ANDROID_WORLD_FAMILY)
    all_tasks = sorted(reg.keys())
    slice_tasks = all_tasks[args.start : args.start + args.limit]
    print(f"Total AW tasks={len(all_tasks)}; running slice [{args.start}:{args.start + len(slice_tasks)}] ({len(slice_tasks)} tasks)", flush=True)

    completed = _load_completed(args.results_jsonl) if args.resume else {}
    if args.resume and completed:
        print(f"Resuming: {len(completed)} tasks already in {args.results_jsonl}", flush=True)

    if not _adb_alive(args.adb, args.console_port):
        print(f"ERROR: emulator-{args.console_port} is not booted/ready", flush=True)
        return 2

    env = env_launcher.load_and_setup_env(
        console_port=args.console_port,
        emulator_setup=False,
        adb_path=args.adb,
    )
    setup_emulator_baseline(env)
    device = AWDeviceWithScreenshot(env)

    base_cmd = {
        "spec_dir": str(args.spec_dir),
        "anchor_apps": [],  # Load ALL anchors in spec/anchors/ (production parity).
        "mmbert_gguf": str(args.mmbert),
        "vlm_gguf": str(args.vlm),
        "mmproj_gguf": str(args.mmproj),
        "auto_approve": False,  # Deny-by-default for safety across send/delete tasks.
        "allow_anchor_launch": True,
        "has_remote_fallback": True,
        "env_file": str(rs.HOPA_DEV / ".env"),
        "image_max_tokens": 512,
        "vlm_max_tokens": 128,
        "min_top_logit": float(args.min_top_logit),
        "threads": 6,
    }

    args.results_jsonl.parent.mkdir(parents=True, exist_ok=True)
    mode = "a" if args.resume else "w"
    pass_running = sum(1 for r in completed.values() if r.get("aw_score") == 1.0)
    done_running = len(completed)
    consec_env_errors = 0

    try:
        with args.results_jsonl.open(mode, encoding="utf-8") as fh:
            for idx, task_name in enumerate(slice_tasks, start=args.start + 1):
                if task_name in completed:
                    continue
                if not _adb_alive(args.adb, args.console_port):
                    print(f"[{idx}/{len(all_tasks)}] Emulator lost before {task_name}; stopping cleanly for resume.", flush=True)
                    break
                t0 = time.time()
                print(f"\n[{idx}/{len(all_tasks)}] START {task_name}", flush=True)
                task = None
                try:
                    task = rs.make_task(task_name, seed=args.seed)
                    task.initialize_task(env)
                    goal = task.goal
                    device.home()
                    time.sleep(0.8)

                    cmd = dict(base_cmd)
                    cmd.update({
                        "run_id": f"f116-{idx:03d}-{task_name}",
                        "goal": goal,
                        "max_steps": args.max_steps,
                        "hybrid_max_steps": args.hybrid_max_steps,
                        "hybrid_max_wall_s": args.hybrid_max_wall_s,
                    })
                    out = rs.run_bridge_case(
                        args.bin,
                        args.dll_dir,
                        cmd,
                        device,
                        wall_s=args.wall_s,
                        use_full_tree=True,
                    )
                    try:
                        aw_score = float(task.is_successful(env))
                    except Exception as exc:
                        aw_score = f"err:{exc}"
                    done = out.get("done") or {}
                    events = out.get("events") or []
                    task_logits = [
                        float(ev["body"]["top_logit"])
                        for ev in events
                        if ev.get("event") == "mmbert_call" and ev.get("body", {}).get("top_logit") is not None
                    ]
                    hlog = done.get("hybrid_log") or []
                    acted = sum(1 for m in hlog if m.startswith("mmbert act:"))
                    row = {
                        "idx": idx,
                        "task": task_name,
                        "goal": goal,
                        "aw_score": aw_score,
                        "resolved_by": done.get("resolved_by") or "none",
                        "wall_s": out.get("wall_s") or round(time.time() - t0, 2),
                        "steps_by_tier": done.get("steps_by_tier") or {},
                        "anchors_loaded": done.get("anchors_loaded", 0),
                        "mmbert_calls": len(task_logits),
                        "mmbert_acted": acted,
                        "mmbert_top_logits": [round(x, 3) for x in task_logits],
                        "vlm_calls": done.get("vlm_calls", 0),
                        "vlm_releases": done.get("vlm_releases", 0),
                        "vlm_is_loaded_after_turn": done.get("vlm_is_loaded_after_turn"),
                        "screenshots_captured": done.get("screenshots_captured", 0),
                        "false_done_blocked": done.get("false_done_blocked", 0),
                        "route_log": done.get("route_log") or [],
                        "hybrid_log": hlog,
                        "error": done.get("error") or out.get("error"),
                    }
                    consec_env_errors = 0
                except Exception as exc:
                    consec_env_errors += 1
                    row = {
                        "idx": idx,
                        "task": task_name,
                        "goal": "",
                        "aw_score": 0.0,
                        "resolved_by": "none",
                        "wall_s": round(time.time() - t0, 2),
                        "steps_by_tier": {},
                        "mmbert_calls": 0,
                        "mmbert_acted": 0,
                        "mmbert_top_logits": [],
                        "vlm_calls": 0,
                        "vlm_releases": 0,
                        "vlm_is_loaded_after_turn": False,
                        "screenshots_captured": 0,
                        "false_done_blocked": 0,
                        "route_log": [],
                        "hybrid_log": [],
                        "error": f"{type(exc).__name__}: {exc}",
                    }
                finally:
                    if task is not None:
                        try:
                            task.tear_down(env)
                        except Exception:
                            pass

                fh.write(json.dumps(row, ensure_ascii=False) + "\n")
                fh.flush()
                os.fsync(fh.fileno())
                completed[task_name] = row
                done_running += 1
                if row["aw_score"] == 1.0:
                    pass_running += 1
                print(
                    f"[{idx}/{len(all_tasks)}] DONE {task_name}: aw={row['aw_score']} "
                    f"by={row['resolved_by']} wall={row['wall_s']}s tiers={row['steps_by_tier']} "
                    f"(running PASS={pass_running}/{done_running})",
                    flush=True,
                )
                if consec_env_errors >= 3:
                    print("3 consecutive env errors — aborting cleanly so emulator can be restarted and resumed.", flush=True)
                    break
    finally:
        try:
            env.close()
        except Exception:
            pass

    all_rows = list(_load_completed(args.results_jsonl).values())
    all_rows.sort(key=lambda r: r.get("idx", 0))
    summary = _summarize(all_rows, args.min_top_logit, args.summary_json)
    print("\n=== FULL SWEEP SUMMARY ===", flush=True)
    print(json.dumps(summary, indent=2), flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
