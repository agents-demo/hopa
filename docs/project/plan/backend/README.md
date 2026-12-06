# Backend development plan

Status: **weeks 1–3 implemented, weeks 4–5 planned on ADR-0034.** Written
2026-11-15, updated 2026-12-03. Owner: Amir. Batya has moved on, so week 4's two
slices are both Amir's and the week is single-threaded.

The eight-week scope and the gates live in
[`weekly-plan.md`](weekly-plan.md). Week 4 is single-engineer; the earlier
two-lane split is historical. This folder is the execution side of that plan:
one file per week, written before the week starts and ticked with evidence as it
lands.

| Week | File | Status |
|---|---|---|
| 1 · 15–19 Nov | [`week1.md`](week1.md) | implemented (evidence: [`B1-gateway.md`](../../evidence/B1-gateway.md)) |
| 2 · 22–26 Nov | [`week2.md`](week2.md) | implemented (evidence: [`B2-accounts.md`](../../evidence/B2-accounts.md)) |
| 3 · 29 Nov–3 Dec | [`week3.md`](week3.md) | implemented (evidence: [`B3-tasks.md`](../../evidence/B3-tasks.md)) |
| 4 · 6–10 Dec | [`week4.md`](week4.md) | implemented; Render-dump rehearsal and Android append pending (evidence: [`B4-groups.md`](../../evidence/B4-groups.md)) |
| 5 · 13–17 Dec | [`week5.md`](week5.md) | planned (evidence: [`B5-approvals.md`](../../evidence/B5-approvals.md)) |
| — | [`pairing-and-console-design.md`](pairing-and-console-design.md) | implemented 2026-12-01 |

Week 1's own §12 checklist was never ticked after execution; `B1-gateway.md` is
its record. Week 2's checklist is complete (23/23).

Executable slices: [`tasks/week1.md`](tasks/week1.md) is slice A (contracts,
skeleton, codec, mock clients); [`tasks/week1b.md`](tasks/week1b.md) is slice B
(Postgres, RLS, pairing, wake, traces, Render deploy). Week 2's slices are
[`tasks/week2a.md`](tasks/week2a.md) (key model, admission, diag, sidecar) and
[`tasks/week2b.md`](tasks/week2b.md) (accounts, console, Android); sync v0 has
its own slice in [`tasks/week2-sync.md`](tasks/week2-sync.md). Design source for week 2:
[`docs/superpowers/specs/2026-11-22-pairing-accounts-design.md`](../../../superpowers/specs/2026-11-22-pairing-accounts-design.md).

Week 3's slices are [`tasks/week3a.md`](tasks/week3a.md) (durable end of life)
and [`tasks/week3b.md`](tasks/week3b.md) (files, console, docs). Week 4's slices
are [`tasks/week4a.md`](tasks/week4a.md) (membership, group frames, keys) and
[`tasks/week4b.md`](tasks/week4b.md) (V12, permissions, console, board clients);
both are Amir's and run in sequence. Week 5's are
[`tasks/week5a.md`](tasks/week5a.md) (approvers, signed answers, cross-member
tasks) and [`tasks/week5b.md`](tasks/week5b.md) (V13, leaving, audit, team
template). Design source for weeks 4–5:
[`docs/design/decisions/0034-groups-personal-space-and-group-agents.md`](../../../design/decisions/0034-groups-personal-space-and-group-agents.md).

Count a week with:

```bash
python tools/scripts/plan-status.py --plan docs/project/plan/backend
```

Rules, unchanged from the other plans:

- A box is ticked only when the behaviour exists **and** an artifact proves it
  (PR, CI run, test name, deployed trace id). No evidence, no tick.
- `spec/` changes and their handlers land in the same pull request.
- A week that misses its exit check carries the gap into the next week instead
  of lowering the check.

## Tracking

The RFC for all eight weeks is
[agents-demo/hopa#32](https://github.com/agents-demo/hopa/issues/32). Each weekly
pull request carries `Part of #32` and ticks its row there.
