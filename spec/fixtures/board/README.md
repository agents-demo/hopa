# Board fixtures

Client-side contracts for the board. The server never reads them: it stores
board ops as ciphertext and orders them. Every client replays the ops it can read
through the same pure reducer, so these files are what keeps the clients in step.

- Schemas: [`../../schemas/board/op.v1.schema.json`](../../schemas/board/op.v1.schema.json)
  (one op, and `$defs/logEntry`: the op plus what the server attests for its seq) and
  [`../../schemas/board/state.v1.schema.json`](../../schemas/board/state.v1.schema.json)
  (the board one device holds).
- Checker: `python tools/checks/check-board-schemas.py` (shape cases, and the board
  cases' log entries, final states and hashes)

## Files

| File | What it is |
| --- | --- |
| [`seed.state.json`](seed.state.json) | Homemind's demo seed (`seedState` in `server/homemind/seed.ts`, branch `feat/homemind` of `ChayaLevi/digitalmate-web`), at the demo clock 2026-11-11 14:30 `Asia/Jerusalem`, in the v1 shape: each item moved into the scope named by its `visibility` (and the field dropped), the group's roster (`group`) cut to `id`, `name`, `nameZh`, `timezone` and members' `id`, `name`, `nameZh`, `permissions`, `hasAccount` (Homemind's `parent` role becomes `board.private`; its other roles hold nothing, D17); the scopes named `shared` and `private` (Homemind's `family` and `parents` visibility, D18); reminders, rules, preferences, shopping and the other non-board parts left out. |
| [`schema-cases.json`](schema-cases.json) | Shape cases: an accepted op of every kind, ops and states that must be refused (each says why), and log entries. |
| `board-*.json` | Behaviour cases for the board reducer, grouped by topic (`create`, `ownership`, `done`, `undo`, `stale`, `scopes`, `visibility`, `split`, `time`, `versioning`). Generated, never edited by hand (see below). |
| `time-zones.json` | The group's clock rules from Homemind's `clock.ts`: local time to instant (daylight-saving gaps and overlaps in five zones), instant to local parts, occurrences of weekly items across clock changes, quiet hours and the evening summary time. |
| `time-reminders.json` | Reminders and escalation: Homemind's scheduler ticked every minute over a board, and every alert it delivered, with its stable key. A client's planner, run over the same board at the same minutes, must deliver exactly these. |
| `time-availability.json` | Availability per scope: conflicts, who is unavailable when (per member and per device), and the items after opening the conflicts. |
| [`cipher/board-cipher.v1.json`](cipher/board-cipher.v1.json) | Board op cipher vectors (ADR-0033 D13): the pinned AAD layout (`"hopa.board.v1"`, then household, scope and op id each as a big-endian u32 length and UTF-8, then the key epoch as a big-endian u32) and sealed bytes, made with Python's `cryptography` package, plus places a ciphertext must not open under. Read by `core/backend` (`BoardCipherTest`). |

## Board cases

Every case starts from `seed.state.json` and has:

- `log`: log entries in seq order (`seq`, `scope`, server-attested `memberId`,
  `fromDevice` and `actorPermissions`, and the decrypted `op`);
- `results`: one per entry the reducer reached, `applied` or `rejected` with a
  `code` (`invalid`, `forbidden`, `not_found`, `stale`, `conflict`);
- `stoppedAt` (optional): the seq of an op with an unknown `kind` or a higher `v`.
  Replay stops there, and no later entry has a result (D15);
- `after`: the state of a device holding `board.private` (both scopes) after the replay;
- `hashes`: `state` for the whole of `after`, `shared` and `private` for
  `after.scopes.shared` and `after.scopes.private`.

A device that holds only `shared` (its member has no `board.private`) replays only the
`shared` entries. It must reach the same `hashes.shared`, with the same results for those
entries. The generator
checks this for every case.

How a reducer applies one entry (the order of the checks decides the code):

1. Stop if `v` is not 1 or `kind` is unknown.
2. Reject as `invalid` a malformed `opId` or `at`, and reject as `conflict` an `opId`
   that is already an activity id in the scope.
3. Run the change against the op's own scope only. The items of the other scope do not
   exist for it (D11), so a reference across scopes, in either direction, is `not_found`
   or `invalid`, never `forbidden`. A create must carry its item id.
4. Take the actor from `memberId` and the time from `at`. Judge the actor's rights by the
   entry's `actorPermissions` (what the server attested when it appended the op, ADR-0033
   Amendment 3), never by the roster: `board-permissions.json` has cases where the two
   differ. Other members are judged by the roster. The new activity's id is the
   `opId`, and each new split part takes the `id` given in the op (D10, D12). A split
   part whose id already exists in the scope is a `conflict`, checked after the
   change's own checks.

