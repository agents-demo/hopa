-- Schema v9: the server attests the author's permissions on every board op
-- (board C5, ADR-0033 Amendment 3).
--
-- Clients replay the board log and check some ops against the author's rights
-- (only a holder of `board.private` edits a rule, undoes another member's entry,
-- ...). Permissions now change at any time, so a device replaying from seq 0
-- with today's roster could refuse an op that other devices accepted. The
-- server already knows every member's permissions; it now stores the author's
-- set as it was when the op was appended, and clients check against that.
-- No new information: the server stored these permissions before.

alter table board_ops add column actor_permissions text[] not null default '{}';

-- The backfill reads `member_permissions`; FORCE RLS binds the deploy role
-- that owns both tables, so it is lifted for this transaction only (DDL is
-- transactional) and restored below. No client wrote board ops in production
-- before this migration; existing rows take their author's current set.
alter table board_ops no force row level security;
alter table member_permissions no force row level security;

update board_ops o set actor_permissions = coalesce(
    (select array_agg(p.permission order by p.permission)
     from member_permissions p
     where p.household_id = o.household_id and p.member_id = o.member_id),
    '{}'
);

alter table board_ops force row level security;
alter table member_permissions force row level security;
