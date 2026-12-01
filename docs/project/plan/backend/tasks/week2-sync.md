# Sync v0: the per-member op log

> Week 2 backend slice, part of [#32](https://github.com/agents-demo/hopa/issues/32)
> Phase 2. Written before the client work so the wire shape is fixed once.

**Goal.** Two devices of one household member — a phone and a PC — exchange
conversation turns through the backend without any plaintext leaving either
device. The server appends sealed ops to a log, hands out seqs and serves them
back after a client-owned cursor. Merge and rendering stay on the clients; the
server only orders.

## Tables (`V10__sync.sql`)

`sync_heads(household_id uuid pk, last_seq bigint >= 0)` is the household's seq
allocator. An append locks the row (inserting it at 0 when missing), takes the
next seq and updates it in the same tenant transaction, so one household's seqs
have no gap and no duplicate.

`sync_ops` holds one row per op, with `pk (household_id, seq)` and
`unique (household_id, op_id)`:

| column | type | meaning |
|---|---|---|
| `household_id`, `seq` | uuid, bigint | tenant and server order |
| `op_id` | text | client-chosen id, unique per household |
| `kind` | text | `thread.upsert` or `turn.append` |
| `thread_id` | text | client thread id (`c-…`) |
| `turn_id` | text null | client turn id (`m-…`), only on `turn.append` |
| `from_device`, `member_id` | uuid | server-attested actor |
| `body` | bytea | AES-GCM ciphertext the server never reads |
| `body_hash` | bytea | SHA-256 of `body`; integrity and diagnostics, never identity |
| `size`, `client_at` | int, bigint | ciphertext length and the author's clock |
| `created_at` | timestamptz | the server's clock, the merge's authority |

`op_id`, `thread_id` and `turn_id` are `text` on purpose: they are client ids
(`c-…`, `m-…`), not UUIDs. `op_id` is the idempotency key: every client reseals
its whole history with a fresh random IV on each pass, so a retry is never
byte-identical and `body_hash` cannot tell a duplicate from a collision. A retry
is a duplicate when the stored row under the same `op_id` names the same `kind`,
`thread_id` and `turn_id`; anything else under that `op_id` is a conflict. A
partial unique index on
`(household_id, member_id, thread_id, turn_id) where kind = 'turn.append'`
stores a turn once per thread per member — v0's log is per member, so one member
cannot pre-empt another member's turn — and a violation is answered
`E_CONFLICT`, never a 500.
`(household_id, member_id, seq)` serves the pull. Both tables enable and **force**
row level security with the board's household policy, and the log is append-only:
the app role gets `select, insert` on `sync_ops` and no `update` or `delete`.

## Op kinds and sealed payloads

`ct` is AES-256-GCM over canonical JSON under the household key (ADR-0026):
`IV(12) || ciphertext || tag(16)`, so the minimum is 28 bytes. The server treats
it as opaque; it stores the hash and size only to bound and diagnose it, never
to decide a duplicate.

| kind | `turn_id` | plaintext (canonical JSON) |
|---|---|---|
| `thread.upsert` | absent | `{"title":"…","deletedAt":0,"clientAt":0}` |
| `turn.append` | `m-…` | `{"role":"user\|assistant","text":"…","at":0}` |

The row's own columns already name the thread and turn, so the payload never
repeats them: `thread_id` and `turn_id` are server-attested from the envelope's
op, and only the body of the change travels sealed. `clientAt` is the client's
clock reading; the server's `seq` is the ordering authority.

A `thread.upsert` carries the thread's current title (or its tombstone) and
supersedes the previous one; a turn is immutable and lands once per thread.

## Cursor rule

The cursor is **client-owned**: `GET /v1/sync/ops?after=<seq>&limit=<n>`, with
no server cursor table. Each device stores the last seq it applied and passes it
as `after`; `after=0` reads from the start. The seq belongs to the household, so
a member sees gaps where another member appended.

## Gateway notification

After a push with at least one new op, the backend sends one `sync.changed
{seq}` frame, carrying the highest new seq, to every other **online** device of
the same `household_id` and `member_id`; never to the pusher. A batch that is
entirely duplicates sends nothing, because the first push already did. The
frame is server-authored and carries no op: the peer pulls
`GET /v1/sync/ops?after=<its cursor>`. v0 has no FCM wake; an offline device
pulls on reconnect or when it comes to the foreground.

## Merge rule

Server `seq` order is authoritative and the log is append-only. `clientAt` is
advisory — shown in the UI and usable by a client for its own tie-breaks — and
never orders ops on the server, so a clock-skewed device cannot insert an op
before one already stored.

## Tombstones

`thread.upsert` with `deletedAt > 0` is final in v0: a deleted thread stays
deleted and there is no restore. Deleting a thread does not delete its turns;
clients drop them locally and stop appending to the thread.

## Limits

- 100 ops per push, whole batch refused (`E_SCHEMA`) before any write if one op is bad
- 64 KiB ciphertext per op, 28 bytes minimum (IV + tag)
- 256 KiB request body
- pull page 1..200 ops, default and cap 200 (`limit=0` means the 200 default)

## Out of scope in v0

attachments, pins, archive, shared household threads (the log is per member) and
push wake. No server-side merge, no compaction, no per-op ACL beyond the tenant
and member scoping.