A rejected entry leaves the state unchanged. An entry the op schema refuses is always
rejected as `invalid` or stops the replay (the checker enforces this).

**Hash:** lowercase hex SHA-256 of the UTF-8 bytes of canonical JSON. Object keys are
sorted, there is no whitespace, and absent fields are left out. Strings are escaped as
`JSON.stringify` does: `\"`, `\\`, `\b \f \n \r \t`, other control characters as
lowercase `\u00xx`, and everything else as raw UTF-8. Integers are written in decimal.
For these types this is RFC 8785 (JCS). Python's
`json.dumps(v, sort_keys=True, separators=(",", ":"), ensure_ascii=False)` gives the
same bytes.

**Regenerate** (in `ChayaLevi/digitalmate-web`, branch `feat/family-fixtures`; it runs
Homemind's unchanged `applyChange` behind an adapter that applies D10, D11, D12 and D15):

```bash
npx tsx scripts/family-fixtures/generate.mts --out   <hopa>/spec/fixtures/board
npx tsx scripts/family-fixtures/generate.mts --check <hopa>/spec/fixtures/board
```

Each case states the outcome it expects for every step. The generator refuses to write
a case if the core does anything else.

## What the schemas cannot check

These rules need the state, so the reducer enforces them and the board fixtures test
them, not the schema cases:

- a change names the item's current `version`, or it is refused as stale (D8);
- an op in `shared` never references an id that lives in `private`, including
  `parentEventId` and an open `reason.eventId` (D11);
- only a holder of `board.private` creates or owns an item in `private`;
- the actor is the log entry's `memberId`, and the reducer never reads a clock or mints
  an id (D10, D12).

## Capabilities (namespaces)

Capabilities beyond the board (shopping, preferences, rules, ...) write ops in the v2
envelope ([`op.v2.schema.json`](../../schemas/board/op.v2.schema.json)): `v: 2`, the
capability in `ns`, its op version in `nsv`, then the namespace's own fields. Board ops
keep the v1 format. A device keeps each capability's state under `ns` in the scope
partition ([`state.v2.schema.json`](../../schemas/board/state.v2.schema.json)). A
capability writes only its own state and reads only what it declares, so a device that
does not know it keeps its ops aside and applies everything else (amended D15); a newer
`nsv` stops only that capability and those that read it.

## Changing a contract

The files are versioned. Adding a field or an op kind to the board means a new `v`;
adding one to a capability means a new `nsv` for that namespace only. A new capability is
a new `ns`, which older clients keep aside without stopping. A new stored shape means a new
state `schemaVersion` (devices migrate their own stored state).

## Scope helpers

The move cases in `board-visibility.json` (`move-open-task-to-private-narrows-candidates`,
`move-task-owned-by-non-holder-opens-to-holders`, `move-recurring-event-keeps-exceptions`,
`undo-a-move-is-two-undos`) and `derive-busy-event-for-shared` in `board-scopes.json` are
the exact ops a client's scope helpers write: a move is a cancel in the old scope and a
create of a copy in the new one; undoing it is two undos, newest first; a busy event
copies only the times and the unavailable members of a private event into `shared`.
`core/board` (`com.hopa.board.scope`) rebuilds these ops and compares them byte for byte.

## Time cases

The reminder cases replace Homemind's server scheduler with a pure planner on every
device (plan decision D5): reminders are a function of the board, so every device agrees.
An answer to a reminder is a board op (confirm, take, done), so it stops the alerts on
every device; "remind me later" is local to the device that pressed it. Quiet hours,
batching and the backup contact are device settings in v1, so the reminder cases run
without quiet hours and the clock rules are checked on their own in `time-zones.json`.

One finding is pinned on purpose: in a repeated hour (clocks going back), Homemind's
`zonedToUtc` does not always pick the earlier instant its comment promises
(`Asia/Jerusalem` 2026-10-25 01:30 gives 23:30Z, the later one). Clients follow the
fixture, so all of them land on the same instant.
