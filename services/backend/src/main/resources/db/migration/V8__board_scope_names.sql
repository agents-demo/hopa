-- Schema v8: group-neutral board scope names (board B5, ADR-0033 Amendment 2).
--
-- The server stores rights, not family words: `family` becomes `shared` (every
-- member of the group) and `parents` becomes `private` (members holding
-- `board.private`). Clients choose what to call them on screen.
--
-- A client binds the scope name into each op's AAD, so an op written under an old
-- name only opens with that name. No client wrote board ops in production before
-- this migration (the client core was not released), so the rows are renamed.
--
-- The three tables have FORCE RLS, which binds the deploy role that owns them; it
-- is lifted for this transaction only (DDL is transactional) and restored below.

alter table board_ops no force row level security;
alter table board_cursors no force row level security;
alter table scope_key_wraps no force row level security;

alter table board_ops drop constraint board_ops_scope_check;
update board_ops set scope = case scope when 'family' then 'shared' else 'private' end;
alter table board_ops add constraint board_ops_scope_check check (scope in ('shared', 'private'));

alter table board_cursors drop constraint board_cursors_scope_check;
update board_cursors set scope = case scope when 'family' then 'shared' else 'private' end;
alter table board_cursors add constraint board_cursors_scope_check check (scope in ('shared', 'private'));

alter table scope_key_wraps drop constraint scope_key_wraps_scope_check;
update scope_key_wraps set scope = 'private';
alter table scope_key_wraps add constraint scope_key_wraps_scope_check check (scope in ('private'));

alter table board_ops force row level security;
alter table board_cursors force row level security;
alter table scope_key_wraps force row level security;
