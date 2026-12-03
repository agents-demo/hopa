-- Schema v12: the tenant becomes a group.
--
-- The old household is a group of kind `shared` and type `family`, with the
-- same id: the board cipher's AAD binds that id, so every sealed row still
-- opens. Every tenant column is renamed `group_id`, and the RLS setting becomes
-- `hopa.group_id`. Row-level security keeps its shape: a transaction acts in
-- one space, and a missing setting still denies.
--
-- `household_key_wraps` keeps its table name until a later migration moves the
-- write path to `scope_key_wraps`; its tenant column and foreign key follow the
-- rename. The table is empty of personal keys here: V12 creates no key.

-- 1. The table. Renaming keeps every foreign key pointed at the same rows.
alter table households rename to groups;

alter table groups
    add column kind text,
    add column type text,
    add column owner_account_id uuid null references accounts (id) on delete set null;

-- The backfills read and write tenant rows. FORCE RLS binds the deploy role
-- that owns the tables, so it is lifted for this transaction only (DDL is
-- transactional) and restored below, as V7/V8/V9 do.
alter table groups no force row level security;
alter table members no force row level security;

update groups set kind = 'shared', type = 'family';

-- The founder is the earliest owner member, whether or not it has an account;
-- a pairing-created founder without an account leaves the shared group's owner
-- null even when a later owner has one.
update groups g
set owner_account_id = founder.account_id
from (
    select distinct on (household_id) household_id as group_id, account_id
    from members
    where role = 'owner'
    order by household_id, created_at, id
) founder
where founder.group_id = g.id;

alter table groups force row level security;
alter table members force row level security;

alter table groups alter column kind set not null;

alter table groups
    add constraint groups_kind_check check (kind in ('personal', 'shared')),
    add constraint groups_type_check check (type in ('family', 'team', 'friends', 'custom')),
    add constraint groups_type_kind_check check (
        (kind = 'personal' and type is null) or (kind = 'shared' and type is not null)
    );

-- Every account has at most one personal space. Shared groups leave the owner
-- nullable (and Postgres admits many nulls in a unique index).
create unique index groups_one_personal_idx on groups (owner_account_id) where kind = 'personal';

-- 2. Every tenant column. The column rename keeps each foreign key, primary key
-- and unique constraint working; the constraint names are renamed below.
alter table members rename column household_id to group_id;
alter table devices rename column household_id to group_id;
alter table pairing_sessions rename column household_id to group_id;
alter table refresh_tokens rename column household_id to group_id;
alter table access_tokens rename column household_id to group_id;
alter table tasks rename column household_id to group_id;
alter table task_events rename column household_id to group_id;
alter table idempotency_keys rename column household_id to group_id;
alter table trace_spans rename column household_id to group_id;
alter table household_key_wraps rename column household_id to group_id;
alter table pending_pairings rename column household_id to group_id;
alter table board_heads rename column household_id to group_id;
alter table board_ops rename column household_id to group_id;
alter table board_cursors rename column household_id to group_id;
alter table scope_key_wraps rename column household_id to group_id;
alter table member_permissions rename column household_id to group_id;
alter table sync_heads rename column household_id to group_id;
alter table sync_ops rename column household_id to group_id;
alter table file_blobs rename column household_id to group_id;

-- Constraint names are generated from the old column, so rename every foreign
-- key and unique constraint that still carries `household_id`. The
-- `household_key_wraps` table name survives; its constraint keeps that prefix.
do $$
declare
    entry record;
begin
    for entry in
        select conrelid::regclass as relation, conname
        from pg_constraint
        where conname like '%household\_id%'
    loop
        execute format(
            'alter table %s rename constraint %I to %I',
            entry.relation,
            entry.conname,
            replace(entry.conname, 'household_id', 'group_id')
        );
    end loop;
end
$$;

-- Tenant-looking index names follow, except the ones whose name carries the
-- surviving `household_key_wraps` table name.
do $$
declare
    entry record;
begin
    for entry in
        select indexname
        from pg_indexes
        where schemaname = 'public' and indexname like '%household%'
    loop
        if entry.indexname like 'household\_key\_wraps%' then
            continue;
        end if;
        execute format(
            'alter index %I rename to %I',
            entry.indexname,
            replace(entry.indexname, 'household', 'group')
        );
    end loop;
end
$$;

-- 3. The tombstone and the account lookup index (V2 already created it).
alter table members add column removed_at timestamptz null;
create index if not exists members_account_idx on members (account_id);

