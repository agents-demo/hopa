# Week 4 test plan — groups, personal spaces and the console

Status: **test plan, not evidence.** The code is on `main` at `5309e43c`
(PRs 1–9). The automated gate below is recorded in
[`B4-groups.md`](../../evidence/B4-groups.md); the manual and operator rows stay
blank until the command or check is run and its output is recorded.

Scope: the week-4 spec in [`week4.md`](week4.md), ADR-0034 and ADR-0033
Amendment 3. The static summary is
[`week4-groups.html`](week4-groups.html).

## 0. What must be true before this plan starts

- Backend and sidecar build on JDK 17; Docker is available for Testcontainers.
- The local stack runs with admin lookups enabled for the console cases
  (`HOPA_ADMIN_LOOKUPS=true` and the `hopa_admin` role provisioned).
- Two accounts exist: **A** with a phone and a PC, **B** with a phone only.
  A owns a family group and a team group; B is invited to the family group.
- A has at least one shared board op and one task in each direction.
- A pre-V12 Render test-stack dump is available for the migration section.

Useful starting points:

```bash
./apps/android/gradlew -p services/backend :test --console=plain
./apps/android/gradlew -p apps/windows/sidecar test --console=plain
# local stack (PowerShell, Windows):
.\tools\scripts\run-backend.ps1
```

## 1. Automated gate

Run these first. A failure here stops the manual pass.

| ID | Command | Expected | Evidence |
|---|---|---|---|
| T1 | `./apps/android/gradlew -p services/backend :test --rerun-tasks` | 93 suites, 546 tests, 0 failures, 2 pre-existing `BoardScene*` skips | suite counts |
| T2 | `./apps/android/gradlew -p apps/windows/sidecar test --rerun-tasks` | 46 suites, 265 tests, 0 failures | suite counts |
| T3 | `./apps/android/gradlew -p apps/windows/sidecar :backend:test` and `:board:test` | 187 core, 304 board, 0 failures | suite counts |
| T4 | `--tests "*GroupIsolationTest*"` | 1,000/1,000 refused, 26 operations × 2 foreign spaces, 0 rows written | printed line |
| T5 | `--tests "*PrivacyBoundaryTest*"` | 52/52 refused or unreadable; dump has no marker/hex/base64 | printed line |
| T6 | `python3 services/tools/checks/check-openapi.py` | `ok backend.v1.yaml` | output |
| T7 | `python3 tools/checks/check-gateway-fixtures.py` | `ok 41 case(s) in 3 file(s)` | output |
| T8 | `python3 tools/checks/check-board-schemas.py` | `ok 62 case(s) … 64 board case(s)` | output |
| T9 | `python3 tools/scripts/plan-status.py --plan docs/project/plan/backend` | totals reported | output |
| T10 | `:backend:ktlintMainSourceSetCheck` (for shared Kotlin) | green | task result |

## 2. Single-user path

The week must not break what already worked.

| ID | Check | Steps | Expected |
|---|---|---|---|
| A1 | Sign-up | Create account A from the phone. | Account and personal group created; token resolves to the personal group; `GET /v1/groups` shows the personal group; no shared group. |
| A2 | Sign-in resolves personal | Sign in on a second A device (or after a relogin). | The new device is in A's personal group, not the old family group. |
| A3 | Pair phone and PC | Vouch the PC from A's phone; claim the pending session. | PC joins A's personal group; its content wrapper is in `personal_key_wraps`; the QR is single use. |
| A4 | Task A phone → PC | Send one task from A's phone to the PC. | Delivered, acked, body opens on the PC. |
| A5 | Task A PC → phone | Send one task from the PC to the phone. | Delivered, acked, body opens. |
| A6 | Sync | Change a sync row on each side. | The other side converges; no plaintext in the dump. |
| A7 | File | Send a file each way. | Ciphertext on the server, opens on the device, no marker in the dump. |
| A8 | Board | Append one op and pull it on the other A device. | Same group id, same key epoch, one op. |

