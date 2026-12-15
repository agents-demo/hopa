#!/usr/bin/env python3
"""The anchor workspace copy must match the shipped spec copy.

`spec/anchors/<app>/` is the copy the Android build ships; `anchor/apps/<app>/`
is the local-only Python replay workspace (gitignored). Both read the same
files, so an edit that touches one must touch the other: for every app, each
file the two copies share must be byte-identical, and no JSON may exist on one
side only — except the workspace-only data below, which the shipped engine
never reads. A checkout without the workspace skips the comparison.
"""

from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SPEC = ROOT / "spec" / "anchors"
WORK = ROOT / "anchor" / "apps"

# Workspace-only JSON the shipped engine never reads (the AitW prompt corpus
# behind apps/gmail/AITW_REPORT.md). The list may only shrink.
WORKSPACE_ONLY = {
    "gmail/aitw.json",
}


def check() -> list[str]:
    problems: list[str] = []
    if not SPEC.is_dir():
        problems.append("spec/anchors/ is missing")
        return problems
    if not WORK.is_dir():
        # The Python replay workspace is local-only (gitignored): a clean
        # checkout ships only spec/anchors/, so there is nothing to compare.
        return problems
    for app in sorted(path.name for path in SPEC.iterdir() if path.is_dir()):
        spec_dir = SPEC / app
        work_dir = WORK / app
        if not work_dir.is_dir():
            problems.append(f"anchor/apps/{app}/ is missing next to spec/anchors/{app}/")
            continue
        spec_files = {path.name for path in spec_dir.iterdir() if path.is_file()}
        work_files = {path.name for path in work_dir.iterdir() if path.is_file()}
        for name in sorted(spec_files & work_files):
            if (spec_dir / name).read_bytes() != (work_dir / name).read_bytes():
                problems.append(f"{app}/{name}: the spec and workspace copies differ")
        for name in sorted(spec_files - work_files):
            if name.endswith(".json"):
                problems.append(f"{app}/{name}: only in spec/anchors/; the workspace copy is missing")
        for name in sorted(work_files - spec_files):
            if name.endswith(".json") and f"{app}/{name}" not in WORKSPACE_ONLY:
                problems.append(f"{app}/{name}: only in anchor/apps/; the spec copy is missing")
    return problems


def main() -> int:
    if SPEC.is_dir() and not WORK.is_dir():
        print("anchor workspace not present (local-only); skipped")
        return 0
    problems = check()
    for problem in problems:
        print(f"FAIL  {problem}")
    print(f"{len(problems)} anchor copy problem(s)")
    return 1 if problems else 0


if __name__ == "__main__":
    raise SystemExit(main())
