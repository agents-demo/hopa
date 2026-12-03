-- The console's group list, added after V7 built the group lookups.
--
-- Groups live under forced RLS, so the app role cannot enumerate them without a
-- tenant. The console needs the names it links to; this SECURITY DEFINER read
-- returns only group metadata (never a member, a phone, a token or content) and
-- is owned by the same BYPASSRLS `hopa_admin` role as the other admin lookups.

create function admin_list_groups()
returns table (
    group_id uuid,
    name text,
    kind text,
    type text,
    member_count bigint,
    owner_account_id uuid
)
language sql
security definer
set search_path = public, pg_temp
as $$
    select g.id,
           g.name,
           g.kind,
           g.type,
           (select count(*) from members m where m.group_id = g.id and m.removed_at is null),
           g.owner_account_id
    from groups g
    order by g.created_at, g.id
$$;

revoke all on function admin_list_groups() from public;

-- Altering the owner below needs temporary membership in the BYPASSRLS role,
-- exactly as V7 took it while rebuilding the other lookups.
grant hopa_admin to current_user;

do $$
begin
    execute format('grant execute on function admin_list_groups() to %I', current_user);
    if exists (select from pg_roles where rolname = 'hopa_app') then
        grant execute on function admin_list_groups() to hopa_app;
    end if;
end
$$;

alter function admin_list_groups() owner to hopa_admin;

revoke hopa_admin from current_user;
