"""Progress table for an app's prompt list (e.g. the AitW Gmail prompts).

    python anchor_table.py --app gmail                 # parse-only status
    python anchor_table.py --app gmail --run --phase 1 # run those prompts live

Reads apps/<app>/aitw.json. Without --run, "now" is what the prompt parser
says today (NEEDS_MODEL = no anchor pattern yet). With --run, each selected
prompt goes through anchor_replay.py on the connected phone, and the live
status is stored in apps/<app>/.runs/aitw_results.json (gitignored: it may
name mails of the test account), so a later table shows it.
"""
import argparse
import json
import os
import subprocess
import sys

import anchor_replay as ar

HERE = os.path.dirname(os.path.abspath(__file__))
STATUS_BY_CODE = {code: name for name, code in ar.STATUS_CODES.items()}


def load(app_name):
    base = os.path.join(HERE, "apps", app_name)
    with open(os.path.join(base, "app.json"), encoding="utf-8") as handle:
        app = json.load(handle)
    with open(os.path.join(base, "aitw.json"), encoding="utf-8") as handle:
        prompts = json.load(handle)["prompts"]
    results_path = os.path.join(base, ".runs", "aitw_results.json")
    results = {}
    if os.path.exists(results_path):
        with open(results_path, encoding="utf-8") as handle:
            results = json.load(handle)
    return app, prompts, results, results_path


def run_live(app_name, prompt):
    """One live run; returns (status, last RESULT line)."""
    proc = subprocess.run(
        [sys.executable, "-u", os.path.join(HERE, "anchor_replay.py"), "--app", app_name, prompt],
        capture_output=True, text=True, encoding="utf-8", errors="replace", cwd=HERE)
    lines = [line for line in proc.stdout.splitlines() if line.startswith(("RESULT:", "FAIL"))]
    last = lines[-1] if lines else (proc.stderr.strip().splitlines() or ["(no output)"])[-1]
    status = STATUS_BY_CODE.get(proc.returncode, "FAILED")
    return status, last


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--app", default="gmail")
    parser.add_argument("--run", action="store_true", help="run the selected prompts live")
    parser.add_argument("--phase", type=int, action="append", help="only these phases")
    parser.add_argument("--family", action="append", help="only these families")
    args = parser.parse_args()

    app, prompts, results, results_path = load(args.app)
    selected = [p for p in prompts
                if (not args.phase or p["phase"] in args.phase)
                and (not args.family or p["family"] in args.family)]
    if args.run:
        os.makedirs(os.path.dirname(results_path), exist_ok=True)
        for item in selected:
            status, line = run_live(args.app, item["prompt"])
            results[item["prompt"]] = {"status": status, "detail": line}
            print("{:<15} {}".format(status, item["prompt"][:70]), file=sys.stderr)
            with open(results_path, "w", encoding="utf-8") as handle:
                json.dump(results, handle, ensure_ascii=False, indent=1)

    print("| # | Prompt | Family | Phase | Target | Now | Match |")
    print("|---|---|---|---|---|---|---|")
    hits = 0
    for index, item in enumerate(prompts, 1):
        if item not in selected:
            continue
        live = results.get(item["prompt"])
        if live:
            now = live["status"]
        else:
            now = "parse: " + ar.parse_mission(app, item["prompt"])[0]
        ok = live is not None and (now == item["target"] or
                                   (item["target"] == "SUCCESS" and now == "NOT_FOUND"))
        hits += ok
        prompt = " ".join(item["prompt"].split()).replace("|", "\\|")
        print("| {} | {} | {} | {} | {} | {} | {} |".format(
            index, prompt, item["family"], item["phase"], item["target"], now, "yes" if ok else ""))
    print("\n{} of {} prompts end with their target status live.".format(hits, len(selected)))


if __name__ == "__main__":
    main()
