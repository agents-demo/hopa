-- Schema v14: DigitalMate identity follow-up.
--
-- AccountRemoval now erases the account's account_identities row(s) before the
-- account row, so hopa_app needs DELETE on that table (V13 granted only
-- SELECT and INSERT). The two indexes cover the new access paths: the sweep on
-- assertion_uses.expires_at (rows live until exp + 60 s, swept on
-- expires_at <= now) and account removal/lookups by account_identities.account_id.

do $$
begin
    if exists (select from pg_roles where rolname = 'hopa_app') then
        grant delete on account_identities to hopa_app;
    end if;
end
$$;

create index assertion_uses_expires_at_idx on assertion_uses (expires_at);
create index account_identities_account_id_idx on account_identities (account_id);
