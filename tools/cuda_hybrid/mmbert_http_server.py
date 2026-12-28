#!/usr/bin/env python3
"""Minimal HTTP wrapper around HOPA's packed-attention GGUF `scorer_server`.

Zero third-party Python dependencies (uses stdlib `http.server`).
Protocol matches `scorer_server.cpp`:
  stdin:  hex(goal)\\thex(hist)\\thex(screen)\\thex(cand0)...\\n
  stdout: OK <ms> <trimmed> <prefix_tokens> <score0> <score1>...\\n

Endpoints:
  GET  /health -> {"ok": true}
  POST /score  -> req:  {"goal": str, "history": str, "screen": str, "candidates": [str, ...]}
                  resp: {"scores": [float, ...], "ms": float, "trimmed": int, "prefix_tokens": int}
"""

import argparse
import json
import subprocess
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class ScorerProcess:
    def __init__(self, server_bin: str, model_path: str, threads: int) -> None:
        self._lock = threading.Lock()
        self._proc = subprocess.Popen(
            [server_bin, model_path, str(threads)],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=None,
            text=True,
            bufsize=1,
        )
        assert self._proc.stdout is not None
        ready = self._proc.stdout.readline().strip()
        if ready != "READY":
            raise RuntimeError(f"scorer_server failed to become READY (got: {ready!r})")

    def score(self, goal: str, history: str, screen: str, candidates: list[str]) -> dict:
        if len(candidates) < 2:
            raise ValueError("need at least 2 candidates")
        hx = lambda s: s.encode("utf-8").hex()
        line = "\t".join([hx(goal), hx(history), hx(screen)] + [hx(c) for c in candidates]) + "\n"
        with self._lock:
            assert self._proc.stdin is not None and self._proc.stdout is not None
            self._proc.stdin.write(line)
            self._proc.stdin.flush()
            resp = self._proc.stdout.readline().strip().split()
        if not resp or resp[0] != "OK":
            raise RuntimeError(f"scorer_server error: {' '.join(resp)}")
        return {
            "ms": float(resp[1]),
            "trimmed": int(resp[2]),
            "prefix_tokens": int(resp[3]),
            "scores": [float(x) for x in resp[4:]],
        }

    def close(self) -> None:
        try:
            if self._proc.stdin:
                self._proc.stdin.close()
            self._proc.wait(timeout=5)
        except Exception:
            self._proc.kill()


def make_handler(scorer: ScorerProcess):
    class Handler(BaseHTTPRequestHandler):
        def _send_json(self, code: int, payload: dict) -> None:
            raw = json.dumps(payload).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def do_GET(self):  # noqa: N802
            if self.path.rstrip("/") == "/health":
                self._send_json(200, {"ok": True})
            else:
                self._send_json(404, {"error": "not found"})

        def do_POST(self):  # noqa: N802
            if self.path.rstrip("/") != "/score":
                self._send_json(404, {"error": "not found"})
                return
            try:
                length = int(self.headers.get("Content-Length", "0"))
                body = json.loads(self.rfile.read(length).decode("utf-8"))
                out = scorer.score(
                    goal=str(body.get("goal", "")),
                    history=str(body.get("history", "")),
                    screen=str(body.get("screen", "")),
                    candidates=[str(c) for c in body.get("candidates", [])],
                )
                self._send_json(200, out)
            except Exception as exc:
                self._send_json(500, {"error": str(exc)})

        def log_message(self, fmt: str, *args) -> None:  # quiet per-step stdout spam
            return

    return Handler


def main() -> None:
    ap = argparse.ArgumentParser(description="HTTP wrapper for HOPA GGUF mmBERT scorer_server")
    ap.add_argument("--server", required=True, help="Path to compiled scorer_server binary")
    ap.add_argument("--model", required=True, help="Path to c1_last_f32.gguf")
    ap.add_argument("--threads", type=int, default=8)
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8081)
    args = ap.parse_args()

    print(f"Starting scorer_server ({args.model}, threads={args.threads})...", flush=True)
    scorer = ScorerProcess(args.server, args.model, args.threads)
    httpd = ThreadingHTTPServer((args.host, args.port), make_handler(scorer))
    print(f"Listening on http://{args.host}:{args.port} (/health, /score)", flush=True)
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        httpd.server_close()
        scorer.close()


if __name__ == "__main__":
    main()
