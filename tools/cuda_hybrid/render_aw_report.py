#!/usr/bin/env python3
"""Render an AndroidWorld x HOPA per-prompt verification report (.md) from
`run_hopa_aw.py` JSONL output, following the `aw_results.md` boss template with
Hybrid tier (mmBERT / VLM / hybrid-det / hybrid-esc) adjustments.

Usage:
  python tools/cuda_hybrid/render_aw_report.py \
    --input build/hopa_cuda_full116_anchors_6711bc9e.results.jsonl \
    --output build/aw_results_hybrid_6711bc9e.md \
    --build 6711bc9e \
    --devices "emulator-5554..5560 (4 shards, -read-only KVM)" \
    --driver "tools/cuda_hybrid/run_hopa_aw.py (plannerFirst=true, stepSource=auto, hybridLadder=true, replaySkills=false, maxSteps=25, maxTokens=200000, seed=30)"
"""

from __future__ import annotations

import argparse
import collections
import datetime as dt
import json
import pathlib
import re
import statistics
from typing import Any

VLM_MS_RE = re.compile(r"http vlm step=\d+ ms=(\d+)")
MMBERT_MS_RE = re.compile(r"http mmbert cands=\d+ serverMs=([0-9.]+)")
PREP_MS_RE = re.compile(r"prepMs=(\d+)|preprocess[^0-9]*(\d+)ms", re.I)


def pct(num: int, den: int) -> str:
    return f"{(100.0 * num / den):.1f}%" if den else "—"


def clean_one_line(s: Any, limit: int = 160) -> str:
    text = re.sub(r"\s+", " ", str(s or "")).strip()
    if len(text) > limit:
        return text[: limit - 1] + "…"
    return text


def compact_step_sources(step_sources: dict[str, str]) -> str:
    if not step_sources:
        return "none"
    try:
        items = sorted(step_sources.items(), key=lambda kv: int(kv[0]))
    except Exception:
        items = list(step_sources.items())
    runs: list[tuple[str, str, str]] = []
    for k, v in items:
        if runs and runs[-1][2] == v:
            runs[-1] = (runs[-1][0], str(k), v)
        else:
            runs.append((str(k), str(k), v))
    parts = [f"{a}:{v}" if a == b else f"{a}–{b}:{v}" for a, b, v in runs]
    return " → ".join(parts)


def classify_path(r: dict[str, Any]) -> tuple[str, str]:
    tc = r.get("tier_counts") or {}
    a = int(tc.get("anchors", 0))
    mm = int(tc.get("mmbert", 0))
    v = int(tc.get("vlm", 0))
    m = int(tc.get("model", 0))
    det = int(tc.get("hybrid-det", 0))
    esc = int(tc.get("hybrid-esc", 0))
    hyb = int(tc.get("hybrid", 0))
    o = int(tc.get("other", 0))

    if a == 0 and mm == 0 and v == 0 and m == 0 and det == 0 and esc == 0 and hyb == 0 and o == 0:
        return ("Other / None", "None (0 steps / E_TIMEOUT)")

    if a > 0:
        start = "Anchor"
        parts = ["Anchor"]
        if mm > 0:
            parts.append("mmBERT")
        if v > 0:
            parts.append("VLM")
        elif mm == 0 and (hyb > 0 or det > 0 or esc > 0):
            parts.append("Hybrid")
        if m > 0:
            parts.append("Remote")
        return (start, " + ".join(parts))

    if mm > 0 or v > 0 or hyb > 0 or det > 0 or esc > 0:
        start = "Hybrid (no Anchor)"
        parts = []
        if mm > 0:
            parts.append("mmBERT")
        if v > 0:
            parts.append("VLM")
        if not parts:
            parts.append("Hybrid")
        if m > 0:
            parts.append("Remote")
        return (start, " + ".join(parts))

    if m > 0:
        return ("Remote only", "Remote")
    return ("Other / None", "Other only")


def extract_handoff_reasons(handoffs: dict[str, list[str]] | None) -> list[str]:
    if not handoffs:
        return []
    reasons: list[str] = []
    seen = set()
    for _, vals in sorted(handoffs.items(), key=lambda kv: int(kv[0]) if str(kv[0]).isdigit() else 9999):
        for v in vals or []:
            if v.startswith("hybrid_summary:"):
                continue
            if v not in seen:
                seen.add(v)
                reasons.append(v)
    return reasons


