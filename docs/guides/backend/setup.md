# Backend setup and operation

How to run the HOPA backend locally and on Render, and how the pieces around it
work: phone sign-in, pairing a PC by QR, and the support console.

The backend is the Ktor gateway in `services/backend`: accounts, device pairing,
the task gateway, and the console. It stores only encrypted task bodies and
wrapped household keys; the console can see state, never device output.

---

## 1. Prerequisites

| Tool | Why |
|---|---|
| JDK 17 | The gateway runs on the JVM (`JAVA_HOME` or `java` on `PATH`) |
| Docker Desktop | Postgres for a local run (Testcontainers also uses it for tests) |
| Gradle wrapper | `apps\android\gradlew.bat` — nothing to install |
| `adb` + the phone app | For sign-in and pairing (optional for console-only work) |
| Windows app | To pair a PC from Settings (optional) |

---

## 2. Local: one command

On Windows, `run-backend.ps1` starts Postgres and runs the gateway from the host.
On Linux or macOS (or anywhere with Docker only), the root `docker-compose.yml`
runs both the gateway and Postgres in containers — no host JDK needed:

```bash
docker compose up -d --build   # first run: builds services/backend/Dockerfile
docker compose logs -f backend # Ktor + Flyway
docker compose down            # stop, keep the database volume
docker compose down -v         # stop and drop all data
```

It serves the console at <http://127.0.0.1:8081/console> with
`admin@hopa.test` / `hopa-local-pass` (override with `HOPA_ADMIN_EMAIL`,
`HOPA_ADMIN_PASSWORD`, `HOPA_PORT`, `HOPA_PUBLIC_HOST`, ...). Postgres listens on
`55432` in the volume `hopa-local-pg-data`.

### Windows: host run

```powershell
.\tools\scripts\run-backend.ps1
```

It does five things:

1. starts Docker Desktop if the engine is not up, and waits for it;
2. creates or starts a Postgres 16 container named `hopa-local-pg` on port
   `55432`, with the named volume `hopa-local-pg-data`;
3. runs `installDist` if the backend jar is missing (or `-Rebuild` was passed);
4. starts the gateway on port `8081` with the environment in §4;
5. polls `/v1/health`, then prints the console URL, admin, password and log paths.

Runtime state lives in `services/backend/.runtime/` (git-ignored):

| File | Contents |
|---|---|
| `backend.pid` | PID of the running gateway |
| `backend.out.log` / `backend.err.log` | stdout / stderr (Ktor, Flyway) |
| `admin-password.txt` | the generated console password |
| `start-backend.cmd` | the launcher the script generated |

### Flags

| Flag | Effect |
|---|---|
| `-Status` | Postgres state, backend PID, health, console URL |
| `-Stop` | stops the gateway; Postgres keeps running |
| `-Stop -StopDb` | stops the gateway and the Postgres container |
| `-Restart` | stops the gateway and starts it again |
| `-Rebuild` | runs `installDist` before starting |
| `-Reset -Yes` | removes the container **and its volume** (data loss) |
| `-Port <n>` | gateway port, default `8081` |
| `-DbPort <n>` | Postgres host port, default `55432` |
| `-Container <name>` | container name, default `hopa-local-pg` |
| `-AdminEmail <mail>` | console admin email, default `admin@hopa.test` |
| `-AdminPassword <pw>` | use this password instead of the generated one |
| `-PublicHost <host:port>` | host the pairing QR points at, default `127.0.0.1:<port>` |
| `-PublicScheme ws\|wss` | QR scheme, default `ws` |

Examples:

```powershell
# A phone on the same Wi-Fi as this machine
.\tools\scripts\run-backend.ps1 -PublicHost 192.168.1.20:8081

# Reuse an existing database container from an earlier run
.\tools\scripts\run-backend.ps1 -Container hopa-week2-pg
```

### The console admin

`AdminSeed` re-hashes `HOPA_ADMIN_EMAIL` / `HOPA_ADMIN_PASSWORD` into the
`admins` table **on every boot**. A random password per run would silently
change the login, so the script generates one once, stores it in
`services/backend/.runtime/admin-password.txt`, and reuses it. `-AdminPassword`
overrides it; deleting the file makes the next run generate a new one.

Sign in at <http://127.0.0.1:8081/console> with that email and password.

---

## 3. What the script starts

| Piece | Where |
|---|---|
| Gateway | `java -cp services/backend/build/install/hopa-backend/lib/* com.hopa.backend.MainKt` |
| Database | Docker `postgres:16`, port `55432`, user `postgres`, password `hopa`, database `hopa` |
| Migrations | Flyway, at boot, before the listener opens |
| Admin lookups | `HOPA_ADMIN_LOOKUPS=true` applies `db/admin/V5__admin_lookups.sql` |

