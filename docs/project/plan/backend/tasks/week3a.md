# Backend week 3, slice A: durable end of life

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (or
> superpowers:subagent-driven-development) to implement this plan task-by-task.
> Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A task that is never acked, or that outlives its deadline, ends in a
named state and its sender learns why; a task delivered before a server restart
is delivered again after it and still runs.

**Architecture:** The task store and router already exist. This slice adds the
end-of-life path. A task past its `deadline_at` is failed by the tenant's next
hello (`deliverPending`), not a global timer, with an `expired` event and
`task.error` (`E_DEADLINE`) to the sender when online. The retry count is
derived from `task_events` rows of kind `deliver`, so three deliveries without
an ack mean `undeliverable`. The terminal guard extends to every relayed frame,
so a late `task.cancel`, `task.result` or `task.error` records its event and
changes nothing. Durability is the store, not the process.

**Tech Stack:** Kotlin 2.4.21, Ktor 3.6.1, Testcontainers (Postgres 16), the
week-1 gateway and week-2 task routing.

**Spec:** [`../week3.md`](../week3.md) §2, §4 and §10.

## Global Constraints

- Expiry is `failed` plus an `expired` event, never a new state; the error code
  is `E_DEADLINE`.
- The retry count is derived from `task_events` rows of kind `deliver`: no
  column, no migration.
- Terminal means terminal for every relayed frame: a late `cancel`, `result` or
  `error` records its event and changes nothing; a refused cancel records
  `cancel.ignored`.
- Expiry and the retry cap are claimed at the tenant's next hello, not by a
  global sweeper (which would be a second tenancy path).

## Review Focus

- A task past its deadline ends `failed` with an `expired` event and the sender
  gets `E_DEADLINE`; after three deliveries without an ack it ends `failed` with
  `undeliverable` and `E_UNDELIVERABLE`.
- A late `task.cancel`, `task.result` or `task.error` on a terminal task records
  its event and never moves the state.
- A queued task delivered before a restart is delivered again after it.
- The sender's `task.error` relay is best-effort: an offline sender has the row
  and its events as the durable record.

## Task 1: Terminal guard

- [x] Extend the terminal guard (`POST_TERMINAL_TYPES`) to every relayed type:
      `cancel`, `result` and `error`, not just `ack` and `progress`.
- [x] A late frame records its event and never moves the state.
- [x] A refused cancel records `cancel.ignored`, legible in the console.
- [x] **Prove:** `TaskTerminalTest` — cancel after `done` and after `failed`,
      result after `cancelled`, error after `done`.

## Task 2: Expiry

- [x] `TaskStore.expireDue(householdId, now)` updates
      `queued|delivered|acked|progress|needs_approval` rows past `deadline_at` to
      `failed` and inserts the `expired` event, in one transaction, returning
      what it closed.
- [x] `TaskRouter.expireDue` relays `task.error` (`E_DEADLINE`) to the sender
      when online.
- [x] Expiry is claimed by the tenant's next hello (`deliverPending`), not a
      global timer.
- [x] The console task page labels a stale non-terminal task "expired, unclaimed"
      without mutating it.
- [x] **Prove:** `TaskExpiryTest` (unit, clock seam), `PgTaskExpiryTest` (row and
      event atomic, RLS on), and a console assertion for the label.

## Task 3: Retry cap

- [x] `TaskStore.deliveryCount(taskId, householdId)` counts `task_events` rows of
      kind `deliver`.
- [x] `deliver` fails the task with `undeliverable` at the fourth attempt instead
      of sending.
- [x] `task.error` (`E_UNDELIVERABLE`) relays to the sender when online, on the
      same best-effort terms as expiry.
- [x] A `deliver` event is written only after a successful send, deduped per
      session, so "three deliveries" means three sessions that carried the frame.
- [x] **Prove:** `TaskRetryTest` — delivered three times, then failed, with three
      `deliver` events, one `undeliverable` event, and the sender's frame.

## Task 4: Restart durability

- [x] A queued task is delivered after the router and store are rebuilt over the
      same Postgres.
- [x] **Prove:** `PgTaskRoutingTest`'s "a queued task survives a restart and is
      delivered on hello" against `PostgresHarness`.

## Task 5: Cancel path (cut first)

- [ ] Android: a Stop action on the running task sends `task.cancel`;
      `RemoteRunRequest.isCancelled` is wired to it.
- [ ] Sidecar: `EngineTaskRunner` stops the turn on the frame.
- [ ] **Prove:** `RemoteTaskCancelTest` and the sidecar's cancel test.
