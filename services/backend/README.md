# HOPA backend

The Kotlin/Ktor service that gives HOPA real users. It is the gateway and HTTP
API: a phone signs up with an E.164 number + password and becomes a group of
one, a Windows PC joins by a QR the phone scans and vouches for, the two devices
exchange end-to-end-encrypted tasks over a WebSocket gateway, and the team has a
server-rendered admin console that looks up groups and fires diagnostic
tasks.

## What it is

| Concern | What ships |
|---|---|
| Gateway | `wss://…/v1/gateway` — devices exchange `task.create`/`task.ack` frames with encrypted bodies |
| HTTP API | `/v1/*` — pairing, accounts, OTP, devices, admin session/lookup, traces (see `spec/openapi/backend.v1.yaml`) |
| Pairing / admission | phone sign-up, `POST /v1/pair/pending` + resolve-by-secret + vouch + claim, one-time QR |
| Accounts | `accounts` table (phone unique, argon2id), sign-up → group-of-one in one transaction, uniform `E_AUTH` |
| DigitalMate sign-in | `HOPA_AUTH_MODE=digitalmate`: `POST /v1/session/exchange` exchanges a DigitalMate Ed25519 assertion for HOPA tokens; phone/password and OTP login answer 404 `E_AUTH_MODE` ([ADR-0038](../../docs/design/decisions/0038-digitalmate-as-identity-provider.md), [DigitalMate sign-in mode](#digitalmate-sign-in-mode)) |
| Admin console | server-rendered pages under `/console` (sign-in, health, group & device lookup, diag sender), never conversation contents |
| Diag tasks | `diag.ping` / `diag.state` / `diag.reset` — the only plaintext bodies, admin-only, audit-logged |
| Family board | `board.op` / `board.op.ack` / `board.changed` on the gateway, `/v1/board/*` and `/v1/scope-keys/{scope}`: an encrypted op log per group with a `shared` and a `private` scope ([ADR-0033](../../docs/design/decisions/0033-family-board-encrypted-op-log.md), [how it is served](../../docs/design/architecture/family-board.md)) |
| Health | `GET /v1/health` → `{ok, version, db, queueDepth?}`; `GET /v1/version` → `{version, protocol}` |

## What it explicitly does not store

- **Content keys.** The server never sees the group content key. It stores
  only `personal_key_wraps` and `scope_key_wraps` rows — the key wrapped to
  each device's X25519 public key (X25519 ECDH → HKDF-SHA256 →
  AES-256-GCM). The server is content-blind by construction.
- **Family board content.** Board ops are stored as ciphertext only
  (`board_ops.body`), sealed on the devices with the group key or the
  private-scope key; that key is stored only as `scope_key_wraps` rows wrapped
  to each device of a `board.private` holder. The server sees the routing metadata (scope, seq, key
  epoch, author, time, size), never an op.
- **Plaintext task bodies.** Every task body is encrypted (`{"sealed": …}`).
  The only plaintext bodies are the three admin-authored `diag.*` envelopes,
  and those carry no user content.
- **Phone numbers on the wire or in tokens.** The E.164 phone is a login lookup
  only — never a key, never returned in a response, never written to a token or
  a log line (admin reads are logged as a hashed `admin.pii.read` event).

## Running locally

One command starts Docker Desktop, a Postgres container and the gateway, and
prints the console URL and admin credentials:

```powershell
.\tools\scripts\run-backend.ps1
```

Flags, the environment it sets, phone sign-in, QR pairing and the console are
documented in [`docs/guides/backend/setup.md`](../../docs/guides/backend/setup.md).

## Running tests

```powershell
# Whole backend suite (Docker Desktop must be running; Testcontainers)
apps\android\gradlew.bat -p services/backend :test --rerun-tasks
```

Gradle is always `apps\android\gradlew.bat`, run from the repository root.

## Migrations

Flyway migrations run at boot, before the listener opens: `Main` calls
`Database.migrate()` and only then starts Netty. A container that cannot migrate
fails the health check instead of serving half a schema.

| Migration | Adds |
|---|---|
| `V1__init.sql` | `households` (renamed to `groups` by `V12`), members, devices, pairing_sessions, refresh/access tokens, tasks, task_events, idempotency_keys, trace_spans; RLS `FORCE` on all tenant tables |
| `V2__accounts.sql` | accounts, household_key_wraps, admins, admin_sessions, pending_pairings; `members.account_id` |
| `V3__pending_wrap.sql` | `pending_pairings.wrapped_key` |
| `V4__voucher_key.sql` | `pending_pairings.voucher_device_id` |
| `V5__task_needs_approval.sql` | the `needs_approval` task state |
| `V6__family_board.sql` | board_heads, board_ops, board_cursors, scope_key_wraps (RLS `FORCE`); `members.family_role` (replaced in V7) |
| `V7__member_permissions.sql` | member_permissions (RLS `FORCE`): `board.private`, `group.manage`; backfills V6's role and the founders, drops `members.family_role` |
| `V8__board_scope_names.sql` | board scopes renamed `family` → `shared`, `parents` → `private` (rows and checks) |
| `V9__board_actor_permissions.sql` | `board_ops.actor_permissions`: the author's permissions when the op was appended (ADR-0033 Amendment 3) |
| `V12__groups_rename.sql` | `households` → `groups` (`kind`, `type`, `owner_account_id`), every tenant column → `group_id`, policies recreated for `hopa.group_id` |
| `V12_1__account_membership.sql` | the account membership policy and `(account_id, group_id)` live-member index |
| `V12_2__shared_scope.sql` | the group key under `scope_key_wraps` scope `shared` epoch 0; board lookup policies for members' devices |
| `V12_3__personal_spaces.sql` | one personal group per account, devices/tokens moved, `household_key_wraps` → `personal_key_wraps` (empty), personal-space guards |
| `V12_4__revoke_scope_wraps.sql` | revoke policies that delete a device's scope wraps in every group |
| `V12_5__permissions.sql` | the seven-permission catalogue, `approve.for` subject, surrogate key, same-group foreign keys, founder/parent backfill |
| `V12_6__invites_limits.sql` | `group_invites`, 50-member / 20-group / one-agent limits, last-manager guard |
| `V13__digitalmate_identity.sql` | `account_identities` (PK `(issuer, subject)`), `assertion_uses` (replay), nullable `accounts.phone`/`password_hash` guarded by a deferred trigger, `devices`/`pending_pairings` platform checks widened to include `digitalmate-server` |
| `V14__digitalmate_identity_followup.sql` | `hopa_app` delete grant on `account_identities`; `assertion_uses_expires_at_idx` and `account_identities_account_id_idx` |

The `hopa_admin`-owned `SECURITY DEFINER` lookup functions live in a separate
optional location. V5/V6 are the pre-V12 history; `db/admin/V7__admin_groups.sql`
recreates them against `groups`/`group_id`, `db/admin/V8__admin_group_list.sql`
adds the console's group list, `db/admin/V9__admin_phone_personal.sql` makes a
phone resolve to the account's personal space, and a fresh admin history
baselines at V6 so only V7–V9 run. They are applied only when
`HOPA_ADMIN_LOOKUPS=true` (see below).

### Admin lookups (optional)

Admin lookups read tenant rows through six `SECURITY DEFINER` functions owned by
`hopa_admin`, a non-login role with `BYPASSRLS`. `FORCE ROW LEVEL SECURITY` binds
the table owner too, so these functions cannot be owned by the normal runtime
role. They are applied only when `HOPA_ADMIN_LOOKUPS=true`, through
`applyAdminLookups()` and its own Flyway history — creating a `BYPASSRLS` role
needs a **superuser** (the Render database owner). On a managed Postgres without
a superuser, set `HOPA_ADMIN_LOOKUPS=false` and the admin routes answer 503
`E_UNSUPPORTED`. The exact SQL and the post-migration checks are in
[`services/docs/guides/backend-deploy.md`](../docs/guides/backend-deploy.md).

**Upgrade note.** Core V12 renames the tenant. An admin history stopped at V5
cannot take the V6 step afterwards, because V6 still reads the pre-V12 tenant.
Apply `db/admin` through V6 on the pre-V12 schema before core V12, or restore the
pre-V12 dump and rerun the upgrade. `applyAdminLookups()` refuses a V5-only
history at boot with that repair message rather than failing inside V6.

## Environment variables

| Variable | Default | Purpose |
|---|---|---|
| `PORT` | `8080` | HTTP listen port (Netty) |
| `HOPA_VERSION` | `0.1.0` | Version reported by `/v1/health` and `/v1/version` |
| `DATABASE_URL` | — | Postgres URL, `postgres://user:pass@host:port/db` (Render supplies it); absent → `db:"unconfigured"` |
| `JDBC_DATABASE_URL` | — | Escape hatch for an already-JDBC URL; takes precedence over `DATABASE_URL` and pairs with `DATABASE_USER`/`DATABASE_PASSWORD` |
| `DATABASE_USER` | *(empty)* | Username used with `JDBC_DATABASE_URL` |
| `DATABASE_PASSWORD` | *(empty)* | Password used with `JDBC_DATABASE_URL` |
| `HOPA_BOOTSTRAP_TOKEN` | — | Operator token for the week-1 pairing path (secret) |
| `HOPA_FCM_PROJECT` | — | Firebase project id; both it and `HOPA_FCM_CREDENTIALS` are required to enable FCM push |
| `HOPA_FCM_CREDENTIALS` | — | Firebase service-account JSON, one line (secret) |
| `HOPA_PUBLIC_HOST` | `hopa-backend.onrender.com` | Host rendered into pairing QR `u=` |
| `HOPA_ADMIN_EMAIL` | — | Bootstrap admin email; seeds `admins` at boot (no-op unless both it and the password are set) |
| `HOPA_ADMIN_PASSWORD` | — | Bootstrap admin password; seeds `admins` at boot (hashed, never logged) |
| `HOPA_SMS_ENABLED` | `false` | Enables the SMS OTP routes; when false they answer `E_UNSUPPORTED` |
| `HOPA_ADMIN_LOOKUPS` | `true` | Applies the optional `db/admin` lookup functions on boot; set `false` on a database that cannot create the `BYPASSRLS` owner (admin routes then answer `E_UNSUPPORTED`) |
| `HOPA_AUTH_MODE` | `standalone` | Auth mode: `standalone` or `digitalmate`; any other value fails startup; `standalone` never reads `HOPA_DM_*` (see [DigitalMate sign-in mode](#digitalmate-sign-in-mode)) |
| `HOPA_DM_ISSUER` | — | Exact expected assertion `iss` string, e.g. `http://127.0.0.1:18094`; required (non-blank, trimmed) in `digitalmate` mode |
| `HOPA_DM_JWKS_FILE` | — | Path to the issuer's JWKS JSON; reloaded when its mtime or size changes; exactly one of this or `HOPA_DM_JWKS_URL` is required in `digitalmate` mode |
| `HOPA_DM_JWKS_URL` | — | JWKS URL; cached 10 minutes; `https://` only, or `http://` on loopback; exactly one of this or `HOPA_DM_JWKS_FILE` is required in `digitalmate` mode |
| `HOPA_DM_PYTHON` | — | Test only: Python interpreter for `DmDevIssuerCrossLanguageTest` (also `DM_HOPA_PYTHON`); must import `cryptography` and `dm_hopa`; the test skips when no candidate works |

## DigitalMate sign-in mode

`HOPA_AUTH_MODE` selects who authenticates users. The default is HOPA's own
phone-and-password login; DigitalMate mode replaces it with signed identity
assertions exchanged for HOPA tokens
([ADR-0038](../../docs/design/decisions/0038-digitalmate-as-identity-provider.md)).

| `HOPA_AUTH_MODE` | HOPA login routes | `POST /v1/session/exchange` | Startup requirements |
|---|---|---|---|
| `standalone` (default; also when unset) | `POST /v1/accounts`, `POST /v1/session`, `POST /v1/session/otp`, `POST /v1/session/otp/verify` work as today | 404 `E_AUTH_MODE` | None; `HOPA_DM_*` is never read |
| `digitalmate` | those four routes answer 404 `E_AUTH_MODE` | available, below | a database and account storage; `HOPA_DM_ISSUER`; exactly one of `HOPA_DM_JWKS_FILE` or `HOPA_DM_JWKS_URL` |

An unknown `HOPA_AUTH_MODE` fails startup. In `digitalmate` mode a missing or
conflicting `HOPA_DM_*` setting also fails startup rather than serving a
half-configured exchange. All other routes (`POST /v1/token/refresh`, devices,
personal-key wraps, gateway, board, groups, `/v1/pair/*`) behave the same in
both modes; QR pairing stays on in DigitalMate mode (ADR-0038 D4).

### DigitalMate settings

| Variable | Required in `digitalmate` | Meaning |
|---|---|---|
| `HOPA_DM_ISSUER` | yes | Exact expected `iss` string, e.g. `http://127.0.0.1:18094`; trimmed; a different `iss` is rejected with 401 `E_AUTH`. |
| `HOPA_DM_JWKS_FILE` | one of file/URL | Path to the JWKS JSON; read at startup and reloaded when the file's mtime or size changes. |
| `HOPA_DM_JWKS_URL` | one of file/URL | JWKS URL; fetched lazily and cached for 10 minutes; `https://` only, or loopback `http://` (`localhost`, `::1`, `127.0.0.0/8`). |
| `HOPA_DM_PYTHON` | no (tests only) | Python interpreter for `DmDevIssuerCrossLanguageTest`, also read as `DM_HOPA_PYTHON`; must import `cryptography` and `dm_hopa`; the test skips when none works. |

Exactly one of `HOPA_DM_JWKS_FILE` and `HOPA_DM_JWKS_URL` must be non-blank; both
or neither fails startup. The JWKS must contain at least one `OKP`/`Ed25519`
key with `x` (base64url of the 32-byte public key), `use: "sig"`,
`alg: "EdDSA"`, and `kid` equal to the first 16 hex characters of SHA-256 over
the raw public key. A malformed JWKS file fails startup; a URL fetch or parse
failure makes the exchange reject the assertion as 401 `E_AUTH`.

The backend container is distroless and cannot reach the WSL loopback address of
the dev issuer. Mount the issuer's `jwks.json` read-only into the container and
point `HOPA_DM_JWKS_FILE` at it, for example (paths under `/home/amir` are
examples; substitute your own user directory):

```yaml
# docker-compose override (local, not committed)
services:
  backend:
    environment:
      HOPA_AUTH_MODE: digitalmate
      HOPA_DM_ISSUER: http://127.0.0.1:18094
      HOPA_DM_JWKS_FILE: /run/hopa/dm-jwks.json
    volumes:
      - /home/amir/dm-bringup/hopa-issuer/jwks.json:/run/hopa/dm-jwks.json:ro
```

### The exchange

`POST /v1/session/exchange` (in `spec/openapi/backend.v1.yaml`) accepts a
DigitalMate assertion and returns HOPA tokens. It is always registered; in
`standalone` mode it answers 404 `E_AUTH_MODE` without parsing the body.

```json
{
  "assertion": "<DigitalMate identity assertion>",
  "platform": "android | windows | digitalmate-server",
  "name": "Pixel 8",
  "publicKey": "<X25519 public key, 32 bytes>",
  "alg": "x25519",
  "selfWrappedKey": "<wrap of the new personal key to this device; first device only>",
  "pushToken": "<optional>"
}
```

Request rules: the body is capped at 64 KiB; `platform` is `android`, `windows`
or `digitalmate-server`; `name` is non-blank and at most 100 characters; `alg`
is `x25519`; `publicKey` decodes to 32 bytes; `selfWrappedKey`, when present, is
non-empty and at most 1024 bytes; `pushToken`, when present, is at most 4096
characters.

**Assertion checks.** The assertion is a compact JWS with three base64url parts.
The header must have `alg: EdDSA`; `typ`, when present, must be `JWT`; `kid` must
name an Ed25519 key in the JWKS and the signature must verify. Claims: `iss`
equals `HOPA_DM_ISSUER` exactly; `aud` is exactly `hopa`; `sub` is 1-128 UTF-8
bytes of `[A-Za-z0-9._:-]`; optional `name` is a string of at most 100
characters; `iat` and `exp` are integer seconds with 60 s leeway (`iat` may be
up to 60 s ahead, `exp` may be up to 60 s past), `exp > iat`, and `exp - iat` is
at most 300 s; `jti` is 16-64 bytes of `[A-Za-z0-9_-]`. The `jti` is recorded in
`assertion_uses` in the same transaction, with the row kept until `exp + 60 s`
(the leeway); reusing it is a replay. Any failure answers 401 `E_AUTH` with the
uniform body `authentication failed` and logs one `dm_assertion_rejected` event
with the reason (`signature`, `expired`, `audience`, `issuer`, `kid`, `replay`
or `malformed`) and only the SHA-256 hash of `sub`; the assertion itself is
never returned or logged.

**One transaction.** The exchange verifies the assertion and records its `jti`,
then looks up `account_identities` by `(issuer, sub)`:

- **No account yet:** the request must carry `selfWrappedKey` and
  `platform: android`; otherwise it answers 409 `E_FIRST_DEVICE` and writes
  nothing (no account, identity or `jti`). A valid first device creates the
  account with no phone and no password, its personal group, the owner member,
  the device, the self-wrap and the `account_identities` row. The account
  display name is the assertion's `name` when non-blank, otherwise the request's
  `name`.
- **Account exists:** `selfWrappedKey` must be absent (400 `E_SCHEMA` if
  present); the device is issued on the account's personal group with no wrap.
  A deleted account answers 401 `E_AUTH` and is never resurrected.
- Access and refresh tokens are issued as on the existing sign-in routes. Any
  refusal after verification rolls back the whole transaction, including the
  `jti` row.

A successful `200` response has the `AccountCreated` fields plus:

```json
{
  "accountId": "…",
  "deviceId": "…",
  "groupId": "…",
  "accessToken": "…",
  "refreshToken": "…",
  "expiresAt": "…",
  "provisioned": true,
  "keyState": "held | waiting"
}
```

`provisioned` is `true` for a new account and `false` for an existing one.
`keyState` is `held` when this device has a wrap (the first phone's self-wrap)
and `waiting` otherwise; a waiting device polls `GET /v1/personal-key-wraps`
until another device (the phone) stores its wrap.

| HTTP | `code` | When |
|---|---|---|
| 400 | `E_SCHEMA` | Malformed JSON/body or invalid field; `selfWrappedKey` on an existing account |
| 401 | `E_AUTH` | Assertion invalid, expired, replayed, wrong issuer/audience/kid/signature; account deleted |
| 404 | `E_AUTH_MODE` | The backend is in `standalone` mode |
| 409 | `E_FIRST_DEVICE` | New subject without `selfWrappedKey`, or from a platform other than `android` |
| 413 | `E_SCHEMA` | Request body larger than 64 KiB |
| 429 | `E_RATE` | Per-IP exchange rate limit (5 requests/minute); `retryable: true` |

Defensive paths: 400 `E_TENANT` if an existing account's personal-space rows are
corrupt, and 503 `E_UNSUPPORTED` if a `digitalmate`-mode config somehow has no
exchange service; normal startup prevents both.

## Module map

Package `com.hopa.backend`:

| Module | Owns |
|---|---|
| `accounts` | sign-up / sign-in, E.164 + argon2, the admin seed, `SmsPort` / `LogSmsPort`, OTP state machine and routes |
| `identity` | DigitalMate auth mode, assertion verifier, JWKS loading and `POST /v1/session/exchange` |
| `admin` | admin sessions, group lookup (definer-function reads + `admin.pii.read` access log), diag sender |
| `console` | server-rendered `/console` pages (kotlinx.html) |
| `pairing` | pending sessions, vouch, claim, token issuance and rotation, device list/revoke |
| `gateway` | the WebSocket gateway and the live `DeviceRegistry` |
| `tasks` | task store/router and the server-authored `diag.*` path |
| `board` | the family board: store, service (scope rule), gateway fan-out and wakes, `/v1/board/*` and scope-key routes, wrap rules |
| `members` | the group's members and permissions: `/v1/groups/{id}/members` routes, permission rules, founder grant |
| `push` | FCM sender and the guarded push port |
| `trace` | trace span store, recorder and query routes |
| `store` | the `Database` pool, Flyway, probes, device, task, board and member persistence |
| `http` | health/version routes, rate limiter, request bodies, error envelope |
| `protocol` | envelope types, validator and the gateway codec |

Two small support packages complete the picture: `auth` (token lookup and the
revoke invalidator) and `log` (the JSON event log that `admin.pii.read` writes
into).

## Runbook notes

- **Process-local state, one container.** Rate limits (per IP and per phone) and
  the OTP code map live in this process's memory. v0 runs a single container; a
  second container would not share these. OTP codes are single-use, 6 digits,
  5-minute TTL, 3 attempts per code, 3 codes per phone per hour.
- **`LogSmsPort` is dev-only.** It logs the OTP code at INFO — and only ever when
  `HOPA_SMS_ENABLED=true`. It must never back a real vendor; it exists so a local
  phone can finish the OTP loop without a carrier. It never logs the phone number.
- **Admin PII reads are logged, not the phone.** Every admin lookup that resolves
  a phone number writes one `admin.pii.read` event carrying `admin_id`,
  `query_kind` and a 16-hex `query_hash` — never the raw phone or uuid.
- **Phone numbers stay out of logs, tokens and the wire.** The E.164 number is a
  login lookup only and is never returned, never written to a token, and never
  logged.

- **Board smoke run.** `apps\android\gradlew.bat -p services/backend boardSmoke
  --args="--url https://<host> --token <device access token> --ops 100"` appends
  N random `shared` ops over the gateway, pulls them back and prints p50/p95. The
  ops stay in that group's board and no device can decrypt them: use a test
  group.
- **Board wakes are process-local too.** The coalescing window and the board
  wake budget live in `GuardedPush`; a restart forgets them, which at worst sends
  one extra wake.

## Deploy

The container builds on `services/backend/Dockerfile` (distroless Java 21,
`ENTRYPOINT com.hopa.backend.MainKt`) and migrates on boot. Deployment,
secret provisioning, the `hopa_admin` role setup and the free-tier notes live in
[`services/docs/guides/backend-deploy.md`](../docs/guides/backend-deploy.md);
`render.yaml` at the repository root is the Blueprint.
