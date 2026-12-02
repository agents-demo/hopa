# ADR-0034 - Groups: a personal space, many groups, and a group agent

- Status: proposed
- Date: 2026-11-29
- Owners: Amir (lane A); review: Batya (lane B), Chaya (family board)
- Relates to: ADR-0016 (each client owns its loop), ADR-0022 (backend language
  and shape), ADR-0026 (household content key), ADR-0032 (signed approval
  answers), ADR-0033 (family board, Amendments 1-3)

## Context

Today a household is the tenant. Every tenant table carries `household_id`,
row-level security is forced on it through `hopa.household_id`, and one content
key per household is wrapped for each of its devices (ADR-0026). ADR-0033's
amendments already moved the board towards groups: members hold permissions
(`board.private`, `group.manage`) instead of family roles, the scopes are
`shared` and `private`, and the amendment says `households` will be renamed.

The product wants more than a rename:

- A group can be a family, friends, co-workers, a team or anything else, and
  each can hold the same rights as another or different ones.
- One person belongs to several groups at once, with one phone and one PC.
- A group should be able to have an agent of its own: shared memory, reminders,
  delegation, digests.

A device that belongs to one household cannot be in a family and a team at
once. The rest of this ADR follows from fixing that.

Decisions taken on 2026-11-29 (whiteboard "HOPA groups and group agents"):

| Question | Answer |
|---|---|
| Who owns a device? | A person. Group-owned devices may come later. |
| May a cloud agent hold a group's key? | Yes, as a visible, opt-in member. |
| Which group type after family? | Teams. |
| Largest group in v1 | 50 members. |
| Can members see each other's conversations? | Not outside the group they share. |

## Decision

### 1. Two kinds of space, one tenant column

`households` becomes `groups`, with `kind` = `personal` | `shared`:

- **Personal space.** Every account has exactly one `personal` group. It has
  one member, the account, and holds that person's devices, their own
  conversations and their own tasks between their own devices. It can never
  gain a second member.
- **Group.** A `shared` group has 1 to 50 members. It holds the group's board,
  tasks between members, and the group agent.

Every tenant table keeps a single tenant column, renamed `group_id`, and row-level
security keeps its shape: `hopa.group_id` instead of `hopa.household_id`.

**A transaction acts in exactly one space.** The server checks that the token's
account is a member of the group a request names, and only then sets
`hopa.group_id`. No policy ever reads a list of groups. The cross-tenant gate
becomes cross-group, with a case for one person who is in two groups.

### 2. Devices belong to people

- `devices.group_id` is always the owner's personal group. `devices.member_id`
  is the owner's member row in it.
- A device acts in another group through its account's membership. Frames and
  routes that act in a group name it (`groupId`); the server never infers it.
- Revoking a device removes it from every group at once: its personal wrap, all
  its group-key wraps and its scope-key wraps, in one transaction.
