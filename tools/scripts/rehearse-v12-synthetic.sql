-- Synthetic pre-V12 fixture for tools/scripts/rehearse-v12-synthetic.sh.
--
-- It is deliberately small but representative: one family group with a founder,
-- a parent who holds board.private, a plain member and an account-less member
-- whose PC stays in the shared group (V12_3 moves only owned devices); a second
-- group with its own account; the household key wraps; one board op, one task,
-- one board cursor, one sync op, one file and one trace span; and the tokens a
-- live device would hold. No plaintext marker is seeded: the rehearsal only proves
-- the schema and the backfill.
--
-- Every id is fixed so a rerun produces the same counts and the output is
-- comparable across machines.

insert into accounts (id, phone, password_hash, verified_at) values
    ('10000000-0000-4000-8000-000000000001', '+972500000001', 'hash', now()),
    ('10000000-0000-4000-8000-000000000002', '+972500000002', 'hash', now()),
    ('10000000-0000-4000-8000-000000000003', '+972500000003', 'hash', now()),
    ('10000000-0000-4000-8000-000000000004', '+972500000004', 'hash', now());

insert into households (id, name, created_at) values
    ('20000000-0000-4000-8000-000000000001', 'Family', now() - interval '30 days'),
    ('20000000-0000-4000-8000-000000000002', 'Second', now() - interval '20 days');

insert into members (id, household_id, role, display_name, account_id, created_at) values
    ('30000000-0000-4000-8000-000000000001', '20000000-0000-4000-8000-000000000001', 'owner',  'Founder', '10000000-0000-4000-8000-000000000001', now() - interval '30 days'),
    ('30000000-0000-4000-8000-000000000002', '20000000-0000-4000-8000-000000000001', 'member', 'Parent',  '10000000-0000-4000-8000-000000000002', now() - interval '29 days'),
    ('30000000-0000-4000-8000-000000000003', '20000000-0000-4000-8000-000000000001', 'member', 'Teen',    '10000000-0000-4000-8000-000000000003', now() - interval '28 days'),
    ('30000000-0000-4000-8000-000000000004', '20000000-0000-4000-8000-000000000001', 'member', 'Guest',   null,                                  now() - interval '27 days'),
    ('30000000-0000-4000-8000-000000000005', '20000000-0000-4000-8000-000000000002', 'owner',  'Second',  '10000000-0000-4000-8000-000000000004', now() - interval '20 days');

insert into devices (id, household_id, member_id, platform, name, public_key, alg) values
    ('40000000-0000-4000-8000-000000000001', '20000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000001', 'android', 'Pixel', decode(repeat('11', 32), 'hex'), 'x25519'),
    ('40000000-0000-4000-8000-000000000002', '20000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000002', 'windows', 'Desk',  decode(repeat('22', 32), 'hex'), 'x25519'),
    ('40000000-0000-4000-8000-000000000003', '20000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000003', 'android', 'Teen',  decode(repeat('33', 32), 'hex'), 'x25519'),
    ('40000000-0000-4000-8000-000000000004', '20000000-0000-4000-8000-000000000002', '30000000-0000-4000-8000-000000000005', 'android', 'Second', decode(repeat('44', 32), 'hex'), 'x25519'),
    ('40000000-0000-4000-8000-000000000005', '20000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000004', 'windows', 'Guest PC', decode(repeat('55', 32), 'hex'), 'x25519');

insert into member_permissions (household_id, member_id, permission) values
    ('20000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000001', 'group.manage'),
    ('20000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000002', 'board.private'),
    ('20000000-0000-4000-8000-000000000002', '30000000-0000-4000-8000-000000000005', 'group.manage'),
    ('20000000-0000-4000-8000-000000000002', '30000000-0000-4000-8000-000000000005', 'board.private');

insert into household_key_wraps (household_id, device_id, wrapped_key) values
    ('20000000-0000-4000-8000-000000000001', '40000000-0000-4000-8000-000000000001', decode(repeat('a1', 60), 'hex')),
    ('20000000-0000-4000-8000-000000000001', '40000000-0000-4000-8000-000000000002', decode(repeat('a2', 60), 'hex')),
    ('20000000-0000-4000-8000-000000000001', '40000000-0000-4000-8000-000000000003', decode(repeat('a3', 60), 'hex')),
    ('20000000-0000-4000-8000-000000000002', '40000000-0000-4000-8000-000000000004', decode(repeat('a4', 60), 'hex')),
    ('20000000-0000-4000-8000-000000000001', '40000000-0000-4000-8000-000000000005', decode(repeat('a5', 60), 'hex'));

insert into scope_key_wraps (household_id, scope, key_epoch, device_id, wrapped_key, wrapper_device_id) values
    ('20000000-0000-4000-8000-000000000001', 'private', 1, '40000000-0000-4000-8000-000000000002', decode(repeat('b2', 60), 'hex'), '40000000-0000-4000-8000-000000000001');

insert into board_heads (household_id, last_seq) values
    ('20000000-0000-4000-8000-000000000001', 1),
    ('20000000-0000-4000-8000-000000000002', 1);

