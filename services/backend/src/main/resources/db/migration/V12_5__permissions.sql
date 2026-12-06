-- Schema v12.5: the permission catalogue grows, and `approve.for` gains a subject.
--
-- A permission is no longer only a name: `approve.for` names the member whose
-- approvals the holder may answer, and one holder may have several subjects.
-- `(member_id, permission)` therefore cannot stay the primary key. A surrogate
-- `id` becomes the key and two partial unique indexes keep the real rules:
-- one row per permission without a subject, one row per (permission, subject).
--
-- Both foreign keys are composite so a member's grant and its subject always
-- belong to the same group. The unique `(group_id, id)` on `members` is what
-- those foreign keys reference.
--
-- `members.kind` separates a person from the group's optional agent. The
-- one-agent limit lands with the invite/limit work; the column is here now so
-- a member never has to be guessed from its account.

-- 1. The surrogate key. Existing inserts that do not name an id keep working.
alter table member_permissions add column id uuid not null default gen_random_uuid();
alter table member_permissions add column subject_member_id uuid null;
alter table member_permissions drop constraint member_permissions_pkey;
alter table member_permissions add constraint member_permissions_pkey primary key (id);

-- 2. The catalogue and the subject rule. `approve.for` always names a subject;
-- every other permission never does.
alter table member_permissions drop constraint member_permissions_permission_check;
alter table member_permissions add constraint member_permissions_permission_check check (
    permission in (
        'group.manage',
        'member.invite',
        'board.write',
        'board.private',
        'task.ask',
        'approve.for',
        'presence.see'
    )
);
alter table member_permissions add constraint member_permissions_subject_check check (
    (permission = 'approve.for' and subject_member_id is not null)
    or (permission <> 'approve.for' and subject_member_id is null)
);

-- 3. One row per permission without a subject, and one per subject-bearing
-- permission. Together with the check above this is the old unique rule plus
-- the several-subjects case.
create unique index member_permissions_without_subject_idx
    on member_permissions (member_id, permission)
    where subject_member_id is null;
create unique index member_permissions_subject_idx
    on member_permissions (member_id, permission, subject_member_id)
    where subject_member_id is not null;

-- 4. Same-group foreign keys. The old single-column member foreign key is
-- replaced; the group foreign key stays as it was.
alter table members add constraint members_group_id_id_key unique (group_id, id);
alter table member_permissions drop constraint member_permissions_member_id_fkey;
alter table member_permissions
    add constraint member_permissions_member_fk
        foreign key (group_id, member_id) references members (group_id, id)
        on delete cascade,
    add constraint member_permissions_subject_fk
        foreign key (group_id, subject_member_id) references members (group_id, id)
        on delete cascade;

-- 5. A member is a person unless it is the group's agent.
alter table members add column kind text not null default 'person';
alter table members add constraint members_kind_check check (kind in ('person', 'agent'));

-- 6. Backfill. The deploy role owns the tables and FORCE RLS binds it too, so
-- it is lifted for this transaction only and restored below, as V7/V9 do.
alter table groups no force row level security;
alter table members no force row level security;
alter table member_permissions no force row level security;

-- Today's `board.private` holders answer approvals for every live member of
-- their group who does not hold `board.private` ("parents approve", preserved).
insert into member_permissions (group_id, member_id, permission, subject_member_id)
select holder.group_id, holder.member_id, 'approve.for', subject.id
from member_permissions holder
join members subject
  on subject.group_id = holder.group_id
 and subject.removed_at is null
where holder.permission = 'board.private'
  and not exists (
      select 1
      from member_permissions private
      where private.group_id = subject.group_id
        and private.member_id = subject.id
        and private.permission = 'board.private'
  )
on conflict do nothing;

-- Every live member of an existing shared group keeps today's append right.
-- Personal-space members keep their founder set only.
insert into member_permissions (group_id, member_id, permission)
select m.group_id, m.id, 'board.write'
from members m
join groups g on g.id = m.group_id
where g.kind = 'shared'
  and m.removed_at is null
on conflict do nothing;

-- Founders of an existing shared group get the template's creator set (minus
-- `approve.for`, which needs a subject and is backfilled above). V12.5's first
-- cut granted only `group.manage`, so a migrated family founder could not create
-- an invite. The member defaults stay `board.write` only: the rest of the
-- template applies to new invites at acceptance, preserving today's append-only
-- member role rather than silently widening presence or task.ask.
insert into member_permissions (group_id, member_id, permission)
select founder.group_id, founder.id, p.permission
from (
    select distinct on (group_id) group_id, id
    from members
    where role = 'owner' and removed_at is null
    order by group_id, created_at, id
) founder
cross join (
    values
        ('group.manage'),
        ('member.invite'),
        ('board.write'),
        ('board.private'),
        ('task.ask'),
        ('presence.see')
) as p (permission)
on conflict do nothing;

alter table groups force row level security;
alter table members force row level security;
alter table member_permissions force row level security;
