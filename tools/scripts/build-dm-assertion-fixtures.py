#!/usr/bin/env python3
"""Generate the DigitalMate identity-assertion fixtures (T202).

Writes ``spec/fixtures/dm-assertion.json``: one case per rule in
``contracts/dm-identity-assertion.md``, signed with a committed **test-only**
Ed25519 key that is clearly marked test-only and must never be used in any
deployment.

The assertions are JWS in compact serialization (JWTs), signed with the
``cryptography`` package independently of the Kotlin verifier they will test.
Every accept case carries a distinct ``jti`` (only the replay case reuses the
``valid`` case's), so a test may replay all cases against one ``assertion_uses``
table without a false replay. The per-case ``reason`` field uses the contract's
verifier log-reason vocabulary (see ``reasonConvention`` in the document).
``--check`` fails when the committed file is stale, and verifies every case's
signature and claim rules against the contract before writing anything, so the
fixture is self-proving.
"""

from __future__ import annotations

import base64
import hashlib
import json
import re
import sys
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "spec" / "fixtures" / "dm-assertion.json"

# --- Deterministic, test-only key material (never a real issuer key) ---
SEED = bytes(range(64, 96))  # a fixed, public, test-only seed; distinct from other fixtures, never deploy
ISSUER = "http://127.0.0.1:18094"  # the dev issuer's loopback origin (contract example)
AUDIENCE = "hopa"
NOW = 1795000000  # fixed verification clock, epoch seconds

PRIVATE_KEY = Ed25519PrivateKey.from_private_bytes(SEED)
PUBLIC_KEY = PRIVATE_KEY.public_key()
PUBLIC_BYTES = PUBLIC_KEY.public_bytes(Encoding.Raw, PublicFormat.Raw)
KID = hashlib.sha256(PUBLIC_BYTES).hexdigest()[:16]

WARNING = (
    "TEST-ONLY. This key and these assertions exist only to exercise the "
    "DigitalMate identity assertion verifier. The key is public and must never "
    "be used to sign for, or validate against, any production or local dev "
    "issuer, and never in any deployment."
)

DEFAULT_HEADER = {"alg": "EdDSA", "typ": "JWT", "kid": KID}
DEFAULT_CLAIMS = {
    "iss": ISSUER,
    "aud": AUDIENCE,
    "sub": "local-principal",
    "iat": NOW,
    "exp": NOW + 120,
    "jti": "a1b2c3d4e5f60718293a4b5c",
    "name": "Pixel 8",
}


def b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def b64url_json(obj) -> str:
    return b64url(json.dumps(obj, separators=(",", ":"), ensure_ascii=False).encode("utf-8"))


def sign(header: dict, claims: dict) -> str:
    signing_input = f"{b64url_json(header)}.{b64url_json(claims)}".encode("ascii")
    return f"{b64url_json(header)}.{b64url_json(claims)}.{b64url(PRIVATE_KEY.sign(signing_input))}"


def make(claims=None, header=None) -> str:
    h = dict(DEFAULT_HEADER)
    if header:
        h.update(header)
    c = dict(DEFAULT_CLAIMS)
    if claims:
        c.update(claims)
    return sign(h, c)


# --- Cases: one per rule in contracts/dm-identity-assertion.md ---

CASES = []


def case(name, rule, assertion, expect, reason=None, header=None, claims=None, replay_of=None):
    entry = {"name": name, "rule": rule, "assertion": assertion, "expect": expect}
    if reason is not None:
        entry["reason"] = reason
    if replay_of is not None:
        entry["replayOf"] = replay_of
    if header is not None:
        entry["header"] = header
    if claims is not None:
        entry["claims"] = claims
    CASES.append(entry)


VALID = make()
case(
    "valid",
    "a correctly formed assertion signed by the known key",
    VALID,
    "accept",
    header=DEFAULT_HEADER,
    claims=DEFAULT_CLAIMS,
)

case(
    "missing-kid",
    "the header has no `kid`",
    sign({"alg": "EdDSA", "typ": "JWT"}, DEFAULT_CLAIMS),
    "reject",
    reason="kid",
    header={"alg": "EdDSA", "typ": "JWT"},
    claims=DEFAULT_CLAIMS,
)

case(
    "unknown-kid",
    "the `kid` is not in the key set",
    make(header={"kid": "ffffffffffffffff"}),
    "reject",
    reason="kid",
    header={"alg": "EdDSA", "typ": "JWT", "kid": "ffffffffffffffff"},
    claims=DEFAULT_CLAIMS,
)

