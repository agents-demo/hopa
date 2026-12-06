-- Schema v12.4: a device revoke deletes that device's scope-key wraps in every
-- group, not only in its own.
--
-- ADR-0034 §2: revoking a device removes it from every group at once - its
-- personal wrap, all its group-key wraps and its scope-key wraps, in one
-- transaction. After V12.3 a device lives in its personal group while the
-- `shared` wraps it holds live in each shared group's tenant, so the existing
-- `scope_key_wraps_own` policy (group_id = hopa.group_id) cannot see them from
-- the device's group.
--
-- The extra permissive policies key on `hopa.revoke_device`: only the device
-- named in the setting is visible, across every group. The setting is
-- `SET LOCAL` and only `Database.revokeDevice` sets it, inside the revoke
-- transaction; unset it is null and these branches match nothing, so every
-- other transaction stays exactly as group-scoped as before. Nothing else may
-- set `hopa.revoke_device`.
--
-- Both policies are needed: PostgreSQL evaluates a DELETE's scan through the
-- SELECT policies, so a DELETE-only policy reaches only rows the tenant policy
-- already shows. The SELECT branch is not a read API - the setting exists only
-- for the duration of the revoke transaction.

create policy scope_key_wraps_revoke_select on scope_key_wraps for select
    using (device_id = nullif(current_setting('hopa.revoke_device', true), '')::uuid);

create policy scope_key_wraps_revoke_delete on scope_key_wraps for delete
    using (device_id = nullif(current_setting('hopa.revoke_device', true), '')::uuid);
