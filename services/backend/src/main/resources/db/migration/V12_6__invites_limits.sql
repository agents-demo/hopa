-- Schema v12.6: invites and the membership limits.
--
-- An invite is a capability: the secret exists once in the response that
-- creates it, and only its SHA-256 is stored. Acceptance happens before the
-- caller knows which group the secret names, so the table has two SELECT
-- branches: the group tenant (for listing and acceptance) and the presented
-- hash (`hopa.invite_hash`, set only by `Database.invite`). The presented-hash
-- branch is SELECT-only; nothing may read an invite by hash and write it in the
-- same statement.
--
-- The limits are triggers because a CHECK cannot subquery. They run under
-- forced RLS: the member guards read only the group in `hopa.group_id`; the
-- shared-group guard is the one account-wide rule and reads the account's own
-- member rows through V12.1's `members_account` SELECT policy, which it enables
-- for the length of its count.

create table group_invites (
    id uuid primary key default gen_random_uuid(),
    group_id uuid not null references groups (id) on delete cascade,
    kind text not null,
    secret_hash bytea not null unique,
    created_by_member_id uuid not null,
    expires_at timestamptz not null,
    accepted_at timestamptz null,
    accepted_by_account_id uuid null references accounts (id) on delete set null,
    created_at timestamptz not null default now(),
    constraint group_invites_kind_check check (kind <> ''),
    -- An account erase sets `accepted_by_account_id` null through the foreign
    -- key; the invite stays used, so only the reverse direction is forbidden.
    constraint group_invites_accepted_check check (
        accepted_at is not null or accepted_by_account_id is null
    ),
    constraint group_invites_creator_fk
        foreign key (group_id, created_by_member_id) references members (group_id, id)
        on delete cascade
);
create index group_invites_group_idx on group_invites (group_id, created_at);

alter table group_invites enable row level security;
alter table group_invites force row level security;

drop policy if exists group_invites_own on group_invites;
create policy group_invites_own on group_invites
    using (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid)
    with check (group_id = nullif(current_setting('hopa.group_id', true), '')::uuid);

-- The presented-hash branch. `Database.invite` is the only caller that sets
-- the setting; unset it is null and this branch matches nothing.
drop policy if exists group_invites_presented on group_invites;
create policy group_invites_presented on group_invites for select
    using (secret_hash = decode(nullif(current_setting('hopa.invite_hash', true), ''), 'hex'));

-- The app role gets no DELETE on invites: a used or expired row stays as state.
do $$
begin
    if exists (select from pg_roles where rolname = 'hopa_app') then
        grant select, insert, update on group_invites to hopa_app;
    end if;
end
$$;

-- 1. At most 50 live members in a shared group. The row being inserted is not
-- in the table yet, so the count is the existing live members.
create or replace function group_member_limit_guard() returns trigger
language plpgsql as $$
declare
    live_members integer;
    target_kind text;
begin
    if new.removed_at is not null then
        return new;
    end if;
    if tg_op = 'UPDATE' then
        if old.removed_at is null and old.group_id = new.group_id then
            return new;
        end if;
    end if;

    select kind into target_kind from groups where id = new.group_id;
    if target_kind = 'shared' then
        select count(*) into live_members
        from members m
        where m.group_id = new.group_id
          and m.removed_at is null
          and m.id <> new.id;
        if live_members >= 50 then
            raise exception 'a shared group holds at most 50 members'
                using errcode = 'P0001';
        end if;
    end if;
    return new;
end
$$;

create trigger group_member_limit_guard
before insert or update on members
for each row execute function group_member_limit_guard();

-- 2. At most 20 shared groups per account. The account policy (V12.1) makes
-- the account's member rows visible while `hopa.account_id` is set; each
-- candidate group's own tenant then answers whether it is shared. The personal
-- space is not counted, so an account with no personal row is still capped.
-- V12.1's policy is SELECT-only and already scoped to the account's rows.
create or replace function group_shared_limit_guard() returns trigger
language plpgsql as $$
declare
    previous_account text;
    previous_group text;
    shared_groups integer := 0;
    candidate record;
begin
    if new.account_id is null or new.removed_at is not null then
        return new;
    end if;
    if tg_op = 'UPDATE' then
        if old.removed_at is null and old.account_id is not distinct from new.account_id then
            return new;
        end if;
    end if;

    previous_account := coalesce(current_setting('hopa.account_id', true), '');
    previous_group := coalesce(current_setting('hopa.group_id', true), '');
    perform set_config('hopa.account_id', new.account_id::text, true);

    for candidate in
        select distinct m.group_id
        from members m
        where m.account_id = new.account_id
          and m.removed_at is null
          and m.id <> new.id
    loop
        perform set_config('hopa.group_id', candidate.group_id::text, true);
        if exists (
            select 1 from groups g
            where g.id = candidate.group_id and g.kind = 'shared'
        ) then
            shared_groups := shared_groups + 1;
        end if;
    end loop;

    perform set_config('hopa.group_id', previous_group, true);
    perform set_config('hopa.account_id', previous_account, true);

    if shared_groups >= 20 then
        raise exception 'an account joins at most 20 shared groups'
            using errcode = 'P0001';
    end if;
    return new;
end
$$;

create trigger group_shared_limit_guard
before insert or update on members
for each row execute function group_shared_limit_guard();

-- 3. At most one agent member per group. Week 4 has no agent-admission route,
-- so this is the invariant the later runtime will inherit.
create or replace function group_agent_limit_guard() returns trigger
language plpgsql as $$
declare
    agents integer;
begin
    if new.kind <> 'agent' or new.removed_at is not null then
        return new;
    end if;
    if tg_op = 'UPDATE' then
        if old.kind = 'agent' and old.removed_at is null and old.group_id = new.group_id then
            return new;
        end if;
    end if;

    select count(*) into agents
    from members m
    where m.group_id = new.group_id
      and m.kind = 'agent'
      and m.removed_at is null
      and m.id <> new.id;
    if agents >= 1 then
        raise exception 'a group admits at most one agent'
            using errcode = 'P0001';
    end if;
    return new;
end
$$;

create trigger group_agent_limit_guard
before insert or update on members
for each row execute function group_agent_limit_guard();

-- 4. Removing the last `group.manage` holder is refused. Stripping the grant is
-- already refused by `PermissionRules` in the same transaction; this guard also
-- covers the tombstone, which no permission change passes through.
create or replace function group_last_manager_guard() returns trigger
language plpgsql as $$
declare
    remaining integer;
begin
    if tg_op <> 'UPDATE' then
        return new;
    end if;
    if new.removed_at is null or old.removed_at is not null then
        return new;
    end if;
    if not exists (
        select 1 from member_permissions p
        where p.group_id = new.group_id
          and p.member_id = new.id
          and p.permission = 'group.manage'
    ) then
        return new;
    end if;

    select count(distinct m.id) into remaining
    from members m
    join member_permissions p
      on p.group_id = m.group_id
     and p.member_id = m.id
    where m.group_id = new.group_id
      and m.removed_at is null
      and m.id <> new.id
      and p.permission = 'group.manage';
    if remaining = 0 then
        raise exception 'the group must keep at least one manager'
            using errcode = 'P0001';
    end if;
    return new;
end
$$;

create trigger group_last_manager_guard
before update on members
for each row execute function group_last_manager_guard();
