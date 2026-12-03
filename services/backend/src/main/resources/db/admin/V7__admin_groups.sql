-- Optional admin lookup provisioning, rebuilt for groups (V12).
--
-- This file lives outside db/migration and is applied through its own Flyway
-- history table only when the deployment has a superuser
-- (HOPA_ADMIN_LOOKUPS=true). It replaces V5/V6's lookups: their SQL bodies and
-- return column names still say `household_id`, so after V12 renames the tenant
-- column they would fail quietly. The functions are recreated against
-- `groups`/`group_id`; the same NOLOGIN BYPASSRLS owner and grants apply.
--
-- A fresh install baselines the admin history at V6 (see Database), so this
-- migration is also responsible for creating the `hopa_admin` role when it is
-- absent. Production histories that already applied V5/V6 only apply this one.

do $$
begin
    if not exists (select from pg_roles where rolname = 'hopa_admin') then
        begin
            create role hopa_admin nologin bypassrls;
        exception
            when insufficient_privilege then
                raise exception
                    'admin lookups need hopa_admin, and only a superuser can create a BYPASSRLS role. Run as a superuser: create role hopa_admin nologin bypassrls;';
        end;
    end if;
end
$$;

-- A pre-created role with the wrong attributes would silently deny every admin
-- lookup (or allow a login). Refuse to migrate instead.
do $$
declare
    can_login boolean;
    bypasses_rls boolean;
begin
    select rolcanlogin, rolbypassrls into can_login, bypasses_rls
    from pg_roles
    where rolname = 'hopa_admin';
    if can_login or not bypasses_rls then
        raise exception
            'hopa_admin must be NOLOGIN BYPASSRLS. As a superuser: alter role hopa_admin nologin bypassrls;';
    end if;
end
$$;

-- BYPASSRLS bypasses policies, not privileges: the function owner still needs
-- schema usage and SELECT on every table the lookups touch.
grant usage on schema public to hopa_admin;
grant select on accounts, members, devices, groups to hopa_admin;

-- Temporary membership, held only while the old functions are dropped and the
-- new ones are created. The new owner also needs CREATE on the schema while
-- the ownership changes are made.
grant hopa_admin to current_user;
grant create on schema public to hopa_admin;

drop function if exists admin_resolve_member(uuid);
drop function if exists admin_resolve_phone(text);
drop function if exists admin_resolve_household(uuid);
drop function if exists admin_resolve_group(uuid);
drop function if exists admin_list_devices(uuid);
drop function if exists admin_list_all_devices();

create function admin_resolve_member(member uuid)
returns table (group_id uuid, member_id uuid, display_name text, account_id uuid)
language sql
security definer
set search_path = public, pg_temp
as $$
    select m.group_id, m.id, m.display_name, m.account_id
    from members m
    where m.id = $1
$$;

create function admin_resolve_phone(phone text)
returns table (group_id uuid, member_id uuid, display_name text, account_id uuid)
language sql
security definer
set search_path = public, pg_temp
as $$
    select m.group_id, m.id, m.display_name, a.id
    from accounts a
    join members m on m.account_id = a.id
    where a.phone = $1
      and a.deleted_at is null
    order by m.created_at
    limit 1
$$;

create function admin_resolve_group(target uuid)
returns table (group_id uuid, member_id uuid, display_name text, account_id uuid)
language sql
security definer
set search_path = public, pg_temp
as $$
    select m.group_id, m.id, m.display_name, m.account_id
    from members m
    where m.group_id = $1
      and m.role = 'owner'
    order by m.created_at, m.id
    limit 1
$$;

create function admin_list_devices(target uuid)
returns table (
    device_id uuid,
    platform text,
    name text,
    last_seen_at timestamptz,
    revoked_at timestamptz
)
language sql
security definer
set search_path = public, pg_temp
as $$
    select d.id, d.platform, d.name, d.last_seen_at, d.revoked_at
    from devices d
    where d.group_id = $1
    order by d.created_at
$$;

create function admin_list_all_devices()
returns table (
    device_id uuid,
    group_id uuid,
    platform text,
    name text,
    last_seen_at timestamptz,
    revoked_at timestamptz,
    phone text
)
language sql
security definer
set search_path = public, pg_temp
as $$
    select d.id, d.group_id, d.platform, d.name, d.last_seen_at, d.revoked_at, a.phone
    from devices d
    left join members m on m.id = d.member_id
    left join accounts a on a.id = m.account_id and a.deleted_at is null
    order by d.last_seen_at desc nulls last, d.created_at desc
    limit 500
$$;

revoke all on function admin_resolve_member(uuid) from public;
revoke all on function admin_resolve_phone(text) from public;
revoke all on function admin_resolve_group(uuid) from public;
revoke all on function admin_list_devices(uuid) from public;
revoke all on function admin_list_all_devices() from public;

-- The migration role is the deploy role; the app may connect as the same role
-- or as the dedicated hopa_app role used by the test harness and render.yaml.
do $$
begin
    execute format('grant execute on function admin_resolve_member(uuid) to %I', current_user);
    execute format('grant execute on function admin_resolve_phone(text) to %I', current_user);
    execute format('grant execute on function admin_resolve_group(uuid) to %I', current_user);
    execute format('grant execute on function admin_list_devices(uuid) to %I', current_user);
    execute format('grant execute on function admin_list_all_devices() to %I', current_user);
    if exists (select from pg_roles where rolname = 'hopa_app') then
        grant execute on function admin_resolve_member(uuid) to hopa_app;
        grant execute on function admin_resolve_phone(text) to hopa_app;
        grant execute on function admin_resolve_group(uuid) to hopa_app;
        grant execute on function admin_list_devices(uuid) to hopa_app;
        grant execute on function admin_list_all_devices() to hopa_app;
    end if;
end
$$;

alter function admin_resolve_member(uuid) owner to hopa_admin;
alter function admin_resolve_phone(text) owner to hopa_admin;
alter function admin_resolve_group(uuid) owner to hopa_admin;
alter function admin_list_devices(uuid) owner to hopa_admin;
alter function admin_list_all_devices() owner to hopa_admin;

revoke create on schema public from hopa_admin;

-- The migration role's own grant is gone after this line, but a grant made by
-- another grantor (for example the operator's bootstrap grant) is not removed
-- by it. The invariant that matters is narrower and is checked below: no
-- non-superuser may be able to SET ROLE into the BYPASSRLS owner.
revoke hopa_admin from current_user;

do $$
declare
    has_admin_option boolean;
begin
    if not (select rolsuper from pg_roles where rolname = current_user) then
        if pg_has_role(current_user, 'hopa_admin', 'set') then
            raise exception
                'the deploy role can still SET ROLE to the BYPASSRLS owner. As a superuser: revoke hopa_admin from %;', current_user;
        end if;
        select exists (
            select 1
            from pg_auth_members m
            join pg_roles r on r.oid = m.roleid
            join pg_roles member on member.oid = m.member
            where r.rolname = 'hopa_admin'
              and member.rolname = current_user
              and m.admin_option
        ) into has_admin_option;
        if has_admin_option then
            raise exception
                'the deploy role still holds ADMIN OPTION on the BYPASSRLS owner. As a superuser: revoke admin option for hopa_admin from %;', current_user;
        end if;
    end if;
end
$$;