The gateway binds `0.0.0.0`, so the LAN address works without a proxy. The
console and the API share one port.

**Data reset.** `-Reset -Yes` removes the container and the `hopa-local-pg-data`
volume. Everything — accounts, households, devices, tasks — is gone. The
console admin is re-seeded from the environment on the next boot.

---

## 4. Environment the script sets

| Variable | Local value | Purpose |
|---|---|---|
| `DATABASE_URL` | `postgres://postgres:hopa@127.0.0.1:55432/hopa` | Postgres connection |
| `PORT` | `8081` | HTTP listen port (default in code: 8080) |
| `HOPA_ADMIN_EMAIL` | `admin@hopa.test` | console admin |
| `HOPA_ADMIN_PASSWORD` | generated, stored | console password |
| `HOPA_ADMIN_LOOKUPS` | `true` | household/device lookup functions |
| `HOPA_PUBLIC_HOST` | `127.0.0.1:<port>` | host written into the pairing QR |
| `HOPA_PUBLIC_SCHEME` | `ws` | `ws` locally, `wss` behind TLS |

`HOPA_PUBLIC_HOST` is not cosmetic. The QR is minted from this configuration,
not from the URL the PC dialled, so a local run whose QR says
`hopa-backend.onrender.com` makes the phone try the cloud and report
**“backend unreachable”**. Match it to wherever the phone can reach this
backend, then mint a new QR.

`HOPA_ADMIN_LOOKUPS=true` needs a superuser, because the lookup functions are
owned by the `BYPASSRLS` role `hopa_admin`. On a managed Postgres without a
superuser, set it to `false`: the admin lookups and the console’s household
pages answer `503 E_UNSUPPORTED`.

---

## 5. Local network shape

### Phone over USB (the simplest)

```powershell
adb reverse tcp:8081 tcp:8081
```

The phone’s `127.0.0.1:8081` now reaches this machine. Build the debug app with
`apps/android/local.properties`:

```properties
hopa.backendUrl=http://127.0.0.1:8081
```

### Phone on Wi-Fi

Start the backend with a LAN address in the QR and build the app with the same
address:

```powershell
.\tools\scripts\run-backend.ps1 -PublicHost 192.168.1.20:8081
```

```properties
hopa.backendUrl=http://192.168.1.20:8081
```

Allow the port through the Windows firewall if the phone cannot connect.

### Windows app

The PC app talks to `http://127.0.0.1:8080` by default. Point it at the local
backend either way:

```powershell
$env:HOPA_BACKEND_URL = 'http://127.0.0.1:8081'
```

or type the URL in **Settings → General → Server URL**.

---

## 6. Accounts and phone sign-in

There is nothing to create on the backend first.

1. Install the debug app on the phone.
2. Open HOPA; on **Sign in**, switch **New account** on.
3. Enter an E.164 phone number and a password, then **Create account**.

That creates the account, a household, and the phone as its first device; the
phone also generates the household content key and stores it locally. Signing
in again on the same phone reuses that identity. Signing in on a *different*
phone issues fresh tokens but does not carry the household key — only a wrapped
key can move it.

The console admin is a separate credential and is not created by this flow.

Sign-in and sign-up are rate-limited (five attempts per minute per address and
per phone); a throttled attempt answers `429`, not “wrong password”.

---

## 7. Pair a PC by QR

The PC starts the pairing; the phone vouches for it.

1. **PC app → Settings → General → Phone link.** Set the Server URL.
2. Click **Pair this phone**. A QR, a fingerprint and a five-minute countdown
   appear.
3. **Phone → How HOPA acts → My computer → Set up the bridge** (or
   **Bridge settings**) **→ Scan PC QR**.
   The camera scans the code; the paste field accepts the same code if the
   camera is unavailable.
4. The phone shows **“Let this PC into the household?”** with the PC’s name and
   fingerprint. Confirm only if both match.
5. **Vouch for this PC.** The PC panel turns to **Connected**; the PC appears
   in the household’s device list as a `windows` device.

What happens behind it: the backend mints a pending session keyed only by the
hash of the QR secret; the phone wraps the household content key for the PC’s
X25519 key and posts the vouch; the PC claims the session and stores its tokens.
Sessions expire after five minutes, and an expired, claimed or already-vouched
code is refused with a plain message. Re-pair with **Retry**.

---

## 8. The console

