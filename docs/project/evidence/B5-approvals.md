# B5 — week-5 approvals-by-permission evidence

Started 2026-12-01 as a skeleton: **it begins unticked.** Spec:
[`../plan/backend/week5.md`](../plan/backend/week5.md) §8. Slice plans:
[`../plan/backend/tasks/week5a.md`](../plan/backend/tasks/week5a.md) (lane A) and
[`../plan/backend/tasks/week5b.md`](../plan/backend/tasks/week5b.md) (lane B).
Design: [`../design/decisions/0032-signed-approval-answers.md`](../../design/decisions/0032-signed-approval-answers.md)
Amendment 1 and [`../design/decisions/0034-groups-personal-space-and-group-agents.md`](../../design/decisions/0034-groups-personal-space-and-group-agents.md).

A box is ticked only when the command or run below produced the evidence quoted
next to it. No evidence, no tick.

## Gate 2 — an approver answers for a subject

| Check | Proves | Where proven | Evidence | Status |
|---|---|---|---|---|
| 2a — a parent approves a child's purchase | `approve.for` routes, the answer verifies, the child's device runs it | on-device run with the group board | `pending` | - [ ] |
| 2b — a team lead approves a member's expense | the `team` template holds the same rights | on-device run | `pending` | - [ ] |
| one trace id per task | ask, answer and execute are joinable | console audit view | `pending` | - [ ] |
| the second allow is `superseded` | two approvers do not run the task twice | `--tests "*ApprovalAnswerTest*"` | `pending` | - [ ] |
| an answer for another group or subject is denied | no replay across spaces | `--tests "*ApprovalAnswerTest*"` | `pending` | - [ ] |

## Boundary

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| the asker sees ack, progress and result only | the run stays in the target's personal space | `--tests "*CrossMemberTaskTest*"` | `pending` | - [ ] |
| an approver sees the card and no history | the permission grants no content access | `--tests "*AuditViewTest*"` | `pending` | - [ ] |
| the audit renders no body | metadata only, even when a body exists | `--tests "*AuditViewTest*"` | `pending` | - [ ] |

## Rotation

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| a removed member holds no new-epoch wrap | leaving cuts them off | `--tests "*GroupRotationTest*"` | `pending` | - [ ] |
| remaining devices read both epochs | old history stays readable | same suite | `pending` | - [ ] |
| a wrap at a stale epoch is refused | no racing wrap lands | `--tests "*RotationBookkeepingTest*"` | `pending` | - [ ] |
| a partial new-epoch publish leaves the old epoch current | a rotating device that dies halfway never strands the group | `--tests "*GroupRotationTest*"` | `pending` | - [ ] |

## Suite

| Check | Proves | Command | Evidence | Status |
|---|---|---|---|---|
| full suite green | week 5 broke nothing from weeks 1–4 | `:test`, counts recorded | `pending` | - [ ] |

## Left open on purpose

- The group agent exists as a limited member row only; its runtime, budget and
  traits are post-beta (ADR-0034 §9).
- If every remaining device is offline, the group cannot read new content until
  one returns. Recorded, not solved.
