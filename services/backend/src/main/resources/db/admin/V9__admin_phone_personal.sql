-- Admin lookup V9: a phone resolves to the account's personal space.
--
-- After V12.3 a verified account has a personal group and may also hold shared
-- memberships. V7's `admin_resolve_phone` returned the earliest member row, which
-- is the shared family group; that group has no devices any more, so the console
-- listed no targets and its action form was empty (Important 7, R49).
--
-- Prefer `kind='personal'`; a phone with only a shared, account-owned legacy row
-- still resolves as before. Tombstoned members and accounts stay invisible.
--
-- The function is owned by the BYPASSRLS `hopa_admin` role, so it is replaced
-- the same way V7 creates it: temporary membership for the deploy role, then
-- the ownership and grants are restored.

grant hopa_admin to current_user;

drop function if exists admin_resolve_phone(text);

create function admin_resolve_phone(phone text)
returns table (group_id uuid, member_id uuid, display_name text, account_id uuid)
language sql
security definer
set search_path = public, pg_temp
as $$
    select m.group_id, m.id, m.display_name, a.id
    from accounts a
    join members m on m.account_id = a.id
    join groups g on g.id = m.group_id
    where a.phone = $1
      and a.deleted_at is null
      and m.removed_at is null
    order by (g.kind <> 'personal'), m.created_at, m.id
    limit 1
$$;

revoke all on function admin_resolve_phone(text) from public;

do $$
begin
    execute format('grant execute on function admin_resolve_phone(text) to %I', current_user);
    if exists (select from pg_roles where rolname = 'hopa_app') then
        grant execute on function admin_resolve_phone(text) to hopa_app;
    end if;
end
$$;

alter function admin_resolve_phone(text) owner to hopa_admin;

revoke hopa_admin from current_user;
