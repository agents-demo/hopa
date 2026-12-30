"""Mint compact EdDSA JWT assertions for the local dev issuer."""

from __future__ import annotations

import json
import re
import secrets
import time

from .keys import IssuerKey, b64url_no_pad

ASSERTION_LIFETIME_SECONDS = 300
DEFAULT_AUDIENCE = "hopa"
_SUBJECT_PATTERN = re.compile(r"[A-Za-z0-9._:-]{1,128}")


def validate_subject(subject: str) -> None:
    if not isinstance(subject, str) or not _SUBJECT_PATTERN.fullmatch(subject):
        raise ValueError("subject must be 1-128 characters of [A-Za-z0-9._:-]")


def validate_issuer(issuer: str) -> None:
    if not isinstance(issuer, str) or not issuer.strip():
        raise ValueError("issuer must be a non-empty string")


def validate_audience(audience: str) -> None:
    if not isinstance(audience, str) or audience != DEFAULT_AUDIENCE:
        raise ValueError(f"audience must be {DEFAULT_AUDIENCE!r}")


def issue_assertion(
    key: IssuerKey,
    *,
    subject: str,
    issuer: str,
    audience: str = DEFAULT_AUDIENCE,
) -> str:
    validate_subject(subject)
    validate_issuer(issuer)
    validate_audience(audience)

    now = int(time.time())
    header = {"alg": "EdDSA", "typ": "JWT", "kid": key.kid}
    claims = {
        "iss": issuer,
        "aud": audience,
        "sub": subject,
        "iat": now,
        "exp": now + ASSERTION_LIFETIME_SECONDS,
        "jti": secrets.token_urlsafe(18),
    }
    header_part = b64url_no_pad(
        json.dumps(header, separators=(",", ":"), ensure_ascii=True).encode("utf-8")
    )
    claims_part = b64url_no_pad(
        json.dumps(claims, separators=(",", ":"), ensure_ascii=True).encode("utf-8")
    )
    signing_input = f"{header_part}.{claims_part}".encode("ascii")
    signature = key.private_key.sign(signing_input)
    return f"{header_part}.{claims_part}.{b64url_no_pad(signature)}"
