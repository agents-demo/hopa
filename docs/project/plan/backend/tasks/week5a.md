# Backend week 5, slice A: approvers, signed answers, tasks between members

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (or
> superpowers:subagent-driven-development) to implement this plan task-by-task.
> Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An approval raised on a subject's device reaches every member holding
`approve.for` for that subject, an answer comes back signed by the approver's
device and is verified by the target, and a task asked by another member runs in
the target's personal space while the asker sees only ciphertext hops.

**Architecture:** Resolution and routing are server work; signatures are device
work. `task.needs_approval` fans out to the subject's devices and to the
approvers' devices in the group named by the task. The answer travels as
`task.approval` back to the target's device, which verifies it with ADR-0032's
`AnswerCheck` against a key it pinned itself. A cross-member task's
ack/progress/result are sealed with the group key and mirrored in `task_hops`.

**Tech Stack:** Kotlin 2.4.21, Ktor 3.6.1, Testcontainers, the week-4 membership
and group-key code, ADR-0032's `AnswerCheck` and `spec/fixtures/approval-signatures.json`.

**Spec:** [`../week5.md`](../week5.md) §3–§5 and
[ADR-0032 Amendment 1](../../../../design/decisions/0032-signed-approval-answers.md).

## Global Constraints

- The server never decides an approval. It routes the question, relays the answer
  and records metadata.
- The target device verifies every allow; an unverified allow is a deny.
- The asker never reads the target's task row, steps or history. Only `task_hops`.
- A question's nonce belongs to one question; there is no replay path across
  tasks, groups or subjects.
- `task_hops` are append-only: no update, no delete, the group key is the only
  reader.
- The group agent can never hold `approve.for` and never answers.
- Rotation is device work: the server carries wraps, never a key.

## Review Focus

- A member holding `approve.for` for two subjects answers for both, and a
  question for one subject never routes to the other's approvers.
- A member with `task.ask` but no `approve.for` receives no approval question.
- Two approvers answer at once: one allow wins, the other is `superseded`, and
  the target runs once.
- An answer signed for another question, group or subject is denied.
- The asker's pull of hops returns ciphertext it must decrypt with the group key,
  and no rows from the target's personal space.

## Task 1: Resolve approvers

- [ ] `Approvers.forSubject(groupId, subjectMemberId)` reads `member_permissions`
      for `approve.for` with that subject, joined to live members.
- [ ] Grant-time refusal: `approve.for` is never granted to an `agent` member and
      never for a subject in another group.
- [ ] **Prove:** `ApproverResolutionTest` — two subjects, two holders, one agent,
      one cross-group grant refused.

## Task 2: Route the question

- [ ] `task.needs_approval` fans out to the subject's devices and the approvers'
      devices in the frame's group.
- [ ] The question carries `groupId`, `subjectMemberId` and the nonce; the target
      keeps the mapping.
- [ ] A device of a member without the permission receives nothing.
- [ ] **Prove:** `ApprovalRoutingTest` — three-device group, both directions.

## Task 3: The answer frame

- [ ] `task.approval` relays from an approver's device to the target's device,
      never to the asker and never broadcast.
- [ ] The target verifies with `AnswerCheck`; pinning is per answering device.
- [ ] First verified allow wins; a later one is recorded `superseded`; expired is
      `deny(expired)`.
- [ ] **Prove:** `ApprovalAnswerTest` reuses the shared signature fixtures.

## Task 4: Tasks between members

- [ ] `POST /v1/groups/{id}/tasks` requires `task.ask`, seals with the group key,
      and creates the task in the **target's** personal space.
- [ ] The asker receives `task.ack`, `task.progress` and the chosen `task.result`
      only.
- [ ] **Prove:** `CrossMemberTaskTest` — the task row is in the target's group,
      the asker's tenant cannot read it.

## Task 5: The hop mirror

- [ ] On each ack/progress/result, the target appends a sealed hop to
      `task_hops` under the group key, with its own seq.
- [ ] `GET /v1/groups/{id}/tasks/{taskId}/hops?after=` returns ciphertext,
      membership-checked, no content.
- [ ] **Prove:** `TaskHopTest` — three hops in order, replay of the same hop is
      idempotent, a non-member is refused.

## Task 6: Expiry and reminders

- [ ] A question expires at its `expiresAt`; the target treats it as deny.
- [ ] One reminder push per unanswered question before expiry, metadata only.
- [ ] **Prove:** `ApprovalExpiryTest` with a clock seam.

## Task 7: Rotation coordination

- [ ] After a member leaves, a remaining device publishes every new-epoch wrap
      in one request; the route refuses a wrap at an epoch that is not current or
      one published by a device that does not hold the previous epoch.
- [ ] The server applies the wraps in one transaction and only then treats the
      epoch as current; a failed publish leaves the old epoch current, and a
      retry writes the same wraps (idempotent per device, scope and epoch).
- [ ] Reads return the epoch each op was sealed under; the client tries the
      epochs it holds.
- [ ] **Prove:** `GroupRotationTest` — leave, new epoch, old device refused, a
      remaining device reads both epochs; a failed half-publish leaves the old
      epoch current, and a retry succeeds.

## Task 8: Evidence

- [ ] Record Gate 2a and 2b with their trace ids, and the rotation test, in
      [`B5-approvals.md`](../../../evidence/B5-approvals.md).
- [ ] Tick only what the recorded output shows.
