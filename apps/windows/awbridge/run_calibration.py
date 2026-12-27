"""10-task Mode B calibration slice measuring ladder economics on real AndroidWorld tasks.

Collects:
  - aw_score, resolved_by, wall_s, steps_by_tier
  - mmbert_top_logits, mmbert_acted vs mmbert_missed (miss rate at min_top_logit)
  - escalation reasons (NO_PROGRESS_LOOP, CYCLE_DETECTED, STEP_LIMIT, PREMATURE_DONE, UNSATISFIED_FIELDS)
  - false_done_blocked counts, vlm_calls, vlm_releases, vlm_is_loaded_after_turn

Reuses run_smoke.py helpers cleanly (no hardcoded user paths, auto_approve=False by default).
"""
import argparse
import json
import os
import statistics
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import run_smoke as rs  # noqa: E402
from android_world.env import env_launcher  # noqa: E402
from aw_agent_mai_fallback import AWDeviceWithScreenshot  # noqa: E402
from run_task import setup_emulator_baseline  # noqa: E402

CALIBRATION_TASKS = [
    ("SystemWifiTurnOff", 15, 2),
    ("SystemWifiTurnOn", 15, 2),
    ("SystemBluetoothTurnOff", 15, 2),
    ("ClockStopWatchRunning", 15, 2),
    ("ClockStopWatchPausedVerify", 15, 2),
    ("SystemBrightnessMax", 18, 2),
    ("MarkorCreateNote", 6, 2),
    ("SimpleCalendarAddOneEvent", 6, 2),
    ("ContactsAddContact", 6, 2),
    ("ExpenseAddSingle", 6, 2),
]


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
    ap.add_argument("--min-top-logit", type=float, default=-15.0)
    ap.add_argument("--wall-s", type=int, default=240)
    ap.add_argument("--seed", type=int, default=11)
    ap.add_argument("--out", type=Path, default=rs.HOPA_DEV / "build/modeb_calibration_10.json")
    args = ap.parse_args()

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
        "anchor_apps": ["settings", "clock"],
        "mmbert_gguf": str(args.mmbert),
        "vlm_gguf": str(args.vlm),
        "mmproj_gguf": str(args.mmproj),
        "auto_approve": False,
        "allow_anchor_launch": True,
        "has_remote_fallback": True,
        "image_max_tokens": 512,
        "vlm_max_tokens": 128,
        "min_top_logit": float(args.min_top_logit),
        "threads": 6,
    }

    rows = []
    all_logits = []
    mmbert_acted = 0
    mmbert_missed = 0
    escalation_counts = {}
    false_done_total = 0
    tier_steps_total = {"anchor": 0, "hybrid": 0, "remote": 0}

    try:
        for task_name, max_steps, hybrid_max_steps in CALIBRATION_TASKS:
            print(f"\n=== CALIB: {task_name} (max={max_steps}, hybrid={hybrid_max_steps}) ===", flush=True)
            task = rs.make_task(task_name, seed=args.seed)
            task.initialize_task(env)
            goal = task.goal
            device.home()
            time.sleep(1.0)

            cmd = dict(base_cmd)
            cmd.update({
                "run_id": f"calib-{task_name}",
                "goal": goal,
                "max_steps": max_steps,
                "hybrid_max_steps": hybrid_max_steps,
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
            try:
                task.tear_down(env)
            except Exception:
                pass

            done = out.get("done") or {}
            events = out.get("events") or []
            task_logits = [
                float(ev["body"]["top_logit"])
                for ev in events
                if ev.get("event") == "mmbert_call" and ev.get("body", {}).get("top_logit") is not None
            ]
            all_logits.extend(task_logits)
            hlog = done.get("hybrid_log") or []
            acted = sum(1 for m in hlog if m.startswith("mmbert act:"))
            vlm_acts = sum(1 for m in hlog if m.startswith("vlm act:") or m == "vlm done" or "vlm failed:" in m or "vlm false-done" in m)
            mmbert_acted += acted
            mmbert_missed += max(0, len(task_logits) - acted)
            false_done_total += int(done.get("false_done_blocked") or 0)
            sbt = done.get("steps_by_tier") or {}
            for k in ("anchor", "hybrid", "remote"):
                tier_steps_total[k] += int(sbt.get(k) or 0)
            for msg in done.get("route_log") or []:
                if msg.startswith("escalate:"):
                    reason = msg.split(" ", 1)[0].replace("escalate:", "")
                    escalation_counts[reason] = escalation_counts.get(reason, 0) + 1

            row = {
                "task": task_name,
                "goal": goal,
                "aw_score": aw_score,
                "resolved_by": done.get("resolved_by"),
                "wall_s": out.get("wall_s"),
                "steps_by_tier": sbt,
                "mmbert_calls": len(task_logits),
                "mmbert_acted": acted,
                "mmbert_top_logits": [round(x, 3) for x in task_logits],
                "vlm_calls": done.get("vlm_calls", 0),
                "vlm_acts": vlm_acts,
                "vlm_releases": done.get("vlm_releases", 0),
                "vlm_is_loaded_after_turn": done.get("vlm_is_loaded_after_turn"),
                "screenshots_captured": done.get("screenshots_captured", 0),
                "false_done_blocked": done.get("false_done_blocked", 0),
                "route_log": done.get("route_log", []),
                "hybrid_log": hlog,
                "error": done.get("error") or out.get("error"),
            }
            rows.append(row)
            print(
                f"  -> aw={aw_score} by={row['resolved_by']} wall={row['wall_s']}s "
                f"tiers={sbt} logits={row['mmbert_top_logits']} vlm={row['vlm_calls']}",
                flush=True,
            )
    finally:
        try:
            env.close()
        except Exception:
            pass

    total_mm = mmbert_acted + mmbert_missed
    summary = {
        "tasks_total": len(rows),
        "anchor_pass": sum(1 for r in rows if r["resolved_by"] == "anchor" and r["aw_score"] == 1.0),
        "aw_pass_total": sum(1 for r in rows if r["aw_score"] == 1.0),
        "min_top_logit": args.min_top_logit,
        "mmbert_calls_total": total_mm,
        "mmbert_acted": mmbert_acted,
        "mmbert_missed": mmbert_missed,
        "mmbert_miss_rate": round(mmbert_missed / total_mm, 3) if total_mm else 0.0,
        "mmbert_logits_min": round(min(all_logits), 3) if all_logits else None,
        "mmbert_logits_median": round(statistics.median(all_logits), 3) if all_logits else None,
        "mmbert_logits_max": round(max(all_logits), 3) if all_logits else None,
        "steps_by_tier_total": tier_steps_total,
        "escalation_counts": escalation_counts,
        "false_done_blocked_total": false_done_total,
        "leaked_vlm_after_turn": sum(1 for r in rows if r["vlm_is_loaded_after_turn"] is True),
    }

    payload = {"summary": summary, "cases": rows}
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    print("\n=== CALIBRATION SUMMARY ===", flush=True)
    print(json.dumps(summary, indent=2), flush=True)
    print(f"Saved calibration results to {args.out}", flush=True)


if __name__ == "__main__":
    main()