- Group-owned devices (a family tablet, a team's test phone) are out of scope.
  If they come, they are a device of a third owner type, and this ADR is amended.

### 3. A group type is a template, not logic

- `groups.type` is `family` | `team` | `friends` | `custom`, plus a display name.
- The type picks a **template** in `spec/groups/templates.v1.json`: the default
  permissions of the creator, of each invite kind ("parent", "child", "lead",
  "member", "friend") and of the agent member, plus the words a client shows.
- The server applies a template only when a group is created or an invite is
  accepted. It never branches on the type after that, so a team and a family can
  hold identical rights, and a manager can change any member's set.
- Role names stay on the client, as in ADR-0033 Amendment 2: the server stores
  permissions, not words.

### 4. Permissions

`member_permissions` (V7) grows a catalogue and an optional subject:

| Permission | Lets the member |
|---|---|
| `group.manage` | change members' permissions, remove members, rename the group, admit an agent |
| `member.invite` | create invites |
| `board.write` | append `shared` board ops (reading needs only membership) |
| `board.private` | read, write and hold the key of the `private` scope (unchanged) |
| `task.ask` | send a task to another member's device in this group |
| `approve.for` *(subject)* | answer approvals raised on the subject member's devices |
| `presence.see` | see which members' devices are online |

- `approve.for` carries `subject_member_id`. All other permissions have none.
- A group always keeps one holder of `group.manage` (unchanged from Amendment 1).
- The `family` and `team` templates grant `board.write` to every member, because
  ADR-0033 let any member append a `shared` op. A manager may take it away; without
  that default the new permission would silently stop ordinary members writing.
- Nothing grants rights across groups. A parent in a family has no rights in the
  same child's school group.

### 5. Keys

- **Personal key.** ADR-0026's household key becomes the personal-space key: one
  per account, wrapped for that person's devices only. A group can never read it.
  V12 creates no personal key: the account's first device to sign in after the
  upgrade generates it and wraps it for the account's known devices. Until then a
  device keeps its personal-space sends queued locally; it never seals them under
  a group key.
- **Group key.** Each `shared` group has its own 256-bit content key, wrapped for
  every device of every member that has an account. Wraps live in
  `scope_key_wraps` as scope `shared` (the board's own scope name; one key, one
  name), with ADR-0033's epoch rules and HKDF info
  `"hopa.group.key.wrap.v1"`. Task bodies and `shared` board ops in a group are
  sealed with it.
- **New epoch on leave.** When a member leaves or is removed, or a device of a
  member is revoked, the group key moves to a new epoch. A remaining holder's
  device generates it and wraps it for the remaining devices. All new-epoch
  wraps go to the server in one request; the server applies them in one
  transaction and only then treats the epoch as current. If the rotating device
  fails halfway, the request is refused, no epoch becomes current, and a retry
  writes the same wraps again (idempotent per device, scope and epoch), so no op
  is ever sealed at a half-distributed epoch. Ops sealed before stay readable to
  those who held the old epoch; nothing after is readable to the one who left.
- The `private` board scope keeps its own key per group, unchanged.

### 6. Joining

1. A holder of `member.invite` creates an invite: a one-time secret in a link or
   QR, with a 24-hour TTL, single use, naming the invite kind.
2. The invitee opens it on their own signed-in device. The server creates their
   member row with the template's permissions for that invite kind.
3. Until a device holding the group key has wrapped it for the newcomer, the
   member is *pending key*: listed, but unable to read or send sealed content.
4. A member's device wraps the key only for a public key it verified itself,
   by comparing a fingerprint on both screens or scanning the invitee's QR.
   This is the ADR-0026 vouch, applied to a person instead of a PC.

A member without an account, such as a small child with no phone, stays possible:
a member row with no account and no devices, which others can name as the
subject of `approve.for`.

### 7. Tasks and approvals between members

- `task.create` to a device of another account requires `task.ask` in that
  group, and its body is sealed with the group key.
- The target device always runs its own agent loop and its own approval gate.
  A task from someone else never skips it.
- When a step on a subject's device needs approval and a member holds
  `approve.for` that subject, the `task.needs_approval` goes to the approvers'
  devices as well as the subject's. The answer is a signed approval answer
  (ADR-0032) from an approver's device. The subject's device shows the outcome.
- Steps that only look or act (inside an action) never ask an approver. Only
  "asks first" steps do.

### 8. Conversations stay where they were held

A member of a group never sees another member's conversations outside that
group: not their personal space, and not their other groups.

- **Personal conversations** are sealed with the personal key, which is wrapped
  only for the owner's devices. No permission in any group unwraps it, so this
  holds by cryptography, not only by policy.
- **Conversations in another group** are sealed with that group's key. Being in
  group A gives no wrap of group B's key, even when the same two people are in
  both.
- **A task from another member** (`task.ask`) runs on the target's device, and
  its run history, screens and steps stay in the target's personal space. The
  asker receives only `task.ack`, `task.progress` and the `task.result` the
  target's device chooses to send. Nothing is copied into the group's history
  unless the target sends it there.
- **An approver** (`approve.for`) sees the approval card: what the step is and
  why it asks. They do not see the subject's conversation, screens or history.
- **The group agent** reads only what is sealed with that group's keys. It
  holds no personal-space wrap, and it is never a member of a personal space.
- **The server and the console** see none of it (ADR-0026, unchanged).
- **Tested:** a member device of group A, with every permission in A, requests
  another member's personal and group-B content through every route and frame.
  It gets `E_TENANT` or ciphertext it cannot unwrap, and a dump finds no
  plaintext.

### 9. The group agent

A group may have one agent member: an account of kind `agent`, with no phone
number and no personal space, listed among the members with an agent mark.

- **Where it runs.** The agent either runs on a host device, a member's phone or
  PC acting with that member's permissions, or, after week 6, in the cloud
  runner as its own member with its own device key.
- **Admission.** Only a `group.manage` holder admits a cloud agent, and the
  admission is a key wrap from that manager's device to the runner's public key,
  shown to every member. Removing the agent is a member removal, so the key moves
  to a new epoch.
- **Rights.** The agent gets the template's agent permissions, by default
  `board.write` and `task.ask`. It can never hold `approve.for` or
  `group.manage`, and it never answers an approval.
- **Budget and audit.** Every agent action carries a trace id and is listed in
  the group's activity. Model calls count against a per-group budget, and when
  the budget runs out the agent stops and says so.
- **Traits** come in this order:
  1. Shared memory and rules, kept as board ops.
  2. Reminders and escalation.
  3. Digests.
  4. Delegation ("who can do this?").
  5. Goals turned into plans.
  6. Polls, common times and split costs.
  7. Group skills and recipes.
  8. Agent-to-agent, later through the MCP gateway.

  None of them needs new server logic: they are board ops and tasks.

A group with a cloud agent is no longer content-blind to that agent. It stays
content-blind to the backend service, the console and operators, because the
agent's key lives only in its runner, and the group opted in.

### 10. Limits for v1

- 50 members per group.
- 20 groups per account.
- 1 agent per group.

## Migration

One Flyway migration plus a client upgrade. The migration is **V12**, because
`V10__sync.sql` already holds sync v0.

1. Rename `households` to `groups` with `kind = 'shared'` and `type = 'family'`,
   keep each old household `id` as the family group's id, rename `household_id`
   to `group_id` everywhere, and rename the RLS setting.
2. For each account, create a `personal` group and move its devices into it
   (`group_id`, `member_id`). Their tasks stay in the old group's history.
3. The old household key becomes the family group's key at **epoch 0**, not
   epoch 1: W4.6 creates every new group's key at epoch 0, and every existing
   `shared` board op already carries `key_epoch = 0`. Existing wraps and sealed
   rows therefore stay readable without a data rewrite. Each account's first
   device to sign in after the upgrade generates the personal key and wraps it
   for its known devices; until then personal-space sends stay queued on the
   device.
4. Founders keep `group.manage`. Today's `board.private` holders get `approve.for`
   for every member without `board.private`, matching today's "parents approve".

The family group keeps the old household id because the board cipher's AAD binds
it (`"hopa.board.v1" || household || scope || opId || keyEpoch`). After V12 a
client takes that id from its group row, never from its access token, because the
token's tenant becomes the personal group. A board client that keeps its old
behaviour sends no `groupId`, lands in the personal space, and finds no board.

The admin lookup functions live in their own history (`db/admin/V5`, `V6`) and
read `households` directly, so V12 is paired with `db/admin/V7__admin_groups.sql`.

Amendment (2026-12-01): the file migration landed first, so groups is V12 and
week 4's rename covers `file_blobs.household_id`. The week-3 demo was cancelled;
its exit check is recorded in B3-tasks.md.

## Implementation plan

The work fits into the existing weekly plan
(`docs/project/plan/backend/weekly-plan.md`). Groups replace week 4
("Households") and approvals by permission replace week 5 ("Family approvals").
Week 3 (durable tasks and file transfer) is unchanged.

| Week | Lane A: gateway, tasks, security | Lane B: accounts, data, console | Exit check |
|---|---|---|---|
| 3 · 29 Nov-3 Dec | Work unchanged. Friday: optional `groupId` added to the protocol v1 frames, ignored by clients for now | PR #222 merged 2026-11-29. Sync v0 mini-design framed as personal-space sync | the exit check recorded in B3-tasks.md; this ADR reviewed |
| 4 · 6-10 Dec · Groups | Membership check and one space per transaction; `groupId` on group routes and frames; group key as scope `shared` (board wrap and epoch code); device revoke clears every group | V12: `households` to `groups` (`kind`, `type`), a personal group per account, devices moved to their owners, RLS setting renamed; permission catalogue; invites; family and team templates; board client changes next to the rename (owner: Batya) | Gate 1 cross-group: 1,000 attempts refused, including one person in two groups; the section 8 privacy test passes; migration run on a staging copy |
| 5 · 13-17 Dec · Approvals by permission | `approve.for` with a subject; `needs_approval` routed to approvers; signed answers (ADR-0032); key rotation when someone leaves | Audit trail, reminder pushes, console audit view; team template | Gate 2: a parent approves a child's purchase, and a team lead approves a member's expense |
| 6 · 20-24 Dec · Sync v1 | Admitting any device, per group | Shared household threads become group threads, sealed with the group key; attachments | Three devices offline and back with nothing lost; a new member reads group history only after their key is wrapped |
| 7 · 27-31 Dec · Ops | Recipes signed per group | Deletion and export per space; leaving rotates the key; 7-day grace on group deletion; console shows counts, never content | A deleted account leaves its groups and no rows |
| 8 · 3-7 Jan · Hardening | Threat model covers groups and the agent; load test counts groups and multi-group accounts | Runbook; security review | Beta |
| After the beta | Cloud agent member: `agent` account kind, admission wrap, budget, audit (needs the cloud runner, planned after week 6) | | |

The host-device agent traits (shared memory and rules, reminders, digests) are
client work on the board and tasks, with no backend change, and can run in
weeks 5-6 in parallel.

Week 4 lane B has room because the console household and device lookup it lists
landed in week 2.

**Risks to the plan**

- Week 4 is the heaviest week. Key rotation on leave has already moved to week
  5. If week 4 slips, invites beyond QR and the friends template move next.
- The family board on `main` is keyed by household. Its tables are renamed in
  V12, and its clients must send the family group's id (taken from the group, not
  the token) on `board.*` frames, switch to the group key, and keep binding that
  id in the AAD. Those client changes land with the rename, owned by Batya (lane
  B), so they are more than a rename; the family group keeps the old household id
  so existing ciphertext still opens.
