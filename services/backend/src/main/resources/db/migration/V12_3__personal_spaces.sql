-- Schema v12.3: every account gets a personal space.
--
-- ADR-0034 makes the personal space the device's home: a `kind='personal'`
-- group with one member, the account itself. Devices, their tokens, their
-- pairing sessions and their personal key wrap move there. The old family
-- group keeps its id and its board history; it becomes one shared group among
-- the groups the account may join.
--
-- In-flight work is cancelled first. Delivery looks up pending work under the
-- device's group, and a task queued in the family group can never reach a
-- device that now lives in the personal group. Only non-terminal rows in shared
-- groups whose target device belongs to an account (and therefore moves) are
-- cancelled; terminal history stays, and a task to an account-less device that
-- remains in the shared group is still deliverable and is left alone.
--
-- `household_key_wraps` held the family key. V12.2 copied those rows to
-- `scope_key_wraps` under the board's `shared` scope at epoch 0, so the old
-- rows are deleted and the table is renamed `personal_key_wraps`. It starts
-- empty: no personal key exists until the account's first device creates one.
--
-- The backfills read and write tenant rows as the deploy role that owns them;
-- FORCE RLS would hide the source rows from the migration. DDL is
-- transactional, so every flag is restored before commit, as V7/V8/V9 do.

alter table groups no force row level security;
alter table members no force row level security;
alter table member_permissions no force row level security;
alter table devices no force row level security;
alter table access_tokens no force row level security;
alter table refresh_tokens no force row level security;
alter table pairing_sessions no force row level security;
alter table pending_pairings no force row level security;
alter table tasks no force row level security;
alter table household_key_wraps no force row level security;

-- 1. Drain in-flight work in the shared groups. Every state outside the
-- terminal set is undeliverable once its target device moves to the account's
-- personal group; `needs_approval` is still deliverable, so it must be drained
-- too. A task to an account-less device stays in the shared group with that
-- device, so it is left alone. The count is reported in the migration log.
do $$
declare
    drained integer;
begin
    update tasks t
    set state = 'cancelled', updated_at = now()
    from groups g, devices d, members dm
    where t.group_id = g.id
      and g.kind = 'shared'
      and t.to_device = d.id
      and d.member_id = dm.id
      and dm.account_id is not null
      and t.state not in ('done', 'failed', 'cancelled');
    get diagnostics drained = row_count;
    raise notice 'v12.3 personal spaces: cancelled % in-flight task(s) whose device moved', drained;
end
$$;

-- 2. One personal group per account, derived from the account's earliest live
-- member row. The member row gives the display name and the founder.
create temp table v12_3_accounts on commit drop as
select distinct on (m.account_id)
       m.account_id,
       m.display_name,
       gen_random_uuid() as personal_group_id,
       gen_random_uuid() as personal_member_id
from members m
where m.account_id is not null
  and m.removed_at is null
order by m.account_id, m.created_at, m.id;

insert into groups (id, name, kind, type, owner_account_id)
select personal_group_id, display_name, 'personal', null, account_id
from v12_3_accounts;

insert into members (id, group_id, role, display_name, account_id)
select personal_member_id, personal_group_id, 'owner', display_name, account_id
from v12_3_accounts;

insert into member_permissions (group_id, member_id, permission)
select a.personal_group_id, a.personal_member_id, p.permission
from v12_3_accounts a
cross join (values ('board.private'), ('group.manage')) as p (permission)
on conflict do nothing;

-- 3. Move every device whose member belongs to an account. A device that
-- names an account-less member (a PC-first pairing founder) stays where it is
-- until an account exists for it.
update devices d
set group_id = a.personal_group_id,
    member_id = a.personal_member_id
from members m
join v12_3_accounts a on a.account_id = m.account_id
where d.member_id = m.id;

-- Tokens follow their device. This is a no-op for a device that did not move.
update access_tokens t
set group_id = d.group_id
from devices d
where t.device_id = d.id and t.group_id <> d.group_id;

update refresh_tokens t
set group_id = d.group_id
from devices d
where t.device_id = d.id and t.group_id <> d.group_id;

-- A pairing session joins the group of the member's account; a pending row
-- that was already vouched is remapped the same way. Pre-vouch rows have no
-- group and stay pending for the pairing flow.
update pairing_sessions ps
set group_id = a.personal_group_id,
    member_id = a.personal_member_id
from members m
join v12_3_accounts a on a.account_id = m.account_id
where ps.member_id = m.id;

update pending_pairings pp
set group_id = a.personal_group_id,
    member_id = a.personal_member_id
from members m
join v12_3_accounts a on a.account_id = m.account_id
where pp.group_id is not null
  and pp.member_id = m.id;

