# Week 4 · 6–10 Dec 2026: groups, a personal space, and the membership check

Status: **implemented** in PRs 1–8, with the integration fixes in PR 9; the
Render test-stack V12 rehearsal and the Android board-client append are the
operator steps pending. Owner: **Amir** for
both slices; the week is single-threaded. Written 2026-12-01. Parent:
[`weekly-plan.md`](weekly-plan.md), tracked in
[#32](https://github.com/agents-demo/hopa/issues/32). Design source:
[ADR-0034](../../../design/decisions/0034-groups-personal-space-and-group-agents.md).
Supersedes the "Households" week in `weekly-plan.md`. Evidence:
[`B4-groups.md`](../../evidence/B4-groups.md), which records the commands and
outputs. Operator summary: [`week4-groups.html`](week4-groups.html) — what
shipped, how it was verified, and the rulings made. Test plan:
[`week4-test.md`](week4-test.md) — automated, manual and console checks.

This week replaces the household with groups. Every account gets one **personal
space** that owns its devices, its conversations and its own tasks; a person may
belong to many **shared** groups (family, team, friends) that hold a board, tasks
between members and one optional agent member. The tenant column, the RLS
setting and every route's membership check change; the single-user path does not,
because it lives in the personal space.

## 1. Goal

A phone and a PC of one account can pair, sync and run a task exactly as they do
today, now inside the account's personal group; a second account can be invited
into a shared group, hold a group key, and be refused everything outside it.

Exit check: Gate 1, the 1,000-attempt **cross-group** suite (including one person
who is in two groups) and ADR-0034's §8 privacy test, plus V12 rehearsed on a
copy of the deployed test stack.

## 2. Non-goals

- **Approvals by permission.** `approve.for` enters the catalogue this week; the
  routing, signed answers and audit land in [week 5](week5.md).
- **Cross-member tasks.** `task.ask` needs the hop mirror; week 5.
- **Sync v1 and shared group threads.** Week 6.
- **The group agent's traits.** One `agent` member row is allowed and counted
  against the limit; its runtime and traits are post-beta.
- **An active-group switcher in the clients.** Android and Windows carry the new
  field and keep showing the personal space; the picker is week 5–6 work.
- **Group-owned devices.** Out of scope (ADR-0034 §2).
- **Renaming the console's URLs for cosmetic reasons.** No aliases, no redirects:
  there are no production users, so routes are renamed once.

## 3. Decisions taken

From ADR-0034, plus the calls this plan makes on top of it:

1. **The migration is the V12 series (`V12`, `V12_1` … `V12_6`)**, because
   `V10__sync.sql` holds sync v0. The admin lookup functions live in a separate
   history and get `db/admin/V7__admin_groups.sql`; without it the console
   lookup breaks quietly after the rename.
2. **Membership is checked before the tenant setting.** Every group-scoped route
   resolves `(accountId, groupId)` through `members`, and only then calls
   `db.tenant(groupId)`. Refusal is `E_TENANT`, never 404: a 404 is an existence
   oracle.
3. **A frame without `groupId` means the caller's personal group.** No connection
   binding, no inference from `to` or from the body. This keeps every week 1–3
   frame working and makes the single-user path the default.
4. **One space per transaction.** No policy reads a list of groups; the token's
   account carries no group at all.
5. **Personal-space invariants are enforced.** A `personal` group has exactly one
   member whose account is `groups.owner_account_id`, and a device's `group_id`
   is its member's personal group. A check constraint cannot subquery, so these
   are triggers plus a service test.
6. **`member_permissions` gets a surrogate key.** `(member_id, permission)` cannot
   hold `approve.for` for several subjects: keep two partial unique indexes and a
   composite FK so a subject is always a member of the same group.
7. **The board keeps working for ordinary members.** `board.write` is granted to
   every member by the family and team templates, because ADR-0033 let any member
   append a `shared` op. A manager may take it away.
8. **Invites are single-use, 24 hours, hashed at rest.** The row stores the
   hash, never the secret; listing returns state only. Accepting creates the
   member with the template's permissions and leaves them **pending key** until a
   device holding the group key wraps it. Pending key is derived, not a column:
   no wrap at the current epoch means pending.
9. **A template is applied at creation and acceptance only.** The server never
   branches on `groups.type` after that.
10. **Removal is a tombstone.** `members.removed_at` lands now so the membership
    check has a place to look; the leave/remove endpoint is week 5.
11. **The cut line, if Wednesday slips:** non-QR invites and the `friends`
    template move to week 5; if the week still runs long, the console group
    pages follow, with the API and console tests staying. Family and team stay.
    The board clients, Gate 1, the privacy test and the rehearsal do not move.
12. **The family group keeps the old household id, and the board changes with
    the rename.** The board cipher's AAD binds that id, so a client takes it from
    its group row, never from its token, whose tenant becomes the personal group
    after V12. `groupId` on `board.*` frames, the group key instead of the
    household key, and the group id in the AAD are part of this week's work next
    to the rename, owned by Amir with the rest of the second slice. This is
    more than a rename.
13. **The old household key becomes the family group's key at epoch 0.** Every
    existing `shared` op carries `key_epoch = 0`, and a new group is also created
    at epoch 0. V12 creates no personal key: the account's first device to sign
    in generates it and wraps it for the account's known devices; until then a
    device queues its personal-space sends locally rather than sealing them under
    a group key.

## 4. API additions (spec changes land with their handlers)

| Route | Purpose |
|---|---|
| `GET /v1/groups` | the caller account's groups: id, kind, type, name, member count, the caller's permissions |
| `POST /v1/groups` | create a `shared` group from a template; the creator gets the template's permissions |
| `GET /v1/groups/{id}` | group metadata and the caller's permissions; `E_TENANT` if not a member |
| `GET /v1/groups/{id}/members` | members with permissions, `pendingKey`, and presence only when the caller holds `presence.see` |
| `PUT /v1/groups/{id}/members/{memberId}/permissions` | set a member's permissions; adds `subjectMemberId` for `approve.for`; never leaves the group without a `group.manage` holder |
| `POST /v1/groups/{id}/invites` | create an invite (requires `member.invite`); the secret is returned once |
| `GET /v1/groups/{id}/invites` | invite state only: kind, created by, expiry, accepted by; never the secret |
| `POST /v1/invites/{secret}/accept` | accept as the signed-in account; creates the member from the template |
| `GET /v1/scope-keys/shared?group={id}` | current epoch and this device's wrap for scope `shared` |
| `PUT /v1/scope-keys/shared` | write a wrap for scope `shared`, same rules as `private` |

Protocol: the envelope gains `groupId: String?`. Group-scoped frames honour it;
a frame naming a group the caller is not a member of is refused with
`E_TENANT` **before** any database work. `spec/schemas/gateway.v1.schema.json`,
its description ("household_id is deliberately absent"), and the fixtures in
`spec/fixtures/gateway-{v0,board,sync}.json` change in the same pull request, and
gain a negative case.

## 5. Data model additions (V12 series)

The changes below are split across `V12` (the rename), `V12_1` (account
membership), `V12_2` (the shared scope key), `V12_3` (personal spaces),
`V12_4` (revoke fan-out), `V12_5` (permissions) and `V12_6` (invites and
limits).

| Change | Why |
|---|---|
| `households` → `groups`, plus `kind` (`personal`/`shared`), `type` (`family`/`team`/`friends`/`custom`, null for personal), `owner_account_id` | the tenant becomes a group; a personal group names its account |
| `household_id` → `group_id` on members, devices, pairing_sessions, refresh_tokens, access_tokens, tasks, task_events, idempotency_keys, trace_spans, pending_pairings, board_heads, board_ops, board_cursors, scope_key_wraps, sync_heads, sync_ops, file_blobs | one tenant column, one name |
| every RLS policy recreated with `current_setting('hopa.group_id')` | the setting is renamed with the column |
| `household_key_wraps` → `personal_key_wraps` | ADR-0026 Amendment 1: the household key is the personal-space key |
| `member_permissions`: surrogate `id`, `subject_member_id`, catalogue of 7, two partial unique indexes, composite same-group FK | `approve.for` needs a subject; nothing grants across groups |
| `members.removed_at`, index on `(account_id)` | tombstones for leave; membership lookups |
| `group_invites` | single-use invites with a hashed secret |
| `scope_key_wraps.scope` check becomes `('private', 'shared')` | the group key lives here per epoch, under the board's own scope name |
| unique index `members (group_id, id)` | the composite FK above needs it |
| triggers: one member per personal group; a device sits in its member's personal group; the last `group.manage` holder cannot be removed; 50 members, 20 shared groups per account, 1 agent | invariants a check cannot express |

Backfill:

1. every existing household becomes a `shared` group with `type='family'`, and
   its founder keeps `group.manage`;
2. every account with a member row gets a `personal` group, and that account's
   devices move into it with `member_id` set to the account's member row there;
3. existing `tasks`, `task_events`, `sync_*` and board rows stay in the old
   household's history, which is now a shared group;
4. the old household key becomes that group's key at **epoch 0** in
   `scope_key_wraps` scope `shared`, matching every existing `shared` op and
   W4.6's new groups; the V12_3 personal-space step creates no personal key, so
   each account's first device after the upgrade generates it and wraps it for
   the account's known devices, and until then a device queues personal-space
   sends locally;
5. today's `board.private` holders get `approve.for` for every member of the same
   group without `board.private` ("parents approve", preserved).

## 6. Work plan (Sun 6 – Thu 10 Dec)

Both slices are Amir's, so the week is one single-engineer sequence: eight PRs
in the order below, not two lanes. The order is forced. PR 1 renames the schema
and the wire before anything depends on the new names; PR 4 is the switch that
moves devices into personal spaces; nothing merges out of order before it.
PR 5 may run in parallel with PR 6 once PR 4 is green.

| PR | Branch | Work | Gate |
|---|---|---|---|
| **1** | `week4/pr1-rename` | `V12__groups_rename.sql`: `households` → `groups` (`kind`, `type`, `owner_account_id`), every tenant column `household_id` → `group_id`, every policy recreated for `hopa.group_id`, `db/admin/V7`; one mechanical rename across the backend, sidecar, Android and `spec/` | `V12SchemaTest`; the suite compiles and is green with no behaviour change |
| **2** | `week4/pr2-membership` | `V12_1__account_membership.sql`; `DeviceIdentity.accountId`, `GroupMembership.memberOf`, `GroupAccess` before every tenant; envelope `groupId` and group-scoped fan-out; `GET/POST /v1/groups`, `GET /v1/groups/{id}` | membership, codec, fan-out and group-route tests; a foreign group is `E_TENANT` |
| **3** | `week4/pr3-shared-key` | `V12_2__shared_scope.sql`; `scope_key_wraps` scope `shared`, scope-key routes and the `BoardService` epoch check; board clients send the family group's `groupId`, seal with the group key and bind the group id in the AAD | key, epoch, board-client and family-board tests; an existing epoch-0 op still opens |
| **4** | `week4/pr4-personal-spaces` | `V12_3__personal_spaces.sql`: one personal group per account, devices and tokens moved, `household_key_wraps` → `personal_key_wraps`, personal-group invariants; sign-up and pairing create the personal space; first-device personal-key bootstrap | personal-space, sign-up, pairing and single-user tests; the switch lands |
| **5** | `week4/pr5-revoke` | `V12_4__revoke_scope_wraps.sql`; revoking a device deletes its personal wrap, every scope wrap and its token family in one transaction; refresh refusal | `DeviceRevokeTest` with a device holding both a private and a shared wrap |
| **6a** | `week4/pr6a-permissions` | `V12_5__permissions.sql`: permission catalogue, `approve.for` subject, surrogate key, same-group foreign keys, founder/parent backfill; templates; members and permissions routes; `POST /v1/groups` template application | invariant, template, permission-rule and member tests |
| **6b** | `week4/pr6b-invites-limits` | `V12_6__invites_limits.sql`: single-use 24 h hashed invites, `pendingKey`, 50-member / 20-group / one-agent limits, last-manager guard | invite, limit and pending-key tests |
| **7** | `week4/pr7-console` | console group pages: list, group page, members with permissions and `pendingKey`, invites by state, devices by personal group; labels say "Group", routes renamed once | console tests; no invite secret in HTML; cross-group read refused |
| **8** | `week4/pr8-gate` | Gate 1 (`GroupIsolationTest`, 1,000 attempts including one account in two groups), `PrivacyBoundaryTest` with the dump check, the V12 rehearsal script, full suite and `B4-groups.md` | both boundary suites green, the full suite green, the rehearsal recorded; Render-dump rehearsal left for the operator if the dump is unavailable |

The §3.11 cut line applies in that order. PR 6 may split into 6a/6b as shown;
invites and limits are the part that moves first. The board client changes
cannot move out of PR 3 — without them the family board lands in the personal
space and finds no board. Neither can PR 8's Gate 1, privacy test or rehearsal.
Start the Render dump and restore on Wednesday evening so Thursday has a
rehearsal result to record; when the dump is not reachable, the local synthetic
run proves the script and the Render row stays open.

## 7. Risks

- **The rename is the week.** 934 mentions in `services/backend/src`, 20 Android
  files, 25 Windows/sidecar files, 68 in `spec/openapi/backend.v1.yaml`. One
  mechanical commit, no behaviour change, suite green before anything else lands.
- **A frame can name a group.** That reverses a deliberate protocol decision, so
  the membership check is the only barrier. Negative fixtures and the two-group
  case in Gate 1 are not optional.
- **The board's owner is affected.** PR #226 (family W2 screens) is open, and V12
  renames the board tables. Merge #226 first. The board clients also need the
  family group's id from the group row, the group key and the AAD id in the same
  ship; a client that sends no `groupId` lands in the personal space, which has
  no board. Owner: Amir (both slices).
- **Admin functions live outside the main history.** Miss `db/admin/V7` and the
  console lookup dies quietly after the rename.
- **Triggers run under forced RLS.** A trigger that reads another tenant's row
  fails; every invariant trigger must be written for the row it is given.
- **Week 4 is the heaviest week, now single-engineer.** Both slices are Amir's,
  so the former lane B no longer runs in parallel. The cut line in §3.11 is the
  only slack.

## 8. Exit check (Thu 10 Dec)

1. **Gate 1.** 1,000 cross-group attempts refused across every route and frame,
   including one account that belongs to two groups. In CI, not by hand.
2. **Privacy test (ADR-0034 §8).** A member with every permission in group A
   requests another member's personal space and group B through every route and
   frame: `E_TENANT` or ciphertext it cannot unwrap, and a dump finds no
   plaintext.
3. **Migration rehearsal.** The V12 series runs to completion on a restored
   copy of the Render test stack: row counts preserved, one personal group per
   account, devices moved, permissions backfilled, and the full suite green
   against the copy.
4. **The suite is green.** The week-2 baseline was 66 suites and 409 tests; the
   new tests join it; only the two pre-existing `BoardScene` skips remain.
5. **The single-user path still works.** Pairing, sync and one task each way on
   the renamed stack, because the single-user path is what this week must not
   break.

## 9. Checklist

### W4.0 Design and review - before Sunday

- [ ] ADR-0034 `accepted` after review (Chaya for the board parts)
- [ ] `spec/groups/templates.v1.json` merged, with the `board.write` default for
      family and team
- [ ] `spec/openapi/backend.v1.yaml`, the gateway schema and the three fixtures
      describe `groupId`, including the refusal case
- [ ] This file and both task slices reviewed before execution

### W4.1 V12 migration - Sunday

- [ ] `V12__groups.sql`: `groups`, the column rename, every policy recreated with
      `hopa.group_id`
- [ ] personal groups per account; devices moved; `personal_key_wraps` renamed
- [ ] `member_permissions` surrogate key, catalog, subject, two partial unique
      indexes, same-group FK
- [ ] `members.removed_at`, `group_invites`, `scope_key_wraps` scope `shared`
- [ ] the four invariant triggers
- [ ] backfill steps 1–5, with the old key at **epoch 0** for the family group and
      the household id kept as the family group id
- [ ] `db/admin/V7__admin_groups.sql` recreates the lookup functions
- [ ] `V12SchemaTest` asserts columns, policies, indexes and the backfill
- [ ] rehearsal on a restored copy of the test stack, recorded in the evidence file

### W4.2 Mechanical rename - Sunday/Monday

- [ ] backend `main` and `test` compile against `group_id`; no `household` left
      except historical docs
- [ ] Android, sidecar and Windows compile; `householdId` gone from the wire types
- [ ] `spec/` fixtures and `golden.ndjson` regenerated
- [ ] no behaviour change in the commit that does it

### W4.3 Membership check - Monday

- [ ] `GroupMembership.memberOf(accountId, groupId)` reads `members`, excluding
      `removed_at`
- [ ] `DeviceIdentity` carries `accountId`
- [ ] `Database.tenant` is the only tenant setter and every call site is behind
      the check
- [ ] refusal is `E_TENANT` for a known and an unknown group alike

### W4.4 Personal spaces - Monday

- [ ] sign-up creates the account's personal group, its member row and the
      founder permissions in one transaction
- [ ] pairing binds a device to the vouching account's personal group
- [ ] a device can never be created outside its member's personal group
- [ ] the account's first device to sign in after V12 generates the personal key
      and wraps it for the account's known devices; until then personal-space
      sends queue on the device and are never sealed with a group key

### W4.5 Group frames - Tuesday

- [ ] envelope `groupId` is optional; absent means personal
- [ ] task, board and sync fan-out use the frame's group
- [ ] a foreign `groupId` is refused before any query, with `E_TENANT`
- [ ] no route infers a group from `to` or from the body

### W4.6 Group key - Tuesday

- [ ] scope `shared` wraps: write, read, epoch state, same rules as `private`
- [ ] `GET`/`PUT /v1/scope-keys/shared`
- [ ] a group is created with a key at epoch 0 by the creator's device, and the
      old household key backfills the family group at epoch 0
- [ ] `BoardService` checks the held `shared` epoch for a `shared` op; the epoch-0
      rule is dropped
- [ ] the server never holds an unwrapped group key

### W4.6b Board clients - Wednesday

- [ ] sidecar and Android send the family group's `groupId` on every `board.*`
      frame, taken from the group row, not from the access token
- [ ] board ops are sealed with the group key instead of the household key
- [ ] the board cipher's AAD binds the group id, which equals the old household id
- [ ] an existing board op on the renamed stack still decrypts

### W4.7 Revocation fans out - Tuesday

- [ ] revoking a device deletes its personal wrap, every `scope_key_wraps` row
      and its token family, in one transaction
- [ ] a revoked device's refresh is refused and it receives no new wrap
- [ ] `DeviceRevokeTest` covers a device that held both a group and a private wrap

### W4.8 Invites, members, limits - Wednesday

- [ ] create an invite (single use, 24 h, hashed); listing never returns a secret
- [ ] accept creates the member from the template and reports `pendingKey`
- [ ] a wrap for the newcomer moves them out of pending key
- [ ] limits enforced: 50 members, 20 shared groups, 1 agent
- [ ] the last `group.manage` holder cannot be removed or stripped

### W4.9 Console - Wednesday

- [ ] group list, group page, members with permissions and `pendingKey`
- [ ] invites listed by state, never by secret
- [ ] devices grouped by their personal group
- [ ] labels say "Group"; routes are renamed once, with no aliases

### W4.10 Gate 1 and evidence - Thursday

- [x] `GroupIsolationTest`: 1,000 attempts, including one account in two groups (evidence: `B4-groups.md` Gate 1)
- [x] `PrivacyBoundaryTest`: every route and frame, plus the dump check (evidence: `B4-groups.md` Privacy)
- [x] the full suite green; counts recorded (evidence: `B4-groups.md`, 93 suites / 538 tests / 2 pre-existing skips)
- [x] [`B4-groups.md`](../../evidence/B4-groups.md) ticked from recorded output only (evidence: the file's command + output cells)
- [x] `plan-status` reports this week (evidence: `B4-groups.md`, recorded plan-status block)

## 10. Rollback

Flyway is forward-only and the Render test stack holds data, so the V12 series
has no in-place undo. Before the merge: take a dump of the test stack, run the
series against a restored copy, and keep the dump until the week's exit check
passes. A failed series is restored from the dump, not reversed. Both clients
ship together; there are no production users, and no compatibility path is kept
for `household`.

## 11. Open decisions

- [ ] Which invite kinds the family template ships with ("parent", "child",
      "member"), and their default permissions. Chaya (board) answers this one;
      the board screens depend on it.
- [ ] Whether the console may show a group's member list to an admin without an
      access-log line, as it does for phone numbers.
- [ ] Where the active-group switcher lives on Android and Windows (week 5–6).