- PR #222 had to merge first, because week 4 builds on its single-socket engine
  and pairing changes. It merged on 2026-11-29.

## Consequences

- **Good.** One person can be in many groups. A group's rights are data, not
  code. Leaving a group is clean, and the PC-to-phone transfer is untouched because
  it lives in the personal space.
- **Cost.**
  - Every group-scoped frame and route gains `groupId`.
  - Revoking a device fans out across all its groups.
  - Each leave costs a key rotation.
  - The tenancy test suite grows a second axis.
- **Risk.**
  - A client that sets the wrong `groupId` acts in the wrong space. The
    server's membership check stops it, but the UI must make the active group
    obvious.
  - A cloud agent widens the circle that can read a group, by the group's
    choice.

## Alternatives considered

- **Rename only.** Keep one household per device and call it a group. It was
  rejected because a person could not be in a family and a team.
- **Device in many groups, RLS over an array.** A policy over the token's group
  list. It was rejected because the policy grows, a bug leaks across every group
  at once, and "one transaction, one space" is easier to test.
- **Server-side roles.** Store "parent" and "lead" on the server. It was
  rejected because ADR-0033 Amendment 2 already chose rights over words.
- **Agent as server logic.** Run group automation in the backend. It was
  rejected because it breaks content-blindness for every group, not only those
  that opt in.

## Open questions

- May a member see another member's devices, or only the person? Default:
  `presence.see` shows the person as online, never a device list.
- Should a group's history survive the group being deleted by its last manager?
  Default: deleted with the group, after a 7-day grace period.
- Group-owned devices: when, and who approves on them?
