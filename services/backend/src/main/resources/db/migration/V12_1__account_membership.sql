-- Schema v12.1: membership is checked before a group is chosen.
--
-- Every group-scoped request resolves `(account_id, group_id)` through
-- `members` before it sets `hopa.group_id`. That read cannot use the tenant
-- policy, because the request has not named a group it may already read. This
-- SELECT-only policy lets a transaction read the member rows of the account in
-- `hopa.account_id`, and nothing else. It is permissive alongside
-- `members_own`, so a normal tenant transaction is unaffected.
--
-- A device whose member row has no account (a pairing founder) still reaches
-- its own group through the access token; see `GroupAccess`.

drop policy if exists members_account on members;
create policy members_account on members for select
    using (account_id = nullif(current_setting('hopa.account_id', true), '')::uuid);

-- The membership lookup is always by account and group; tombstoned rows are
-- excluded by the query, so the partial index matches it.
create index if not exists members_account_group_live_idx
    on members (account_id, group_id) where removed_at is null;
