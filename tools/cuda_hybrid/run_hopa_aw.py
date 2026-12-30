#!/usr/bin/env python3
"""Run AndroidWorld tasks directly through the HOPA APK (`com.hopa.android`)
with Hybrid (mmBERT + Holo-3.1-4B VLM) optionally offloaded to a Linux CUDA host
over `adb reverse`, and Remote Tier 3 pointing at DeepSeek (or any OpenAI-compat API).

Resumable: completed task names already present in `--out` are skipped.
"""

import argparse
import base64
import json
import os
import random
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path

_STEP_PREFIX_RE = re.compile(r"^Step\s+\d+\s*\([^)]*\):\s*")


def extract_qa_answer(hopa_res: dict | None) -> str:
    """Extract a clean single-line answer for AndroidWorld's env.interaction_cache."""
    if not hopa_res or not hopa_res.get("ok"):
        return ""
    raw = str(hopa_res.get("answer") or "")
    lines = [
        ln.strip()
        for ln in raw.splitlines()
        if ln.strip() and not ln.strip().startswith("Token budget:")
    ]
    if not lines:
        return ""
    # HOPA formats multi-step replies as "Step 1 (model): <ans>\n<ans>".
    candidate = lines[-1]
    candidate = _STEP_PREFIX_RE.sub("", candidate).strip()
    return candidate

os.environ.setdefault("GRPC_VERBOSITY", "ERROR")
os.environ.setdefault("GRPC_TRACE", "none")

A11Y_BOTH = (
    "com.google.androidenv.accessibilityforwarder/com.google.androidenv.accessibilityforwarder.AccessibilityForwarder"
    ":com.hopa.android/com.hopa.capabilities.accessibility.state.HopaAccessibilityService"
)


def load_dotenv(path: Path) -> dict[str, str]:
    data: dict[str, str] = {}
    if not path.is_file():
        return data
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        data[k.strip()] = v.strip()
    return data


def adb_cmd(adb_bin: str, serial: str, *args: str, timeout: int = 60, redact: bool = False):
    try:
        r = subprocess.run(
            [adb_bin, "-s", serial, *args],
            capture_output=True,
            text=True,
            timeout=timeout,
        )
        return r.stdout, r.stderr, r.returncode
    except subprocess.TimeoutExpired:
        label = "<redacted adb>" if redact else f"adb {args[:5]}"
        print(f"WARN: {label} timed out after {timeout}s", flush=True)
        return "", f"timeout after {timeout}s", 124


def ensure_a11y(adb_bin: str, serial: str, force: bool = False) -> None:
    cur, _, _ = adb_cmd(adb_bin, serial, "shell", "settings get secure enabled_accessibility_services")
    if force or "com.hopa.android" not in cur:
        adb_cmd(
            adb_bin, serial, "shell",
            "settings put secure enabled_accessibility_services "
            "com.google.androidenv.accessibilityforwarder/com.google.androidenv.accessibilityforwarder.AccessibilityForwarder",
        )
        time.sleep(1.0)
        adb_cmd(adb_bin, serial, "shell", f"settings put secure enabled_accessibility_services {A11Y_BOTH}")
        time.sleep(2.0)
    adb_cmd(adb_bin, serial, "shell", "settings put secure accessibility_enabled 1")


def sync_clock(adb_bin: str, serial: str) -> None:
    adb_cmd(adb_bin, serial, "shell", f"cmd alarm set-time {int(time.time() * 1000)}")


def ensure_wifi(adb_bin: str, serial: str) -> None:
    adb_cmd(adb_bin, serial, "shell", "svc wifi enable")
    adb_cmd(adb_bin, serial, "shell", "cmd wifi connect-network AndroidWifi open")
    for _ in range(10):
        out, _, _ = adb_cmd(adb_bin, serial, "shell", "cmd wifi status | head -n 6")
        if "COMPLETED" in out:
            return
        time.sleep(1.0)


def setup_reverse(adb_bin: str, serial: str, urls: list[str]) -> None:
    seen_ports: set[str] = set()
    for u in urls:
        if not u:
            continue
        # Extract port from http://127.0.0.1:PORT[/...]
        try:
            hostport = u.split("://", 1)[1].split("/", 1)[0]
            host, port = hostport.rsplit(":", 1)
            if host in ("127.0.0.1", "localhost") and port.isdigit() and port not in seen_ports:
                seen_ports.add(port)
                out, err, rc = adb_cmd(adb_bin, serial, "reverse", f"tcp:{port}", f"tcp:{port}")
                if rc != 0:
                    print(f"WARN: adb reverse tcp:{port} failed: {err or out}", flush=True)
                else:
                    print(f"adb reverse tcp:{port} -> tcp:{port} OK", flush=True)
        except Exception:
            pass


