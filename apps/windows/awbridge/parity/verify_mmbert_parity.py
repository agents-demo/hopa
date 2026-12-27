"""Repo-tracked parity gate comparing PackedMmBertScorer (JNI) vs scorer_server.exe golden logits.

Usage:
    python apps/windows/awbridge/parity/verify_mmbert_parity.py
"""
import argparse
import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path

HOPA_DEV = Path(__file__).resolve().parents[4]
HOPA_REPO = Path(os.environ.get("HOPA_REPO", str(HOPA_DEV.parent / "hopa")))
DEFAULT_FIXTURE = Path(__file__).resolve().parent / "mmbert_parity_fixture.json"
DEFAULT_MODEL = Path(
    os.environ.get(
        "HOPA_MMBERT_GGUF",
        str(HOPA_REPO / "integrations/androidworld/build/models/mmbert/c1_last_f32.gguf"),
    )
)
DEFAULT_DLL_DIR = Path(
    os.environ.get("HOPA_HOST_NATIVE_DIR", str(HOPA_DEV / "build/host-native"))
)
DEFAULT_LIB_DIR = HOPA_DEV / "apps/windows/awbridge/build/install/hopa-windows-awbridge/lib"

JAVA_DRIVER = r"""
import com.hopa.mmbert.PackedMmBertScorer;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

public class ParityDriver {
    public static void main(String[] args) throws Exception {
        String modelPath = args[0];
        String inputPath = args[1];
        List<String> lines = Files.readAllLines(new File(inputPath).toPath(), StandardCharsets.UTF_8);
        try (PackedMmBertScorer scorer = PackedMmBertScorer.Companion.open(new File(modelPath), 4)) {
            for (String line : lines) {
                if (line.isBlank()) continue;
                String[] parts = line.split("\t", -1);
                String name = parts[0];
                String goal = unhex(parts[1]);
                String hist = unhex(parts[2]);
                String screen = unhex(parts[3]);
                List<String> cands = new ArrayList<>();
                for (int i = 4; i < parts.length; i++) cands.add(unhex(parts[i]));
                long t0 = System.nanoTime();
                float[] scores = scorer.scoreWithHistory(goal, hist, screen, cands);
                double ms = (System.nanoTime() - t0) / 1e6;
                StringBuilder sb = new StringBuilder();
                sb.append("OK\t").append(name).append('\t').append(String.format(java.util.Locale.US, "%.2f", ms));
                for (float s : scores) sb.append('\t').append(String.format(java.util.Locale.US, "%.6f", s));
                System.out.println(sb);
            }
        }
    }
    private static String unhex(String h) {
        if (h.isEmpty()) return "";
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        }
        return new String(b, StandardCharsets.UTF_8);
    }
}
"""


def _hx(s: str) -> str:
    return s.encode("utf-8").hex()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--fixture", type=Path, default=DEFAULT_FIXTURE)
    ap.add_argument("--model", type=Path, default=DEFAULT_MODEL)
    ap.add_argument("--dll-dir", type=Path, default=DEFAULT_DLL_DIR)
    ap.add_argument("--lib-dir", type=Path, default=DEFAULT_LIB_DIR)
    ap.add_argument("--tol", type=float, default=1e-5)
    args = ap.parse_args()

    data = json.loads(args.fixture.read_text(encoding="utf-8"))
    if not args.model.is_file():
        print(f"SKIP: model not found at {args.model}")
        return 0

    cp = os.pathsep.join(str(p) for p in sorted(args.lib_dir.glob("*.jar")))
    if not cp:
        raise RuntimeError(f"No jars found in {args.lib_dir}; run awbridge installDist first")

    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        java_file = tmp_path / "ParityDriver.java"
        inp_file = tmp_path / "cases.tsv"
        java_file.write_text(JAVA_DRIVER, encoding="utf-8")
        rows = []
        for c in data["cases"]:
            rows.append(
                "\t".join(
                    [c["name"], _hx(c["goal"]), _hx(c["history"]), _hx(c["screen"])]
                    + [_hx(x) for x in c["candidates"]]
                )
            )
        inp_file.write_text("\n".join(rows) + "\n", encoding="utf-8")

        subprocess.check_call(["javac", "-cp", cp, str(java_file)])
        run_cp = os.pathsep.join([str(tmp_path), cp])
        out = subprocess.check_output(
            ["java", f"-Djava.library.path={args.dll_dir}", "-cp", run_cp, "ParityDriver", str(args.model), str(inp_file)],
            stderr=subprocess.DEVNULL,
            text=True,
            encoding="utf-8",
        )

    by_name = {c["name"]: c for c in data["cases"]}
    max_diff = 0.0
    checked = 0
    for line in out.splitlines():
        if not line.startswith("OK\t"):
            continue
        parts = line.split("\t")
        name, ms = parts[1], float(parts[2])
        got = [float(x) for x in parts[3:]]
        ref = by_name[name]["ref_scores"]
        assert len(got) == len(ref), f"{name}: len {len(got)} != {len(ref)}"
        case_diff = max(abs(a - b) for a, b in zip(got, ref))
        max_diff = max(max_diff, case_diff)
        checked += 1
        print(f"CASE {name}: n={len(got)} jni_ms={ms:.2f} ref_ms={by_name[name]['ref_ms']:.2f} max_diff={case_diff:.6f}")
        assert case_diff <= args.tol, f"{name}: max_diff {case_diff} > tol {args.tol}"

    assert checked == len(by_name), f"checked {checked} != {len(by_name)}"
    print(f"PARITY PASS: {checked} cases, max_diff={max_diff:.6f} (tol={args.tol})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