-- 4. Recreate every policy against the renamed column and setting. A policy
-- stores its setting name as a string, so this is not a mechanical column
-- rename: every predicate is built again.
drop policy if exists households_own on groups;
create policy groups_own on groups
    using (id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists members_own on members;
create policy members_own on members
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists devices_own on devices;
create policy devices_own on devices
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists tasks_own on tasks;
create policy tasks_own on tasks
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists task_events_own on task_events;
create policy task_events_own on task_events
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists idempotency_keys_own on idempotency_keys;
create policy idempotency_keys_own on idempotency_keys
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists trace_spans_own on trace_spans;
create policy trace_spans_own on trace_spans
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists access_tokens_presented on access_tokens;
create policy access_tokens_presented on access_tokens for select
    using (token_hash = decode(nullif(current_setting('hopa.token_hash', true), ''), 'hex'));
drop policy if exists access_tokens_tenant_select on access_tokens;
create policy access_tokens_tenant_select on access_tokens for select
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);
drop policy if exists access_tokens_tenant_insert on access_tokens;
create policy access_tokens_tenant_insert on access_tokens for insert
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);
drop policy if exists access_tokens_tenant_delete on access_tokens;
create policy access_tokens_tenant_delete on access_tokens for delete
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists refresh_tokens_presented on refresh_tokens;
create policy refresh_tokens_presented on refresh_tokens for select
    using (token_hash = decode(nullif(current_setting('hopa.token_hash', true), ''), 'hex'));
drop policy if exists refresh_tokens_tenant_select on refresh_tokens;
create policy refresh_tokens_tenant_select on refresh_tokens for select
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);
drop policy if exists refresh_tokens_tenant_insert on refresh_tokens;
create policy refresh_tokens_tenant_insert on refresh_tokens for insert
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);
drop policy if exists refresh_tokens_tenant_update on refresh_tokens;
create policy refresh_tokens_tenant_update on refresh_tokens for update
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists pairing_sessions_presented on pairing_sessions;
create policy pairing_sessions_presented on pairing_sessions for select
    using (code_hash = decode(nullif(current_setting('hopa.token_hash', true), ''), 'hex'));
drop policy if exists pairing_sessions_tenant_select on pairing_sessions;
create policy pairing_sessions_tenant_select on pairing_sessions for select
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);
drop policy if exists pairing_sessions_tenant_insert on pairing_sessions;
create policy pairing_sessions_tenant_insert on pairing_sessions for insert
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);
drop policy if exists pairing_sessions_tenant_update on pairing_sessions;
create policy pairing_sessions_tenant_update on pairing_sessions for update
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

-- The table name survives, so its policy name does too; only the predicate moves.
drop policy if exists household_key_wraps_own on household_key_wraps;
create policy household_key_wraps_own on household_key_wraps
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists pending_pairings_presented_select on pending_pairings;
create policy pending_pairings_presented_select on pending_pairings for select
    using (code_hash = decode(nullif(current_setting('hopa.token_hash', true), ''), 'hex'));
drop policy if exists pending_pairings_tenant_select on pending_pairings;
create policy pending_pairings_tenant_select on pending_pairings for select
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);
drop policy if exists pending_pairings_presented_insert on pending_pairings;
create policy pending_pairings_presented_insert on pending_pairings for insert
    with check (code_hash = decode(nullif(current_setting('hopa.token_hash', true), ''), 'hex'));
drop policy if exists pending_pairings_tenant_insert on pending_pairings;
create policy pending_pairings_tenant_insert on pending_pairings for insert
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);
drop policy if exists pending_pairings_presented_update on pending_pairings;
create policy pending_pairings_presented_update on pending_pairings for update
    using (code_hash = decode(nullif(current_setting('hopa.token_hash', true), ''), 'hex'))
    with check (code_hash = decode(nullif(current_setting('hopa.token_hash', true), ''), 'hex'));
drop policy if exists pending_pairings_tenant_update on pending_pairings;
create policy pending_pairings_tenant_update on pending_pairings for update
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists board_heads_own on board_heads;
create policy board_heads_own on board_heads
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists board_ops_own on board_ops;
create policy board_ops_own on board_ops
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists board_cursors_own on board_cursors;
create policy board_cursors_own on board_cursors
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists scope_key_wraps_own on scope_key_wraps;
create policy scope_key_wraps_own on scope_key_wraps
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists member_permissions_own on member_permissions;
create policy member_permissions_own on member_permissions
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists sync_heads_own on sync_heads;
create policy sync_heads_own on sync_heads
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists sync_ops_own on sync_ops;
create policy sync_ops_own on sync_ops
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

drop policy if exists file_blobs_select on file_blobs;
create policy file_blobs_select on file_blobs for select
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);
drop policy if exists file_blobs_insert on file_blobs;
create policy file_blobs_insert on file_blobs for insert
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);
drop policy if exists file_blobs_delete on file_blobs;
create policy file_blobs_delete on file_blobs for delete
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);