def parse_bool_env(val: str | None, default: bool = True) -> bool:
    if val is None or val.strip() == "":
        return default
    return val.strip().lower() not in ("0", "false", "no", "off")


def configure_hopa(
    adb_bin: str,
    serial: str,
    endpoint: str,
    model: str,
    api_key: str,
    mmbert_url: str,
    vlm_url: str,
    cloud_fallback: bool,
    planner_first: bool,
    vision: bool,
    step_source: str = "auto",
    hybrid_enabled: bool = True,
    mmbert_enabled: bool = True,
    vlm_enabled: bool = True,
    replay_skills: bool = False,
    launch_app: bool = True,
) -> dict:
    if launch_app:
        adb_cmd(adb_bin, serial, "shell", "am start -n com.hopa.android/com.hopa.app.MainActivity")
        time.sleep(8.0)
        adb_cmd(adb_bin, serial, "shell", "input keyevent KEYCODE_HOME")
        time.sleep(1.5)

    ack_path = "/sdcard/Android/data/com.hopa.android/files/eval/configure-ack.json"
    adb_cmd(adb_bin, serial, "shell", f"rm -f {ack_path}")
    for attempt in range(3):
        cmd = [
            "shell", "am", "broadcast", "--receiver-foreground",
            "-a", "com.hopa.debug.CONFIGURE",
            "-n", "com.hopa.android/com.hopa.app.debug.DebugGoal",
            "--es", "provider", "api",
            "--es", "endpoint", endpoint,
            "--es", "model", model,
            "--es", "key", api_key,
            "--es", "screenPath", "auto",
            "--es", "stepSource", step_source,
            "--ez", "plannerFirst", "true" if planner_first else "false",
            "--ez", "replaySkills", "true" if replay_skills else "false",
            "--ez", "cloudFallback", "true" if cloud_fallback else "false",
            "--ez", "vision", "true" if vision else "false",
            "--ez", "hybridLadder", "true" if hybrid_enabled else "false",
            "--ez", "hybridMmbertEnabled", "true" if mmbert_enabled else "false",
            "--ez", "hybridVlmEnabled", "true" if vlm_enabled else "false",
            "--es", "hybridMmbertUrl", mmbert_url,
            "--es", "hybridVlmUrl", vlm_url,
            "--ez", "accessibilityAllowed", "true",
            "--ez", "resetBudget", "true",
        ]
        adb_cmd(adb_bin, serial, *cmd, timeout=120, redact=True)
        for _ in range(25):
            res, _, rc = adb_cmd(adb_bin, serial, "shell", f"cat {ack_path}")
            if rc == 0 and res.strip().startswith("{"):
                ack = json.loads(res)
                print("CONFIGURE ACK:", json.dumps(ack), flush=True)
                return ack
            time.sleep(1.0)
        print(f"WARN: configure attempt {attempt + 1} timed out, retrying...", flush=True)
    raise RuntimeError("configure-ack.json did not appear")