<http://127.0.0.1:8081/console> — sign in with `HOPA_ADMIN_EMAIL` /
`HOPA_ADMIN_PASSWORD`. The session is a cookie; **Sign out** is a POST, not a
link.

| Page | What it does |
|---|---|
| **Overview** | device/household counts, a lookup box, recent devices and online status |
| **Households** | lookup by phone, member id or household id; devices, identity, send an action, remove the account |
| **Devices** | the device inventory (`/console/phones`) |
| **Device** | one device (`/console/device/{id}`), with a diagnostic action |
| **Action** | the status of one action (`/console/action/{id}?household=<id>`) |

**Send an action.** Pick the household (lookup or overview), choose a device and
type the goal. The backend accepts it with `202` and a task id, then keeps the
row at `queued → delivered → running → done|failed`. Submitting the same form
twice is safe: the hidden nonce is the task’s message id, and a replay returns
the existing row.

**Status-only replies.** The action clients answer with state, never with what
the device saw or typed. The console shows the task id, state, trace, device and
created time; no device output is stored on the server for an `admin.action`.

**The console cannot approve.** Payment-classified actions still need the
person’s confirmation on the device. The console sends a request; it cannot
grant it.

**Remove account** deletes the household, its devices, tokens and the account,
after typing the last four digits of the phone number. The phone number can
register again afterwards.

---

## 9. Cloud: Render

`render.yaml` defines the whole environment:

- `hopa-backend-db` — Postgres 16 in Frankfurt, database `hopa`;
- `hopa-backend` — the Docker service built from
  `services/backend/Dockerfile`, health check `/v1/health`,
  `HOPA_PUBLIC_HOST=hopa-backend.onrender.com`, and the admin variables
  declared with `sync: false`.

### Deploy

1. Connect the branch in Render (or trigger **Manual Deploy**); the Dockerfile
   runs `installDist` and the container migrates on boot.
2. In the dashboard set `HOPA_ADMIN_EMAIL` and `HOPA_ADMIN_PASSWORD` (and
   `HOPA_BOOTSTRAP_TOKEN`, `HOPA_FCM_*` if used). They are *names* in the
   blueprint; the values never enter git.
3. Wait for the health check, then open
   <https://hopa-backend.onrender.com/console>. The admin is seeded from the
   two variables at each boot, so changing the password means changing the
   variable and redeploying.

The free plan sleeps after about fifteen minutes idle; the first request wakes
it and can take a few seconds.

### Point the clients at it

- **Windows app:** set the Server URL to `https://hopa-backend.onrender.com`
  (`wss://…` for the socket is derived from it).
- **Phone app:** build with
  `hopa.backendUrl=https://hopa-backend.onrender.com` in
  `apps/android/local.properties`.
- The pairing QR then carries `wss://hopa-backend.onrender.com/v1/gateway`,
  which the phone can reach from anywhere.

Secrets (`DATABASE_URL`, admin credentials, FCM) stay in the Render dashboard.
Nothing in `render.yaml` carries a value that is secret.

---

## 10. Troubleshooting

| Symptom | Likely cause | Fix |
|---|---|---|
| Phone says **backend unreachable** right after scanning | the QR points at a host the phone cannot reach | set `HOPA_PUBLIC_HOST` / `HOPA_PUBLIC_SCHEME`, restart, mint a new QR |
| Console household page answers **503 E_UNSUPPORTED** | `HOPA_ADMIN_LOOKUPS=false`, or no superuser for `hopa_admin` | enable lookups on a superuser database |
| Sign-in answers `429` | rate limit | wait a minute |
| Console sign-in rejects the password | `HOPA_ADMIN_*` was not set at boot, or changed since | set them and restart; read `admin-password.txt` for a scripted local run |
| Action stays `queued` | the target device is offline | check **Devices**; open the app on the phone |
| Phone action fails `E_DEVICE` | screen access / accessibility is off | enable HOPA in Android accessibility settings |
| `-Stop`/start says the port is held by another process | something else owns the port | stop that process, or run with another `-Port` |
| `docker` errors on start | the engine is not running | start Docker Desktop; the script retries for three minutes |

---

## 11. Where things live

| Path | What |
|---|---|
| `tools/scripts/run-backend.ps1` | the local runner |
| `services/backend/Dockerfile` | the image Render builds |
| `services/backend/src/main/resources/db/migration` | Flyway schema |
| `services/docs/guides/backend-deploy.md` | deployment detail, RLS and admin lookups |
| `render.yaml` | the cloud blueprint |
| `services/backend/.runtime/` | local pid, logs and password (git-ignored) |
