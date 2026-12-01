-- Schema v10: sync v0, the per-member op log that lets a phone and a PC
-- exchange conversation turns (#32 Phase 2).
--
-- The server stores op bodies as ciphertext only and never reads them. The
-- plaintext columns are metadata: the op kind, the client ids it names, the
-- server-attested actor, a body hash and size, the client's clock reading and
-- the server's own time. `op_id`, `thread_id` and `turn_id` are text because
-- they are client ids (`c-…`, `m-…`), not UUIDs.
--
-- `op_id` is the idempotency key. A client reseals its whole local history with
-- a fresh random IV on every pass, so a retried op is never byte-identical; a
-- retry is a duplicate when the stored row under the same `op_id` names the same
-- `kind`, `thread_id` and `turn_id`. `body_hash` is therefore kept as an
-- integrity and diagnostic column only, never as the duplicate test.
--
-- sync_heads holds the last seq per household; an append locks that row, hands
-- out the next seq and updates it in one tenant transaction, so the seqs of one
-- household have no gap and no duplicate. One counter is shared by every member,
-- so a member reading only its own ops sees the gaps the other members' ops
-- leave; that is a recorded metadata leak, as on the family board.
--
-- The cursor is client-owned (passed as `after=`), so there is no cursor table.
-- A turn is stored once per thread per member: the partial unique index is the
-- guard, and a violation is answered as `E_CONFLICT`, never as a 500. It carries
-- `member_id` because v0's log is per member, so one member can never pre-empt
-- another member's `(thread_id, turn_id)` in the same household.
--
-- from_device and member_id are server-attested. They reference their rows
-- without a cascade: devices are tombstoned, not deleted, and an append-only log
-- must not lose entries when a device goes away.

create table sync_heads (
    household_id uuid primary key references households (id) on delete cascade,
    last_seq bigint not null check (last_seq >= 0)
);

create table sync_ops (
    household_id uuid not null references households (id) on delete cascade,
    seq bigint not null check (seq > 0),
    op_id text not null,
    kind text not null check (kind in ('thread.upsert', 'turn.append')),
    thread_id text not null,
    turn_id text null,
    from_device uuid not null references devices (id),
    member_id uuid not null references members (id),
    body bytea not null,
    body_hash bytea not null check (octet_length(body_hash) = 32), -- SHA-256, integrity only; identity is op_id + names
    size int not null check (size >= 0),
    client_at bigint not null,
    created_at timestamptz not null default now(),
    primary key (household_id, seq),
    unique (household_id, op_id)
);

create unique index sync_ops_turn_idx
    on sync_ops (household_id, member_id, thread_id, turn_id)
    where kind = 'turn.append' and turn_id is not null;

create index sync_ops_pull_idx
    on sync_ops (household_id, member_id, seq);

alter table sync_heads enable row level security;
alter table sync_heads force row level security;
create policy sync_heads_own on sync_heads
    using (household_id = nullif(current_setting('hopa.household_id', true), '')::uuid)
    with check (household_id = nullif(current_setting('hopa.household_id', true), '')::uuid);

alter table sync_ops enable row level security;
alter table sync_ops force row level security;
create policy sync_ops_own on sync_ops
    using (household_id = nullif(current_setting('hopa.household_id', true), '')::uuid)
    with check (household_id = nullif(current_setting('hopa.household_id', true), '')::uuid);

-- The app role only reads and appends the log, and updates the head row. The
-- log has no delete and no update: it is append-only. On a deployment whose
-- runtime role owns the tables (render.yaml) the migration role is that same
-- role and already holds every privilege; the grant covers a separate role.
do $$
begin
    if exists (select from pg_roles where rolname = 'hopa_app') then
        grant select, insert on sync_ops to hopa_app;
        grant select, insert, update on sync_heads to hopa_app;
    end if;
end
$$;
