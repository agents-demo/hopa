# B4 — week-4 groups evidence

Status: **implemented; the Render test-stack V12 rehearsal and the Android
board-client append are the two open items.** Started 2026-12-01 as a skeleton. Spec:
[`../plan/backend/week4.md`](../plan/backend/week4.md) §8. Slice plans:
[`../plan/backend/tasks/week4a.md`](../plan/backend/tasks/week4a.md) (membership,
frames, keys) and [`../plan/backend/tasks/week4b.md`](../plan/backend/tasks/week4b.md)
(V12, permissions, console); both are Amir's in week 4. Design:
[`../design/decisions/0034-groups-personal-space-and-group-agents.md`](../../design/decisions/0034-groups-personal-space-and-group-agents.md).

This file is week 4's record. `family-board-b4.md` is the board's own B4 slice,
not this one. The executable test plan, including the console UI, is
[`../plan/backend/week4-test.md`](../plan/backend/week4-test.md).

A box is ticked only when the command below it ran and its output is quoted here.
No evidence, no tick. The Render-dump rehearsal rows stay unticked: this sandbox
has no Render dump, and a synthetic dump is not the staging stack.

## Gate 1 — cross-group isolation

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| 1,000 cross-group attempts refused | no route or frame reaches another group | `./apps/android/gradlew -p services/backend :test --tests "*GroupIsolationTest*" --console=plain` | `PASSED`; report output: `GroupIsolationTest: two-group control OK (personal + shared readable, targets absent); 1000/1000 cross-group attempts refused with E_TENANT across 26 routes/frames and 2 foreign spaces; 0 rows written` | - [x] |
| one account in two groups | membership, not the token, decides the space | same suite, the two-group case | `PASSED`; report output: `GroupIsolationTest: two-group control OK (personal + shared readable, targets absent); 1000/1000 cross-group attempts refused with E_TENANT across 26 routes/frames and 2 foreign spaces; 0 rows written` | - [x] |
| refusal is `E_TENANT` | no existence oracle | same suite | `PASSED`; report output: `GroupIsolationTest: two-group control OK (personal + shared readable, targets absent); 1000/1000 cross-group attempts refused with E_TENANT across 26 routes/frames and 2 foreign spaces; 0 rows written` | - [x] |

## Privacy (ADR-0034 §8)

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| every route and frame refused or unreadable | a fully permissioned member of A reaches nothing of B or C | `./apps/android/gradlew -p services/backend :test --tests "*PrivacyBoundaryTest*" --console=plain` | `PASSED`; report output: `PrivacyBoundaryTest: 52 route/frame attempts refused with E_TENANT; personal and group-B ciphertext stayed sealed; pg_dump held no marker` | - [x] |
| a dump has no plaintext | content-blindness survives the new tables | `pg_dump --data-only` of the test database inside the suite, grep for the marker | `PostgresHarness.dumpDataOnly()` found the sealed op ids, task ids and file ids, and none of the plaintext marker, its hex or its base64 appeared in the dump. The marker was sealed into a board op, a task body, a file blob and a sync op | - [x] |

The suite gives Alice every permission in group A (including `approve.for` for
Bob), then tries Bob's personal space and group B through the same 26
routes/frames. The crypto is real: Bob's personal key and group B's key are
X25519 + AES-GCM wraps, and `BoardCipher.open` with Alice's key throws
`AEADBadTagException` for both sealed ops. The dump check pushes the same
plaintext marker through a board op, a task body, a file blob and a sync op, so
it covers all four stored ciphertext shapes, not only the board.

## Migration

The commands here are the Render rehearsal. They are **not ticked**: the Render
test-stack dump is not available in this sandbox. The local proof that the
script works is in the next section.

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| V12 series (`V12`, `V12_1` … `V12_6`) on a restored copy | the rename preserves rows | restore a pre-V12 Render dump, `tools/scripts/rehearse-v12.sh` | `pending: Render dump unavailable here`. Synthetic run: `row counts: preserved for 18 tables; households=2 groups=6` | - [ ] |
| one personal group per account | the backfill is complete | `select count(*) from groups where kind='personal'` against the copy | `pending: Render dump unavailable here`. Synthetic run: `personal groups: 4 (accounts with members: 4)` | - [ ] |
| devices moved to their owners | no owned device left in a shared group | `select count(*) from devices d join groups g on g.id=d.group_id join members m on m.id=d.member_id where g.kind='shared' and m.account_id is not null` against the copy | `pending: Render dump unavailable here`. Synthetic run: `devices in shared groups: 0 owned, 1 account-less (allowed)` | - [ ] |
| permissions backfilled | founders manage, parents approve | the copy's `member_permissions` by permission | `pending: Render dump unavailable here`. Synthetic run: `board.private=3 group.manage=2 board.write=5 approve.for=3` | - [ ] |
| family group keeps the household id and epoch-0 key | existing board ops still decrypt after V12 | open a pre-V12 board op on the renamed stack | `pending: Render dump unavailable here`. Synthetic run: `family groups: 2 old ids kept, 5 epoch-0 wraps copied` | - [ ] |
| admin lookups still work | `db/admin/V7` is not forgotten | restore a pre-V12 Render dump, `HOPA_REHEARSAL_ADMIN=1 tools/scripts/rehearse-v12.sh` | `pending: Render dump unavailable here`. Synthetic run: `admin lookups: resolved (phone masked)` | - [ ] |