def compute_latency(rows: list[dict[str, Any]]) -> dict[str, list[float]]:
    vlm_ms: list[float] = []
    mm_ms: list[float] = []
    prep_ms: list[float] = []
    for r in rows:
        for line in r.get("hybrid_logs") or []:
            m1 = VLM_MS_RE.search(line)
            if m1:
                vlm_ms.append(float(m1.group(1)))
            m2 = MMBERT_MS_RE.search(line)
            if m2:
                mm_ms.append(float(m2.group(1)))
            m3 = PREP_MS_RE.search(line)
            if m3:
                prep_ms.append(float(m3.group(1) or m3.group(2)))
    return {"vlm": vlm_ms, "mmbert": mm_ms, "prep": prep_ms}


def fmt_lat(vals: list[float]) -> str:
    if not vals:
        return "n=0"
    s = sorted(vals)
    p90 = s[min(len(s) - 1, int(0.9 * len(s)))]
    return f"median `{statistics.median(vals):.0f} ms`, p90 `{p90:.0f} ms`, max `{max(vals):.0f} ms` (n={len(vals)})"


def score_bucket(score: float | None) -> str:
    if score is None:
        return "fail"
    if score >= 0.99:
        return "pass"
    if score > 0.0:
        return "partial"
    return "fail"