## 3. Shared groups and membership

| ID | Check | Steps | Expected |
|---|---|---|---|
| G1 | Create a family group | A posts `POST /v1/groups {name,type:"family",wrappedKey}`. | 201; creator has the template creator set; shared epoch-0 wrap exists; the group appears in `GET /v1/groups`. |
| G2 | Create a team group | Same with `type:"team"`. | Same behaviour; the server does not branch on the type after creation. |
| G3 | Unknown type | Post `type:"friends"` or `"custom"`. | `E_SCHEMA`; no row. |
| G4 | Two-group account | A is a member of the family and team groups. | `GET /v1/groups` lists both plus the personal group; a request for either succeeds. |
| G5 | Foreign group | B requests A's team group id through a route and a frame. | `E_TENANT`; identical to an unknown group id; no row from the group. |
| G6 | Removed member | Tombstone A's membership (test fixture until week 5). | Membership is refused; the old token cannot reach the group. |

## 4. Permissions, templates and limits

| ID | Check | Steps | Expected |
|---|---|---|---|
| P1 | Template grants | Inspect the creator and invited member after creation. | Creator has `group.manage`, `member.invite`, `board.write`, `board.private`, `task.ask`, `presence.see`; a normal invite kind has its template set. |
| P2 | Grant round-trip | `PUT .../members/{id}/permissions` with `board.write` and two `approve.for` subjects. | Grants persist and read back with both subjects; no duplicate. |
| P3 | Last manager | Strip the only `group.manage` holder. | `E_CONFLICT`; the group keeps one manager. |
| P4 | Tombstoned manager | Seed a tombstoned manager plus one live manager; strip the live one. | Refused; only live managers count. |
| P5 | Private grant drop | Remove `board.private` from a member with personal-space devices. | Its private wraps disappear, its socket closes, `GET /v1/scope-keys/private?group=…` is `E_SCOPE`, private append refused. |
| P6 | Invite create | A manager creates a `parent` invite. | Secret returned once; stored hash only; listing shows state, never the secret. |
| P7 | Invite escalation | A member with `member.invite` but not `group.manage` creates a `parent` kind. | `E_SCOPE`; a kind whose grants are a subset of theirs is allowed. |
| P8 | Invite accept | B accepts a valid invite. | Member created with the kind's grants; `pendingKey` true; invite single-use. |
| P9 | Invite reuse/expiry | Accept the same secret twice; use an expired row. | `E_CONFLICT`; no second member. |
| P10 | Limits | Seed 49 members, add the 50th and 51st; 19 shared groups, add 20th and 21st; one agent, add a second. | 50/20/1 allowed; the next is `E_CONFLICT`, never a 500. |
| P11 | Pending key clears | A wrap lands for B's device at the current shared epoch. | B's `pendingKey` becomes false. |

## 5. Keys, board and revoke

| ID | Check | Steps | Expected |
|---|---|---|---|
| K1 | Shared key read | A's PC fetches `GET /v1/scope-keys/shared?group=…`. | Its wrap at epoch 0; `wrapperPublicKey` when the wrapper is known. |
| K2 | Shared key write | A holder wraps the key for B's device. | Stored at the current epoch; B can open the group key and read a shared op. |
| K3 | Stale epoch | Post a wrap at an epoch the caller does not hold. | `E_SCOPE`/`E_CONFLICT` as appropriate; no row. |
| K4 | Non-member | B's device tries to wrap for a member of a group B is not in. | `E_TENANT`; no row. |
| K5 | Shared bootstrap | A non-manager tries the first epoch-0 wrap; a manager does it. | Non-manager refused; manager allowed. |
| K6 | Pre-V12 op | Open a shared op created before V12. | Opens with the family group's epoch-0 key; AAD id equals the old household id. |
| K7 | Revoke | A revokes its PC. | Tombstone, access token gone, refresh `401`, personal wrap gone, every `scope_key_wraps` row gone (all groups), a new wrap refused, the device stays listed with `revokedAt`. |
| K8 | Board after revoke | Revoked PC tries to append or read a shared/private op. | Refused; no row written. |

