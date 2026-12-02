# Backend week 5, slice B: V12, leaving, audit, team template

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (or
> superpowers:subagent-driven-development) to implement this plan task-by-task.
> Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A member can leave and the group key moves past them, the two approval
tables exist, the console shows an audit trail of metadata by trace id, and a
`team` group works with the same rights as a family.

**Architecture:** V12 adds two tenant tables (`task_hops`, `approval_answers`)
and nothing else; `members.removed_at` already exists from V11. Leaving is a
server transaction that tombstones the member and drops that member's wraps,
followed by a device publishing the next epoch's wraps. The audit view is a join
over `task_events`, `task_hops` and `approval_answers` by `trace_id`; there is no
fourth log to keep in step.

**Tech Stack:** Postgres 16 (Flyway), Kotlin 2.4.21, Ktor 3.6.1,
`ktor-server-html-builder`, Testcontainers.

**Spec:** [`../week5.md`](../week5.md) §3–§5.

## Global Constraints

- V12 adds tables only; no column changes to V11's tables beyond indexes.
- Both new tables are tenant tables: RLS enabled and forced, `hopa.group_id`.
- No content in the audit: no body, no card text, no step output.
- A removed member keeps their row (tombstone) so board ops and audit rows resolve.
- Leaving never succeeds when it would leave the group without a manager.
- The server never holds or derives a group key.

## Review Focus

- A removed member's token still works for their personal space and fails for the
  group from the next request.
- Dropping wraps happens in the same transaction as the tombstone, so a wrap
  racing the removal either lands before it and is dropped, or is refused.
- The audit page shows a task's hops and answers with one trace id and renders no
  body, even when a body is present in `task_hops`.
- A team group with identical permissions to a family group behaves identically.

## Task 1: V12

- [ ] `task_hops` and `approval_answers` per [`../week5.md`](../week5.md) §5,
      with forced RLS and both indexes.
- [ ] Grants for the app role: insert and select on `task_hops`; insert and
      select on `approval_answers`; no update, no delete.
- [ ] **Prove:** `V12SchemaTest` — columns, policies, grants, no delete.

## Task 2: Leaving and removal

- [ ] `DELETE /v1/groups/{id}/members/{memberId}`: self, or another member with
      `group.manage`.
- [ ] One transaction: set `removed_at`, delete that member's `scope_key_wraps`
      rows, record the epoch rotation in the audit.
- [ ] Refuse when the caller is the last `group.manage` holder and no successor is
      named; refuse when the group is `personal`.
- [ ] **Prove:** `LeaveGroupTest` — self, removal, last-manager refusal, personal
      group refusal.

## Task 3: Rotation bookkeeping

- [ ] `POST /v1/groups/{id}/scope-keys/rotate` records the new epoch and validates
      that the caller's device held the previous one.
- [ ] All new-epoch wraps land in one transaction, and the epoch becomes current
      only then; a partial publish leaves the old epoch current, and a retry is
      idempotent per device, scope and epoch.
- [ ] A wrap at a stale epoch is refused with `E_CONFLICT`.
- [ ] **Prove:** `RotationBookkeepingTest` — stale wrap refused, epoch state visible
      to a remaining device and invisible to the removed one, and a partial
      publish leaves the old epoch current.

## Task 4: Audit view

- [ ] `GET /v1/groups/{id}/audit?trace=` joins `task_events`, `task_hops` and
      `approval_answers` by task and trace, metadata only.
- [ ] Console page `/console/group/{id}/audit` renders the same, with counts and
      no body.
- [ ] **Prove:** `AuditViewTest` — a fixture with a body in `task_hops` renders no
      part of it, and every row carries its trace id.

## Task 5: Team template

- [ ] `team` in `spec/groups/templates.v1.json`: lead, member, `board.write`,
      `task.ask`, `member.invite`; no "parent/child" words.
- [ ] Server applies it at creation and acceptance only.
- [ ] **Prove:** `TemplateTest` — a team and a family with the same permissions
      produce the same refusals and the same routes.

## Task 6: Evidence

- [ ] Record suite counts, the Gate 2 fixtures and the audit output in
      [`B5-approvals.md`](../../../evidence/B5-approvals.md).
- [ ] Tick only what the recorded output shows.
