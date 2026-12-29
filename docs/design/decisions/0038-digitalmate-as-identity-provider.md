# ADR-0038 — DigitalMate as identity provider

- Status: proposed
- Date: 2026-12-29
- Owners: Amir
- Relates to: ADR-0016 (each client owns its loop), ADR-0022 (backend language
  and shape), ADR-0026 (household content key), ADR-0032 (signed approval
  answers), ADR-0034 (groups and personal space)

## Context

The HOPA backend today owns sign-up and sign-in: `POST /v1/accounts` and
`POST /v1/session` with a phone and password, plus OTP routes. The DigitalMate
architecture assigns authentication to DigitalMate: the HOPA backend stays a
separate Kotlin service (ADR-0022), but when integrated behind DigitalMate, its
own login flow is replaced by DigitalMate's sign-in.

Three things connect HOPA to DigitalMate without moving the backend into the TRC
server:

1. **DigitalMate signs users in.** The HOPA backend gains a DigitalMate mode
   that accepts a short-lived identity assertion signed by DigitalMate and
   exchanges it for HOPA's usual tokens, switching its own register and login off.
2. **The phone is the user's HOPA key root.** The DigitalMate Android app signs in
   to HOPA with DigitalMate, becomes the first HOPA device, holds the content
   key, and runs tasks sent to it through the embedded engine.
3. **DigitalMate's agents reach the phone through a plugin.** A DigitalMate
   plugin, `dm-hopa`, loaded by TRC's existing plugin system with no change to
   `server/`, supervises a small HOPA **link host**. The link host signs in as a
   further device; the phone allows it and wraps the key to it.

This is feature 003 of the handover package
(`dm-handover/specs/003-hopa-backend-link/`: `spec.md`, `plan.md`, `research.md`,
`data-model.md`, `quickstart.md`, `tasks.md`, `contracts/`), designed and
revalidated against HOPA `4dae4df` and TRC `d1c75e01b` (research R9/R10).
Nothing of 003 is built yet.

## Decision

**The HOPA backend gains a DigitalMate mode that accepts signed identity
assertions instead of its own login, exchanges them for HOPA's usual tokens, and
keeps the standalone mode as the default.**

### 1. The identity assertion

A compact JWS (JWT) signed with Ed25519, header
`{"alg":"EdDSA","typ":"JWT","kid":...}`.

- Verified against keys from `HOPA_DM_JWKS_FILE` (reloaded when the file
  changes) or `HOPA_DM_JWKS_URL` (cached 10 minutes; `https://` only, or
  `http://` on loopback); exactly one of file or URL.
- `iss` equals `HOPA_DM_ISSUER` exactly; `aud` is exactly `"hopa"`; `sub` is the
  DigitalMate account id (1-128 bytes of `[A-Za-z0-9._:-]`), the `account_id`
  the client's `session.open` returns (D8).
- 60 s leeway on `iat` and `exp`; `exp - iat` ≤ 300 s; `jti` (16-64 bytes of
  `[A-Za-z0-9_-]`) is recorded in `assertion_uses` until `exp` for replay
  protection.
- Any other claim is ignored. A wrong `alg`, a missing or unknown `kid`, a bad
  signature, a reused `jti`, a wrong audience or issuer, or an expired token
  answers 401 `E_AUTH` with no detail in the body; the reason (`signature`,
  `expired`, `audience`, `issuer`, `kid`, `replay`, `malformed`) goes to the
  backend log with the hashed `sub` only.

### 2. The exchange

`POST /v1/session/exchange`, available only in DigitalMate mode, in one database
transaction:

- verify the assertion and record its `jti`; look up `account_identities` by
  `(issuer, sub)`.
- **No account yet:** the request must carry a `selfWrappedKey` and a platform
  of `android`; this provisions the account (no phone, no password), its
  personal group, the owner member and the device, stores the self-wrap, and
  writes the `account_identities` row — the same rows `AccountService.signUp`
  writes. Otherwise 409 `E_FIRST_DEVICE`, nothing written: the first device must
  be a phone that creates the key.
- **Account exists:** `selfWrappedKey` must be absent (400 `E_SCHEMA` otherwise);
  the device is issued with `AccountService.issueSignedInDevice` and no wrap. A
  deleted account is refused with `E_AUTH`, never resurrected.
- Issue access (15 min) and refresh (30 days) tokens as today (ADR-0022). The
  response adds `provisioned` and `keyState` (`held` | `waiting`).

Mode switch (`HOPA_AUTH_MODE` = `standalone` default | `digitalmate`): in
DigitalMate mode the HOPA routes `POST /v1/accounts`, `POST /v1/session`,
`POST /v1/session/otp` and `POST /v1/session/otp/verify` answer 404
`E_AUTH_MODE`; in standalone mode the exchange answers `E_AUTH_MODE`. Refresh,
devices, key wraps, gateway, board and groups work as today; `/v1/pair/*` stays
on (D4).

Schema `V13__digitalmate_identity.sql` adds
`account_identities(account_id, issuer, subject, created_at)` with a unique
`(issuer, subject)`, makes `accounts.phone` and `password_hash` nullable for
accounts that have an identity (a trigger keeps them required otherwise), adds
`assertion_uses(jti, expires_at)` for replay protection, and widens the
`platform` check of `devices` and `pending_pairings` to
`('android', 'windows', 'digitalmate-server')`.

