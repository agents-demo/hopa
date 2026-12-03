# HOPA backend: functions and weekly plan

Nov 15, 2026 · @Amir

## Summary

The backend should be HOPA's **coordination service, not its brain**: accounts and groups, devices and pairing, task routing with wake-up, conversation sync, approvals by permission, run journals and recipe delivery. The agent loop stays in each client (ADR-0016), and the approval gate stays on the device that acts.

Today that role is split between a single-owner relay (one shared token, in-memory queue, free tier in Singapore) and the PC bridge, which keeps the only conversation store as a JSON file. Neither knows about users, households or more than one PC.

The plan below takes eight Sun–Thu weeks, 15 Nov 2026 to 7 Jan 2027. Week 3 lands durable tasks and file transfer for one user with a synced Windows PC and Android phone. Groups and approvals by permission follow in weeks 4–5, and an operations console for the team grows alongside. Two engineers build it from week 1; the last section splits the work between them.

## Where it stands today

The repo has a working device plane and a public relay, but no backend: `services/backend` is a README by design (ADR-0011), and ADR-0016 moved the loop into each client. Checked against the [repo](https://github.com/agents-demo/hopa) at commit #31, 15 Nov 2026.

| Piece | What it does today | What limits it as a multi-user backend |
| --- | --- | --- |
| `services/relay` (933 lines, Python stdlib) | Phones call it; a PC dials out over WebSocket; it queues and forwards requests to that PC. `/pair`, `/refresh`, `/link/poll`, `/link/result`, `/tunnel` | One owner: tokens come from env vars (`HOPA_BRIDGE_TOKEN`, `HOPA_LINK_TOKEN`), a fixed pair code, an in-memory queue of 200, free tier in Singapore (`render.yaml`) |
| `services/bridge` (4,042 lines) | Device plane: observe, tap, type, launch over `hdc` or `adb` behind `DevicePort`; voice; the **only conversation store** (`/chats`, `/sessions`, `/images`) | The store is one JSON file on one PC: no users, no households, gone if the PC is off |
| `services/wire` | WebSocket and tunnel framing shared by bridge and relay (ADR-0010) | Framing only; no message schema or versioning for tasks |
| `spec/openapi` | `relay.v1.yaml`, `bridge.v1.yaml` | No task protocol, accounts or sync contract yet |
| `apps/android`, `apps/windows` | Clients own the loop (ADR-0016); Windows runs the Kotlin engine in a sidecar (ADR-0021) | They expect a bridge on the LAN or the single-owner relay |

The chat store's rules are worth keeping: turns are deduplicated by id, titles are last-writer-wins, deletes are tombstones, and a `rev` counter grows on each change. The backend's sync should keep those semantics and add users, devices and encryption around them.

## Review of the week plan and the module diagram

The week plan is a sound first slice for the backend: one EU WebSocket relay with Postgres, QR pairing, FCM wake-up, trace ids, idempotent messages and a frozen task protocol. Five things are missing or will cost more later if they aren't settled now.

1. **Multi-tenancy is absent.** Week 1 pairs devices to "one account". The team map says HOPA is used by a **household** (an adult, an older parent, sometimes a child). Put `household_id` and `member_id` on every table and every routing decision in week 1. Adding them after data exists means a migration and a re-test of every route. That migration is week 4's V12, which renames the column to `group_id` ([ADR-0034](../../../design/decisions/0034-groups-personal-space-and-group-agents.md)).
2. **End-to-end encryption conflicts with server-side sync.** The plan encrypts payloads so "the relay can’t read tasks or files". That is right, but then the server can store conversations only as ciphertext, and a **new device needs the household’s keys** before it can read history. Decide the key model (below) before week 4, or sync will have to be built twice.
3. **There is no conversation sync.** Today it lives in the PC bridge’s JSON file. The diagram’s Clients box shows "ask, answer" but no shared history. Once the PC is no longer the hub, the backend has to own it.
4. **The diagram has no backend box.** "Platform and services" lists four duties (pair once, encrypted link, renew access codes, message format). It also needs to own task state for **Tasks: waits, then resumes**, approval routing for **Family rules**, and the endpoints that **Recipe delivery** and the **journals** arrows use. Add those to the platform team’s list, or they fall between teams.
5. **The stack is a rewrite either way.** The plan proposes Go or Node; the repo relay is Python stdlib and single-tenant. Keep its protocol ideas (pairing rate limit, dial-out tunnel, link poll) and rewrite the server. Choose the language by who owns it for the next year, not by this week.

The plan already gets several things right: the task message set (`task.create` to `task.result`), approvals signed by the device key, a queue held until the ack, EU hosting, and a 20-run gate with trace ids. The backend plan below keeps all of these unchanged.

## What the backend must do (v1)

Twelve areas make v1, including the operations console. Each is listed with the week it lands in the plan below. The backend never decides a step and never holds the final say on a payment: it routes, stores, wakes and records. It carries task messages, never device commands: no `adb`, `hdc` or screen taps pass through it, unlike today’s relay tunnel. Each client controls apps on its own device.

| Area | Functions | Week |
| --- | --- | --- |
| Accounts and groups | Sign-in (phone number + password; SMS OTP optional, off by default; verified wins) with a **personal space** created automatically; later, shared groups, invites, members and a permission catalogue instead of roles (ADR-0034) | 2 (one user), 4 |
| Devices and pairing | QR pairing; a device key made on pairing; device list, rename, revoke; short-lived access tokens with refresh (“renew access codes”) | 1, 2 |
| Presence and routing | WebSocket gateway; `device.hello` with capabilities (OS, apps, battery); online state; routing only inside a group the sender is a member of, named by `groupId` on group-scoped frames; rate limits | 1, 4 |
| Wake-up | FCM high-priority push to Android; a Windows tray app keeps its socket; messages queued until the ack | 1, 3 |
| Tasks | Durable state machine (`task.create` → `ack` → `progress` → `needs_approval` → `result`, plus `error` and `cancel`); retries, idempotency, deadlines, heartbeats; resume after reconnect; both directions between a user’s devices | 1 (v0), 3 |
| File transfer | A `file.send` task: the sender encrypts the file and uploads it to object storage; the task carries its id, name, size and hash; the receiver downloads, checks the hash and saves it (on Android, then the share sheet). Expiring links, a 25 MB limit to start | 3 |
| Conversation sync | v0: threads and turns across one user’s devices, append-only and deduplicated by id, last-writer-wins titles, tombstone deletes, a cursor per device. v1: chat attachments on the same file storage, shared group threads | 2, 6 |
| Encryption | TLS everywhere; end-to-end payloads and files; a **personal-space key** and one **group key** per shared group, each wrapped per device; a new device admitted by an existing one | 1, 2, 6 |
| Approvals by permission | Send `needs_approval` to every device holding `approve.for` for the subject; verify the signed decision (ADR-0032); expiry; an audit trail. The device still runs its own gate | 5 |
| Journals and operations | Opt-in upload of redacted, hash-chained run records; metrics, alerts, backups; data export and account deletion for GDPR | 6, 7 |
| Recipe delivery | Signed recipe packages pinned to a target-app build; staged rollout, then rollback; devices report installed versions | 7 |
| Operations console | A web app for the team: health, connected devices, queue depth, task trace by trace id, group and device lookup, alerts, recipe rollout controls. It never shows conversation contents | 2, 3, 4, 7 |

## Architecture

&#91;embedded content: backend architecture · 3 clients, 7 services, 3 outside parts\]

Every client talks only to the gateway, which routes a message only inside a group the sender is a member of. The services behind it share one Postgres schema with `group_id` on every table, plus object storage for attachments and recipe packages. A transaction acts in exactly one space: the server checks membership and only then sets `hopa.group_id` ([ADR-0034](../../../design/decisions/0034-groups-personal-space-and-group-agents.md)).

Where today’s pieces go:

- **Relay** → the gateway. Keep its ideas: dial-out sockets, pairing rate limits, a queue until the ack. Replace its env-var tokens with per-device keys.
- **Bridge chat store and images** → conversation sync and object storage, with the same dedupe, title and tombstone rules.
- **Bridge device plane** (`hdc`, `adb`, voice) → stays a separate tool for development, evals and the verification farm. It never moves into the backend.
- **`services/wire`** → keeps framing; the task protocol v0 becomes a versioned schema in `spec/`, next to a new `backend.v1.yaml`.

The **operations console** is a web app for the team only, behind an admin role, reading the same Postgres through the backend’s admin API. It shows health, connected devices, queue depth, a task’s path by trace id, and later alerts and recipe rollout. It never shows conversation contents, which it could not decrypt anyway.

## Future functions

These come after the beta. Each reuses the v1 tables and routes, so none of them needs a redesign if v1 keeps the group id and the task protocol versioned.

| Function | What it adds | Builds on |
| --- | --- | --- |
| Scheduled and conditional tasks | Server-side timers and triggers that wake a device (“every Friday 18:00”, “when the bill arrives”) | Tasks, wake-up |
| MCP and A2A gateway | Exposes a group’s devices as tools to outside agents (Claude, ChatGPT, Gemini) with OAuth and per-tool consent, starting with “Send to my PC” | Routing, approvals |
| A2UI relay | Approval and choice cards as A2UI surfaces, drawn on whichever device is in hand; the tap goes back to the acting device | Tasks, approvals |
| Hosted model gateway | Optional managed keys, per-group budgets and quotas, provider failover; BYOK stays the default (ADR-0016) | Accounts |
| Hosted loop | Server mode from ADR-0011: the backend runs a loop against a device farm or for thin clients | Tasks, journals |
| Caregiver view | An adult sees an elder’s or child’s tasks, approvals and alerts, by their consent | Groups, approvals |
| Notification events | Turns notifications captured on a device into tasks or reminders across the group | Tasks, wake-up |
| Web client and iOS/macOS | More clients on the same protocol | Contracts |
| Billing and plans | Subscriptions per group and usage limits | Accounts |
| Organization tenants | Small offices with SSO, admin policies and audit export | Groups (as a tenant type) |

## Weekly plan

Eight Sun–Thu weeks take the backend to a beta on 7 Jan 2027. Week 3 lands durable tasks and file transfer for one user with a synced Windows PC and Android phone. Groups and approvals by permission follow in weeks 4–5. Each week ends with an exit check that P7's harness runs, and a week that fails it carries the gap forward.

&#91;embedded content: backend roadmap · 8 weeks, 3 gates\]

The exit check proves the single-user path. Gate 1 is the 1,000-attempt cross-group test, including one person who is in two groups; Gate 2 is a parent approving a child’s purchase and a team lead approving a member’s expense; the beta gate is the load and security review.

| Week | Focus | Deliverables | Exit check |
| --- | --- | --- | --- |
| 1 · 15–19 Nov | Base relay (the attached plan) | Protocol v0 frozen Mon 16:00; WebSocket gateway; Postgres schema v0 with `household_id` and `member_id` on every table; QR pairing; trace ids; idempotent messages; FCM wake; deployed in the EU | The week plan’s Thursday definition of done: 20 of 20 runs |
| 2 · 22–26 Nov | One user: accounts and sync v0 | Sign-in by phone number + password with a household of one (E.164, argon2; SMS OTP behind a flag, off); device list, revoke, token refresh; sync v0 of threads and turns across one user's devices (cursors, tombstones, ciphertext only); PC admitted by a phone-scanned QR (vouch + household-key wrap, ADR-0026); console: admin sign-in, health, household and device lookup (moved from week 4), diagnostic task sender | A turn typed on the phone shows on the PC, and back, within 2 s (target, to measure); a revoked device is cut off within 5 s; a PC admitted by a camera-scanned QR runs one task in each direction (fallback: operator QR, gap carried) |
| 3 · 29 Nov–3 Dec | Durable tasks and file transfer | Task state machine with retries, deadlines, cancel and resume; phone → PC (find a file, draft the email) and PC → phone (**send a file**: encrypted upload, the phone saves it and opens the share sheet; or a system action such as a calendar event); the approval card on the user's own device; console: task trace view | **Exit check.** The week-3 exit check, recorded in `B3-tasks.md`: three suites green; a 10 MB file PC → phone with a matching hash and no plaintext at rest; a restart keeping a queued task; deadline and retry-cap endings; and the console trace view |
| 4 · 6–10 Dec | Groups ([ADR-0034](../../../design/decisions/0034-groups-personal-space-and-group-agents.md)) | `households` → `groups` with `kind = personal \| shared` (V12); one `personal` space per account, holding its devices and its own tasks; membership checked before `hopa.group_id`; `groupId` on group routes and frames; group key as scope `shared`; revoking a device clears every wrap in one transaction; permission catalogue, invites, family and team templates; board clients on the family group id, group key and AAD | Gate 1: 1,000 cross-group attempts in CI all refused, including one person who is in two groups; the ADR-0034 §8 privacy test passes; V12 rehearsed on a copy of the test stack |
| 5 · 13–17 Dec | Approvals by permission | `approve.for` with a subject; `needs_approval` routed to approver devices; signed answers (ADR-0032); key rotation when a member leaves; cross-member `task.ask` with the ciphertext mirror; audit trail, reminder pushes, console audit view; team template | Gate 2: a parent approves a child’s purchase and a team lead approves a member’s expense; each audit shows every hop with its trace id |
| 6 · 20–24 Dec | Sync v1 and journals | Chat attachments, reusing week 3's file storage; admission generalized to any device (third+ device, re-wrap) — basics landed in week 2; shared group threads; opt-in run-record upload, redacted and chain-checked | Three devices edit offline and reconnect with no lost or duplicate turn; a new member reads group history only after their key is wrapped |
| 7 · 27–31 Dec | Operations and recipe delivery | Metrics, alerts, nightly backups, data export and account deletion; signed recipe packages with staged rollout; console: alerts, rollout and rollback controls | Restore in under 1 hour; a deleted account leaves no row or file in any group; a 10% rollout rolls back with versions reported within 10 minutes |
| 8 · 3–7 Jan | Hardening and beta gate | Threat-model review covering groups and the group agent; load test (target to measure: 1,000 groups, 5,000 sockets, multi-group accounts); service levels and runbook; staging and production split; console security review | Load test meets the agreed targets; no open high-severity finding; beta groups onboarded |

One default to confirm: what the phone does in the PC → phone task. A system action is allowed on Play; driving a phone app through accessibility is a stretch goal on a sideloaded build only. Weeks 6 and 7 fall over the holidays, so if time is short, recipe delivery moves first.

## Risks and decisions to make first

Three decisions block later weeks and should be made in week 1. The rest are risks with an owner.

- [x] **Key model for end-to-end encryption, by Thu 19 Nov (sync v0 in week 2 needs it).** Decided 22 Nov: one household content key, wrapped for each device's public key; a new device is admitted by scanning a QR code on an existing device, which re-wraps the key; `diag.*` server tasks are the only plaintext payloads. Lost all devices means lost history, unless the owner keeps a recovery code. Design: [`docs/superpowers/specs/2026-11-22-pairing-accounts-design.md`](../../../superpowers/specs/2026-11-22-pairing-accounts-design.md) §2; ADR-0026 lands with the first week-2 PR. ADR-0034 keeps this key as the **personal-space key** and adds one **group key** per shared group.
- [x] **Backend language and owner, week 1.** Kotlin (shared with the clients' data types), per ADR-0022; implemented since week 1.
- [x] **Hosting, week 1.** Render (Frankfurt) with managed Postgres 16, Postgres for presence, object storage deferred to week 3's file work; off the free Singapore tier since week 1.

| Risk | Effect | Mitigation |
| --- | --- | --- |
| Android kills the socket in the background | Tasks to the phone are late or lost | FCM wake, a queue kept until the ack, and a deadline on every task |
| One group reaches another’s device or data | A privacy breach | Membership checked before `hopa.group_id`; one space per transaction; a cross-group suite from week 4, including a person who is in two groups |
| A client sends the wrong `groupId` | It acts in the wrong space | The membership check refuses the frame before the tenant setting is applied; the UI shows the active group (week 4 caveat: personal space only until the switcher lands) |
| V12 renames every tenant column | A week of churn across the backend and both clients | One mechanical commit before any feature work; the full suite green before anything lands on top of it; the migration rehearsed on a restored copy. The board client changes are not mechanical and land with the rename, owned by Amir |
| Week 4 is the heaviest week | Gate 1 and week 5 both slip | Cut line: non-QR invites and the friends template move first; family and team stay |
| Protocol changes break clients already in the field | Older apps stop working | A version field on every message; the backend accepts the current and the previous version |
| Sync conflicts on edited turns | Lost or duplicated messages | Turns are append-only; only titles and deletes change, with the rules the bridge store already uses |
| Two engineers cover backend and console | One absence stalls a lane | Each reviews the other's pull requests, so either can cover; P7 owns the cross-group and soak tests |
| Console shows phone numbers (PII) | A privacy breach inside the team | Admin-only role, separate from group accounts; every read access-logged |

## Who does what: two engineers

Split the work by lane, not by week: **A** owns the live path between devices (gateway, protocol, tasks, approvals, keys), and **B** owns the stored data and the console (accounts, sync, storage, operations). A is P1 from the week plan and keeps the contracts. B should be comfortable with Postgres and a web front end.

| Week | A: gateway, tasks, security | B: accounts, data, console |
| --- | --- | --- |
| 1 · 15–19 Nov | Protocol v0; WebSocket gateway; QR pairing; trace ids; FCM wake | Postgres schema v0 with household ids; EU hosting; CI deploy and migrations; logs and trace storage |
| 2 · 22–26 Nov | Mon: ADR-0026 + wrap/unwrap primitives. Tue–Wed: pending-session, vouch, claim-with-wrap; admin presence + diag-send. Thu: device list, revoke, refresh; admission end-to-end with a real PC (Kotlin sidecar). Fri: sidecar gateway envelopes both ways + wrap-on-revoke | Mon: `V2__accounts.sql` (+wraps, admins); E.164 + argon2 utilities; sync v0 mini-design. Tue–Wed: accounts sign-up/sign-in; console admin sign-in + health. Thu: console lookup page; sync v0 (protected). Fri: diag sender UI; Android sign-in + local-only mode + camera QR scanner |
| 3 · 29 Nov–3 Dec | Durable tasks; both task directions, including a `file.send` task; own-device approval card messages | File storage: encrypted upload, token-authenticated download, a 25 MB limit; console task trace view; sync fixes found in the test runs |
| 4 · 6–10 Dec | Membership check and one space per transaction; `groupId` on group frames and routes; group key as scope `shared`; device revoke clears every group; the 1,000-attempt isolation suite | `V12__groups.sql` (rename, personal spaces, devices to their owners, RLS rename); admin V7; permission catalogue; invites; family and team templates; board client changes next to the rename (Amir); console group and device lookup |
| 5 · 13–17 Dec | `approve.for` routing; signed answers; key rotation on leave; cross-member `task.ask` | Audit trail storage; reminder pushes; console audit view; team template |
| 6 · 20–24 Dec | Admitting a new device (key wrapping, per group) | Chat attachments on the week-3 file storage; shared group threads; journal upload |
| 7 · 27–31 Dec | Recipe package signing and staged rollout | Metrics, alerts, backups; export and deletion; console alerts and rollout controls |
| 8 · 3–7 Jan | Threat-model review; load test | Runbook; staging and production split; console security review |

**Week 4 staffing.** Batya has moved on, so both columns of week 4 are Amir's.
The work is sequenced rather than parallel: V12 and the rename, then membership
and personal spaces, then frames and keys, then invites, console and board
clients, then Gate 1. See [`week4.md`](week4.md) §6 for the day-by-day order.

**Where they meet:**

- **Contracts.** A owns the protocol and `backend.v1.yaml`; B proposes changes in a pull request, and A approves. The week plan’s Monday 16:00 freeze applies to both.
- **Groups.** In week 4 both halves are Amir's: the membership check and frame `groupId`, and the V12 migration and templates. Neither lands alone: a `groupId` the server accepts before the migration is a hole.
- **Sync and keys.** B builds sync, but A’s key model decides what B stores. Agree the key model by Thu 19 Nov, before B starts sync. After ADR-0034 the personal-space key covers sync and the group key covers shared groups.
- **Tasks and the trace view.** A emits a trace event at each task step; B’s console reads them. Fix the event fields in week 2.
- **Reviews.** Every pull request gets the other person’s review within one working day. That way either can cover the other’s lane for a few days.

Week 3 is the tightest for A. If week 3 slips, move the PC → phone direction to B for the last two days; it reuses the same task messages.
