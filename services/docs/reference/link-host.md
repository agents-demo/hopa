# HOPA link host (`services/link-host`)

The Kotlin/JVM process that gives a DigitalMate server a HOPA device identity.
It signs in to a HOPA backend as `platform: "digitalmate-server"` with a
DigitalMate identity assertion, waits for the phone to wrap the personal key to
it, keeps the gateway link open, and sends encrypted tasks for the `dm-hopa`
plugin. It never answers an approval, never acts on a device and never runs a
model.

It is built on `core/backend` (`ExchangeClient`, `KeyWrapClient`,
`BackendLink`, `DeviceListClient`). The decision record is
[ADR-0038](../../../docs/design/decisions/0038-digitalmate-as-identity-provider.md);
the wire contract is the feature 003 `link-host-protocol.md`, which lives in
the dm-handover spec package outside this repository.

## Build and run

```bash
apps/android/gradlew -p services/link-host installDist --no-daemon
# launcher:
services/link-host/build/install/hopa-link-host/bin/hopa-link-host
```

The build uses JDK 17 like the other JVM services. Run the link-host tests
(Testcontainers Postgres needs Docker):

```bash
apps/android/gradlew -p services/link-host :test --no-daemon
```

`services/dm-plugin` installs the launcher by its absolute path through
`DIGITALMATE_HOPA_LINK`; see [dm-plugin](dm-plugin.md).

## Command line

```text
hopa-link-host --data-dir <dir> --backend <url>
               (--assertion-file <path> | --issuer-url <url>)
               [--name "DigitalMate server"]
```

| Option | Required | Meaning |
|---|---|---|
| `--data-dir <dir>` | yes | Session, device key, personal key and task store; created on first run. |
| `--backend <url>` | yes | HOPA backend base URL; `https://`, or `http://` on loopback only. |
| `--assertion-file <path>` | one of the two | Read one assertion per sign-in from this file (re-read each time). |
| `--issuer-url <url>` | one of the two | Fetch an assertion with `POST <url>/assertion`; loopback only (the dev issuer). |
| `--name <name>` | no | Device name registered with the backend; 1-100 characters; default `DigitalMate server`. |

Options accept `--opt value` or `--opt=value`; unknown, duplicate or missing
options are rejected. Exit codes: `0` after `shutdown` or stdin EOF, `2` bad
arguments, `3` unusable data directory. Diagnostics go to stderr and never
include secrets.

## Data directory

The link host is the one writer of these files. Secret files are written through
a temp file and atomic rename with mode `0600`, and a wider mode is tightened
when the file is loaded.

| File | Content |
|---|---|
| `device.key` | X25519 private key, mode `0600`; created on first start. |
| `session.json` | Account id, group id, device id and rotating refresh token, mode `0600`. |
| `personal.key` | The unwrapped personal key, mode `0600`; absent until `key.ready`. |
| `tasks.json` | Task records `{operationId, taskId, toDeviceId, state, summary?, updatedAt}`, last 500. |

For local bring-up keep the directory outside git (for example
`~/dm-bringup/hopa-link`).

## Lifecycle

1. Load or create `device.key`, then load any session and personal key; print
   `hello` (`protocol: 1`, `signedIn`, `keyHeld`) before sign-in starts.
2. With no session, sign in with `POST /v1/session/exchange` using
   `platform: "digitalmate-server"`, `--name`, the device public key and no
   `selfWrappedKey`. On `E_FIRST_DEVICE` (no phone has signed in yet), a
   network error, `E_RATE` or a 5xx answer the host stays up with
   `signedIn: false` and retries every 30 s. On `E_AUTH`, any other refusal, or
   an unavailable assertion source (unreadable file, unreachable issuer) it
   stays up and retries after 60 s, fetching a fresh assertion for each attempt
   when it can; the reason goes to stderr. A stored session refreshes its token
   before expiry.
3. Without the personal key, poll `GET /v1/personal-key-wraps` every 5 s; on
   `200` unwrap the key with the device key, store `personal.key` and emit
   `key.ready`.
4. Keep the gateway WebSocket open, reconnecting with backoff, and report
   `link.state`. Emit `session` whenever `signedIn` or `keyHeld` changes and
   `task.updated` as tasks move.

## NDJSON protocol

One JSON object per line on stdin (requests) and stdout (responses and events);
stderr carries diagnostics only. Requests carry a client-chosen string `id`,
and the response echoes it.

| Request | Fields | Response |
|---|---|---|
| `status` | — | `{type:"status", id, signedIn, keyHeld, connected, deviceId?, accountHash?}` |
| `devices.list` | — | `{type:"devices", id, devices:[{deviceId, name, platform, reachable, hasKey}]}` |
| `task.send` | `operationId` (UUID), `toDeviceId`, `goal` (1..2000 chars) | `{type:"task.sent", id, taskId, replayed}` or `{type:"error", id, code}` |
| `task.get` | `taskId` or `operationId` | `{type:"task", id, task:{taskId, operationId, toDeviceId, state, summary?, updatedAt}}` or `E_NOT_FOUND` |
| `shutdown` | — | `{type:"bye", id}` then exit 0 |

Events have no `id`:

| Event | Fields |
|---|---|
| `hello` | `{type:"hello", protocol:1, signedIn, keyHeld}` |
| `session` | `{type:"session", signedIn, keyHeld}`, whenever either value changes |
| `key.ready` | `{type:"key.ready"}` |
| `task.updated` | `{type:"task.updated", task:{...}}` |
| `link.state` | `{type:"link.state", connected, reason?}` |

Task `state` is one of `sent`, `received`, `running`, `waiting_approval`,
`done`, `failed`, `denied`, `expired`.

Rules:

- `task.send` uses `operationId` as the gateway frame id (the idempotency key,
  24 h per group); a repeat within that window answers `replayed: true` with
  the original `taskId`.
- `task.send` before the key is held answers `E_KEY_WAITING`; with the gateway
  down it answers `E_LINK_DOWN`. In both cases nothing was sent.
- If the connection breaks after the frame was written, the answer is
  `E_UNKNOWN`; a later `task.get` by `operationId` settles it from the backend.
- Bodies are sealed with the personal key, so the backend sees ciphertext only.
  `summary` is the opened result text, truncated to 2000 characters.
- Error codes: `E_SCHEMA`, `E_KEY_WAITING`, `E_LINK_DOWN`, `E_UNKNOWN`,
  `E_NOT_FOUND`, `E_DEVICE` (unknown or revoked target), `E_AUTH` (sign-in
  refused; see stderr).
