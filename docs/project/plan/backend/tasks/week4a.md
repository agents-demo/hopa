# Backend week 4, slice A: membership, group frames, keys

> **Owner:** Amir. Both week-4 slices are Amir's; the week runs as one sequence,
> not two parallel lanes. See [`../week4.md`](../week4.md) §6.

> **Before Task 1:** run [`week4b.md`](week4b.md) Tasks 1–2 (V12 and the
> mechanical rename) first. They are the base this slice builds on, and they
> land as PR 1. This slice then maps to PRs 2, 3, 5, 6b and 8 — one engineer,
> one sequence.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (or
> superpowers:subagent-driven-development) to implement this plan task-by-task.
> Steps use checkbox (`- [ ]`) syntax for tracking.

**PR mapping (single engineer):**

| Task | PR |
|---|---|
| 1 Membership port | 2 |
| 2 One tenant setter | 2 |
| 3 `groupId` on the envelope | 2 |
| 4 Fan-out by group | 2 |
| 5 Group key wraps | 3 |
| 6 Revocation fans out | 5 |
| 7 Invites and limits | 6b |
| 8 Gate 1 harness | 8 |
| 9 Evidence | 8 |


**Goal:** Every group-scoped request proves membership before it touches a
tenant row, group-scoped frames name their group, a shared group has a content
key the server cannot read, and revoking a device cuts it out of every group in
one transaction.

**Architecture:** The access token still resolves to a device and the account
that owns it; the device's `group_id` is always that account's personal group. A
group-scoped request names a `groupId`, the server resolves
`members(account_id, group_id)` with `removed_at is null`, and only then sets
`hopa.group_id` for the transaction. Group keys reuse ADR-0033's `KeyWrap` under
`scope_key_wraps` with scope `shared`, one row per device and epoch. The board's
`shared` scope uses that same key, so one name (`shared`) covers both the wrap
row and the op.

**Tech Stack:** Kotlin 2.4.21, Ktor 3.6.1, Testcontainers (Postgres 16),
BouncyCastle (`KeyWrap` already exists), the week-1 gateway and week-2 auth.

**Spec:** [`../week4.md`](../week4.md) §3–§5, plus
[ADR-0034](../../../../design/decisions/0034-groups-personal-space-and-group-agents.md).

## Global Constraints

- No route sets a tenant without a membership check. `Database.tenant` is the
  only setter, and the check is the caller's responsibility at every call site.
- Refusal for a group the caller is not a member of is `E_TENANT`, identical for
  a group that does not exist and one that does.
- Frames without `groupId` mean the caller's personal group. Never infer a group
  from `to`, from the body or from the socket.
- The family group keeps the old household id; the board cipher's AAD binds it,
  and a client takes it from the group row, not from its token.
- A `shared` board op carries the group epoch the device holds; the old epoch-0
  rule is dropped, and the family group's key is the old household key at epoch
  0.
- The server never holds an unwrapped group key, never logs a wrap and never
  re-wraps.
- A revoked device loses its personal wrap, every scope wrap and its token
  family in one transaction.
- Spec and fixtures change in the same pull request as the handler.
- The single-user path must keep working: pairing, sync and one task each way.

## Review Focus

- A request naming a group the caller left (a `removed_at` row) is refused, not
  served from the old member row.
- A board append for group B while the token belongs to group A's device lands in
  B only if the account is a member of both, and never mixes rows.
- A frame with an unknown `groupId` and a frame with a foreign one return the
  same error.
- Two wraps for the same device, scope and epoch cannot both exist.
- Revoking a device that held a `private` and a `group` wrap leaves no row in
  either and no live refresh token.

## Task 1: Membership port

- [ ] Add `accountId` to `DeviceIdentity` and resolve it in `PgAuth` from
      `members.account_id`.
- [ ] Add `GroupMembership.memberOf(accountId, groupId): MemberRow?`, excluding
      `removed_at`.
- [ ] Route every handler that takes a `groupId` through it before `db.tenant`.
- [ ] Unit tests: member, non-member, removed member, unknown group, and one
      account in two groups.
- [ ] **Prove:** `GroupMembershipTest`, and `E_TENANT` for each refusal case.

## Task 2: One tenant setter

- [ ] Rename the setting to `hopa.group_id` in `Database`; keep one `tenant`
      entry point.
- [ ] Delete any helper that sets the tenant without the check.
- [ ] Compile the whole module; the compiler is the checklist for missed sites.
- [ ] **Prove:** `./gradlew -p services/backend :test` compiles with no
      `tenant(` call outside the checked path (grep in CI).

## Task 3: `groupId` on the envelope

- [ ] Add `groupId: String?` to `Envelope`; absence means personal.
- [ ] Resolve and check it in the gateway before routing; refuse with `E_TENANT`.
- [ ] Task and board fan-out take the frame's group; sync stays on the token
      group until week 6's shared-group sync work.
- [ ] Update `spec/schemas/gateway.v1.schema.json`, its description, and
      `spec/fixtures/gateway-{v0,board,sync}.json` with a positive and a negative
      vector.
- [ ] **Prove:** `GatewayCodecTest` plus the fixture vectors; a foreign group
      yields `E_TENANT`, not a 404 and not a delivery.

## Task 4: Fan-out by group

- [ ] Task and board fan-out take the frame's group; sync stays on the token
      group until week 6's shared-group sync work.
- [ ] `TaskRouter` records the task under the group it was created in.
- [ ] `DeviceRegistry` gains sessions by group, still excluding the sender.
- [ ] **Prove:** cross-group fan-out test: a device in A never receives a task or
      board frame created in B (sync is deferred to week 6).

## Task 5: Group key wraps

- [ ] Extend `ScopeKeyRules` to scope `shared`: only a device holding the current
      epoch may wrap; the target must be a member's device in that group.
- [ ] Routes `GET`/`PUT /v1/scope-keys/shared?group=` mirroring `private`.
- [ ] State reports the current epoch from wraps and ops.
- [ ] `BoardService` checks the held `shared` epoch for a `shared` op instead of
      requiring epoch 0.
- [ ] **Prove:** `GroupKeyTest` — wrap, read, stale epoch refused, non-member's
      device refused; a backfilled family group's epoch-0 op still opens.

## Task 6: Revocation fans out

- [ ] `PgDevices.revokeDevice` deletes the personal wrap, every
      `scope_key_wraps` row for the device and the token family, in one
      transaction.
- [ ] The refresh path refuses a revoked device even with a live-looking token.
- [ ] **Prove:** `DeviceRevokeTest` covers a device with a `group` and a `private`
      wrap; zero rows remain and the refresh fails.

## Task 7: Invites and limits

- [ ] `POST /v1/groups/{id}/invites` needs `member.invite`; secret returned once,
      stored as a hash, 24 h, single use.
- [ ] `POST /v1/invites/{secret}/accept` creates the member from the template and
      reports `pendingKey`.
- [ ] Limits: 50 members, 20 shared groups per account, 1 agent; the last
      `group.manage` holder cannot be stripped.
- [ ] **Prove:** `InviteTest` (reuse refused, expiry refused, refused without the
      permission) and `GroupLimitsTest`.

## Task 8: Gate 1 harness

- [ ] Extend `TenantIsolationTest` to iterate groups, including one account in
      two groups, across every route and frame.
- [ ] 1,000 attempts, all refused, in CI.
- [ ] **Prove:** the suite's own count printed in the evidence file.

## Task 9: Evidence

- [ ] Record the commands, counts and trace ids in
      [`B4-groups.md`](../../../evidence/B4-groups.md).
- [ ] Tick only what the recorded output shows.