## 6. Console UI (the week-4 console changes)

The console is server-rendered HTML behind the admin cookie. Use an admin
account and a browser with DevTools open (view source, network, console).

### 6.1 Access and navigation

| ID | Check | Steps | Expected |
|---|---|---|---|
| C1 | Unauthenticated redirect | Open `/console/groups` and `/console/group/{id}` without the cookie. | Redirect to `/console/sign-in`; no group data in the response body. |
| C2 | Sign-in | Sign in with the admin email/password. | Lands on `/console`; the session cookie is HttpOnly/Secure/SameSite=Strict. |
| C3 | Groups nav | Click **Groups** in the rail. | `/console/groups`; the Groups item is active; no `/console/households` link remains. |
| C4 | Groups list | Open `/console/groups`. | Table columns **Group, Kind, Type, Members**; each group name links to `/console/group/{id}`; the lookup form is above. |
| C5 | Empty list | Run against a DB with no groups (or filter). | “No groups.”; no error. |

### 6.2 Group page

| ID | Check | Steps | Expected |
|---|---|---|---|
| C6 | Header | Open a group page. | Group name, **Group id**, **Kind**, **Type**, **Members**, and an **All groups** link. |
| C7 | Members table | Inspect the Members card. | Columns **Member, Kind, Account, Grants, Pending key, Status**. |
| C8 | Grants | A member with `board.write` and two `approve.for` subjects. | Each permission shown; `approve.for` shows the subject name; no raw permission tuples are lost. |
| C9 | Pending key | A newly invited member before and after a wrap. | “pending / queued” before; “held / live” after. |
| C10 | Presence | A member online and one offline; an admin without `presence.see` (if applicable). | “online / live”, “offline / offline”, or `—` when presence is not available. |
| C11 | Devices by personal group | Open the Devices card. | Columns **Member, Personal group, Device, Platform, Status, Last seen**; the device link is `/console/device/{id}?group={personalGroupId}`. |
| C12 | No personal space | An account-less member and an account with no personal space. | “No devices” / “No personal space” or “—”; no device from the shared group is shown as that member’s device. |
| C13 | Invites table | A group with pending, accepted and expired invites. | Columns **State, Kind, Created by, Expires, Accepted by, Accepted at**; state is pending/accepted/expired; accepted wins over expired. |
| C14 | Secret absence | View source and search for the invite secret and its hash. | Neither appears; only state and metadata do. |
| C15 | Cross-group render | Open group A and search for group B’s name, member name, group id, device id. | None appear; the page reads only the requested group’s members and each member’s personal devices. |

### 6.3 Lookup, actions and error states

| ID | Check | Steps | Expected |
|---|---|---|---|
| C16 | Phone lookup | `/console/lookup` with A’s phone. | Resolves to A’s **personal** group; the action form lists that group’s devices, not the empty family group. |
| C17 | Group lookup | Lookup by group id. | Opens the group page (or the group result) with the same members/devices. |
| C18 | Invalid id | `/console/group/not-a-uuid`. | 400 “group id must be a uuid”; shell still renders. |
| C19 | Unknown id | `/console/group/{random uuid}`. | 404 “no such group”; no other group’s data. |
| C20 | Lookups disabled | Restart with `HOPA_ADMIN_LOOKUPS=false`; request `/console/groups`, `/console/group/{id}`, `/console/lookup`, `/console/phones`. | HTML 503, not 500; sign-in still works; `/console` overview/device/remove are pre-existing and may still 500 (known limitation). |
| C21 | HTML escaping | Create a group and member named `<script>alert(1)</script>`. | Rendered as text, no script execution, no attribute break-out; applies to group name, member name, invite kind. |
| C22 | No PII/key material | View source for phone, token, key, wrap, invite hash. | None appear; no phone in a log line for the page. |
| C23 | Agent row | Seed one `members.kind='agent'` member. | Kind shows `agent`; the member counts once; no admit/edit control (post-beta). |
| C24 | Many groups | Seed 100 groups and load `/console/groups`. | Page loads; no pagination is a known limitation, not a gate. |