### Rehearsal script validation (synthetic, not Render)

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| the script runs the whole series on a restored pre-V12 dump | the runbook is reproducible | `docker run --rm --network hopa_default --user "$(id -u):$(id -g)" -e HOME=/tmp -v "$PWD:/repo" -w /repo -e HOPA_REHEARSAL_SERVER_URL -e HOPA_REHEARSAL_OUT=/repo/tools/rehearsal/v12-synthetic postgres:16 tools/scripts/rehearse-v12-synthetic.sh` | `result: PASS`; migrations quoted: `V12__groups_rename.sql V12_1__account_membership.sql V12_2__shared_scope.sql V12_3__personal_spaces.sql V12_4__revoke_scope_wraps.sql V12_5__permissions.sql V12_6__invites_limits.sql` | - [x] |
| the synthetic copy passes every comparison | the comparisons are real, not prose | same command | `row counts: preserved for 18 tables; households=2 groups=6` · `personal groups: 4 (accounts with members: 4)` · `devices in shared groups: 0 owned, 1 account-less (allowed)` · `board.private=3 group.manage=2 board.write=5 approve.for=3` · `family groups: 2 old ids kept, 5 epoch-0 wraps copied` · `admin lookups: resolved (phone masked)` | - [x] |

The synthetic dump is built by `tools/scripts/rehearse-v12-synthetic.sh`:
it migrates a scratch database to V11 with the real migration files, seeds
`tools/scripts/rehearse-v12-synthetic.sql`, `pg_dump`s it, restores it into a
second empty database, and runs `tools/scripts/rehearse-v12.sh`. The Render
rehearsal uses the same second command with the real dump; only the dump and the
target URL change. `HOPA_REHEARSAL_SERVER_URL` is supplied in the operator's
shell and is never committed; the Docker command passes it through without
printing it.

**Operator step still open:** take a fresh dump of the Render test stack *before*
the V12 deploy, run

```bash
HOPA_REHEARSAL_DATABASE_URL=postgresql://…/scratch \
HOPA_REHEARSAL_DUMP=/secure/pre-v12.dump \
HOPA_REHEARSAL_ADMIN=1 \
tools/scripts/rehearse-v12.sh
```

and paste the `tools/rehearsal/v12/summary.txt` output into the six rows above.
The summary prints only the database host/name (no user, password or query
string) and masks the phone as `resolved`; it is safe to paste with those
redactions. An older summary that still shows a credential-bearing URL or a
phone number must not be pasted. Until this runs against the real dump those
rows are unticked; the synthetic run does not stand in for them.

## Suite and the single-user path

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| full suite green | the rename broke nothing | `./apps/android/gradlew -p services/backend :test --rerun-tasks --console=plain` | `BUILD SUCCESSFUL`; `93 suites, 546 tests, 0 failures, 0 errors, 2 skipped`; the two skips are the pre-existing `BoardSceneServe` and `BoardSceneTest` | - [x] |
| sidecar suite green | the PC client still builds and passes on the renamed wire | `./apps/android/gradlew -p apps/windows/sidecar test --console=plain` | `BUILD SUCCESSFUL`; `46 suites, 265 tests, 0 failures, 0 errors, 0 skipped` | - [x] |
| board clients send `groupId` and use the group key | the board stays in the family group, not the personal space | `./apps/android/gradlew -p apps/windows/sidecar :test --tests "*BoardRuntimeSharedTest*" --console=plain` | `PASSED`; `5 tests, 0 failures`: `a shared group is picked and the migrated wrap opens from a trusted key`, `no shared group starts no board`, and the two refusal cases. **Android half not run:** the sandbox has no Android SDK or device, so the HAP append is still a device/CI step | - [ ] |
| pairing, sync and one task each way | the single-user path survives the rename | `./apps/android/gradlew -p services/backend :test --tests "*PairingHttpTest*" --tests "*SyncHttpTest*" --tests "*TaskRoutingTest*" --tests "*BoardHttpTest*" --rerun-tasks --console=plain` | `BUILD SUCCESSFUL`; `51 tests, 0 failures`: `PairingHttpTest 10`, `SyncHttpTest 11`, `TaskRoutingTest 14`, `PgTaskRoutingTest 9`, `BoardHttpTest 7`, all `PASSED` on the V12 Postgres harness | - [x] |
| `plan-status` reports the week | the plan's tracking agrees with the evidence | `python3 tools/scripts/plan-status.py --plan docs/project/plan/backend` | `TOTAL 83 0 218 135 38.1%`; the week-4 checklist section reads `5 0 55 50 9.1%` (the five W4.10 rows above; earlier W4 rows stay unchecked because this PR did not record their commands) | - [x] |

## Left open on purpose

- The Render-dump rehearsal rows above. Missing dump, not missing script.
- The Android append on the renamed stack: no SDK/device in this sandbox; the
  sidecar half is recorded and the Android build remains the CI/device check.
- The clients show only the personal space this week; the active-group switcher
  is week 5–6 work. A group is exercised through tests and the console.
- Group-owned devices stay out of scope (ADR-0034 §2).
