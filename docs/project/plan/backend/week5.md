# Week 5 · 13–17 Dec 2026: approvals by permission, tasks between members

Status: **planned.** Written 2026-12-01. Parent:
[`weekly-plan.md`](weekly-plan.md), tracked in
[#32](https://github.com/agents-demo/hopa/issues/32). Design source:
[ADR-0034](../../../design/decisions/0034-groups-personal-space-and-group-agents.md)
with [ADR-0032 Amendment 1](../../../design/decisions/0032-signed-approval-answers.md).
Supersedes the "Family approvals" week in `weekly-plan.md`. Evidence:
[`B5-approvals.md`](../../evidence/B5-approvals.md), which starts unticked.

Week 4 made a group a real space. This week makes a group **useful**: one member
can ask another member's device to do something, and a member holding
`approve.for` for the subject can answer the approval that follows, with a signed
answer, without ever seeing the subject's conversation.

## 1. Goal

A parent's phone approves a purchase raised on a child's phone, and a team lead
approves a member's expense; both answers are signed by the approver's device and
verified by the target's device; the audit shows every hop with its trace id; a
member who leaves cannot read anything sealed after they left.

Exit check: Gate 2, both scenarios, plus the rotation test.

## 2. Non-goals

- **Group keys for the agent.** An `agent` member row exists and is limited to
  one; its runtime, budget and traits are post-beta.
- **Sync v1 and shared group threads.** Week 6.
- **Group-owned devices.** Out of scope.
- **Content in the audit.** Metadata only: who, when, which task, which decision,
  which trace. Never a body, a card's text or a step's output.
- **Server-side approval decisions.** The target device's gate decides; the server
  routes and records.
- **Cross-group anything.** No permission crosses a group boundary.

## 3. Decisions taken

1. **A cross-member task lives in the target's personal space.** Its run, steps
   and history never enter the group. The asker gets `task.ack`,
   `task.progress` and the `task.result` the target chooses to send.
2. **Those three frames are mirrored as ciphertext in the group** (`task_hops`).
   An allow on the asker's side to read the target's task row would break "one
   space per transaction" and widen RLS exactly where ADR-0034 forbids it. The
   server routes the hops and cannot read them.
3. **An approval answer is signed by the approver's device.** ADR-0032's model is
   unchanged; what changes is who the asker accepts. The asker pins each
   answering device's key on first use, by gateway device id.
4. **The question is routed, not broadcast.** `task.needs_approval` goes to the
   subject's devices and to every device of a member holding `approve.for` for
   that subject, in that group. The question names the group and the subject; the
   per-question nonce prevents replay across questions, groups and subjects.
5. **Leaving tombstones the membership and rotates the group key.** The server
   marks `members.removed_at`, drops that member's `scope_key_wraps` rows in one
   transaction and asks a remaining device to publish the next epoch. The server
   never sees the key; it only carries the wraps. The rotating device publishes
   every new-epoch wrap in one request; the server applies them in one
   transaction and only then treats the epoch as current. A partial or failed
   publish leaves the old epoch current and is retried, so no op is sealed at a
   half-distributed epoch.
6. **The last `group.manage` holder cannot leave without handing over.** Same
   invariant as week 4, now reachable by a real endpoint.
7. **The audit is a join, not a new log.** `task_events`, `task_hops` and
   `approval_answers` by `trace_id` are enough for the console view; no fourth
   table that would have to be kept in step.
8. **Reminders are server-timed pushes with no content.** One push per unanswered
   approval before its expiry, then the question expires and the target device
   treats it as deny.
9. **The team template lands with the same defaults as family**, minus the
   "parent/child" invite words: lead, member.

## 4. API additions (spec changes land with their handlers)

| Route | Purpose |
|---|---|
| `POST /v1/groups/{id}/tasks` | `task.create` to a device of another member; requires `task.ask`; the body is sealed with the group key |
| `GET /v1/groups/{id}/tasks/{taskId}/hops?after=` | the mirrored ack/progress/result ciphertext, for the asker |
| `DELETE /v1/groups/{id}/members/{memberId}` | leave (self) or remove (needs `group.manage`); tombstones, drops wraps, opens a new epoch |
| `POST /v1/groups/{id}/scope-keys/rotate` | a remaining device publishes the new epoch's wraps; server checks the caller held the old epoch |
| `GET /v1/groups/{id}/audit` | console-only: task hops and approval answers by trace id, metadata only |

Protocol: `task.needs_approval` carries `groupId`, `subjectMemberId` and the
question's nonce; `task.approval` is the answer frame from an approver's device
to the target's device, carrying the signature from ADR-0032 §3. `task_hops`
frames carry only `{groupId, taskId, seq, kind}`.

## 5. Data model additions (V13)

| Change | Why |
|---|---|
| `task_hops (group_id, task_id, seq, kind, from_device, body, body_hash, created_at)` | the asker's ciphertext view of ack/progress/result; append-only, no update, no delete |
| `approval_answers (id, group_id, task_id, subject_member_id, approver_member_id, approver_device_id, decision, signature, expires_at, answered_at, trace_id)` | who answered what, with the public signature; no card text, no body |
| index `approval_answers (task_id)`; index `task_hops (group_id, task_id, seq)` | the two reads |
| RLS on both, forced, `hopa.group_id` | like every tenant table |

`members.removed_at` already exists from V12. A removed member keeps their row so
board ops and audit rows still resolve.

## 6. Work plan (Sun 13 – Thu 17 Dec)

| Day | Lane A | Lane B |
|---|---|---|
| Sun | `approve.for` resolution; question routing to approvers | `V13__approvals.sql`; leave/remove endpoint |
| Mon | `task.approval` frame, signature verification against pinned keys | rotation endpoint and wrap bookkeeping; epoch audit |
| Tue | cross-member `task.create` + `task_hops` write | hop read route; audit query |
| Wed | expiry, reminder trigger, deny-on-expiry | console audit view; team template |
| Thu | Gate 2 both scenarios, rotation test, evidence | evidence, suite counts, `plan-status` |

## 7. Risks

- **Routing by permission is a fan-out.** A group with many approvers answers
  slowly and can produce two valid answers. First verified allow wins; the second
  is recorded as `superseded`, not as a failure.
- **The hop mirror can be forgotten.** Without it the asker sees nothing and the
  feature looks broken; the test asserts three hops per task, in order, and no
  personal-space rows readable by the asker.
- **Rotation races a write.** A wrap for the new epoch and an op sealed under the
  old one can cross. The route refuses a wrap whose epoch is not current, and the
  op keeps its own epoch; the reader tries both.
- **Key rotation is device work, not server work.** If every remaining device is
  offline, the group cannot read new content until one returns. Recorded, not
  solved. A rotating device that dies halfway leaves the old epoch current; the
  next attempt writes the same wraps again, because a wrap is idempotent per
  device, scope and epoch.
- **Approver privacy.** The card must carry what the step is and why it asks, and
  nothing else. A card that quotes the subject's conversation leaks it.

## 8. Exit check (Thu 17 Dec)

1. **Gate 2a.** A purchase raised on a child's phone reaches the parent's phone,
   is approved there, the child's device runs it, and the audit lists ask, answer
   and execute with one trace id.
2. **Gate 2b.** A team lead approves a member's expense in a `team` group, same
   assertions with the team template.
3. **Rotation.** A removed member's device holds no wrap at the new epoch and its
   pulls return nothing sealed after the removal; remaining devices read both
   epochs.
4. **The boundary holds.** The asker sees ack, progress and result and nothing of
   the target's steps; an approver sees the card and nothing of the subject's
   history.
5. **The suite is green**, with the week-4 baseline plus the new tests, and
   `B5-approvals.md` ticked from recorded output.

## 9. Checklist

### W5.0 Design - Sunday

- [ ] ADR-0032 Amendment 1 reviewed by the client leads
- [ ] the approval question and answer fields written into
      `spec/schemas/gateway.v1.schema.json` and `spec/fixtures/approval-signatures.json`
- [ ] this file and both slices reviewed by the other lane

### W5.1 Approvers - Sunday/Monday

- [ ] `approve.for` resolves to the devices of every holder, in that group
- [ ] a question goes to the subject's devices and the approvers' devices
- [ ] the group agent can never hold `approve.for` (refused at grant time)
- [ ] a grant for a subject in another group is refused

### W5.2 Signed answers - Monday

- [ ] `task.approval` carries the ADR-0032 signature and the group question
- [ ] verification reuses `AnswerCheck`; key pinning is per answering device
- [ ] two valid allows: the first wins, the second is recorded `superseded`
- [ ] expiry and deny-on-expiry; a late answer is `deny(expired)`

### W5.3 Tasks between members - Tuesday

- [ ] `POST /v1/groups/{id}/tasks` requires `task.ask` and seals with the group key
- [ ] the task row lands in the target's personal space, never in the group
- [ ] `task_hops` gets ack, progress and result in order, append-only
- [ ] the asker's hop read returns ciphertext only, and no personal-space rows

### W5.4 Leaving and rotation - Monday/Wednesday

- [ ] leave removes the wraps of the leaving member's devices in one transaction
- [ ] the last `group.manage` holder cannot leave without a successor
- [ ] a remaining device publishes the next epoch; the server carries it unread
- [ ] writes at a stale epoch are refused; reads try the held epochs

### W5.5 Audit and reminders - Wednesday

- [ ] `GET /v1/groups/{id}/audit` lists hops and answers by trace id, metadata only
- [ ] console audit page shows the same, with counts and no content
- [ ] one reminder push per unanswered approval before expiry
- [ ] no content in any audit line, asserted by test

### W5.6 Templates - Wednesday

- [ ] `team` template: lead, member, `board.write`, `task.ask`, `member.invite`
- [ ] `family` template unchanged from week 4
- [ ] a template is applied at creation and acceptance only

### W5.7 Gate 2 and evidence - Thursday

- [ ] Gate 2a recorded with its trace id
- [ ] Gate 2b recorded with its trace id
- [ ] the rotation test recorded
- [ ] [`B5-approvals.md`](../../evidence/B5-approvals.md) ticked from recorded output only

## 10. Rollback

V13 only adds tables and one endpoint; it is forward-only like every migration.
Rolling back the code without the migration leaves two unused tables, which is
safe. Rolling back the migration alone is not attempted: it would drop the audit
rows the week is meant to prove.

## 11. Open decisions

- [ ] Whether an approval answer may come from a device of the subject's own
      account that does not hold `approve.for` (today: only with the permission).
- [ ] How long `task_hops` is kept before the group's history is compacted.
- [ ] Whether the console audit view is per task or per group by default.
- [ ] The recovery code now also covers the account's group-key wraps
      (ADR-0026 Amendment 1); its endpoints and UI land with the later admission
      work, not with this week's rotation.