## 7. Isolation and privacy (adversarial)

| ID | Check | Steps | Expected |
|---|---|---|---|
| S1 | 1,000 attempts | Run T4. | 1,000/1,000 refused; snapshot identical. |
| S2 | Two-group account | A is in family and team; B is in neither. A reads both; B tries both. | A succeeds in both; B gets `E_TENANT`; membership, not the token, decides. |
| S3 | Every route/frame | A fully permissioned member of family tries team’s routes and frames (HTTP, gateway task/board/sync). | `E_TENANT` or ciphertext it cannot open; no row. |
| S4 | Dump | Run T5. | No task/file/sync/board plaintext marker, hex or base64. |
| S5 | Forged group burst | Send a burst of frames with random group ids. | Two `E_TENANT` then `E_RATE`; no pool exhaustion; no DB transaction per forged frame beyond the limit. |
| S6 | Foreign wrap target | A tries to wrap a key for B’s device in a group A is not in. | `E_TENANT`; no row. |
| S7 | Revoked device | Sibling device of a revoked device tries the revoked device’s id. | `E_TENANT`; no wrap. |

## 8. Migration rehearsal (operator, Render)

Run the series on a restored **pre-V12** dump, never on the live service.

| ID | Check | Expected |
|---|---|---|
| M1 | Restore and migrate | `V12` … `V12_6` apply in order; 18 table row counts preserved; `groups` grows by the personal groups; `households` gone. |
| M2 | Personal groups | One personal group per account with a member; each account’s devices/tokens in its personal group. |
| M3 | Devices in shared groups | Account-owned devices in shared groups = **0**; account-less founder devices reported separately and allowed. |
| M4 | Permissions | Existing founders get the creator set; `board.private` holders get `approve.for` for non-private members; every live shared member gets `board.write`. |
| M5 | Family group identity | The family group keeps the old household id; the epoch-0 shared wrap exists; a pre-V12 board op opens. |
| M6 | Admin lookups | V7/V8/V9 applied; all six functions exist; the phone lookup prefers the personal group. |
| M7 | Drain | No non-terminal task remains for a device that moved; terminal history untouched; an account-less device’s queued task is reported if kept. |
| M8 | Evidence | Paste only the redacted summary (host/database, masked phone) into the six unticked `B4-groups.md` rows; do not paste credentials or PII. |

The full suite against the restored copy is still a manual follow-up: the
current rehearsal script proves schema/data facts, not the app suite.

## 9. Exit criteria

- T1–T10 green and recorded; no new skipped test.
- A1–A8, G1–G6, P1–P11, K1–K8, C1–C24, S1–S7 pass; each has an evidence line
  (command + quoted output, or a screenshot/HTML excerpt where the check is
  visual).
- M1–M8 pass on the Render dump, with the redacted summary pasted into
  `B4-groups.md`.
- The Android board append has a recorded device result.
- Only then tick the remaining `B4-groups.md` rows; a tick without output is a
  failure of this plan.

## 10. Not in this plan

- Permission editing and invite creation in the console (week 5 UI).
- Cross-member tasks, approvals routing/audit/signed answers (week 5).
- Shared-group sync and the active-group switcher (week 5–6).
- The cloud agent runtime/traits (post-beta); only `members.kind` and the
  1-agent limit are in week 4.
- Group-owned devices (ADR-0034 §2).
- The client personal-key bootstrap for already-installed devices (accepted
  follow-up; the server API is in place).

## Fast path (about 30 minutes)

1. T1, T2, T4, T5.
2. A3, A4, A5.
3. G1, P6, P8, P11.
4. K1, K6, K7.
5. C2, C4, C7, C9, C11, C13, C14, C16.
6. S2, S3.
7. Leave M1–M8 for the Render session.
