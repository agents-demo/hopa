"""Command line entry point for the local dev issuer."""

from __future__ import annotations

import argparse
import sys

from .keys import init_issuer_dir, load_issuer_key
from .server import DEFAULT_PORT, LOOPBACK_HOST, create_server
from .tokens import DEFAULT_AUDIENCE, issue_assertion

DEFAULT_ISSUER = "http://127.0.0.1:18094"


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="python -m dm_hopa.dev_issuer",
        description="Local DigitalMate identity assertion dev issuer.",
    )
    sub = parser.add_subparsers(dest="command", required=True)

    init_parser = sub.add_parser("init", help="create key.pem (0600) and jwks.json")
    init_parser.add_argument("--dir", required=True, help="issuer key directory")

    sign_parser = sub.add_parser("sign", help="print one signed compact assertion")
    sign_parser.add_argument("--dir", required=True, help="issuer key directory")
    sign_parser.add_argument("--subject", required=True, help="fixed DigitalMate subject")
    sign_parser.add_argument("--issuer", default=DEFAULT_ISSUER, help="issuer claim value")
    sign_parser.add_argument("--audience", default=DEFAULT_AUDIENCE, help="audience claim value")

    serve_parser = sub.add_parser(
        "serve", help="serve JWKS and assertion endpoints on loopback 127.0.0.1"
    )
    serve_parser.add_argument("--dir", required=True, help="issuer key directory")
    serve_parser.add_argument("--subject", required=True, help="fixed DigitalMate subject")
    serve_parser.add_argument("--issuer", default=DEFAULT_ISSUER, help="issuer claim value")
    serve_parser.add_argument("--port", type=int, default=DEFAULT_PORT, help="TCP port")
    serve_parser.add_argument(
        "--host", default=LOOPBACK_HOST, help="bind host (127.0.0.1 only)"
    )
    return parser


def _fail(message: str) -> int:
    print(f"error: {message}", file=sys.stderr)
    return 2


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)

    if args.command == "init":
        try:
            result = init_issuer_dir(args.dir)
        except (OSError, ValueError) as exc:
            return _fail(str(exc))
        print(f"wrote {result.key_path} and {result.jwks_path} (kid {result.kid})")
        return 0

    if args.command == "sign":
        try:
            key = load_issuer_key(args.dir)
            assertion = issue_assertion(
                key,
                subject=args.subject,
                issuer=args.issuer,
                audience=args.audience,
            )
        except (OSError, ValueError) as exc:
            return _fail(str(exc))
        print(assertion)
        return 0

    if args.command == "serve":
        try:
            server = create_server(
                args.dir,
                args.subject,
                args.issuer,
                host=args.host,
                port=args.port,
            )
        except (OSError, ValueError) as exc:
            return _fail(str(exc))
        host, port = server.server_address[:2]
        print(f"dev issuer listening on http://{host}:{port}", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
        finally:
            server.server_close()
        return 0

    parser.error("unknown command")
    return 2
