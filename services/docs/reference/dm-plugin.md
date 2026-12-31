# `dm-hopa` DigitalMate plugin and dev issuer (`services/dm-plugin`)

The Python package `dm-hopa` (Python 3.12+) holds two things for feature 003:

- the `hopa` DigitalMate plugin, which offers three HOPA tools and one
  background that supervises the [link host](link-host.md);
- a local Ed25519 identity assertion **dev issuer** for bringing the backend up
  without a production DigitalMate issuer.

The plugin targets TRC's plugin system: it registers through the
`digitalmate.plugins` entry point and uses only TRC's public
`server.plugin_gateway` types. It depends on `cryptography>=41`; the `test` extra
adds `pytest>=8`. Keep keys and credentials out of git.

## Install

```bash
python -m pip install -e "services/dm-plugin[test]"
```

The tests import TRC's `server.plugin_gateway` and `server.agent_service` types
(including a private `server.entry` helper in the Home-listing test), so run them
in a Python environment where the TRC repository is importable:

```bash
cd services/dm-plugin && python -m pytest
```

## Entry point and contributor

```toml
[project.entry-points."digitalmate.plugins"]
hopa = "dm_hopa.plugin:contributor"
```

`contributor()` returns `Contributor(name="hopa", requires=empty,
optional=empty, provides=empty, environment={"DIGITALMATE_HOPA_LINK"},
build=build)`. `build()` validates the environment and settings and returns
three `ToolOffer`s plus one `BackgroundOffer(ref=BackgroundRef(name="hopa-link",
version="1"), lifecycle=LinkLifecycle(...))`. A missing or invalid setting
raises in `build`, so the plugin is `BUILD_FAILED` and the server starts
without it.

## Configuration

| Setting | Where | Meaning |
|---|---|---|
| `DIGITALMATE_HOPA_LINK` | environment | Required absolute path of the installed `hopa-link-host` launcher (for example `.../build/install/hopa-link-host/bin/hopa-link-host`). |
| `backend_url` | `[plugins.hopa]` | Required; HOPA backend base URL with an `http`/`https` scheme and a host (for example `http://127.0.0.1:8081`). |
| `data_dir` | `[plugins.hopa]` | Required; absolute path of the link host's data directory (for example `/home/<you>/dm-bringup/hopa-link`). |
| `issuer_url` | `[plugins.hopa]` | One of `issuer_url`/`assertion_file`: loopback dev issuer URL; the link host fetches assertions from `POST <url>/assertion`. |
| `assertion_file` | `[plugins.hopa]` | One of `issuer_url`/`assertion_file`: path to a file the link host re-reads for one assertion per sign-in. |
| `call_timeout_s` | `[plugins.hopa]` | Optional; positive finite seconds per tool call, default `20`. |

Exactly one of `issuer_url` and `assertion_file` must be set. `build` passes
these values as link-host arguments and spawns the launcher with a clean
environment containing only `PATH=/usr/local/bin:/usr/bin:/bin`; the server's
environment, including secrets and `DIGITALMATE_HOPA_LINK` itself, never reaches
the link-host child. There is no `JAVA_HOME`, so the installed Gradle launcher
must find `java` on that `PATH`.

Example `bringup.toml` entry (paths under `/home/amir` are examples; substitute
your own user directory):

```toml
[plugins.hopa]
backend_url = "http://127.0.0.1:8081"
data_dir = "/home/amir/dm-bringup/hopa-link"
issuer_url = "http://127.0.0.1:18094"
call_timeout_s = 20
```

Generate the bring-up with `run.py --prepare-only --plugin --tool
describe_capabilities=2 --tool hopa_devices=1 --tool hopa_send_task=1 --tool
hopa_task_status=1`, then edit the generated `bringup.toml`: append `"hopa"` to
`[deployment.plugin] enabled`, add `[plugins.hopa]` (above), and add
`hopa_devices` and `hopa_task_status` to the tool ceiling's `allow` list.
`hopa_send_task` stays unlisted so the ceiling asks before sending (ADR-0038
D5). Export `DIGITALMATE_HOPA_LINK` before starting the TRC server; recheck the
flags and table names at the TRC head you run.

## Tools