### 3. The phone as key root

The personal content key is created on the phone, never on the server or the
link host.

- On the first exchange the phone generates the content key and sends the
  self-wrap in the exchange request (`selfWrappedKey`); the backend stores it in
  the same transaction, as sign-up does today. The phone keeps the key in
  Keystore.
- The link host signs in with platform `digitalmate-server` and never sends a
  `selfWrappedKey`. It polls `GET /v1/personal-key-wraps` until the phone stores
  a wrap, then unwraps and keeps the key.
- The phone tracks which devices it has wrapped the key to in a local record
  (D6), and lets the user Allow or Deny each waiting device. `POST
  /v1/personal-key-wraps` is used only on Allow, to wrap for another device (an
  upsert); Deny revokes the device.

### 4. The plugin and the link host

An external DigitalMate plugin `dm-hopa`, loaded through the
`digitalmate.plugins` entry point with no TRC `server/` change, supervises a
small HOPA link host built on `core/backend`. Approvals stay split: DigitalMate
approves the hand-off to `hopa_send_task`; HOPA approves the action on the
phone; neither answers for the other. Everything runs on loopback for the local
bring-up. There is no auth on the TRC bring-up; keep everything on loopback and
stopped when idle.

### Decisions D1-D9

D4-D9 are **decided by the owner (2026-12-27)**. D1-D3 are **spec
recommendations, adopted by this ADR when accepted** (D1 is a deferral: the
production issuer is a separate TRC contract change, planned later).

| # | Decision | Status |
|---|---|---|
| D1 | Who issues assertions in production | Spec recommendation; TRC's account owners (cloud gateway), with Ed25519 keys published as a JWKS; a separate TRC contract change, planned later |
| D2 | Signing algorithm | Spec recommendation; EdDSA (Ed25519); ES256 only if a library on either side lacks EdDSA |
| D3 | Where the plugin lives | Spec recommendation; HOPA `services/dm-plugin` now; TRC `plugins/hopa/` when stable, through TRC design review |
| D4 | HOPA QR pairing in DigitalMate mode | Decided by the owner (2026-12-27); keep it on for the Windows PC until the PC signs in with DigitalMate too; a QR-paired PC without a wrap appears in the phone's Allow/Deny list like the server |
| D5 | DigitalMate's approval for the HOPA tools | Decided by the owner (2026-12-27); `hopa_send_task` always asks, with the plugin's own card (device and goal, through `approval_request`); `hopa_devices` and `hopa_task_status` are in the ceiling's `allow` and run without a card |
| D6 | How the phone knows a device waits for its key | Decided by the owner (2026-12-27); the phone tracks it locally (FR-012); no `keyHeld` field in `GET /v1/devices` |
| D7 | Users of the plugin in v1 | Decided by the owner (2026-12-27); one configured principal; per-user links through `run_owner` later |
| D8 | The assertion's `sub` | Decided by the owner (2026-12-27); the `account_id` that the client's `session.open` returns, locally and in production (D1) |
| D9 | Where the phone's remote-task code lives | Decided by the owner (2026-12-27); inside `:embed`, sharing its internal `RunGate` |

## Consequences

- **Good.** DigitalMate owns identity and HOPA keeps its content-blindness: the
  phone is the key root, and the backend sees ciphertext only. Standalone mode
  is untouched, so the existing behaviour and tests are unchanged. No TRC
  `server/` change is needed.
- **Cost.** A new exchange route, a mode switch, the V13 migration, and two new
  `core/backend` clients (exchange and key wraps). A new link host (JVM) is new
  code, and its protocol, task store and reconciliation are new. The phone must
  have signed in before the link host can join (`E_FIRST_DEVICE`).
- **Key loss.** The phone is the key root; losing every device loses HOPA
  content by design. The app must say so at sign-in, and recovery needs an
  explicit reset the owner must design (out of scope).
- **Dev issuer leakage.** The dev issuer is loopback-only and refuses other
  binds, and release builds never use it (FR-008/FR-009).
- **Two approval systems.** DigitalMate approves the hand-off and HOPA approves
  the action; neither may answer for the other.

## Alternatives considered

- **Move the HOPA backend into the TRC server** (rewrite it in Python).
  Rejected: it keeps HOPA a separate, tested Kotlin service (ADR-0022, research
  R1).
- **Log in to HOPA with a phone and password.** Rejected: it contradicts the
  decision that DigitalMate owns the login.
- **Let the link host create the key.** Rejected: the key would start on a
  server, breaking content-blindness; the phone is the key root.
- **Add `keyHeld` to `GET /v1/devices`** so the phone can detect waiting
  devices. Rejected for v1 (D6): the phone tracks wrapped devices locally; no
  backend change.
- **Use the MCP bridge or a server token** for the plugin to call the HOPA API.
  Rejected: static credentials, and the backend cannot read content; a device
  with keys is needed (research R2).
- **Put the remote-task code in a new module instead of `:embed`.** Rejected
  (D9): inside `:embed`, sharing its internal `RunGate`.
