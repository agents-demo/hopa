# Week 3 · 29 Nov–3 Dec 2026: durable tasks and file transfer

Status: **implemented (evidence: B3-tasks.md).** Written 2026-12-01. Parent:
[`weekly-plan.md`](weekly-plan.md), tracked in
[#32](https://github.com/agents-demo/hopa/issues/32). Evidence:
[`B3-tasks.md`](../../evidence/B3-tasks.md), which starts unticked.

This week replaces the cancelled Thursday demo with a recorded exit check in
`B3-tasks.md`. Durable end-of-life behaviour for tasks and file transfer (which
week 6's attachments will reuse) land now; the task state machine and the
approval card already exist.

## 1. Why this replaces the demo

The week-3 deliverables in [`weekly-plan.md`](weekly-plan.md) were: the task
state machine, a task in each direction, a file sent PC to phone, the approval
card, and a console trace view. The demo made those a performance; without it
they are an exit check recorded in [`B3-tasks.md`](../../evidence/B3-tasks.md).

The state machine and the approval card already exist and are recorded in
[`B2-accounts.md`](../../evidence/B2-accounts.md). Two things do not: **durable
end-of-life behaviour** (expiry, retry cap, cancel) and **file transfer** (zero
code, and week 6's attachments are already planned to reuse it).

## 2. Goal and exit check

A task that is never acked, or that outlives its deadline, ends in a named state
and its sender learns why. A 10 MB file travels PC to phone through the backend
as ciphertext, and the phone's copy has the sender's hash. No demo, no audience.

Exit check (Thu 3 Dec):

1. All three suites are green, with counts recorded: backend
   (`apps\android\gradlew.bat -p services/backend :test`), the Android app
   (`apps\android\gradlew.bat -p apps/android :app:test`), the sidecar
   (`apps\android\gradlew.bat -p apps/windows/sidecar :test`).
2. One 10 MB file, PC to phone, over the real routes and Postgres: the receiver's
   deciphered hash equals the sender's, and a `pg_dump` of the test database
   contains no plaintext marker from the file.
3. A task delivered before a server restart is delivered again after it, and
   still runs: durability is the store, not the process.
4. A task past its deadline ends `failed` with an `expired` event and its sender
   receives `task.error` with `E_DEADLINE` when online (the row and its event are
   the durable record); after three deliveries without an ack it ends `failed`
   with an `undeliverable` event and `task.error` with `E_UNDELIVERABLE` to the
   sender on the same best-effort terms.
5. A file fetch from another household, or after expiry, is `404`; an upload over
   25 MB is `413`.
6. The console task page shows the span timeline and every event kind for a trace,
   and never a body.
7. No demo wording is left in the plan docs (see §8).

## 3. Where the code stands (checked 2026-12-01)

| Piece | State | Evidence |
|---|---|---|
| Task routing and states | exists | `tasks/TaskRouter.kt`: create, needs_approval, ack, progress, result, error, cancel; terminal set done/failed/cancelled |
| Idempotency and reconnect delivery | exists | `store.recall` first; `pendingFor` + `deliverPending` on hello |
| Deadlines | half | `deadlineFrom` sets 10 min or 24 h cap; `pendingFor` filters `deadlineAt > now`, but nothing ever moves an expired task |
| Retry | none | `deliver` re-sends on every hello with no count or cap |
| Cancel | half | server relays `task.cancel`; no client affordance; cancel after `done` would flip the state to `cancelled` |
| File transfer | none | no table, no route, no client send or receive; `spec` `file.attached` is the bridge's chat message, not `file.send` |
| Console trace | half | `/v1/traces/{traceId}` returns spans; `/console/action/{taskId}` shows state and trace id only |
| Demo harness | none | `exitRun` and `send-task.ps1` exist; neither runs a file round trip |

## 4. Decisions

1. **The file migration takes V11, groups becomes V12, approvals becomes V13.**
   Flyway applies in order, and whichever lands first must own the next number.
   Landing files Wednesday with a V12 name would make Sunday's V11 arrive out of
   order, which default Flyway refuses. Week 5's migration is already called V12
   in `week5.md` and `tasks/week5b.md`; groups taking V12 forces it to V13. The
   ripple is about twenty edits across nine files, listed line by line in §8.5.
   Groups' and approvals' content and design are untouched.
2. **Blobs live in Postgres** (`file_blobs.ciphertext bytea`), behind a
   `BlobStore` port. Render's free tier has no disk or bucket, the cap is 25 MB,
   retention is 24 h, and week 6 can swap the port for object storage without
   touching routes or clients. This is v0, not the final home.
3. **The sender encrypts, the receiver verifies.** `PayloadCipher.seal(contentKey, bytes)`
   (AES-256-GCM, the same key and primitive as `TaskDraft`) runs on the sending
   device; the server stores opaque bytes. The task body carries `fileId`, `name`,
   `size`, `sha256` **inside the sealed body**, so the hash and the name are for
   members only.
4. **No plaintext metadata in the row.** `file_blobs` stores id, tenant, member,
   size, ciphertext, created and expiry. No name, no plaintext hash. The console
   shows size and count only.
5. **Expiry is `failed` plus an event, not a new state.** `tasks.state` has a
   check constraint; adding `expired` needs a constraint change for a value no
   gate uses. The event kind is `expired`, the error code is `E_DEADLINE`. This
   keeps V11 to the file table.
6. **Retry count is derived from `task_events`.** Every delivery already writes a
   `deliver` event, so the cap counts those rows: no column, no migration for
   retries. Three deliveries without an ack means `undeliverable`.
7. **Terminal means terminal, every relayed frame included.** A `task.cancel`
   for a task already `done`, `failed` or `cancelled` records `cancel.ignored`
   and changes nothing; a late `task.result` or `task.error` records its event
   and changes nothing, exactly as `task.ack` and `task.progress` already do.
   Today any of them would overwrite the terminal state.
8. **The file route is device-authenticated and tenant-scoped**, like
   `/v1/traces`: `config.auth::deviceFor`, `db.tenant`, `E_TENANT`/404 for another
   household's id, 404 after expiry. No signed URLs: a URL that works without a
   token is a second auth system.
9. **Only the upload route raises the 64 KiB HTTP cap.** `RequestBodies` gains
   `receiveBytesBounded(25 MB)` used by `POST /v1/files`; every other route stays
   at `MAX_HTTP_BODY_BYTES`.
10. **The demo is cancelled, not moved.** No 20-run rehearsal, no reset script.
    The round trip is one automated test with a 10 MB payload, run on demand. If
    the demo is only postponed, say so: exit check 2 becomes a scripted 20-run
    harness and this section changes.
11. **Cut line if Wednesday slips:** drop the Android share sheet and the phone's
    cancel button. The kept core is backend storage, PC upload, phone download
    and save, expiry, retry cap. Everything else moves to week 6.

## 5. API and protocol additions

| Route / frame | Purpose |
|---|---|
| `POST /v1/files` | upload ciphertext (`application/octet-stream`, `Content-Length` required); returns `{id, expiresAt}`; 413 over 25 MB |
| `GET /v1/files/{id}` | download ciphertext for the caller's tenant; 404 when expired or foreign |
| `task.create` body `{fileId, name, size, sha256}` | a file handoff, sealed like any task; the goal stays human-readable inside the same sealed body |
| `file_blobs` sweep | on upload and on hello, delete this tenant's rows past `expires_at` |
| both routes in `spec/openapi/backend.v1.yaml` | the spec lands with the handlers; CI's `services/tools/checks/check-openapi.py` fails the build when Kotlin routes and the spec disagree, in both directions |

No change to `spec/protocol/schema.v1.json` gateway frames: the file task is
still `task.create`, and the file itself never crosses the socket. The two HTTP
routes do change `spec/openapi/backend.v1.yaml`, so that edit lands in the same
commit as B2 or CI is red.

## 6. Data model (V11)

`services/backend/src/main/resources/db/migration/V11__task_files.sql`:

- `file_blobs`: `id uuid pk`, `household_id uuid not null references households`,
  `member_id uuid not null references members`, `size_bytes int not null check
  (size_bytes > 0 and size_bytes <= 26214400)`, `ciphertext bytea not null`,
  `created_at timestamptz not null default now()`, `expires_at timestamptz not
  null`.
- indexes: `(expires_at)` for the sweep, `(household_id, created_at)` for the
  console count.
- RLS enabled and forced, one policy pair on
  `household_id = nullif(current_setting('hopa.household_id', true), '')::uuid`,
  select/insert/delete only (no update: a stored file is immutable).

Groups' migration becomes `V12__groups.sql` when it lands on Sunday, and its
docs say so from now on; nothing ships before then. `db/admin/V7__admin_groups.sql`
keeps its number (separate history). Week 4's rename must include
`file_blobs.household_id` alongside every other tenant column.

## 7. Slices

Both slices land in the [`tasks/week4a.md`](tasks/week4a.md) shape: the
agentic-workers header, Goal, Architecture, Tech Stack, Spec link, Global
Constraints and Review Focus, then the tasks. The material exists here (Goal
from §2, constraints from §4, review focus from §2 and §10); the landing step
composes it, it does not invent it. Three interfaces are pinned because two
clients share them:

- `BlobStore` (backend): `put(householdId, memberId, ciphertext, now): StoredBlob`
  with `StoredBlob(id, expiresAt)`; `open(householdId, fileId): ByteArray?`;
  `sweepExpired(householdId, now): Int`. No update method: a stored file is
  immutable.
- `FileHttp` (core/backend): mirrors `BoardHttp` (absolute path in, bearer added
  inside, a network failure throws, a refusal is an answer with its status) with
  byte bodies: `postBytes(path, bytes): HttpAnswer` and `getBytes(path):
  HttpBytes?` carrying `HttpBytes(status, bytes)`. `OkHttpFileHttp` is the app
  implementation; client tests use an in-process fake.
- `TaskDraft` (core/backend/link) gains the file fields, so `{fileId, name,
  size, sha256}` ride the sealed body B4 composes and B5 reads.

### Lane A (week3a): durable end of life

- [x] **A1. Terminal guard.** Today only `task.ack` and `task.progress` are
      guarded on a terminal task (`TaskRouter`'s `POST_TERMINAL_TYPES`, line 388
      as of 2026-12-01): a late `task.cancel` flips `done` to `cancelled`, a
      late `task.result` flips `failed`/`cancelled` to `done`, and a late
      `task.error` flips any terminal state to `failed`. Extend the guard to
      every relayed type: the event is recorded, the state never moves; a
      refused cancel records `cancel.ignored` so it is legible in the console.
      Prove: `TaskTerminalTest`: cancel after `done` and after `failed`, result
      after `cancelled`, error after `done`.
- [x] **A2. Expiry.** `TaskStore.expireDue(householdId, now)` updates
      `queued|delivered|acked|progress|needs_approval` rows past `deadline_at` to
      `failed` and inserts the `expired` event in one transaction, returning what
      it closed; `TaskRouter.expireDue` relays `task.error`
      (`{"code":"E_DEADLINE"}`) to the sender when online.
      Expiry is claimed by the tenant's next hello (`deliverPending`), not a
      global timer: RLS has no cross-tenant read, and a sweeper that walked
      households would be a second tenancy path. The consequence is stated
      plainly: a task expires when its household next has a device connect. The
      console task page reads `deadline_at` and labels a stale non-terminal task
      "expired, unclaimed" without mutating it.
      Prove: `TaskExpiryTest` (unit, clock seam), `PgTaskExpiryTest` (row and
      event atomically, RLS on), and a console assertion for the label.
- [x] **A3. Retry cap.** `TaskStore.deliveryCount(taskId, householdId)` counts
      `task_events` rows with kind `deliver`; `deliver` fails the task with
      `undeliverable` at the fourth attempt instead of sending, and relays
      `task.error` with `{"code":"E_UNDELIVERABLE"}` to the sender when online,
      the same best-effort push A2 uses. Count semantics, so the tests write
      what the code does: a `deliver` event is written only after a successful
      send (`TaskRouter.deliver`, lines 470-481 as of 2026-12-01), and delivery
      is deduped per session (`session.sent`, line 449), so "three deliveries"
      means three sessions that actually carried the frame, not three hellos.
      Prove: `TaskRetryTest`, delivered three times, then failed, with three
      `deliver` events, one `undeliverable` event, and the sender's frame.
- [x] **A4. Restart durability.** A queued task is delivered after the router and
      store are rebuilt over the same Postgres.
      Prove: `PgTaskRoutingTest`'s "a queued task survives a restart and is
      delivered on hello" against `PostgresHarness`.
- [ ] **A5. Cancel path (cut first).** Android: a Stop action on the running task
      sends `task.cancel`; `RemoteRunRequest.isCancelled` is wired to it. Sidecar:
      `EngineTaskRunner` stops the turn on the frame.
      Prove: `RemoteTaskCancelTest` and the sidecar's cancel test.

### Lane B (week3b): files, console, docs

- [x] **B1. V11 and the port.** `V11__task_files.sql` as §6; `BlobStore` with
      `put`, `open`, `sweepExpired`; `PgBlobStore` using `db.tenant`.
      Prove: `V11SchemaTest` (table, checks, policies, indexes) and
      `PgBlobStoreTest` (tenant isolation, expiry, no update grant).
- [x] **B2. Routes.** `POST /v1/files` and `GET /v1/files/{id}` per §5, with
      `receiveBytesBounded`, the size cap, and the tenant 404. Both routes land
      in `spec/openapi/backend.v1.yaml` in the same commit.
      Prove: `FileRoutesTest` (upload, download, cross-household 404, expired 404,
      26 MB 413, no token 401) and `python services/tools/checks/check-openapi.py`
      green in CI.
- [x] **B3. Client port.** `FileHttp` + `OkHttpFileHttp` in `core/backend`,
      shared by Android and the sidecar; a fake for tests.
      Prove: `FileHttpTest` against the Ktor test host, and the fake used by the
      client tests below.
- [x] **B4. PC sends a file.** Sidecar: pick a path (`WindowsPathSelector`),
      seal, upload, then send `task.create` with `{fileId, name, size, sha256}`.
      Prove: `FileSendTest` (sealed body, no plaintext name on the wire, hash
      matches the file).
- [ ] **B5. Phone receives a file (cut the share sheet first).** Android:
      download, `PayloadCipher.open`, compare `sha256`, write to app files, then
      the share sheet via `FileProvider`; a hash mismatch deletes and answers
      `task.error`.
      Prove: `RemoteFileReceiveTest` (happy path, tampered ciphertext, hash
      mismatch) and one manual save on the device.
- [x] **B6. One 10 MB round trip, automated.** `FileExitRunTest`: two harness
      devices, real Postgres, 10 MB of marker bytes, upload, download, decipher,
      hash equal, and a `pg_dump` scan finds no marker.
      Prove: the test output and the dump scan, quoted in `B3-tasks.md`.
- [x] **B7. Console trace view.** `/console/action/{taskId}` gains the span
      timeline from `TraceQuery` and the task's event kinds in sequence; no body,
      no sealed blob.
      Prove: `ConsoleTest` (spans render, no body) and the existing task page
      stays green.
- [x] **B8. Docs.** Land the week file, both slices, `B3-tasks.md` (unticked), and
      the ripple in §8.
      Prove: `check-links` 0 broken, `plan-status` counts week 3.

## 8. Docs to land with the code

1. `docs/project/plan/backend/week3.md` (this plan, in the week4.md shape).
2. `docs/project/plan/backend/tasks/week3a.md`, `week3b.md` (the slices above).
3. `docs/project/evidence/B3-tasks.md`, unticked, with the commands each box
   needs.
4. Plan index (`README.md`): the status line and the week-3 row lose the
   demo-week wording, and the slice enumeration gains `tasks/week3a.md` and
   `tasks/week3b.md` beside weeks 1, 2, 4 and 5.
5. **V11 to V12 (and V12 to V13) ripple.** Files take V11, groups takes V12,
   approvals takes V13. Nine files: `week5.md` and `tasks/week5b.md` (`V12`
   becomes `V13`, and their `V11` references become `V12`), `ADR-0034` (`V11`
   becomes `V12`, plus one dated amendment line: the file migration landed
   first, so groups is V12 and week 4's rename covers `file_blobs.household_id`),
   `ADR-0033` and `ADR-0026` (a dated amendment note, not a silent edit of an
   accepted record), `weekly-plan.md`, `week4.md`, `tasks/week4b.md` (the title,
   and `V11SchemaTest` becomes `V12SchemaTest`), `README.md` (the `V11` label in
   the slices list), and `B4-groups.md` (both migration rows).
6. **Demo wording removal.** `weekly-plan.md` (the summary, the week table, the
   demo date default and the tightest line) loses the demo wording, and its
   week-3 lane row is rewritten, not just de-demoed: the download becomes the
   token-authenticated download of decision 8, and the reset script is cut per
   decision 10. `week4.md` §8 item 5 and `B4-groups.md`'s demo row re-anchor on
   the single-user path. `README.md` line 3 becomes "week 3 is durable tasks and
   file transfer". Evidence files keep their wording on purpose
   (`B1-gateway.md`'s demo gate row, `B2-accounts.md`'s Pre-demo section): they
   are records of what was true when written. The substitute for the demo is the
   recorded exit check in `B3-tasks.md`, not a new milestone.

## 9. Evidence rows for `B3-tasks.md`

The house format from [`B4-groups.md`](../../evidence/B4-groups.md): five
columns, unticked until the command runs and its output is quoted.

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| expiry closes a dead task and tells the sender | the deadline is an end state, not a filter | `apps\android\gradlew.bat -p services/backend :test --tests "*TaskExpiryTest*"` | `pending` | - [ ] |
| retry cap fires and the sender hears it | an unacked task is not redelivered forever | `apps\android\gradlew.bat -p services/backend :test --tests "*TaskRetryTest*"` | `pending` | - [ ] |
| relayed frames never reopen a terminal task | cancel, result and error included | `apps\android\gradlew.bat -p services/backend :test --tests "*TaskTerminalTest*"` | `pending` | - [ ] |
| a restart keeps a queued task | durability is the store, not the process | `apps\android\gradlew.bat -p services/backend :test --tests "*PgTaskRoutingTest*"` | `pending` | - [ ] |
| file tenant, expiry and size refusals | the blob route refuses like every other | `apps\android\gradlew.bat -p services/backend :test --tests "*FileRoutesTest*"` | `pending` | - [ ] |
| 10 MB round trip and dump scan | ciphertext only at rest | `apps\android\gradlew.bat -p services/backend :test --tests "*FileExitRunTest*"` | `pending` | - [ ] |
| console trace, no body | the timeline renders without payloads | `apps\android\gradlew.bat -p services/backend :test --tests "*ConsoleTest*"` | `pending` | - [ ] |
| the PC sends a sealed file | no plaintext name on the wire | `apps\android\gradlew.bat -p apps/windows/sidecar :test --tests "*FileSendTest*"` | `pending` | - [ ] |
| the phone receives and verifies it | a bad hash never reaches storage | `apps\android\gradlew.bat -p apps/android :app:testDebugUnitTest --tests "*RemoteFileReceiveTest*"` | `pending` | - [ ] |
| the cancel path is wired end to end | a stop on the phone ends the turn | `apps\android\gradlew.bat -p apps/android :app:testDebugUnitTest --tests "*RemoteTaskCancelTest*"` | `pending` | - [ ] |
| openapi routes agree | CI's cross-check is green | `python services/tools/checks/check-openapi.py` | `pending` | - [ ] |
| full suite, all three | nothing regressed | `apps\android\gradlew.bat -p services/backend :test`, then `-p apps/android :app:test`, then `-p apps/windows/sidecar :test`, counts recorded | `pending` | - [ ] |

## 10. Risks

- **This is two days of work for two people, and A5 and B5 are the elastic
  parts.** The cut line in §4.11 is the only slack; nothing here moves into week 4.
- **25 MB through a free instance.** The upload is buffered in memory and stored
  as one `bytea`. The cap is the guard, and the sweep keeps the 1 GB free
  Postgres from filling. If the free instance struggles, the cap drops to 10 MB,
  not the store.
- **Android background download.** The receive runs in the same foreground
  service as `RemoteTaskRunner`; a killed process leaves the task undelivered
  until the next hello, which is the retry path A3 just bounded.
- **The sender's error relay is best-effort.** `TaskRouter` pushes relayed
  frames to a live socket only; an offline sender gets no queued `task.error`.
  Expiry and the retry cap are claimed at the household's next hello, so a
  sender who reconnects learns then; one who never reconnects has the row and
  its events as the record. That is today's behaviour for `task.error`, not a
  new gap, and it is recorded here rather than fixed this week.
- **The content key must be available to the receiver.** It already is
  (`RemoteTaskRunner.contentKey`); a device without it answers `E_SCHEMA`, never
  a plaintext fallback.
- **The renumber touches a proposed ADR.**
  [ADR-0034](../../../design/decisions/0034-groups-personal-space-and-group-agents.md)
  is still under review; the amendment line is the same mechanism used for the
  V10 correction, so reviewers see a dated note rather than a silent edit.

## 11. Open decisions

- [ ] Every file rides a task, or a bare transfer is allowed? Proposal: rides a
      task, so there is one path, one trace and one place a cancel can land.
- [ ] Share sheet or save-and-notify on Android? Proposal: share sheet, with
      save-and-notify as the fallback when no app accepts `ACTION_SEND`.
- [ ] Does the sender get `task.error` for an expired task, or a new frame type?
      Proposal: `task.error` with `E_DEADLINE`, so the client code path is the one
      it already handles.

## 12. Build order

1. Land this plan into `docs/` with the V11 to V12 and V12 to V13 ripple
   (B8, first commit).
2. B1 and B2: table, store, routes, tests. This unblocks the clients.
3. A1 to A4: terminal guard, expiry, retry, restart. Small, testable, no client
   work.
4. B3 to B6: port, PC send, phone receive, the 10 MB round trip.
5. A5 and B5's share sheet, only if Wednesday's work is done.
6. B7 console trace, then [`B3-tasks.md`](../../evidence/B3-tasks.md) from the
   recorded output.
