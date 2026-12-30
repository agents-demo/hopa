#!/usr/bin/env python3
"""Minimal zero-dependency HTTP -> HTTPS proxy for DeepSeek API.

Lets Android emulators stay on AndroidWorld's historical clock (2023-10-15)
without hitting TLS CertificateNotYetValidException when calling api.deepseek.com.
Forward the port into each emulator with `adb reverse tcp:8082 tcp:8082` and
pass `--endpoint http://127.0.0.1:8082` to `run_hopa_aw.py`.

Endpoints:
  GET /health -> {"ok": true, "upstream": "https://api.deepseek.com"}
  *           -> forwarded to upstream HTTPS host with host TLS clock
"""

from __future__ import annotations

import argparse
import http.client
import json
import sys
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HOP_BY_HOP = {
    "connection",
    "keep-alive",
    "proxy-authenticate",
    "proxy-authorization",
    "te",
    "trailers",
    "transfer-encoding",
    "upgrade",
    "host",
    "content-length",
    "accept-encoding",
}


def make_handler(upstream_host: str, upstream_port: int, timeout_s: float):
    class ProxyHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def _forward(self) -> None:
            if self.command == "GET" and self.path.rstrip("/") == "/health":
                body = json.dumps({"ok": True, "upstream": f"https://{upstream_host}"}).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)
                return

            length = int(self.headers.get("Content-Length") or 0)
            req_body = self.rfile.read(length) if length > 0 else None

            fwd_headers = {
                k: v for k, v in self.headers.items() if k.lower() not in HOP_BY_HOP
            }
            fwd_headers["Host"] = upstream_host
            fwd_headers["Accept-Encoding"] = "identity"
            if req_body is not None:
                fwd_headers["Content-Length"] = str(len(req_body))

            conn = http.client.HTTPSConnection(upstream_host, upstream_port, timeout=timeout_s)
            try:
                conn.request(self.command, self.path, body=req_body, headers=fwd_headers)
                resp = conn.getresponse()
                resp_body = resp.read()
                self.send_response(resp.status, resp.reason)
                for k, v in resp.getheaders():
                    if k.lower() in HOP_BY_HOP:
                        continue
                    self.send_header(k, v)
                self.send_header("Content-Length", str(len(resp_body)))
                self.end_headers()
                if resp_body:
                    self.wfile.write(resp_body)
            except Exception as exc:
                msg = json.dumps({"error": {"message": f"proxy error: {exc}"}}).encode("utf-8")
                self.send_response(502)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(msg)))
                self.end_headers()
                self.wfile.write(msg)
                print(f"PROXY ERR {self.command} {self.path}: {exc}", file=sys.stderr, flush=True)
            finally:
                conn.close()

        do_GET = _forward
        do_POST = _forward
        do_PUT = _forward
        do_DELETE = _forward
        do_PATCH = _forward

        def log_message(self, fmt: str, *args) -> None:
            print(f"[deepseek_proxy] {self.address_string()} {fmt % args}", flush=True)

    return ProxyHandler


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8082)
    ap.add_argument("--upstream", default="https://api.deepseek.com")
    ap.add_argument("--timeout", type=float, default=120.0)
    args = ap.parse_args()

    parsed = urllib.parse.urlparse(args.upstream)
    upstream_host = parsed.hostname or "api.deepseek.com"
    upstream_port = parsed.port or 443

    srv = ThreadingHTTPServer((args.host, args.port), make_handler(upstream_host, upstream_port, args.timeout))
    print(f"deepseek_proxy listening on http://{args.host}:{args.port} -> https://{upstream_host}:{upstream_port}", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
