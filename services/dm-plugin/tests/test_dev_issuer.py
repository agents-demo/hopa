"""Contract tests for the local DigitalMate identity assertion dev issuer."""

from __future__ import annotations

import base64
import hashlib
import json
import os
import re
import socket
import stat
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from contextlib import contextmanager
from pathlib import Path

import pytest
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PublicKey

ISSUER = "http://127.0.0.1:18094"
SUBJECT = "local-principal"


def run_cli(*args: str, timeout: float = 10.0) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        [sys.executable, "-m", "dm_hopa.dev_issuer", *args],
        capture_output=True,
        text=True,
        timeout=timeout,
    )


def make_issuer_dir(tmp_path: Path) -> Path:
    directory = tmp_path / "issuer"
    result = run_cli("init", "--dir", str(directory))
    assert result.returncode == 0, result.stderr
    return directory


def b64url_decode(value: str) -> bytes:
    return base64.urlsafe_b64decode(value + "=" * (-len(value) % 4))


def decode_token(token: str) -> tuple[dict, dict, bytes, str]:
    header_part, claims_part, signature_part = token.split(".")
    header = json.loads(b64url_decode(header_part))
    claims = json.loads(b64url_decode(claims_part))
    signature = b64url_decode(signature_part)
    return header, claims, signature, f"{header_part}.{claims_part}"


def verify_token(token: str, jwks: dict) -> tuple[dict, dict]:
    header, claims, signature, signing_input = decode_token(token)
    key = jwks["keys"][0]
    public_key = Ed25519PublicKey.from_public_bytes(b64url_decode(key["x"]))
    public_key.verify(signature, signing_input.encode("ascii"))
    return header, claims


def create_test_server(
    directory: Path,
    *,
    subject: str = SUBJECT,
    issuer: str = ISSUER,
    host: str = "127.0.0.1",
    port: int = 0,
):
    from dm_hopa.dev_issuer.server import create_server

    return create_server(
        directory,
        subject=subject,
        issuer=issuer,
        host=host,
        port=port,
    )


@contextmanager
def running_server(directory: Path):
    server = create_test_server(directory, port=0)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        host, port = server.server_address[:2]
        yield server, f"http://{host}:{port}"
    finally:
        server.shutdown()
        server.server_close()
        thread.join(timeout=5)