-- 4. The family key already lives in `scope_key_wraps` scope `shared` at epoch
-- 0 (V12.2). The old rows are not a personal key, so they go and the table is
-- renamed. `wrapper_device_id` records who made a personal wrap; the rows are
-- empty here, so it starts null.
alter table household_key_wraps rename to personal_key_wraps;
delete from personal_key_wraps;
alter table personal_key_wraps
    add column wrapper_device_id uuid null references devices (id) on delete set null;

do $$
declare
    entry record;
begin
    for entry in
        select conname
        from pg_constraint
        where conrelid = 'personal_key_wraps'::regclass
          and conname like 'household\_key\_wraps%'
    loop
        execute format(
            'alter table personal_key_wraps rename constraint %I to %I',
            entry.conname,
            replace(entry.conname, 'household_key_wraps', 'personal_key_wraps')
        );
    end loop;

    for entry in
        select indexname
        from pg_indexes
        where schemaname = 'public'
          and tablename = 'personal_key_wraps'
          and indexname like 'household%'
    loop
        execute format(
            'alter index %I rename to %I',
            entry.indexname,
            case entry.indexname
                when 'household_key_wraps_household_idx' then 'personal_key_wraps_group_idx'
                else replace(entry.indexname, 'household_key_wraps', 'personal_key_wraps')
            end
        );
    end loop;
end
$$;

drop policy if exists household_key_wraps_own on personal_key_wraps;
create policy personal_key_wraps_own on personal_key_wraps
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

-- 5. The personal-space guards. A check cannot subquery, so the member rule is
-- a trigger. The group check only requires the owner column; the member trigger
-- requires a personal member to be that owner and to be the only member.
alter table groups drop constraint groups_type_kind_check;
alter table groups add constraint groups_type_kind_check check (
    (kind = 'personal' and type is null and owner_account_id is not null)
    or (kind = 'shared' and type is not null)
);

create or replace function personal_space_member_guard() returns trigger
language plpgsql as $$
declare
    target_kind text;
    target_owner uuid;
    other_members integer;
begin
    select g.kind, g.owner_account_id
    into target_kind, target_owner
    from groups g
    where g.id = new.group_id;

    if target_kind = 'personal' then
        if new.account_id is null or new.account_id is distinct from target_owner then
            raise exception 'a personal group member must be its owner account'
                using errcode = '23514';
        end if;
        select count(*) into other_members
        from members m
        where m.group_id = new.group_id and m.id <> new.id;
        if other_members > 0 then
            raise exception 'a personal group must have exactly one member'
                using errcode = '23514';
        end if;
    end if;
    return new;
end
$$;

create trigger personal_space_member_guard
before insert or update on members
for each row execute function personal_space_member_guard();

create or replace function personal_space_device_guard() returns trigger
language plpgsql as $$
declare
    member_group uuid;
    member_account uuid;
    group_kind text;
begin
    select m.group_id, m.account_id
    into member_group, member_account
    from members m
    where m.id = new.member_id;

    if member_group is null then
        raise exception 'a device member must exist' using errcode = '23503';
    end if;
    if member_group <> new.group_id then
        raise exception 'a device must sit in its member''s group' using errcode = '23514';
    end if;
    -- An account-owned device belongs only to that account's personal space;
    -- an account-less pairing founder may live in its own shared group (R51).
    if member_account is not null then
        select g.kind into group_kind from groups g where g.id = new.group_id;
        if group_kind is distinct from 'personal' then
            raise exception 'an account-owned device must sit in its account''s personal group'
                using errcode = '23514';
        end if;
    end if;
    return new;
end
$$;

create trigger personal_space_device_guard
before insert or update of group_id, member_id on devices
for each row execute function personal_space_device_guard();

-- One live membership per (group, account). A duplicate would list the group
-- twice and let one account hold two member rows. Do not fail the migration on
-- data that already has the defect; enforce the invariant everywhere it can be
-- enforced.
do $$
begin
    if not exists (
        select 1
        from members
        where removed_at is null
          and account_id is not null
        group by group_id, account_id
        having count(*) > 1
    ) then
        create unique index if not exists members_group_account_live_idx
            on members (group_id, account_id)
            where removed_at is null and account_id is not null;
    else
        raise notice 'v12.3: duplicate live memberships exist; members_group_account_live_idx not created';
    end if;
end
$$;

alter table groups force row level security;
alter table members force row level security;
alter table member_permissions force row level security;
alter table devices force row level security;
alter table access_tokens force row level security;
alter table refresh_tokens force row level security;
alter table pairing_sessions force row level security;
alter table pending_pairings force row level security;
alter table tasks force row level security;
alter table personal_key_wraps force row level security;
