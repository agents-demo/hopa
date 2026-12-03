# Backend week 4, slice B: the V12 migration, permissions, templates, console

> **Owner:** Amir. Both week-4 slices are Amir's; the week runs as one sequence,
> not two parallel lanes. See [`../week4.md`](../week4.md) §6.

> **Order:** Tasks 1–2 (V12 and the rename) land as PR 1, before any of slice A;
> the rest of this slice interleaves with slice A as §6 lists. One engineer,
> one sequence.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (or
> superpowers:subagent-driven-development) to implement this plan task-by-task.
> Steps use checkbox (`- [ ]`) syntax for tracking.

**PR mapping (single engineer):**

| Task | PR |
|---|---|
| 1 The `groups` table | 1 |
| 2 The rename and the policies | 1 (tenant columns and policies) / 4 (`household_key_wraps` → `personal_key_wraps`) |
| 3 Personal groups and devices | 4 |
| 4 Permissions | 6a |
| 5 Invariants as triggers | 4 (personal-space rules) / 6b (limits and last-manager guard) |
| 6 Invites, templates, config | 6b (templates applied in 6a) |
| 7 Admin lookups | 1 |
| 8 Console | 7 |
| 9 The rename and board client changes | 1 (rename) / 3 (board `groupId`, group key, AAD) |
| 10 Rehearsal | 8 |

PR 2 (the membership port, `groupId` and group API) is week4a's base and lands
between this slice's PR 1 and PR 4. The table above names only the tasks in this
file; the full sequence is 1, 2, 3, 4, 5, 6a, 6b, 7, 8.

**Goal:** Postgres moves from one household per device to `groups` with a
personal space per account, every tenant column is `group_id`, the permission
catalogue grows, invites and templates exist, and the console speaks groups.

**Architecture:** A forward-only migration series (`V12`, `V12_1` … `V12_6`)
renames the tenant column and the RLS setting, creates `groups` from
`households`, adds a personal group per account, moves devices to their owners,
and backfills permissions and the family group's key epoch. A separate history
(`db/admin/V7`–`V9`) recreates the `SECURITY DEFINER` lookups, which read
`households` today and would break quietly.

**Tech Stack:** Postgres 16 (Flyway), Kotlin 2.4.21, Ktor 3.6.1,
`ktor-server-html-builder`, Testcontainers.

**Spec:** [`../week4.md`](../week4.md) §3–§5, plus
[ADR-0034](../../../../design/decisions/0034-groups-personal-space-and-group-agents.md).

## Global Constraints

- Forward-only. The V12 series must be data-preserving and rehearsed on a restored copy
  before merge.
- Every tenant table keeps exactly one tenant column, named `group_id`.
- Every policy is recreated with `current_setting('hopa.group_id', true)`;
  a missing setting still denies.
- The app role has no `BYPASSRLS`; admin lookups stay in `db/admin/V7` owned by
  `hopa_admin`.
- `personal` means one member, whose account is `owner_account_id`; a device's
  group is its member's personal group.
- Homegrown invariants that a check cannot express are triggers; they run under
  forced RLS and may only read the row they are given.
- No compatibility aliases in routes or JSON: there are no production users.
- Spec changes land with their handlers.

## Review Focus

- A database upgraded from V10 keeps every row: households, members, devices,
  tasks, board ops, sync ops and trace spans, with the same counts.
- The old household id becomes the family group id, so the board cipher's AAD
  still matches and an existing `shared` op opens at epoch 0.
- A device that belonged to a household now sits in its owner's personal group,
  and the old household is a `family` group with its founder still a manager.
- A member with `approve.for` for two subjects has two rows; a grant for a
  subject in another group is impossible at the schema level.
- The last `group.manage` holder cannot be deleted or stripped.
- Console lookup still works after V12, and it does not read `households`.

## Task 1: The `groups` table

- [ ] `V12__groups.sql`: create `groups` (`id`, `name`, `kind`, `type`,
      `owner_account_id`, `created_at`) with both checks and the one-personal-group
      partial unique index.