case(
    "alg-not-eddsa",
    "`alg` other than EdDSA is refused",
    make(header={"alg": "ES256"}),
    "reject",
    reason="malformed",
    header={"alg": "ES256", "typ": "JWT", "kid": KID},
    claims=DEFAULT_CLAIMS,
)

case(
    "alg-none",
    "the unsigned `none` algorithm is refused",
    f"{b64url_json({'alg': 'none', 'typ': 'JWT', 'kid': KID})}.{b64url_json(DEFAULT_CLAIMS)}.",
    "reject",
    reason="malformed",
    header={"alg": "none", "typ": "JWT", "kid": KID},
    claims=DEFAULT_CLAIMS,
)

case(
    "malformed-jws",
    "a string that is not a compact JWS",
    "not-a-valid-jws",
    "reject",
    reason="malformed",
)

# A token whose payload was altered after signing: signature no longer matches.
good_header_b64, good_claims_b64, good_sig_b64 = VALID.split(".")
tampered_claims = dict(DEFAULT_CLAIMS, sub="attacker-sub")
case(
    "bad-signature",
    "the payload was tampered after signing, so the signature fails",
    f"{good_header_b64}.{b64url_json(tampered_claims)}.{good_sig_b64}",
    "reject",
    reason="signature",
    header=DEFAULT_HEADER,
    claims=tampered_claims,
)

case(
    "wrong-issuer",
    "`iss` does not equal the configured issuer",
    make(claims={"iss": "http://evil.example"}),
    "reject",
    reason="issuer",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, iss="http://evil.example"),
)

case(
    "wrong-audience",
    "`aud` is not `hopa`",
    make(claims={"aud": "other"}),
    "reject",
    reason="audience",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, aud="other"),
)

case(
    "audience-array",
    "`aud` as an array is refused",
    make(claims={"aud": [AUDIENCE]}),
    "reject",
    reason="audience",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, aud=[AUDIENCE]),
)

case(
    "iat-too-future",
    "`iat` is more than 60 s in the future (verifier reason `expired`)",
    make(claims={"iat": NOW + 61, "exp": NOW + 181}),
    "reject",
    reason="expired",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, iat=NOW + 61, exp=NOW + 181),
)

case(
    "iat-within-leeway",
    "`iat` exactly 60 s in the future is accepted (leeway edge)",
    make(claims={"iat": NOW + 60, "exp": NOW + 180, "jti": "iat-leeway-0000000001"}),
    "accept",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, iat=NOW + 60, exp=NOW + 180, jti="iat-leeway-0000000001"),
)

case(
    "expired-beyond-leeway",
    "`exp` is more than 60 s in the past",
    make(claims={"iat": NOW - 300, "exp": NOW - 61}),
    "reject",
    reason="expired",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, iat=NOW - 300, exp=NOW - 61),
)

case(
    "expired-within-leeway",
    "`exp` exactly 60 s in the past is accepted (leeway edge)",
    make(claims={"iat": NOW - 300, "exp": NOW - 60, "jti": "exp-leeway-0000000001"}),
    "accept",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, iat=NOW - 300, exp=NOW - 60, jti="exp-leeway-0000000001"),
)

case(
    "lifetime-too-long",
    "`exp - iat` is greater than 300 (verifier reason `expired`)",
    make(claims={"iat": NOW, "exp": NOW + 301}),
    "reject",
    reason="expired",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, iat=NOW, exp=NOW + 301),
)

case(
    "lifetime-at-300",
    "`exp - iat` exactly 300 is accepted",
    make(claims={"iat": NOW, "exp": NOW + 300, "jti": "lifetime-300-0000000001"}),
    "accept",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, iat=NOW, exp=NOW + 300, jti="lifetime-300-0000000001"),
)

case(
    "sub-empty",
    "`sub` is empty",
    make(claims={"sub": ""}),
    "reject",
    reason="malformed",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, sub=""),
)

case(
    "sub-too-long",
    "`sub` is longer than 128 bytes",
    make(claims={"sub": "a" * 129}),
    "reject",
    reason="malformed",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, sub="a" * 129),
)

case(
    "sub-invalid-char",
    "`sub` has a character outside `[A-Za-z0-9._:-]`",
    make(claims={"sub": "bad sub!"}),
    "reject",
    reason="malformed",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, sub="bad sub!"),
)

