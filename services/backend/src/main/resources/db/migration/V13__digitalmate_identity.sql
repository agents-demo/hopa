-- Schema v13: DigitalMate identity and the widened device platforms.
--
-- A DigitalMate-provisioned account has no phone or password: it is found by
-- its `account_identities` row, not by a phone. `accounts.phone` and
-- `accounts.password_hash` therefore become nullable, and a deferred trigger
-- keeps both required for any account that has no identity (a CHECK cannot
-- subquery `account_identities`).
--
-- `assertion_uses` records a consumed DigitalMate assertion's `jti` so a
-- replayed assertion is refused; rows past `expires_at` are swept by the
-- maintenance path. The link host joins as a device with platform
-- `digitalmate-server`, so the `devices` and `pending_pairings` platform checks
-- widen to admit it. `harmony` stays out: neither the check nor the OpenAPI
-- enum has it in v1.

create table account_identities (
    account_id uuid not null references accounts(id),
    issuer     text not null,
    subject    text not null,
    created_at timestamptz not null default now(),
    primary key (issuer, subject)
);

create table assertion_uses (
    jti        text primary key,
    expires_at timestamptz not null
);

alter table accounts alter column phone drop not null;
alter table accounts alter column password_hash drop not null;

-- Device platforms (today: check (platform in ('android','windows')),
-- V1__init.sql and V2__accounts.sql). Drop each generated check by its default
-- name and re-add it widened under an explicit name.
alter table devices drop constraint devices_platform_check;
alter table devices add constraint devices_platform_check
    check (platform in ('android', 'windows', 'digitalmate-server'));

alter table pending_pairings drop constraint pending_pairings_platform_check;
alter table pending_pairings add constraint pending_pairings_platform_check
    check (platform in ('android', 'windows', 'digitalmate-server'));

-- An account without a DigitalMate identity still needs both phone and
-- password. A CHECK cannot see `account_identities`, so this is a trigger; it
-- is deferrable and initially deferred so the exchange can insert an account
-- with null phone/password and its identity row later in the same transaction
-- and still commit (T205), while a standalone account lacking both fails at
-- commit.
--
-- Because the trigger fires at commit, it must judge the live row, not the
-- event-time NEW image: an earlier statement in the same transaction may have
-- restored the credentials or deleted the account since this event fired. The
-- function re-reads the account by id and returns when it is gone.
create or replace function account_phone_password_guard() returns trigger
language plpgsql as $$
declare
    live         accounts%rowtype;
    has_identity boolean;
begin
    select * into live from accounts where id = new.id;
    if not found then
        return new;
    end if;

    if live.phone is not null and live.password_hash is not null then
        return new;
    end if;

    select exists (
        select 1 from account_identities i where i.account_id = new.id
    ) into has_identity;
    if has_identity then
        return new;
    end if;

    if live.phone is null then
        raise exception 'an account without a DigitalMate identity needs a phone'
            using errcode = '23514';
    end if;
    if live.password_hash is null then
        raise exception 'an account without a DigitalMate identity needs a password'
            using errcode = '23514';
    end if;
    return new;
end
$$;

create constraint trigger account_phone_password_guard
after insert or update on accounts
deferrable initially deferred
for each row execute function account_phone_password_guard();

-- Deleting an identity must not leave an account with neither credentials nor
-- an identity. The deleted row is already gone when this deferred trigger runs
-- at commit, so it re-reads the account and confirms a credential or another
-- identity still stands. (v1 writes one identity per account and never updates
-- or deletes it; this guard makes that invariant safe even so.)
create or replace function account_identity_delete_guard() returns trigger
language plpgsql as $$
declare
    live             accounts%rowtype;
    still_identified boolean;
begin
    select * into live from accounts where id = old.account_id;
    if not found then
        return old;
    end if;

    if live.phone is not null and live.password_hash is not null then
        return old;
    end if;

    select exists (
        select 1 from account_identities i where i.account_id = old.account_id
    ) into still_identified;
    if still_identified then
        return old;
    end if;

    raise exception 'an account without a DigitalMate identity needs a phone and password'
        using errcode = '23514';
end
$$;

create constraint trigger account_identity_delete_guard
after delete on account_identities
deferrable initially deferred
for each row execute function account_identity_delete_guard();

-- The app role needs the new auth tables (T205: look up and insert an identity;
-- record and sweep assertion uses). Identities are written once at provisioning
-- and never updated, so the grant has no UPDATE. On a deployment whose runtime
-- role owns the tables the grant is a no-op; it covers a separate app role.
do $$
begin
    if exists (select from pg_roles where rolname = 'hopa_app') then
        grant select, insert on account_identities to hopa_app;
        grant select, insert, delete on assertion_uses to hopa_app;
    end if;
end
$$;