def post_assertion(base_url: str, payload: object) -> dict:
    request = urllib.request.Request(
        f"{base_url}/assertion",
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(request, timeout=5) as response:
        assert response.status == 200
        assert response.headers.get_content_type() == "application/json"
        return json.loads(response.read())


def test_init_writes_jwks_with_contract_shape_and_kid(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)

    key_path = directory / "key.pem"
    jwks_path = directory / "jwks.json"
    assert key_path.is_file()
    assert jwks_path.is_file()
    assert stat.S_IMODE(key_path.stat().st_mode) == 0o600

    jwks = json.loads(jwks_path.read_text(encoding="utf-8"))
    assert set(jwks) == {"keys"}
    assert isinstance(jwks["keys"], list)
    assert len(jwks["keys"]) == 1

    key = jwks["keys"][0]
    assert set(key) == {"kty", "crv", "x", "kid", "use", "alg"}
    assert key["kty"] == "OKP"
    assert key["crv"] == "Ed25519"
    assert key["use"] == "sig"
    assert key["alg"] == "EdDSA"

    raw_public = b64url_decode(key["x"])
    assert len(raw_public) == 32
    assert re.fullmatch(r"[A-Za-z0-9_-]+", key["x"])
    assert "=" not in key["x"]

    assert re.fullmatch(r"[0-9a-f]{16}", key["kid"])
    assert key["kid"] == hashlib.sha256(raw_public).hexdigest()[:16]

    private_key = serialization.load_pem_private_key(key_path.read_bytes(), password=None)
    derived_public = private_key.public_key().public_bytes(
        serialization.Encoding.Raw, serialization.PublicFormat.Raw
    )
    assert derived_public == raw_public


def test_init_refuses_to_overwrite_existing_key_files(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)
    key_before = (directory / "key.pem").read_bytes()
    jwks_before = (directory / "jwks.json").read_bytes()

    result = run_cli("init", "--dir", str(directory))

    assert result.returncode != 0
    assert (directory / "key.pem").read_bytes() == key_before
    assert (directory / "jwks.json").read_bytes() == jwks_before


def test_sign_produces_compact_assertion_with_300s_lifetime(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)
    jwks = json.loads((directory / "jwks.json").read_text(encoding="utf-8"))
    before = int(time.time())

    result = run_cli("sign", "--dir", str(directory), "--subject", SUBJECT)

    after = int(time.time())
    assert result.returncode == 0, result.stderr
    lines = result.stdout.strip().splitlines()
    assert len(lines) == 1
    token = lines[0]
    assert token.count(".") == 2

    header, claims = verify_token(token, jwks)
    assert header == {"alg": "EdDSA", "typ": "JWT", "kid": jwks["keys"][0]["kid"]}
    assert set(claims) == {"iss", "aud", "sub", "iat", "exp", "jti"}
    assert claims["iss"] == ISSUER
    assert claims["aud"] == "hopa"
    assert isinstance(claims["aud"], str)
    assert claims["sub"] == SUBJECT
    assert isinstance(claims["iat"], int) and not isinstance(claims["iat"], bool)
    assert isinstance(claims["exp"], int) and not isinstance(claims["exp"], bool)
    assert before - 2 <= claims["iat"] <= after + 2
    assert claims["exp"] - claims["iat"] == 300
    assert "name" not in claims
    assert 16 <= len(claims["jti"]) <= 64
    assert re.fullmatch(r"[A-Za-z0-9_-]+", claims["jti"])


def test_sign_refuses_missing_key_file(tmp_path: Path) -> None:
    directory = tmp_path / "issuer"

    result = run_cli("sign", "--dir", str(directory), "--subject", SUBJECT)

    assert result.returncode != 0
    assert result.stdout.strip() == ""
    assert "not found" in result.stderr.lower()

    from dm_hopa.dev_issuer.keys import load_issuer_key

    with pytest.raises(FileNotFoundError):
        load_issuer_key(directory)


def test_load_issuer_key_rejects_jwks_mismatch(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)
    jwks_path = directory / "jwks.json"
    jwks = json.loads(jwks_path.read_text(encoding="utf-8"))
    kid = jwks["keys"][0]["kid"]
    jwks["keys"][0]["kid"] = ("0" if kid[0] != "0" else "1") + kid[1:]
    jwks_path.write_text(json.dumps(jwks), encoding="utf-8")

    from dm_hopa.dev_issuer.keys import load_issuer_key

    with pytest.raises(ValueError, match="does not match"):
        load_issuer_key(directory)


def test_sign_does_not_accept_audience_option(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)

    result = run_cli(
        "sign",
        "--dir",
        str(directory),
        "--subject",
        SUBJECT,
        "--audience",
        "hopa",
    )

    assert result.returncode != 0
    assert result.stdout.strip() == ""
    assert "unrecognized arguments" in result.stderr.lower()


def test_init_creates_nested_parents_with_private_permissions(tmp_path: Path) -> None:
    directory = tmp_path / "outer" / "middle" / "issuer"

    result = run_cli("init", "--dir", str(directory))

    assert result.returncode == 0, result.stderr
    for path in (directory, directory.parent, directory.parent.parent):
        assert stat.S_IMODE(path.stat().st_mode) == 0o700


def test_sign_uses_explicit_issuer_option(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)

    result = run_cli(
        "sign",
        "--dir",
        str(directory),
        "--subject",
        SUBJECT,
        "--issuer",
        "http://issuer.example.test",
    )

    assert result.returncode == 0, result.stderr
    jwks = json.loads((directory / "jwks.json").read_text(encoding="utf-8"))
    _, claims = verify_token(result.stdout.strip(), jwks)
    assert claims["iss"] == "http://issuer.example.test"


def test_sign_uses_fresh_unique_jti(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)
    jwks = json.loads((directory / "jwks.json").read_text(encoding="utf-8"))

    first = run_cli("sign", "--dir", str(directory), "--subject", SUBJECT)
    second = run_cli("sign", "--dir", str(directory), "--subject", SUBJECT)
    assert first.returncode == 0, first.stderr
    assert second.returncode == 0, second.stderr

    _, first_claims = verify_token(first.stdout.strip(), jwks)
    _, second_claims = verify_token(second.stdout.strip(), jwks)
    assert first_claims["jti"] != second_claims["jti"]
    for claims in (first_claims, second_claims):
        assert 16 <= len(claims["jti"]) <= 64
        assert re.fullmatch(r"[A-Za-z0-9_-]+", claims["jti"])


@pytest.mark.parametrize("mode", [0o640, 0o644, 0o604])
def test_sign_refuses_insecure_key_permissions(tmp_path: Path, mode: int) -> None:
    directory = make_issuer_dir(tmp_path)
    os.chmod(directory / "key.pem", mode)

    result = run_cli("sign", "--dir", str(directory), "--subject", SUBJECT)

    assert result.returncode != 0
    assert result.stdout.strip() == ""
    assert "permission" in result.stderr.lower() or "0600" in result.stderr


def test_server_refuses_insecure_key_permissions(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)
    os.chmod(directory / "key.pem", 0o640)

    with pytest.raises(ValueError, match="(?i)permission|0600"):
        create_test_server(directory, port=0)


@pytest.mark.parametrize(
    "host", ["0.0.0.0", "::", "localhost", "127.0.0.2", "192.168.1.10", "example.com"]
)
def test_server_refuses_non_loopback_bind_hosts(tmp_path: Path, host: str) -> None:
    directory = make_issuer_dir(tmp_path)

    with pytest.raises(ValueError, match="127\\.0\\.0\\.1|loopback"):
        create_test_server(directory, host=host, port=0)


def test_serve_cli_refuses_0_0_0_0_before_listening(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)

    result = run_cli(
        "serve",
        "--dir",
        str(directory),
        "--subject",
        SUBJECT,
        "--issuer",
        ISSUER,
        "--host",
        "0.0.0.0",
        "--port",
        "0",
    )

    assert result.returncode != 0
    assert "127.0.0.1" in result.stderr or "loopback" in result.stderr.lower()


def test_http_get_jwks_and_post_assertion(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)
    expected_jwks = json.loads((directory / "jwks.json").read_text(encoding="utf-8"))

    with running_server(directory) as (server, base_url):
        assert server.server_address[0] == "127.0.0.1"

        with urllib.request.urlopen(f"{base_url}/.well-known/jwks.json", timeout=5) as response:
            assert response.status == 200
            assert response.headers.get_content_type() == "application/json"
            jwks = json.loads(response.read())
        assert jwks == expected_jwks

        payload = post_assertion(base_url, {"audience": "hopa"})
        assert set(payload) == {"assertion"}
        token = payload["assertion"]
        assert isinstance(token, str)
        header, claims = verify_token(token, jwks)
        assert header == {"alg": "EdDSA", "typ": "JWT", "kid": jwks["keys"][0]["kid"]}
        assert claims["iss"] == ISSUER
        assert claims["aud"] == "hopa"
        assert claims["sub"] == SUBJECT
        assert claims["exp"] - claims["iat"] == 300
        assert 16 <= len(claims["jti"]) <= 64
        assert re.fullmatch(r"[A-Za-z0-9_-]+", claims["jti"])


def test_http_request_cannot_choose_subject_or_issuer(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)
    jwks = json.loads((directory / "jwks.json").read_text(encoding="utf-8"))

    with running_server(directory) as (_, base_url):
        first = post_assertion(
            base_url,
            {
                "audience": "hopa",
                "subject": "attacker",
                "sub": "attacker",
                "issuer": "https://evil.example",
                "iss": "https://evil.example",
            },
        )
        second = post_assertion(base_url, {"audience": "hopa"})

    _, first_claims = verify_token(first["assertion"], jwks)
    _, second_claims = verify_token(second["assertion"], jwks)
    assert first_claims["sub"] == SUBJECT
    assert first_claims["iss"] == ISSUER
    assert first_claims["jti"] != second_claims["jti"]


@pytest.mark.parametrize(
    "payload",
    [
        {},
        {"audience": ["hopa"]},
        {"audience": None},
        {"audience": 1},
        {"audience": "other"},
    ],
)
def test_http_rejects_invalid_audience(tmp_path: Path, payload: object) -> None:
    directory = make_issuer_dir(tmp_path)

    with running_server(directory) as (_, base_url):
        request = urllib.request.Request(
            f"{base_url}/assertion",
            data=json.dumps(payload).encode("utf-8"),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        with pytest.raises(urllib.error.HTTPError) as excinfo:
            urllib.request.urlopen(request, timeout=5)
        error = excinfo.value
        try:
            assert error.code == 400
            body = json.loads(error.read())
            assert "assertion" not in body
        finally:
            error.close()


def test_http_rejects_oversized_content_length(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)

    with running_server(directory) as (server, _):
        host, port = server.server_address[:2]
        with socket.create_connection((host, port), timeout=5) as sock:
            sock.sendall(
                b"POST /assertion HTTP/1.0\r\n"
                b"Host: 127.0.0.1\r\n"
                b"Content-Type: application/json\r\n"
                b"Content-Length: 65537\r\n\r\n"
            )
            response = sock.recv(4096)

    assert b" 400 " in response.split(b"\r\n", 1)[0]


def test_http_times_out_trickled_request_body(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)

    with running_server(directory) as (server, _):
        server.request_timeout = 0.2
        host, port = server.server_address[:2]
        started = time.monotonic()
        with socket.create_connection((host, port), timeout=2.0) as sock:
            sock.sendall(
                b"POST /assertion HTTP/1.0\r\n"
                b"Host: 127.0.0.1\r\n"
                b"Content-Type: application/json\r\n"
                b"Content-Length: 100\r\n\r\n"
                b"{"
            )
            try:
                response = sock.recv(4096)
            except TimeoutError:
                response = b""
            elapsed = time.monotonic() - started

    assert response, "server should answer before the client timeout"
    assert elapsed < 1.5
    assert b" 408 " in response.split(b"\r\n", 1)[0]


def test_http_rejects_malformed_json(tmp_path: Path) -> None:
    directory = make_issuer_dir(tmp_path)

    with running_server(directory) as (_, base_url):
        request = urllib.request.Request(
            f"{base_url}/assertion",
            data=b"{not json",
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        with pytest.raises(urllib.error.HTTPError) as excinfo:
            urllib.request.urlopen(request, timeout=5)
        error = excinfo.value
        try:
            assert error.code == 400
            assert "assertion" not in json.loads(error.read())
        finally:
            error.close()