insert into board_ops (household_id, seq, scope, op_id, from_device, member_id, key_epoch, body, body_hash, size, actor_permissions) values
    ('20000000-0000-4000-8000-000000000001', 1, 'shared', '50000000-0000-4000-8000-000000000001', '40000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000001', 0, decode(repeat('cc', 32), 'hex'), decode(repeat('dd', 32), 'hex'), 32, array['board.private', 'group.manage']),
    ('20000000-0000-4000-8000-000000000002', 1, 'shared', '50000000-0000-4000-8000-000000000002', '40000000-0000-4000-8000-000000000004', '30000000-0000-4000-8000-000000000005', 0, decode(repeat('ce', 32), 'hex'), decode(repeat('df', 32), 'hex'), 32, array['board.private', 'group.manage']);

insert into board_cursors (household_id, device_id, scope, last_seq) values
    ('20000000-0000-4000-8000-000000000001', '40000000-0000-4000-8000-000000000001', 'shared', 1),
    ('20000000-0000-4000-8000-000000000002', '40000000-0000-4000-8000-000000000004', 'shared', 1);

insert into sync_heads (household_id, last_seq) values
    ('20000000-0000-4000-8000-000000000001', 1),
    ('20000000-0000-4000-8000-000000000002', 1);

insert into sync_ops (household_id, seq, op_id, kind, thread_id, from_device, member_id, body, body_hash, size, client_at) values
    ('20000000-0000-4000-8000-000000000001', 1, 'sync-op-1', 'thread.upsert', 'thread-1', '40000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000001', decode(repeat('ee', 16), 'hex'), decode(repeat('ef', 32), 'hex'), 16, 1),
    ('20000000-0000-4000-8000-000000000002', 1, 'sync-op-2', 'thread.upsert', 'thread-2', '40000000-0000-4000-8000-000000000004', '30000000-0000-4000-8000-000000000005', decode(repeat('f0', 16), 'hex'), decode(repeat('f1', 32), 'hex'), 16, 1);

insert into file_blobs (id, household_id, member_id, size_bytes, ciphertext, expires_at) values
    ('60000000-0000-4000-8000-000000000001', '20000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000001', 16, decode(repeat('aa', 16), 'hex'), now() + interval '1 hour');

insert into trace_spans (household_id, trace_id, span_id, operation, device_id, task_id, started_at, duration_ms, status) values
    ('20000000-0000-4000-8000-000000000001', '70000000000000000000000000000001', '7000000000000001', 'route', '40000000-0000-4000-8000-000000000001', null, now(), 4, 'ok'),
    ('20000000-0000-4000-8000-000000000002', '70000000000000000000000000000002', '7000000000000002', 'route', '40000000-0000-4000-8000-000000000004', null, now(), 5, 'ok');

insert into tasks (id, household_id, member_id, from_device, to_device, message_id, state, trace_id, body, deadline_at) values
    ('80000000-0000-4000-8000-000000000001', '20000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000001', '40000000-0000-4000-8000-000000000001', '40000000-0000-4000-8000-000000000002', '90000000-0000-4000-8000-000000000001', 'queued', '70000000000000000000000000000001', decode(repeat('ab', 16), 'hex'), now() + interval '10 minutes');

insert into task_events (task_id, household_id, member_id, seq, kind, body, at) values
    ('80000000-0000-4000-8000-000000000001', '20000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000001', 1, 'create', decode(repeat('ac', 16), 'hex'), now());

insert into idempotency_keys (household_id, message_id, response, expires_at) values
    ('20000000-0000-4000-8000-000000000001', '90000000-0000-4000-8000-000000000002', '{}'::jsonb, now() + interval '1 hour');

insert into pairing_sessions (id, household_id, member_id, code_hash, expires_at) values
    ('a0000000-0000-4000-8000-000000000001', '20000000-0000-4000-8000-000000000001', '30000000-0000-4000-8000-000000000001', decode(repeat('ba', 32), 'hex'), now() + interval '5 minutes');

insert into refresh_tokens (id, device_id, household_id, token_hash, expires_at) values
    ('b0000000-0000-4000-8000-000000000001', '40000000-0000-4000-8000-000000000001', '20000000-0000-4000-8000-000000000001', decode(repeat('bb', 32), 'hex'), now() + interval '30 days');

insert into access_tokens (id, device_id, household_id, token_hash, expires_at) values
    ('c0000000-0000-4000-8000-000000000001', '40000000-0000-4000-8000-000000000001', '20000000-0000-4000-8000-000000000001', decode(repeat('bc', 32), 'hex'), now() + interval '1 hour');

insert into admins (id, email, password_hash, role) values
    ('d0000000-0000-4000-8000-000000000001', 'admin@hopa.test', 'hash', 'admin');

insert into admin_sessions (id, admin_id, token_hash, expires_at) values
    ('e0000000-0000-4000-8000-000000000001', 'd0000000-0000-4000-8000-000000000001', decode(repeat('bd', 32), 'hex'), now() + interval '1 hour');
