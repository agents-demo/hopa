# Backend week 3 evidence: durable tasks and file transfer

Started 2026-12-01 as a skeleton: **it begins unticked.** Spec:
[`../plan/backend/week3.md`](../plan/backend/week3.md) §2. Slice plans:
[`../plan/backend/tasks/week3a.md`](../plan/backend/tasks/week3a.md) (lane A) and
[`../plan/backend/tasks/week3b.md`](../plan/backend/tasks/week3b.md) (lane B).

This file is week 3's record.

A box is ticked only when the command below it ran and its output is quoted here.
No evidence, no tick.

## Exit check

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| expiry closes a dead task and tells the sender | the deadline is an end state, not a filter | `apps\android\gradlew.bat -p services/backend :test --tests "*TaskExpiryTest*"` | `pending` | - [ ] |
| retry cap fires and the sender hears it | an unacked task is not redelivered forever | `apps\android\gradlew.bat -p services/backend :test --tests "*TaskRetryTest*"` | `pending` | - [ ] |
| relayed frames never reopen a terminal task | cancel, result and error included | `apps\android\gradlew.bat -p services/backend :test --tests "*TaskTerminalTest*"` | `pending` | - [ ] |
| a restart keeps a queued task | durability is the store, not the process | `apps\android\gradlew.bat -p services/backend :test --tests "*PgTaskResumeTest*"` | `pending` | - [ ] |
| file tenant, expiry and size refusals | the blob route refuses like every other | `apps\android\gradlew.bat -p services/backend :test --tests "*FileHttpTest*"` | `pending` | - [ ] |
| 10 MB round trip and dump scan | ciphertext only at rest | `apps\android\gradlew.bat -p services/backend :test --tests "*FileExitRunTest*"` | `pending` | - [ ] |
| console trace, no body | the timeline renders without payloads | `apps\android\gradlew.bat -p services/backend :test --tests "*ConsoleTest*"` | `pending` | - [ ] |
| the PC sends a sealed file | no plaintext name on the wire | `apps\android\gradlew.bat -p apps/windows/sidecar :test --tests "*FileSendTest*"` | `pending` | - [ ] |
| the phone receives and verifies it | a bad hash never reaches storage | `apps\android\gradlew.bat -p apps/android :app:test --tests "*RemoteFileReceiveTest*"` | `pending` | - [ ] |
| the cancel path is wired end to end | a stop on the phone ends the turn | `apps\android\gradlew.bat -p apps/android :app:test --tests "*RemoteTaskCancelTest*"` | `pending` | - [ ] |
| openapi routes agree | CI's cross-check is green | `python services/tools/checks/check-openapi.py` | `pending` | - [ ] |
| full suite, all three | nothing regressed | `apps\android\gradlew.bat -p services/backend :test`, then `-p apps/android :app:test`, then `-p apps/windows/sidecar :test`, counts recorded | `pending` | - [ ] |
