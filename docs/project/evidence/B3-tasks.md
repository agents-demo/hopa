# Backend week 3 evidence: durable tasks and file transfer

Started 2026-12-01 as a skeleton; recorded 2026-12-01 with the commands and
counts below. Spec: [`../plan/backend/week3.md`](../plan/backend/week3.md) §2.
Slice plans: [`../plan/backend/tasks/week3a.md`](../plan/backend/tasks/week3a.md)
(lane A) and [`../plan/backend/tasks/week3b.md`](../plan/backend/tasks/week3b.md)
(lane B).

This file is week 3's record.

A box is ticked only when the command below it ran and its output is quoted here.
No evidence, no tick.

## Exit check

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| expiry closes a dead task and tells the sender | the deadline is an end state, not a filter | `apps\android\gradlew.bat -p services/backend :test --tests "*TaskExpiryTest*"` | `TaskExpiryTest` 3/3 and `PgTaskExpiryTest` 1/1 — **PASSED, 0 failures** ("a task past its deadline closes to failed with an expired event", "an online sender receives task.error E_DEADLINE", "a past-deadline row and its expired event land together") | - [x] |
| retry cap fires and the sender hears it | an unacked task is not redelivered forever | `apps\android\gradlew.bat -p services/backend :test --tests "*TaskRetryTest*"` | `TaskRetryTest` 1/1 — **PASSED, 0 failures** ("three deliveries then the fourth fails as undeliverable and tells the sender") | - [x] |
| relayed frames never reopen a terminal task | cancel, result and error included | `apps\android\gradlew.bat -p services/backend :test --tests "*TaskTerminalTest*"` | `TaskTerminalTest` 4/4 — **PASSED, 0 failures** (cancel after done/failed → `cancel.ignored`, result after cancelled, error after done) | - [x] |
| a restart keeps a queued task | durability is the store, not the process | `apps\android\gradlew.bat -p services/backend :test --tests "*PgTaskRoutingTest*"` | `PgTaskRoutingTest` 9/9 — **PASSED, 0 failures**, including "a queued task survives a restart and is delivered on hello" (the plan's `PgTaskResumeTest` never existed; this is the real proof) | - [x] |
| file tenant, expiry and size refusals | the blob route refuses like every other | `apps\android\gradlew.bat -p services/backend :test --tests "*FileRoutesTest*"` | `FileRoutesTest` 6/6 — **PASSED, 0 failures** (upload/download same bytes, foreign 404, expired 404, 25 MiB 413, no token 401, non-octet-stream 415) | - [x] |
| 10 MB round trip and dump scan | ciphertext only at rest | `apps\android\gradlew.bat -p services/backend :test --tests "*FileExitRunTest*"` | `FileExitRunTest` 1/1 — **PASSED, 0 failures** ("a ten megabyte file round-trips as ciphertext with no plaintext marker in the dump") | - [x] |
| console trace, no body | the timeline renders without payloads | `apps\android\gradlew.bat -p services/backend :test --tests "*ConsoleTest*"` | `ConsoleTest` 39/39 — **PASSED, 0 failures**, including "the status page renders the span timeline in order", "the status page renders the event kinds in sequence" and "a task body and event body never appear on the status page" | - [x] |
| the PC sends a sealed file | no plaintext name on the wire | `apps\android\gradlew.bat -p apps/windows/sidecar :test --tests "*FileSendTest*"` | `FileSendTest` (sidecar) 6/6 — **PASSED, 0 failures** | - [x] |
| the phone receives and verifies it | a bad hash never reaches storage | `apps\android\gradlew.bat -p apps/android :app:testDebugUnitTest --tests "*RemoteFileReceiveTest*"` | `RemoteFileReceiveTest` 4/4 — **PASSED, 0 failures** (`:app:test` rejects `--tests`; the unit-test task is `:app:testDebugUnitTest`) | - [x] |
| the cancel path is wired end to end | a stop on the phone ends the turn | `apps\android\gradlew.bat -p apps/android :app:testDebugUnitTest --tests "*RemoteTaskCancelTest*"` | `pending` — A5 was the plan's cut line and was not built; `RemoteTaskCancelTest` does not exist | - [ ] |
| openapi routes agree | CI's cross-check is green | `python services/tools/checks/check-openapi.py` | **green** — bridge.v1.yaml 23 spec/22 code/1 prefix, relay.v1.yaml 8 spec/7 code/2 prefix, backend.v1.yaml 31 spec/32 code/0 prefix | - [x] |
| full suite, all three | nothing regressed | `apps\android\gradlew.bat -p services/backend :test`, then `-p apps/android :app:test`, then `-p apps/windows/sidecar :test`, counts recorded | backend **439** tests (438 pass, 1 pre-existing skip, 0 fail), Android app **172** tests (0 fail), sidecar **255** tests (0 fail) | - [x] |

## Left unticked on purpose

- **Cancel path (A5).** The plan's cut line; no `RemoteTaskCancelTest` was built,
  so the row stays `pending`.
- **The manual on-device save (B5's Prove).** `RemoteFileReceiveTest` proves the
  automated receive-and-verify, but B5's Prove line also requires one manual save
  on a device, which was not run (no device). The receive row above is ticked;
  B5's own checkbox in `tasks/week3b.md` stays unticked.