case(
    "sub-128",
    "`sub` exactly 128 bytes is accepted (upper bound)",
    make(claims={"sub": "a" * 128, "jti": "sub-128-00000000000001"}),
    "accept",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, sub="a" * 128, jti="sub-128-00000000000001"),
)

case(
    "jti-too-short",
    "`jti` is shorter than 16 bytes",
    make(claims={"jti": "a" * 15}),
    "reject",
    reason="malformed",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, jti="a" * 15),
)

case(
    "jti-too-long",
    "`jti` is longer than 64 bytes",
    make(claims={"jti": "a" * 65}),
    "reject",
    reason="malformed",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, jti="a" * 65),
)

case(
    "jti-invalid-char",
    "`jti` has a character outside `[A-Za-z0-9_-]`",
    make(claims={"jti": "a1b2c3d4e5f60718293a4b5c!"}),
    "reject",
    reason="malformed",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, jti="a1b2c3d4e5f60718293a4b5c!"),
)

case(
    "jti-16",
    "`jti` exactly 16 bytes is accepted (lower bound)",
    make(claims={"jti": "c" * 16}),
    "accept",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, jti="c" * 16),
)

case(
    "jti-64",
    "`jti` exactly 64 bytes is accepted (upper bound)",
    make(claims={"jti": "d" * 64}),
    "accept",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, jti="d" * 64),
)

case(
    "name-over-100",
    "`name` is longer than 100 characters",
    make(claims={"name": "a" * 101}),
    "reject",
    reason="malformed",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, name="a" * 101),
)

_name_absent_claims = {k: v for k, v in DEFAULT_CLAIMS.items() if k != "name"}
_name_absent_claims["jti"] = "name-absent-0000000001"
case(
    "name-absent",
    "`name` is optional; an assertion without it is accepted",
    sign(DEFAULT_HEADER, _name_absent_claims),
    "accept",
    header=DEFAULT_HEADER,
    claims=_name_absent_claims,
)

case(
    "name-100",
    "`name` exactly 100 characters is accepted (upper bound)",
    make(claims={"name": "e" * 100, "jti": "name-100-000000000001"}),
    "accept",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, name="e" * 100, jti="name-100-000000000001"),
)

case(
    "unknown-claim-ignored",
    "an unknown extra claim is ignored",
    make(claims={"extra": {"foo": "bar"}, "jti": "extra-claim-0000000001"}),
    "accept",
    header=DEFAULT_HEADER,
    claims=dict(DEFAULT_CLAIMS, extra={"foo": "bar"}, jti="extra-claim-0000000001"),
)

case(
    "missing-exp",
    "`exp` is absent",
    sign(DEFAULT_HEADER, {k: v for k, v in DEFAULT_CLAIMS.items() if k != "exp"}),
    "reject",
    reason="malformed",
    header=DEFAULT_HEADER,
    claims={k: v for k, v in DEFAULT_CLAIMS.items() if k != "exp"},
)

case(
    "missing-iat",
    "`iat` is absent",
    sign(DEFAULT_HEADER, {k: v for k, v in DEFAULT_CLAIMS.items() if k != "iat"}),
    "reject",
    reason="malformed",
    header=DEFAULT_HEADER,
    claims={k: v for k, v in DEFAULT_CLAIMS.items() if k != "iat"},
)

# Replay: the same assertion as the accepted `valid` case, presented again.
case(
    "replay-valid",
    "the valid assertion presented a second time (reused `jti`) is refused",
    VALID,
    "reject",
    reason="replay",
    replay_of="valid",
    header=DEFAULT_HEADER,
    claims=DEFAULT_CLAIMS,
)


def jwks() -> dict:
    return {
        "keys": [
            {
                "kty": "OKP",
                "crv": "Ed25519",
                "x": b64url(PUBLIC_BYTES),
                "kid": KID,
                "use": "sig",
                "alg": "EdDSA",
            }
        ]
    }


def document() -> dict:
    return {
        "version": 1,
        "testOnly": True,
        "warning": WARNING,
        "now": NOW,
        "issuer": ISSUER,
        "audience": AUDIENCE,
        "testKey": {
            "testOnly": True,
            "warning": WARNING,
            "seed": b64url(SEED),
            "publicKey": b64url(PUBLIC_BYTES),
            "kid": KID,
        },
        "jwks": jwks(),
        "reasonConvention": (
            "`reason` uses the verifier log-reason vocabulary from "
            "contracts/dm-identity-assertion.md (signature, expired, audience, "
            "issuer, kid, replay, malformed). Time-based rejections (iat more "
            "than 60 s future, exp beyond the 60 s leeway, exp - iat over 300) "
            "map to `expired`; a missing or unknown `kid` maps to `kid`; a "
            "non-EdDSA `alg`, a non-compact JWS, or a claim-shape failure "
            "(sub/jti/name or a missing iat/exp) maps to `malformed`."
        ),
        "cases": CASES,
    }


