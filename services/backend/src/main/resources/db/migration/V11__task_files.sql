-- Schema v11: task files, the encrypted blobs a device stores before it hands
-- one to a task (#32 file transfer).
--
-- The server stores the ciphertext only and never reads it. The plaintext
-- columns are the metadata a sender and receiver need, nothing more: the
-- tenant, the member who stored it, the size and the expiry. There is no name
-- and no plaintext hash — those ride inside the sealed task body, for members
-- only. The console shows size and count only.
--
-- A stored file is immutable: the store supports put (insert), open (select)
-- and sweep (delete) and nothing else. FORCE RLS binds the table owner too, so
-- the missing update policy makes "immutable" a database guarantee rather than
-- a comment.
--
-- member_id references members without a cascade: a blob outlives the member
-- who stored it until it expires, and the 24 h sweep is what removes it.

create table file_blobs (
    id uuid primary key,
    household_id uuid not null references households (id) on delete cascade,
    member_id uuid not null references members (id),
    size_bytes int not null check (size_bytes > 0 and size_bytes <= 26214400),
    ciphertext bytea not null,
    created_at timestamptz not null default now(),
    expires_at timestamptz not null
);

-- The sweep walks one tenant's expired rows; the console counts per household.
create index file_blobs_expires_idx on file_blobs (expires_at);
create index file_blobs_household_created_idx on file_blobs (household_id, created_at);

alter table file_blobs enable row level security;
alter table file_blobs force row level security;
create policy file_blobs_select on file_blobs for select
    using (household_id = nullif(current_setting('hopa.household_id', true), '')::uuid);
create policy file_blobs_insert on file_blobs for insert
    with check (household_id = nullif(current_setting('hopa.household_id', true), '')::uuid);
create policy file_blobs_delete on file_blobs for delete
    using (household_id = nullif(current_setting('hopa.household_id', true), '')::uuid);

-- The app role stores, reads and sweeps blobs; there is no update grant, so a
-- stored file cannot be altered by the runtime role either. On a deployment
-- whose runtime role owns the tables (render.yaml) the migration role is that
-- same role and already holds every privilege; the grant covers a separate role.
do $$
begin
    if exists (select from pg_roles where rolname = 'hopa_app') then
        grant select, insert, delete on file_blobs to hopa_app;
    end if;
end
$$;