def render(args: argparse.Namespace) -> str:
    in_path = pathlib.Path(args.input)
    rows: list[dict[str, Any]] = []
    with in_path.open(encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                rows.append(json.loads(line))
    rows.sort(key=lambda r: r.get("task", ""))

    n = len(rows)
    pass_n = sum(1 for r in rows if (r.get("aw_score") or 0.0) > 0.5 and (r.get("aw_score") or 0.0) >= 0.99)
    part_n = sum(1 for r in rows if 0.0 < (r.get("aw_score") or 0.0) < 0.99)
    fail_n = n - pass_n - part_n
    aw_gt_half = sum(1 for r in rows if (r.get("aw_score") or 0.0) > 0.5)
    hopa_ok_n = sum(1 for r in rows if r.get("hopa_ok"))
    src_counts = collections.Counter(r.get("source") or "UNKNOWN" for r in rows)
    err_counts = collections.Counter(r.get("errorCode") for r in rows if r.get("errorCode"))
    total_tok = sum(int((r.get("usage") or {}).get("total", 0)) for r in rows)
    sum_wall = sum(float(r.get("wall_s") or 0.0) for r in rows)

    anchor_only_n = sum(
        1 for r in rows
        if int((r.get("tier_counts") or {}).get("anchors", 0)) > 0
        and sum(int((r.get("tier_counts") or {}).get(k, 0)) for k in ("mmbert", "vlm", "model", "hybrid", "hybrid-det", "hybrid-esc")) == 0
    )

    combo_stats: dict[tuple[str, str], dict[str, Any]] = collections.defaultdict(
        lambda: {"n": 0, "pass": 0, "partial": 0, "fail": 0, "tok": 0, "wall": 0.0}
    )
    any_touch = collections.Counter()
    any_touch_pass = collections.Counter()

    for r in rows:
        key = classify_path(r)
        b = score_bucket(r.get("aw_score"))
        st = combo_stats[key]
        st["n"] += 1
        st[b] += 1
        st["tok"] += int((r.get("usage") or {}).get("total", 0))
        st["wall"] += float(r.get("wall_s") or 0.0)
        tc = r.get("tier_counts") or {}
        for k in ("anchors", "mmbert", "vlm", "hybrid-det", "hybrid-esc", "model", "other"):
            if int(tc.get(k, 0)) > 0:
                any_touch[k] += 1
                if b == "pass":
                    any_touch_pass[k] += 1

    lat = compute_latency(rows)
    now = dt.datetime.now().strftime("%Y-%m-%dT%H:%M:%S")
    lines: list[str] = []

    lines.append("# AndroidWorld × HOPA — per-prompt verification report (Hybrid)")
    lines.append("")
    lines.append(f"- Generated: {now}")
    lines.append(f"- Input JSONL: `{in_path.as_posix()}` ({n} rows)")
    lines.append(f"- Device(s): {args.devices}")
    lines.append(f"- HOPA build: `{args.build}`")
    if args.anchors:
        lines.append(f"- Anchor set in APK: {args.anchors}")
    if args.hybrid_stack:
        lines.append(f"- Hybrid stack: {args.hybrid_stack}")
    lines.append(f"- Driver: {args.driver}")
    lines.append(f"- Prompts run: {n}")
    lines.append(f"- Passed AndroidWorld scoring (reward > 0.5): **{aw_gt_half}/{n} ({pct(aw_gt_half, n)})** (full `1.0`: {pass_n}, partial: {part_n}, fail: {fail_n})")
    lines.append(f"- HOPA `ok=true`: {hopa_ok_n}/{n}; source counts: {', '.join(f'{k}={v}' for k, v in sorted(src_counts.items()))}")
    lines.append(f"- Error counts: {', '.join(f'{k}={v}' for k, v in sorted(err_counts.items())) or 'none'}")
    lines.append(f"- Anchor-only runs (every step on `anchors`): {anchor_only_n}/{n}")
    lines.append(f"- Runtime / DeepSeek tokens (Tier 3 only): sum wall `{sum_wall/60.0:.1f}m` (avg `{(sum_wall/n) if n else 0:.1f}s`/task), `{total_tok:,}` tokens")
    lines.append(f"- Latency (from captured `hybrid_logs` tail): VLM {fmt_lat(lat['vlm'])}; mmBERT {fmt_lat(lat['mmbert'])}; preprocess {fmt_lat(lat['prep'])}")
    if args.comparison:
        lines.append(f"- Comparison: {args.comparison}")
    lines.append("")

    # Boss-ready exact tier combination table
    lines.append("## Tier combination matrix")
    lines.append("")
    lines.append("| Starting Tier | Exact Path Used | Tasks | Pass (`1.0`) | Partial | Fail (`0.0`) | Pass Rate | Tokens | Avg Wall |")
    lines.append("| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |")

    ordered_groups = [
        ("Anchor", [
            "Anchor",
            "Anchor + mmBERT",
            "Anchor + VLM",
            "Anchor + mmBERT + VLM",
            "Anchor + Hybrid",
            "Anchor + Remote",
            "Anchor + mmBERT + Remote",
            "Anchor + VLM + Remote",
            "Anchor + mmBERT + VLM + Remote",
            "Anchor + Hybrid + Remote",
        ]),
        ("Hybrid (no Anchor)", [
            "mmBERT",
            "mmBERT + VLM",
            "mmBERT + Remote",
            "mmBERT + VLM + Remote",
            "VLM",
            "VLM + Remote",
            "Hybrid",
            "Hybrid + Remote",
        ]),
        ("Remote only", ["Remote"]),
        ("Other / None", ["Other only", "None (0 steps / E_TIMEOUT)"]),
    ]

    for grp, paths in ordered_groups:
        grp_tot = {"n": 0, "pass": 0, "partial": 0, "fail": 0, "tok": 0, "wall": 0.0}
        seen_paths = set()
        for p in paths:
            if (grp, p) in combo_stats:
                st = combo_stats[(grp, p)]
                seen_paths.add(p)
            elif p in ("Anchor", "Anchor + mmBERT", "Anchor + VLM", "Anchor + mmBERT + VLM", "Anchor + VLM + Remote", "Anchor + mmBERT + VLM + Remote", "mmBERT", "mmBERT + VLM", "mmBERT + Remote", "mmBERT + VLM + Remote", "VLM", "VLM + Remote", "Other only", "None (0 steps / E_TIMEOUT)"):
                st = {"n": 0, "pass": 0, "partial": 0, "fail": 0, "tok": 0, "wall": 0.0}
            else:
                continue
            avg_w = f"{st['wall']/st['n']:.1f}s" if st["n"] else "—"
            label = f"{p} only" if p in ("Anchor", "mmBERT", "VLM", "Hybrid") else p
            lines.append(f"| **{grp}** | **{label}** | {st['n']} | {st['pass']} | {st['partial']} | {st['fail']} | {pct(st['pass'], st['n'])} | {st['tok']:,} | {avg_w} |")
            for k in grp_tot:
                grp_tot[k] += st[k]
        # Catch any unexpected path in the same group
        for (g2, p2), st in sorted(combo_stats.items()):
            if g2 == grp and p2 not in seen_paths:
                avg_w = f"{st['wall']/st['n']:.1f}s" if st["n"] else "—"
                lines.append(f"| **{grp}** | **{p2}** | {st['n']} | {st['pass']} | {st['partial']} | {st['fail']} | {pct(st['pass'], st['n'])} | {st['tok']:,} | {avg_w} |")
                for k in grp_tot:
                    grp_tot[k] += st[k]
        if grp in ("Anchor", "Hybrid (no Anchor)"):
            avg_gw = f"{grp_tot['wall']/grp_tot['n']:.1f}s" if grp_tot["n"] else "—"
            lines.append(f"| *Subtotal* | *All {grp}* | *{grp_tot['n']}* | *{grp_tot['pass']}* | *{grp_tot['partial']}* | *{grp_tot['fail']}* | *{pct(grp_tot['pass'], grp_tot['n'])}* | *{grp_tot['tok']:,}* | *{avg_gw}* |")

    avg_all = f"{sum_wall/n:.1f}s" if n else "—"
    lines.append(f"| **Grand Total** | **All {n} tasks** | **{n}** | **{pass_n}** | **{part_n}** | **{fail_n}** | **{pct(pass_n, n)}** | **{total_tok:,}** | **{avg_all}** |")
    lines.append("")
    lines.append(
        "- **Any-touch:** "
        + " · ".join(f"`{k}` **{any_touch[k]}/{n}** ({any_touch_pass[k]} pass)" for k in ("anchors", "mmbert", "vlm", "hybrid-det", "hybrid-esc", "model", "other"))
    )
    lines.append("")

    # Failures section (matches boss template + tier path + error/handoff)
    failures = [r for r in rows if (r.get("aw_score") or 0.0) < 0.99]
    lines.append(f"## Failures & Partials ({len(failures)})")
    lines.append("")
    for r in failures:
        _, path_lbl = classify_path(r)
        err = r.get("errorCode") or "none"
        err_msg = f" ({r['errorMessage']})" if r.get("errorMessage") else ""
        reasons = extract_handoff_reasons(r.get("handoffs"))
        handoff_txt = f", handoffs=[{'; '.join(reasons[:3])}]" if reasons else ""
        ans = clean_one_line(r.get("answer"), 180)
        lines.append(
            f"- **{r['task']}** [{path_lbl}]: reward={r.get('aw_score')}, source={r.get('source')}, err={err}{err_msg}{handoff_txt}, answer={ans}"
        )
    lines.append("")

    # Summary table (boss columns + Tier path + Hybrid counts + Wall/Tok)
    lines.append("## Summary table")
    lines.append("")
    lines.append("| Prompt (task) | Tier path | Hybrid (mm/vlm/det/esc) | Plan / Escalation | Anchor / HOPA result | Wall / Tok | Reward |")
    lines.append("| --- | --- | --- | --- | --- | --- | ---: |")
    for r in rows:
        _, path_lbl = classify_path(r)
        tc = r.get("tier_counts") or {}
        hyb_col = f"{tc.get('mmbert',0)}/{tc.get('vlm',0)}/{tc.get('hybrid-det',0)}/{tc.get('hybrid-esc',0)}"
        reasons = extract_handoff_reasons(r.get("handoffs"))
        plan_col = clean_one_line("; ".join(reasons) if reasons else f"src={r.get('source')}, ok={r.get('hopa_ok')}", 90)
        err = f" [{r['errorCode']}]" if r.get("errorCode") else ""
        res_col = f"{r.get('source')}, a={tc.get('anchors',0)}, m={tc.get('model',0)}, exec={r.get('executed',0)}{err}"
        tok = int((r.get("usage") or {}).get("total", 0))
        wt_col = f"{float(r.get('wall_s') or 0):.1f}s / {tok:,} tok"
        lines.append(f"| {r['task']} | {path_lbl} | {hyb_col} | {plan_col} | {res_col} | {wt_col} | {r.get('aw_score')} |")
    lines.append("")

    # Detailed per-prompt results
    lines.append("## Detailed per-prompt results")
    for r in rows:
        score = float(r.get("aw_score") or 0.0)
        badge = "✅" if score >= 0.99 else ("🟡" if score > 0 else "❌")
        _, path_lbl = classify_path(r)
        tc = r.get("tier_counts") or {}
        usage = r.get("usage") or {}
        lines.append("")
        lines.append(f"## {r['task']}")
        lines.append("")
        lines.append(f"**Prompt:** {clean_one_line(r.get('goal'), 500)}")
        lines.append("")
        lines.append("**Tier & Hybrid trace:**")
        lines.append(f"- path: `{path_lbl}`; `tier_counts`: anchors={tc.get('anchors',0)}, mmbert={tc.get('mmbert',0)}, vlm={tc.get('vlm',0)}, hybrid-det={tc.get('hybrid-det',0)}, hybrid-esc={tc.get('hybrid-esc',0)}, model={tc.get('model',0)}, other={tc.get('other',0)}")
        lines.append(f"- `stepSources`: {compact_step_sources(r.get('stepSources') or {})}")
        handoffs = r.get("handoffs") or {}
        if handoffs:
            lines.append(f"- handoffs ({len(handoffs)}):")
            for step_k, vals in sorted(handoffs.items(), key=lambda kv: int(kv[0]) if str(kv[0]).isdigit() else 9999):
                lines.append(f"  - step {step_k}: `{clean_one_line(' | '.join(vals), 260)}`")
        else:
            lines.append("- handoffs: 0")
        hlogs = r.get("hybrid_logs") or []
        key_logs = [ln for ln in hlogs if any(tag in ln for tag in ("mmbert act:", "vlm act:", "vlm latched", "vlm done", "escalate:", "http vlm step=", "http mmbert cands=", "hybrid open_app:"))]
        if key_logs:
            lines.append("- hybrid_logs (key events, tail):")
            lines.append("```text")
            for ln in key_logs[-12:]:
                lines.append(ln)
            lines.append("```")
        lines.append("")
        lines.append("**Result:**")
        lines.append(
            f"- reward `{r.get('aw_score')}` {badge}; HOPA `ok={r.get('hopa_ok')}` `source={r.get('source')}`; "
            f"executed={r.get('executed', 0)} verified={r.get('verified', 0)}; timeout={r.get('timeout', False)}."
        )
        lines.append(
            f"- wall `{r.get('wall_s')}s` (run `{r.get('run_ms')} ms`); DeepSeek tokens `{usage.get('total', 0):,}` "
            f"(prompt {usage.get('prompt', 0):,}, completion {usage.get('completion', 0):,})."
        )
        if r.get("errorCode"):
            lines.append(f"- error: `{r.get('errorCode')}` — {r.get('errorMessage') or ''}")
        lines.append(f"- answer: `{clean_one_line(r.get('answer'), 400)}`")

    lines.append("")
    return "\n".join(lines)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--input", required=True, help="Path to results.jsonl")
    ap.add_argument("--output", required=True, help="Path to output markdown report")
    ap.add_argument("--build", default="unknown", help="Git commit / APK build label")
    ap.add_argument("--devices", default="caspi emulator-5554..5560")
    ap.add_argument("--anchors", default="22 app anchors from spec/anchors")
    ap.add_argument("--hybrid-stack", default="mmBERT CPU (:8081) + Holo-3.1-4B CUDA (:8080, 608x1280 JPEG q88) + Remote deepseek-flash")
    ap.add_argument("--driver", default="tools/cuda_hybrid/run_hopa_aw.py (plannerFirst=true, stepSource=auto, hybridLadder=true, replaySkills=false, seed=30)")
    ap.add_argument("--comparison", default="")
    args = ap.parse_args()

    md = render(args)
    out = pathlib.Path(args.output)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(md, encoding="utf-8")
    print(f"Wrote {out} ({len(md):,} chars)")


if __name__ == "__main__":
    main()
