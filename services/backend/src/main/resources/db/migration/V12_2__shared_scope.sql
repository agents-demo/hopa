-- Schema v12.2: the group key becomes the board's `shared` scope key.
--
-- ADR-0034 makes the old household key the family group's key at epoch 0. The
-- board already calls that scope `shared` (V8), so the key lives in
-- `scope_key_wraps` under the same name as the ops it opens: one row per device
-- and epoch, wrapped by a device the server cannot impersonate.
--
-- Every existing `household_key_wraps` row is copied at epoch 0. The old table
-- stays until the next migration moves the write path; it is still the read
-- source for revoke in this release. `wrapper_device_id` is null because the
-- old table never recorded who wrapped the key: a client opens the copy by
-- trying the keys it trusts (AES-GCM refuses the wrong one).
--
-- `shared` epochs start at 0, matching every existing board op and every new
-- group. The check accepts both scopes; `friends` is still refused.

alter table scope_key_wraps drop constraint scope_key_wraps_scope_check;
alter table scope_key_wraps add constraint scope_key_wraps_scope_check check (scope in ('private', 'shared'));

-- The copy reads and writes tenant rows as the deploy role that owns them;
-- FORCE RLS would otherwise hide the source rows from the migration. DDL is
-- transactional, so both flags are restored before commit.
alter table scope_key_wraps no force row level security;
alter table household_key_wraps no force row level security;

insert into scope_key_wraps(group_id, scope, key_epoch, device_id, wrapped_key,
                            wrapper_device_id, wrapped_at)
select group_id, 'shared', 0, device_id, wrapped_key, null, wrapped_at
from household_key_wraps
on conflict (device_id, scope, key_epoch) do nothing;

alter table scope_key_wraps force row level security;
alter table household_key_wraps force row level security;