def main() -> None:
    ap = argparse.ArgumentParser(description="Run AndroidWorld via HOPA APK with CUDA-offloaded Hybrid")
    ap.add_argument("--android-world", required=True, help="Path to android_world repo root")
    ap.add_argument("--adb", default=shutil.which("adb") or "adb")
    ap.add_argument("--port", type=int, default=5554, help="Emulator console port (e.g. 5554)")
    ap.add_argument("--tasks", default="", help="Comma-separated task names (empty with --all runs all 116)")
    ap.add_argument("--all", action="store_true", help="Run all AndroidWorld tasks")
    ap.add_argument("--shard", default="0/1", help="Shard index/total, e.g. 0/4")
    ap.add_argument("--seed", type=int, default=30)
    ap.add_argument("--max-steps", type=int, default=25)
    ap.add_argument("--max-tokens", type=int, default=400_000)
    ap.add_argument("--budget-ms", type=int, default=360_000)
    ap.add_argument("--poll-timeout-s", type=int, default=420)
    ap.add_argument("--mmbert-url", default="", help="Defaults to HOPA_HYBRID_MMBERT_URL from env/.env")
    ap.add_argument("--vlm-url", default="", help="Defaults to HOPA_HYBRID_VLM_URL from env/.env")
    ap.add_argument("--env-file", default=".env")
    ap.add_argument("--endpoint", default="")
    ap.add_argument("--model", default="")
    ap.add_argument("--no-cloud-fallback", action="store_true")
    ap.add_argument("--no-anchors", action="store_true", help="Disable Tier 1 anchors & graphs (stepSource=model, keeps Hybrid + remote)")
    ap.add_argument("--replay-skills", action="store_true", help="Allow HOPA recipes.txt replay (off by default for clean benchmarks)")
    ap.add_argument("--no-hybrid", action="store_true", help="Skip Hybrid tier and jump directly from Anchor to remote model")
    ap.add_argument("--no-mmbert", action="store_true", help="Disable mmBERT sub-tier inside Hybrid (run VLM directly)")
    ap.add_argument("--no-vlm", action="store_true", help="Disable local VLM sub-tier inside Hybrid (mmBERT only)")
    ap.add_argument("--no-planner-first", action="store_true")
    ap.add_argument("--no-vision", action="store_true", help="Disable screenshot vision for remote Tier 3")
    ap.add_argument("--no-benchmark-approval", action="store_true", help="Disable auto-approval (benchmarkApproval=true and Anchor 'Yes, go ahead' continuation)")
    ap.add_argument("--no-sync-clock", action="store_true", help="Do not overwrite emulator clock to host time (auto-enabled for loopback --endpoint proxy)")
    ap.add_argument("--out", default="build/hopa_cuda_aw.results.jsonl")
    args = ap.parse_args()

    sys.path.insert(0, str(Path(args.android_world).resolve()))
    from android_world import registry
    from android_world.env import env_launcher

    dotenv = load_dotenv(Path(args.env_file))
    endpoint = args.endpoint or os.environ.get("HOPA_MODEL_BASE_URL") or dotenv.get("HOPA_MODEL_BASE_URL", "https://api.deepseek.com")
    model = args.model or os.environ.get("HOPA_MODEL_NAME") or dotenv.get("HOPA_MODEL_NAME", "deepseek-flash")
    api_key = os.environ.get("HOPA_MODEL_API_KEY") or dotenv.get("HOPA_MODEL_API_KEY", "")
    mmbert_url = args.mmbert_url or os.environ.get("HOPA_HYBRID_MMBERT_URL") or dotenv.get("HOPA_HYBRID_MMBERT_URL", "")
    vlm_url = args.vlm_url or os.environ.get("HOPA_HYBRID_VLM_URL") or dotenv.get("HOPA_HYBRID_VLM_URL", "")
    hybrid_enabled = (not args.no_hybrid) and parse_bool_env(
        os.environ.get("HOPA_HYBRID_ENABLED", dotenv.get("HOPA_HYBRID_ENABLED")), True
    )
    mmbert_enabled = (not args.no_mmbert) and parse_bool_env(
        os.environ.get("HOPA_HYBRID_MMBERT_ENABLED", dotenv.get("HOPA_HYBRID_MMBERT_ENABLED")), True
    )
    vlm_enabled = (not args.no_vlm) and parse_bool_env(
        os.environ.get("HOPA_HYBRID_VLM_ENABLED", dotenv.get("HOPA_HYBRID_VLM_ENABLED")), True
    )
    if not api_key:
        raise RuntimeError("Missing HOPA_MODEL_API_KEY in env or --env-file")

    serial = f"emulator-{args.port}"
    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)

    done_tasks: set[str] = set()
    if out_path.is_file():
        for ln in out_path.read_text(encoding="utf-8").splitlines():
            ln = ln.strip()
            if not ln:
                continue
            try:
                done_tasks.add(json.loads(ln)["task"])
            except Exception:
                pass

    def is_loopback_url(u: str) -> bool:
        return u.startswith("http://127.0.0.1:") or u.startswith("http://localhost:")

    skip_sync_clock = args.no_sync_clock or is_loopback_url(endpoint)
    reverse_urls = [
        mmbert_url if (hybrid_enabled and mmbert_enabled) else "",
        vlm_url if (hybrid_enabled and vlm_enabled) else "",
        endpoint if is_loopback_url(endpoint) else "",
    ]

    step_source = "model" if args.no_anchors else "auto"
    planner_first = (not args.no_planner_first) and (not args.no_anchors)
    setup_reverse(args.adb, serial, reverse_urls)
    ensure_wifi(args.adb, serial)
    if not skip_sync_clock:
        sync_clock(args.adb, serial)
    ensure_a11y(args.adb, serial, force=True)
    configure_hopa(
        args.adb,
        serial,
        endpoint=endpoint,
        model=model,
        api_key=api_key,
        mmbert_url=mmbert_url,
        vlm_url=vlm_url,
        cloud_fallback=not args.no_cloud_fallback,
        planner_first=planner_first,
        vision=not args.no_vision,
        step_source=step_source,
        hybrid_enabled=hybrid_enabled,
        mmbert_enabled=mmbert_enabled,
        vlm_enabled=vlm_enabled,
        replay_skills=args.replay_skills,
    )

    env = env_launcher.load_and_setup_env(
        console_port=args.port,
        emulator_setup=False,
        adb_path=args.adb,
    )
    task_reg = registry.TaskRegistry().get_registry(registry.TaskRegistry.ANDROID_WORLD_FAMILY)
    if args.all:
        all_names = sorted(task_reg.keys())
    elif args.tasks:
        all_names = [t.strip() for t in args.tasks.split(",") if t.strip()]
    else:
        raise RuntimeError("Pass --all or --tasks TaskA,TaskB")

    shard_idx, shard_tot = (int(x) for x in args.shard.split("/"))
    selected = [t for i, t in enumerate(all_names) if i % shard_tot == shard_idx]
    pending = [t for t in selected if t not in done_tasks]
    print(f"Shard {shard_idx}/{shard_tot}: {len(pending)} pending (skipping {len(selected) - len(pending)} done)", flush=True)

    passed = 0
    total = 0
    try:
        for task_name in pending:
            print(f"\n========== {task_name} ==========", flush=True)
            ensure_wifi(args.adb, serial)
            ensure_a11y(args.adb, serial)
            env.reset(go_home=True)
            ensure_a11y(args.adb, serial)

            random.seed(args.seed)
            task_cls = task_reg[task_name]
            task = task_cls(task_cls.generate_random_params())
            task.initialize_task(env)
            ensure_a11y(args.adb, serial)
            # env.reset/load_and_setup_env can drop adb reverse tunnels and
            # resets the clock to 2023-10-15 (only overwrite clock when calling
            # an HTTPS endpoint directly without a host-side loopback proxy).
            setup_reverse(args.adb, serial, reverse_urls)
            if not skip_sync_clock:
                sync_clock(args.adb, serial)
            # Re-send full CONFIGURE with resetBudget=true so the 400k daily
            # TokenBudget never blocks later benchmark tasks (all flags preserved).
            configure_hopa(
                args.adb,
                serial,
                endpoint=endpoint,
                model=model,
                api_key=api_key,
                mmbert_url=mmbert_url,
                vlm_url=vlm_url,
                cloud_fallback=not args.no_cloud_fallback,
                planner_first=planner_first,
                vision=not args.no_vision,
                step_source=step_source,
                hybrid_enabled=hybrid_enabled,
                mmbert_enabled=mmbert_enabled,
                vlm_enabled=vlm_enabled,
                replay_skills=args.replay_skills,
                launch_app=False,
            )
            time.sleep(1.0)

            goal = str(task.goal)
            print(f"Goal: {goal}", flush=True)
            adb_cmd(args.adb, serial, "logcat", "-c")

            benchmark_approval = not args.no_benchmark_approval

            def run_hopa_turn(turn_id: str, turn_goal: str) -> dict | None:
                ext_path = f"/sdcard/Android/data/com.hopa.android/files/eval/result-{turn_id}.json"
                adb_cmd(args.adb, serial, "shell", f"rm -f {ext_path}")
                adb_cmd(args.adb, serial, "shell", f"run-as com.hopa.android rm -f files/eval/result-{turn_id}.json")
                goal_b64 = base64.b64encode(turn_goal.encode("utf-8")).decode("ascii")
                broadcast = [
                    "shell", "am", "broadcast", "--receiver-foreground",
                    "-a", "com.hopa.debug.START_GOAL",
                    "-n", "com.hopa.android/com.hopa.app.debug.DebugGoal",
                    "--es", "id", turn_id,
                    "--es", "goal_b64", goal_b64,
                    "--ei", "maxSteps", str(args.max_steps),
                    "--ei", "maxTokensPerTurn", str(args.max_tokens),
                    "--el", "budgetMillis", str(args.budget_ms),
                ]
                if benchmark_approval:
                    broadcast += ["--ez", "benchmarkApproval", "true"]
                adb_cmd(args.adb, serial, *broadcast, timeout=120)
                turn_t0 = time.time()
                while time.time() - turn_t0 < args.poll_timeout_s:
                    raw, _, rc = adb_cmd(args.adb, serial, "shell", f"cat {ext_path}")
                    if rc == 0 and raw.strip().startswith("{"):
                        return json.loads(raw)
                    time.sleep(2.0)
                return None

            def anchor_approval_reply(ans: str | None) -> str | None:
                txt = (ans or "").strip()
                if not txt.endswith("Nothing was done yet. Go ahead?"):
                    return None
                return "Yes, send it" if "send the email" in txt.lower() else "Yes, go ahead"

            t0 = time.time()
            hopa_res = run_hopa_turn(task_name, goal)
            turns: list[dict | None] = [hopa_res]
            for cont_idx in range(1, 6):
                if not benchmark_approval or hopa_res is None:
                    break
                reply = anchor_approval_reply(hopa_res.get("answer"))
                if not reply:
                    break
                print(f"APPROVAL CONTINUATION {cont_idx}: {reply!r}", flush=True)
                cont_res = run_hopa_turn(f"{task_name}-c{cont_idx}", reply)
                turns.append(cont_res)
                hopa_res = cont_res
            wall_s = round(time.time() - t0, 2)

            logs_raw, _, _ = adb_cmd(
                args.adb, serial,
                "logcat", "-d", "-v", "time", "-s",
                "HopaHybridFallback", "HopaHybridMmbert", "HopaHybridVlm", "AndroidRuntime",
            )
            hybrid_logs = [
                ln for ln in logs_raw.splitlines()
                if any(t in ln for t in ("HopaHybridFallback", "HopaHybridMmbert", "HopaHybridVlm", "FATAL", "Exception"))
            ]

            qa_answer = extract_qa_answer(hopa_res)
            if qa_answer:
                env.interaction_cache = qa_answer
            try:
                aw_score = float(task.is_successful(env))
            except Exception as exc:
                aw_score = 0.0
                print(f"is_successful error: {exc}", flush=True)

            step_sources: dict[str, str] = {}
            handoffs: dict[str, list[str]] = {}
            usage_sum = {"prompt": 0, "completion": 0, "total": 0}
            executed_sum = 0
            verified_sum = 0
            run_ms_sum = 0
            step_offset = 0
            for t in turns:
                if not t:
                    continue
                executed_sum += int(t.get("executed", 0))
                verified_sum += int(t.get("verified", 0))
                run_ms_sum += int(t.get("runMillis") or 0)
                u = t.get("usage") or {}
                for uk in ("prompt", "completion", "total"):
                    usage_sum[uk] += int(u.get(uk, 0))
                ts = t.get("stepSources") or {}
                for k, v in sorted(ts.items(), key=lambda kv: int(kv[0]) if str(kv[0]).isdigit() else 9999):
                    step_sources[str(step_offset + int(k)) if str(k).isdigit() else f"{step_offset}_{k}"] = v
                for k, v in (t.get("handoffs") or {}).items():
                    handoffs[str(step_offset + int(k)) if str(k).isdigit() else f"{step_offset}_{k}"] = v
                step_offset += max((int(k) + 1 for k in ts if str(k).isdigit()), default=0)

            tier_counts = {"anchors": 0, "mmbert": 0, "vlm": 0, "hybrid-det": 0, "hybrid-esc": 0, "hybrid": 0, "model": 0, "other": 0}
            for v in step_sources.values():
                tier_counts[v if v in tier_counts else "other"] += 1

            row = {
                "task": task_name,
                "seed": args.seed,
                "goal": goal,
                "aw_score": aw_score,
                "hopa_ok": bool((hopa_res or {}).get("ok", False)),
                "source": (hopa_res or {}).get("source"),
                "answer": (hopa_res or {}).get("answer"),
                "errorCode": (hopa_res or {}).get("errorCode"),
                "errorMessage": (hopa_res or {}).get("errorMessage"),
                "wall_s": wall_s,
                "run_ms": run_ms_sum if any(turns) else None,
                "executed": executed_sum,
                "verified": verified_sum,
                "tier_counts": tier_counts,
                "stepSources": step_sources,
                "handoffs": handoffs,
                "usage": usage_sum,
                "hybrid_logs": hybrid_logs[-40:],
                "timeout": hopa_res is None,
            }
            with out_path.open("a", encoding="utf-8") as fh:
                fh.write(json.dumps(row) + "\n")
                fh.flush()
                os.fsync(fh.fileno())

            total += 1
            if aw_score == 1.0:
                passed += 1
            print(
                f"RESULT {task_name}: aw_score={aw_score} hopa_ok={row['hopa_ok']} "
                f"wall={wall_s}s tiers={tier_counts} tokens={row['usage'].get('total', 0)} "
                f"timeout={row['timeout']} ({passed}/{total})",
                flush=True,
            )
    finally:
        env.close()

    print(f"\n=== DONE: {passed}/{total} PASS (saved {out_path}) ===", flush=True)


if __name__ == "__main__":
    main()
