"""Loopback-only HTTP server for the local dev issuer."""

from __future__ import annotations

import json
import socket
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

from .keys import IssuerKey, load_issuer_key
from .tokens import (
    issue_assertion,
    validate_audience,
    validate_issuer,
    validate_subject,
)

LOOPBACK_HOST = "127.0.0.1"
DEFAULT_PORT = 18094
MAX_REQUEST_BODY = 65536
DEFAULT_REQUEST_TIMEOUT_SECONDS = 5.0


class UnsafeBindError(ValueError):
    """Raised when the dev issuer is asked to bind anything but loopback 127.0.0.1."""


def validate_loopback_host(host: str) -> str:
    if host != LOOPBACK_HOST:
        raise UnsafeBindError(
            f"refusing to bind {host!r}: dev issuer binds loopback {LOOPBACK_HOST} only"
        )
    try:
        infos = socket.getaddrinfo(host, None, type=socket.SOCK_STREAM)
    except OSError as exc:
        raise UnsafeBindError(
            f"refusing to bind {host!r}: cannot resolve loopback {LOOPBACK_HOST}"
        ) from exc
    resolved = {info[4][0] for info in infos}
    if not resolved or any(address != LOOPBACK_HOST for address in resolved):
        raise UnsafeBindError(
            f"refusing to bind {host!r}: resolved address is not loopback {LOOPBACK_HOST}"
        )
    return host


class IssuerHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(
        self,
        server_address: tuple[str, int],
        handler: type[BaseHTTPRequestHandler],
        *,
        key: IssuerKey,
        subject: str,
        issuer: str,
    ) -> None:
        self.issuer_key = key
        self.subject = subject
        self.issuer = issuer
        self.jwks_bytes = key.jwks_bytes
        self.request_timeout = DEFAULT_REQUEST_TIMEOUT_SECONDS
        super().__init__(server_address, handler)


class AssertionHandler(BaseHTTPRequestHandler):
    server: IssuerHTTPServer
    server_version = "dm-hopa-dev-issuer"

    def setup(self) -> None:
        self.timeout = float(self.server.request_timeout)
        super().setup()

    def _send_json(self, status: int, payload: dict | bytes) -> None:
        if isinstance(payload, bytes):
            body = payload
        else:
            body = json.dumps(payload, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def _send_error_json(self, status: int, code: str, message: str) -> None:
        self._send_json(status, {"code": code, "error": message})

    def _read_body(self, length: int) -> bytes:
        deadline = time.monotonic() + float(self.server.request_timeout)
        data = bytearray()
        while len(data) < length:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError("request body timed out")
            self.connection.settimeout(remaining)
            chunk = self.rfile.read1(length - len(data))
            if not chunk:
                raise EOFError("client closed before request body completed")
            data.extend(chunk)
        return bytes(data)

    def do_GET(self) -> None:  # noqa: N802 - BaseHTTPRequestHandler interface
        if urlsplit(self.path).path == "/.well-known/jwks.json":
            self._send_json(200, self.server.jwks_bytes)
            return
        self._send_error_json(404, "E_NOT_FOUND", "not found")

    def do_POST(self) -> None:  # noqa: N802 - BaseHTTPRequestHandler interface
        if urlsplit(self.path).path != "/assertion":
            self._send_error_json(404, "E_NOT_FOUND", "not found")
            return

        raw_length = self.headers.get("Content-Length")
        if raw_length is None:
            self._send_error_json(400, "E_SCHEMA", "Content-Length is required")
            return
        try:
            length = int(raw_length)
        except ValueError:
            self._send_error_json(400, "E_SCHEMA", "invalid Content-Length")
            return
        if length < 0 or length > MAX_REQUEST_BODY:
            self._send_error_json(400, "E_SCHEMA", "invalid request body size")
            return

        try:
            body = self._read_body(length)
        except TimeoutError:
            self.close_connection = True
            self._send_error_json(408, "E_TIMEOUT", "request body timed out")
            return
        except (EOFError, ConnectionError, OSError):
            self.close_connection = True
            self._send_error_json(400, "E_SCHEMA", "incomplete request body")
            return
        try:
            payload = json.loads(body.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            self._send_error_json(400, "E_SCHEMA", "request body must be valid JSON")
            return
        if not isinstance(payload, dict):
            self._send_error_json(400, "E_SCHEMA", "request body must be a JSON object")
            return

        audience = payload.get("audience")
        try:
            validate_audience(audience)
            assertion = issue_assertion(
                self.server.issuer_key,
                subject=self.server.subject,
                issuer=self.server.issuer,
                audience=audience,
            )
        except ValueError as exc:
            self._send_error_json(400, "E_SCHEMA", str(exc))
            return

        self._send_json(200, {"assertion": assertion})


def create_server(
    directory: str | Path,
    subject: str,
    issuer: str,
    host: str = LOOPBACK_HOST,
    port: int = DEFAULT_PORT,
) -> IssuerHTTPServer:
    validate_loopback_host(host)
    validate_subject(subject)
    validate_issuer(issuer)
    if isinstance(port, bool) or not isinstance(port, int) or not 0 <= port <= 65535:
        raise ValueError("port must be an integer between 0 and 65535")

    key = load_issuer_key(directory)
    server = IssuerHTTPServer(
        (host, port),
        AssertionHandler,
        key=key,
        subject=subject,
        issuer=issuer,
    )
    bound_host = str(server.server_address[0])
    if bound_host != LOOPBACK_HOST:
        server.server_close()
        raise UnsafeBindError(
            f"refusing to bind {host!r}: bound address {bound_host!r} is not loopback"
        )
    return server