- [ ] Copy `households` into it with `kind='shared', type='family'` and the same
      `id`, so the board AAD and every sealed op still match; repoint the sixteen
      foreign keys; drop `households`.
- [ ] **Prove:** `V12SchemaTest` asserts the table, both checks and the index.

## Task 2: The rename and the policies

- [ ] Rename `household_id` to `group_id` on every tenant table, board, sync
      and `file_blobs` included.
- [ ] Recreate every policy with `hopa.group_id`; do not edit `pg_policy` text.
- [ ] Rename `household_key_wraps` to `personal_key_wraps`.
- [ ] **Prove:** `V12SchemaTest` lists every policy and its predicate; a tenant
      with no setting reads zero rows.

## Task 3: Personal groups and devices

- [ ] For each account with a member row: create the personal group, a member row
      in it, the founder permissions, and move that account's devices to it.
- [ ] Create no personal key: the account's first device to sign in after the
      upgrade generates it and wraps it for the account's known devices, so V12
      leaves no task sealed under the wrong key in the gap.
- [ ] Statements run with FORCE RLS lifted for the transaction only, then
      restored, as V7/V8/V9 do.
- [ ] **Prove:** a seeded V10 database yields one personal group per account,
      each device in its owner's, and no device left in the family group.

## Task 4: Permissions

- [ ] Surrogate key on `member_permissions`, `subject_member_id`, the seven-value
      catalogue, the two partial unique indexes and the same-group composite FK.
- [ ] Backfill: founders keep `group.manage`; `board.private` holders get
      `approve.for` for every member of the same group without `board.private`.
- [ ] **Prove:** `V12SchemaTest` and a backfill test with a three-member household.

## Task 5: Invariants as triggers

- [ ] One member per personal group, whose account is `owner_account_id`.
- [ ] A device's `group_id` is its member's personal group.
- [ ] The last `group.manage` holder cannot be removed or stripped.
- [ ] Limits: 50 members, 20 shared groups per account, 1 agent member.
- [ ] **Prove:** `GroupInvariantsTest` — each rule has a passing and a refusing case.

## Task 6: Invites, templates, config

- [ ] `group_invites` table with a hashed secret, expiry, kind, accepted by.
- [ ] `spec/groups/templates.v1.json`: family and team, invite kinds, creator and
      agent defaults, `board.write` for every member.
- [ ] Server applies a template at creation and acceptance only.
- [ ] `members.removed_at` and the `(account_id)` index.
- [ ] **Prove:** `TemplateTest` — a team and a family with identical rights behave
      identically; an unknown type is refused.

## Task 7: Admin lookups

- [ ] `db/admin/V7__admin_groups.sql` recreates `admin_resolve_phone`,
      `admin_resolve_group`, `admin_list_devices` and the grants against
      `groups`/`group_id`.
- [ ] **Prove:** `LookupTest` against the admin history still finds a phone.

## Task 8: Console

- [ ] Rename `HouseholdLookup` to `GroupLookup`; labels say "Group".
- [ ] Group page: members with permissions, `pendingKey`, invites by state.
- [ ] Devices listed by personal group; routes renamed once, no aliases.
- [ ] **Prove:** `ConsoleTest` — group page renders, cross-group read is refused,
      an invite secret never appears in HTML.

## Task 9: The rename and board client changes

- [ ] Android (20 files) and sidecar (25 files): `householdId` → `groupId`; the
      account response carries `groupId` (personal) and `personalGroupId`.
- [ ] Board clients send the family group's `groupId` on every `board.*` frame,
      taken from the group row, not from the access token.
- [ ] Board ops are sealed with the group key, and the AAD binds the group id,
      which equals the old household id.
- [ ] Regenerate `spec/` fixtures and `golden.ndjson`.
- [ ] **Prove:** both clients build; the fixture conformance test is green; an
      existing board op on the renamed stack still decrypts.

## Task 10: Rehearsal

- [ ] Dump the Render test stack, restore to a scratch database, run V12, compare
      row counts.
- [ ] Run the full suite against the restored copy.
- [ ] **Prove:** the numbers and the suite result recorded in
      [`B4-groups.md`](../../../evidence/B4-groups.md).