# --- Independent verification (replicates the contract rules) ---

SUB_RE = re.compile(r"^[A-Za-z0-9._:-]+$")
JTI_RE = re.compile(r"^[A-Za-z0-9_-]+$")


def b64url_decode(s: str) -> bytes:
    return base64.urlsafe_b64decode(s + "=" * (-len(s) % 4))


def verify_standalone(assertion: str, now: int = NOW) -> str:
    """Return the contract verdict for one assertion ('' means accepted)."""
    parts = assertion.split(".")
    if len(parts) != 3:
        return "malformed"
    try:
        header = json.loads(b64url_decode(parts[0]))
        claims = json.loads(b64url_decode(parts[1]))
        sig = b64url_decode(parts[2])
    except Exception:
        return "malformed"

    if header.get("alg") != "EdDSA":
        return "malformed"
    kid = header.get("kid")
    if kid != KID:
        return "kid"

    signing_input = f"{parts[0]}.{parts[1]}".encode("ascii")
    try:
        PUBLIC_KEY.verify(sig, signing_input)
    except InvalidSignature:
        return "signature"

    if claims.get("iss") != ISSUER:
        return "issuer"
    if claims.get("aud") != AUDIENCE:
        return "audience"

    sub = claims.get("sub")
    if not isinstance(sub, str) or not (1 <= len(sub.encode("utf-8")) <= 128) or not SUB_RE.fullmatch(sub):
        return "malformed"

    iat = claims.get("iat")
    exp = claims.get("exp")
    if not isinstance(iat, int) or not isinstance(exp, int):
        return "malformed"
    if iat > now + 60:
        return "expired"
    if exp < now - 60:
        return "expired"
    if exp - iat > 300:
        return "expired"

    jti = claims.get("jti")
    if not isinstance(jti, str) or not (16 <= len(jti.encode("utf-8")) <= 64) or not JTI_RE.fullmatch(jti):
        return "malformed"

    name = claims.get("name")
    if name is not None and (not isinstance(name, str) or len(name) > 100):
        return "malformed"

    return ""


def check() -> int:
    text = json.dumps(document(), indent=2, ensure_ascii=False) + "\n"

    # Verify every case against the contract before trusting the file.
    seen: set[str] = set()
    failures = 0
    accepted = 0
    rejected = 0
    for entry in CASES:
        verdict = verify_standalone(entry["assertion"])
        jti = (entry.get("claims") or {}).get("jti")
        if entry.get("replayOf"):
            # The token is individually valid; replay is a cross-call state.
            if verdict == "" and jti in seen:
                verdict = "replay"
        expect = entry["expect"]
        if expect == "accept":
            if verdict == "":
                accepted += 1
                if jti:
                    if jti in seen:
                        failures += 1
                        print(f"FAIL  {entry['name']}: duplicate jti across accept cases ({jti})", file=sys.stderr)
                    seen.add(jti)
            else:
                failures += 1
                print(f"FAIL  {entry['name']}: expected accept, got {verdict or 'accept'}", file=sys.stderr)
        else:
            want = entry.get("reason", "")
            if verdict == want:
                rejected += 1
            else:
                failures += 1
                print(
                    f"FAIL  {entry['name']}: expected {want or 'reject'}, got {verdict or 'accept'}",
                    file=sys.stderr,
                )

    print(
        f"dm assertion fixtures: {len(CASES)} cases, {accepted} accept, "
        f"{rejected} reject, kid={KID}"
    )

    if "--check" in sys.argv:
        if OUT.exists() and OUT.read_text(encoding="utf-8") == text and failures == 0:
            return 0
        if not OUT.exists():
            print(f"{OUT.relative_to(ROOT)} is missing; run tools/scripts/build-dm-assertion-fixtures.py", file=sys.stderr)
        elif OUT.read_text(encoding="utf-8") != text:
            print(f"{OUT.relative_to(ROOT)} is stale; run tools/scripts/build-dm-assertion-fixtures.py", file=sys.stderr)
        return 1

    if failures:
        return 1
    OUT.write_text(text, encoding="utf-8", newline="\n")
    print(f"wrote {OUT.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(check())
