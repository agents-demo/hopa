"""Ed25519 key and JWKS handling for the local dev issuer."""

from __future__ import annotations

import base64
import hashlib
import json
import os
import stat
import tempfile
from dataclasses import dataclass
from pathlib import Path

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

KEY_FILE_NAME = "key.pem"
JWKS_FILE_NAME = "jwks.json"


class InsecureKeyPermissions(ValueError):
    """Raised when key.pem is readable or writable by group or others."""


@dataclass(frozen=True)
class InitResult:
    key_path: Path
    jwks_path: Path
    kid: str


@dataclass(frozen=True)
class IssuerKey:
    key_path: Path
    private_key: Ed25519PrivateKey
    public_raw: bytes
    kid: str
    x: str
    jwks: dict
    jwks_bytes: bytes


def b64url_no_pad(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def kid_for(public_raw: bytes) -> str:
    return hashlib.sha256(public_raw).hexdigest()[:16]


def build_jwks(public_raw: bytes) -> dict:
    return {
        "keys": [
            {
                "kty": "OKP",
                "crv": "Ed25519",
                "x": b64url_no_pad(public_raw),
                "kid": kid_for(public_raw),
                "use": "sig",
                "alg": "EdDSA",
            }
        ]
    }


def _write_new_file(path: Path, data: bytes, mode: int) -> None:
    """Atomically create path with exact mode, refusing to replace an existing file."""
    fd, temp_name = tempfile.mkstemp(prefix=f".{path.name}.", dir=path.parent)
    temp_path = Path(temp_name)
    try:
        with os.fdopen(fd, "wb") as handle:
            os.fchmod(handle.fileno(), mode)
            handle.write(data)
            handle.flush()
            os.fsync(handle.fileno())
        os.chmod(temp_path, mode)
        try:
            os.link(temp_path, path)
        except FileExistsError as exc:
            raise FileExistsError(f"refusing to overwrite existing issuer file: {path}") from exc
    finally:
        temp_path.unlink(missing_ok=True)

    final_mode = stat.S_IMODE(path.stat().st_mode)
    if final_mode != mode:
        path.unlink(missing_ok=True)
        raise OSError(f"unexpected permissions {final_mode:04o} on {path}; expected {mode:04o}")


def init_issuer_dir(directory: str | Path) -> InitResult:
    directory = Path(directory).expanduser()
    if directory.exists() and not directory.is_dir():
        raise NotADirectoryError(f"issuer path is not a directory: {directory}")
    missing: list[Path] = []
    cursor = directory
    while not cursor.exists():
        missing.append(cursor)
        parent = cursor.parent
        if parent == cursor:
            break
        cursor = parent
    if cursor.exists() and not cursor.is_dir():
        raise NotADirectoryError(f"issuer parent is not a directory: {cursor}")
    for path in reversed(missing):
        path.mkdir(mode=0o700)
        os.chmod(path, 0o700)

    key_path = directory / KEY_FILE_NAME
    jwks_path = directory / JWKS_FILE_NAME
    for path in (key_path, jwks_path):
        if os.path.lexists(path):
            raise FileExistsError(f"refusing to overwrite existing issuer file: {path}")

    private_key = Ed25519PrivateKey.generate()
    public_raw = private_key.public_key().public_bytes(
        serialization.Encoding.Raw, serialization.PublicFormat.Raw
    )
    key_pem = private_key.private_bytes(
        serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,
        serialization.NoEncryption(),
    )
    jwks = build_jwks(public_raw)
    jwks_bytes = (json.dumps(jwks, indent=2) + "\n").encode("utf-8")

    key_written = False
    try:
        _write_new_file(key_path, key_pem, 0o600)
        key_written = True
        _write_new_file(jwks_path, jwks_bytes, 0o644)
    except BaseException:
        if key_written:
            key_path.unlink(missing_ok=True)
        raise

    return InitResult(key_path=key_path, jwks_path=jwks_path, kid=kid_for(public_raw))


def load_issuer_key(directory: str | Path) -> IssuerKey:
    directory = Path(directory).expanduser()
    key_path = directory / KEY_FILE_NAME
    jwks_path = directory / JWKS_FILE_NAME

    try:
        metadata = key_path.lstat()
    except FileNotFoundError:
        raise FileNotFoundError(f"key file not found: {key_path}") from None
    if not stat.S_ISREG(metadata.st_mode):
        raise InsecureKeyPermissions(f"key file {key_path} must be a regular file")
    mode = stat.S_IMODE(metadata.st_mode)
    if mode & 0o077:
        raise InsecureKeyPermissions(
            f"key file {key_path} has insecure permissions {mode:04o}; expected 0600 or stricter"
        )

    key_bytes = key_path.read_bytes()
    try:
        private_key = serialization.load_pem_private_key(key_bytes, password=None)
    except Exception as exc:
        raise ValueError(f"could not load Ed25519 private key from {key_path}") from exc
    if not isinstance(private_key, Ed25519PrivateKey):
        raise ValueError(f"key file {key_path} is not an Ed25519 private key")

    public_raw = private_key.public_key().public_bytes(
        serialization.Encoding.Raw, serialization.PublicFormat.Raw
    )
    kid = kid_for(public_raw)
    x = b64url_no_pad(public_raw)

    jwks_bytes = jwks_path.read_bytes()
    try:
        jwks = json.loads(jwks_bytes)
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise ValueError(f"could not parse JWKS file {jwks_path}") from exc
    if not isinstance(jwks, dict) or not isinstance(jwks.get("keys"), list):
        raise ValueError(f"JWKS file {jwks_path} must contain a keys list")

    matches = any(
        isinstance(item, dict)
        and item.get("kty") == "OKP"
        and item.get("crv") == "Ed25519"
        and item.get("x") == x
        and item.get("kid") == kid
        and item.get("use") == "sig"
        and item.get("alg") == "EdDSA"
        for item in jwks["keys"]
    )
    if not matches:
        raise ValueError(f"JWKS file {jwks_path} does not match the public key in {key_path}")

    return IssuerKey(
        key_path=key_path,
        private_key=private_key,
        public_raw=public_raw,
        kid=kid,
        x=x,
        jwks=jwks,
        jwks_bytes=jwks_bytes,
    )
