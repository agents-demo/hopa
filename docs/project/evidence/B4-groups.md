# B4 — week-4 groups evidence

Started 2026-12-01 as a skeleton: **it begins unticked.** Spec:
[`../plan/backend/week4.md`](../plan/backend/week4.md) §8. Slice plans:
[`../plan/backend/tasks/week4a.md`](../plan/backend/tasks/week4a.md) (membership,
frames, keys) and [`../plan/backend/tasks/week4b.md`](../plan/backend/tasks/week4b.md)
(V12, permissions, console); both are Amir's in week 4.
Design: [`../design/decisions/0034-groups-personal-space-and-group-agents.md`](../../design/decisions/0034-groups-personal-space-and-group-agents.md).

This file is week 4's record. `family-board-b4.md` is the board's own B4 slice,
not this one.

A box is ticked only when the command below it ran and its output is quoted here.
No evidence, no tick.

## Gate 1 — cross-group isolation

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| 1,000 cross-group attempts refused | no route or frame reaches another group | `apps\android\gradlew.bat -p services\backend :test --tests "*GroupIsolationTest*"` | `pending` | - [ ] |
| one account in two groups | membership, not the token, decides the space | same suite, the two-group case | `pending` | - [ ] |
| refusal is `E_TENANT` | no existence oracle | same suite | `pending` | - [ ] |

## Privacy (ADR-0034 §8)

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| every route and frame refused or unreadable | a fully permissioned member of A reaches nothing of B or C | `--tests "*PrivacyBoundaryTest*"` | `pending` | - [ ] |
| a dump has no plaintext | content-blindness survives the new tables | `pg_dump` of the test database, grep for the marker | `pending` | - [ ] |

## Migration

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| V12 on a restored copy | the rename preserves rows | dump, restore, `flyway migrate`, row counts before and after | `pending` | - [ ] |
| one personal group per account | the backfill is complete | `select count(*) from groups where kind='personal'` against the copy | `pending` | - [ ] |
| devices moved to their owners | no device left in a shared group | `select count(*) from devices d join groups g on g.id=d.group_id where g.kind='shared'` → 0 | `pending` | - [ ] |
| permissions backfilled | founders manage, parents approve | the copy's `member_permissions` by permission | `pending` | - [ ] |
| family group keeps the household id and epoch-0 key | existing board ops still decrypt after V12 | open a pre-V12 board op on the renamed stack | `pending` | - [ ] |
| admin lookups still work | `db/admin/V7` is not forgotten | `--tests "*LookupTest*"` against the copy | `pending` | - [ ] |

## Suite and the single-user path

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| full suite green | the rename broke nothing | `:test`, counts recorded | `pending` | - [ ] |
| board clients send `groupId` and use the group key | the board stays in the family group, not the personal space | sidecar and Android append one op on the renamed stack | `pending` | - [ ] |
| pairing, sync and one task each way | the single-user path survives the rename | the single-user path on the renamed stack | `pending` | - [ ] |

## Left open on purpose

- The clients show only the personal space this week; the active-group switcher
  is week 5–6 work. A group is exercised through tests and the console.
- Group-owned devices stay out of scope (ADR-0034 §2).