| Tool | `read_only` | Arguments | Result `content` |
|---|---|---|---|
| `hopa_devices` | true | `{}` | `{"devices":[{deviceId,name,platform,reachable,hasKey}]}` from `devices.list` |
| `hopa_send_task` | false | `{"toDeviceId": uuid, "goal": 1..2000 chars}` | `{"taskId","replayed"}` from `task.send`, with `operationId` a UUID v5 over the Host-sealed operation and call id |
| `hopa_task_status` | true | `{"taskId": string}` | `{"task":{...}}` from `task.get` |

Each provider implements a synchronous `declaration()` (the OpenAI function
schema Home lists), a pure `validate` (argument schema, gate open, `hello`
seen, signed in with the key held), and one physical `execute`. `ready` is the
constant `lambda: True`, because the Host calls it before the background
starts.

`hopa_send_task` always implements `approval_request`: it is synchronous, does
no I/O, and always returns a prompt whose title names the target device
(`Send a task to <device name or id>`, fallback `unknown device`) and whose text
is the goal (fallback `No goal provided.`). The two read-only tools never ask.

## Background and outcomes

`LinkLifecycle` starts the link host with
`asyncio.create_subprocess_exec` and returns at once without waiting for
`hello`; the Host's shared 5 s background start window belongs to every
background. A supervisor task updates in-memory status from `hello`, `session`,
`key.ready` and `link.state` only (no persistent state); `task.updated` is
ignored. If the process exits, it calls `gate.fail("worker_exited")`; an
unexpected supervisor error calls `gate.fail("worker_failed")`. There is no
restart. `stop_accepting` sets a flag, `drain` waits for in-flight requests,
and `close` sends `shutdown`, waits for `bye`, then terminates the process
group.

`execute` runs on the Host worker thread. It schedules `gate.enter()` and the
NDJSON request on the Boot event loop through
`asyncio.run_coroutine_threadsafe` and always releases the work in `finally`.

| Link host answer | Provider result |
|---|---|
| success | `ProviderResult` |
| `E_SCHEMA`, `E_DEVICE`, `E_NOT_FOUND`, `E_KEY_WAITING`, `E_LINK_DOWN`, gate closed | `ProviderFailure(FAILED)`: known, nothing sent |
| `E_UNKNOWN`, timeout after the request was written, process exit after writing | `ProviderFailure(UNKNOWN)`: the Host reconciles; a repeat with the same `operationId` is answered from the backend |

## Local dev issuer

`python -m dm_hopa.dev_issuer` mints compact EdDSA assertions for local
bring-up. Its key directory is never committed; use
`~/dm-bringup/hopa-issuer`.

```bash
python -m dm_hopa.dev_issuer init  --dir ~/dm-bringup/hopa-issuer
python -m dm_hopa.dev_issuer serve --dir ~/dm-bringup/hopa-issuer \
  --subject local-principal --issuer http://127.0.0.1:18094 --port 18094
python -m dm_hopa.dev_issuer sign  --dir ~/dm-bringup/hopa-issuer \
  --subject local-principal
```

- `init` creates `key.pem` (mode `0600`) and `jwks.json` (OKP/Ed25519, `x`
  base64url 32 bytes, `kid` = first 16 hex chars of SHA-256 over the raw public
  key, `use: sig`, `alg: EdDSA`); it refuses to overwrite existing files.
- `serve` binds `127.0.0.1` only and refuses any other bind host. It serves
  `GET /.well-known/jwks.json` and `POST /assertion` (body
  `{"audience":"hopa"}` returns `{"assertion":"<jwt>"}`), with bounded request
  bodies and timeouts. Assertions use the fixed `--subject`, a 300 s lifetime
  and a fresh `jti`; `--issuer` defaults to `http://127.0.0.1:18094` and
  `--port` to `18094`.
- `sign` prints one assertion with the same claims.
- Loading `key.pem` refuses group/other permissions and a JWKS that does not
  match the key.

Point the backend's `HOPA_DM_ISSUER` and `HOPA_DM_JWKS_FILE`/`HOPA_DM_JWKS_URL`
(or the plugin's `issuer_url`) at this issuer. The full backend settings are in
[`services/backend/README.md`](../../backend/README.md#digitalmate-sign-in-mode).
