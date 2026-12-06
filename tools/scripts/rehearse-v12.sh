#!/usr/bin/env bash
# Rehearse the V12 groups migration on a restored pre-V12 dump.
#
# The script is deliberately read-only on the source: it restores the dump into
# an empty scratch database, records the pre-migration facts, applies the whole
# V12 series in Flyway order, and compares the result. It never points at
# Render; the operator supplies a dump and a scratch database.
#
# Usage:
#   HOPA_REHEARSAL_DATABASE_URL=postgresql://user:pass@host:5432/scratch \
#   HOPA_REHEARSAL_DUMP=/secure/pre-v12.dump \
#   tools/scripts/rehearse-v12.sh
#
# Optional:
#   HOPA_REHEARSAL_ADMIN=1          apply db/admin V7-V9 after core V12 and
#                                   call admin_resolve_phone on the copy.
#   HOPA_REHEARSAL_OUT=DIR          evidence directory (default tools/rehearsal/v12)
#   HOPA_MIGRATIONS_DIR=DIR         override the core migration directory
#   HOPA_ADMIN_MIGRATIONS_DIR=DIR   override the admin migration directory
#
# Limitation: this script rehearses the schema and data, not the application
# suite. The backend suite runs against a freshly migrated harness database
# (`hvigor`/Gradle Testcontainers), not this restored copy; pointing it at the
# copy would need Testcontainers overrides for the JDBC URL and is left to the
# operator. The row/state comparisons below are the rehearsal's gate.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
MIGRATIONS=${HOPA_MIGRATIONS_DIR:-"$ROOT/services/backend/src/main/resources/db/migration"}
ADMIN_MIGRATIONS=${HOPA_ADMIN_MIGRATIONS_DIR:-"$ROOT/services/backend/src/main/resources/db/admin"}
OUT=${HOPA_REHEARSAL_OUT:-"$ROOT/tools/rehearsal/v12"}
TARGET_URL=${HOPA_REHEARSAL_DATABASE_URL:?set HOPA_REHEARSAL_DATABASE_URL to an empty scratch database}
DUMP=${HOPA_REHEARSAL_DUMP:?set HOPA_REHEARSAL_DUMP to the pre-V12 dump}
ADMIN=${HOPA_REHEARSAL_ADMIN:-0}

mkdir -p "$OUT"

fail() {
  echo "FAIL: $*" >&2
  exit 1
}

sql() {
  psql "$TARGET_URL" -v ON_ERROR_STOP=1 -At "$@"
}

one() {
  sql -c "$1" | tr -d '\n'
}

# The evidence summary is safe to paste: show the host and database, never the
# user, password or query parameters.
safe_target() {
  local rest=${1#*://}
  # A password may itself contain '@'; the host follows the last one.
  rest=${rest##*@}
  printf '%s\n' "${rest%%\?*}"
}

count_in() {
  local table=$1 file=$2
  awk -F '\t' -v t="$table" '$1 == t { print $2; found = 1 } END { if (!found) print "" }' "$file"
}

before="$OUT/before-counts.tsv"
after="$OUT/after-counts.tsv"

# ---------------------------------------------------------------------------
# 1. Restore into an empty database.
# ---------------------------------------------------------------------------
tables=$(one "select count(*) from information_schema.tables where table_schema = 'public'")
[ "$tables" = "0" ] || fail "the target database is not empty (§public has $tables tables)"

if file "$DUMP" | grep -q 'PostgreSQL custom database dump'; then
  pg_restore --no-owner --no-privileges --single-transaction --dbname="$TARGET_URL" "$DUMP"
else
  psql "$TARGET_URL" -v ON_ERROR_STOP=1 -q -1 -f "$DUMP"
fi

[ "$(one "select to_regclass('public.households') is not null")" = "t" ] ||
  fail "the restored dump has no households table; it is not pre-V12"
[ "$(one "select count(*) from information_schema.columns where table_schema = 'public' and table_name = 'members' and column_name = 'household_id'")" = "1" ] ||
  fail "the restored dump has no members.household_id; it is not pre-V12"

# ---------------------------------------------------------------------------
# 2. Record the pre-migration facts.
# ---------------------------------------------------------------------------
mapfile -t before_tables < <(
  sql -c "select table_name from information_schema.tables where table_schema = 'public' and table_type = 'BASE TABLE' and table_name not like '%schema_history%' order by table_name"
)
: > "$before"
for table in "${before_tables[@]}"; do
  printf '%s\t%s\n' "$table" "$(one "select count(*) from \"$table\"")" >> "$before"
done

sql -c "select id::text from households order by id" > "$OUT/pre-households.tsv"
sql -F $'\t' -c "select household_id::text, device_id::text, encode(wrapped_key, 'hex') from household_key_wraps order by 1, 2" > "$OUT/pre-wraps.tsv"
sql -c "select count(distinct account_id) from members where account_id is not null" > "$OUT/pre-accounts.txt"
sql -F $'\t' -c "select permission, count(*) from member_permissions group by permission order by permission" > "$OUT/pre-permissions.tsv"
sql -c "select count(*) from members" > "$OUT/pre-members.txt"
pre_phone=$(one "select coalesce(phone, '') from accounts where deleted_at is null order by created_at, id limit 1")
sql -c "select count(*) from member_permissions holder join members subject on subject.household_id = holder.household_id where holder.permission = 'board.private' and not exists (select 1 from member_permissions private where private.household_id = subject.household_id and private.member_id = subject.id and private.permission = 'board.private')" > "$OUT/pre-approvals.txt"

# The series must be V12, V12_1 ... V12_6, not lexical order (V12_1 sorts
# before V12__ in a byte sort).
mapfile -t v12 < <(
  find "$MIGRATIONS" -maxdepth 1 -type f -name 'V12*.sql' -printf '%f\n' |
    sort -t_ -k1,1V -k2,2n
)
[ "${#v12[@]}" -eq 7 ] || fail "expected V12 plus six V12.x migrations, found ${#v12[@]}: ${v12[*]}"
case "${v12[0]}" in
  V12__*) ;;
  *) fail "the V12 series did not start with V12__: ${v12[*]}" ;;
esac
case "${v12[6]}" in
  V12_6__*) ;;
  *) fail "the V12 series did not end with V12_6: ${v12[*]}" ;;
esac

# ---------------------------------------------------------------------------
# 3. Apply the core series.
# ---------------------------------------------------------------------------
: > "$OUT/migrate.log"
for migration in "${v12[@]}"; do
  echo "== $migration" | tee -a "$OUT/migrate.log"
  psql "$TARGET_URL" -v ON_ERROR_STOP=1 -1 -f "$MIGRATIONS/$migration" 2>&1 | tee -a "$OUT/migrate.log"
done

if [ "$ADMIN" = "1" ]; then
  for migration in V7__admin_groups.sql V8__admin_group_list.sql V9__admin_phone_personal.sql; do
    echo "== db/admin/$migration" | tee -a "$OUT/migrate.log"
    psql "$TARGET_URL" -v ON_ERROR_STOP=1 -1 -f "$ADMIN_MIGRATIONS/$migration" 2>&1 | tee -a "$OUT/migrate.log"
  done
fi

# ---------------------------------------------------------------------------
# 4. Record the post-migration facts.
# ---------------------------------------------------------------------------
mapfile -t after_tables < <(
  sql -c "select table_name from information_schema.tables where table_schema = 'public' and table_type = 'BASE TABLE' and table_name not like '%schema_history%' order by table_name"
)
: > "$after"
for table in "${after_tables[@]}"; do
  printf '%s\t%s\n' "$table" "$(one "select count(*) from \"$table\"")" >> "$after"
done

preserved=(
  access_tokens accounts admins admin_sessions board_cursors board_heads board_ops
  devices file_blobs idempotency_keys pairing_sessions pending_pairings
  refresh_tokens sync_heads sync_ops task_events tasks trace_spans
)
for table in "${preserved[@]}"; do
  before_count=$(count_in "$table" "$before")
  after_count=$(count_in "$table" "$after")
  [ -n "$before_count" ] || fail "the pre-migration dump is missing table $table"
  [ "$before_count" = "$after_count" ] ||
    fail "row count changed for $table: $before_count -> $after_count"
done

households=$(count_in households "$before")
groups=$(count_in groups "$after")
accounts=$(tr -d '\n' < "$OUT/pre-accounts.txt")
personal=$(one "select count(*) from groups where kind = 'personal'")
[ "$groups" = "$((households + personal))" ] ||
  fail "groups count $groups is not $households old households plus $personal personal groups"
[ "$personal" = "$accounts" ] ||
  fail "personal groups $personal do not match accounts with members $accounts"

# Members are the one tenanted table that grows: every account gets its personal
# member row. The old member rows must all still be in a shared group.
pre_members=$(tr -d '\n' < "$OUT/pre-members.txt")
shared_members=$(one "select count(*) from members m join groups g on g.id = m.group_id where g.kind = 'shared'")
[ "$shared_members" = "$pre_members" ] ||
  fail "shared members $shared_members do not match the $pre_members pre-V12 members"

personal_key_wraps=$(count_in personal_key_wraps "$after")
[ "$personal_key_wraps" = "0" ] ||
  fail "V12 must leave personal_key_wraps empty, found $personal_key_wraps rows"

household_wraps=$(count_in household_key_wraps "$before")
private_wraps=$(count_in scope_key_wraps "$before")
shared_wraps=$(count_in scope_key_wraps "$after")
expected_wraps=$((household_wraps + private_wraps))
[ "$shared_wraps" = "$expected_wraps" ] ||
  fail "scope_key_wraps count $shared_wraps does not match $household_wraps household + $private_wraps private wraps"

# One personal group per account, exactly one owner member in each.
bad_members=$(one "select count(*) from groups g where g.kind = 'personal' and (select count(*) from members m where m.group_id = g.id) <> 1")
[ "$bad_members" = "0" ] || fail "$bad_members personal group(s) do not have exactly one member"
bad_owner=$(one "select count(*) from groups g join members m on m.group_id = g.id where g.kind = 'personal' and (m.account_id is distinct from g.owner_account_id or m.role <> 'owner')")
[ "$bad_owner" = "0" ] || fail "$bad_owner personal group(s) do not have their owner account as the owner member"

# V12_3 moves a device only when its member has an account. A PC-first pairing
# founder may legitimately stay in its shared group; owned devices must not.
owned_shared_devices=$(one "select count(*) from devices d join groups g on g.id = d.group_id join members m on m.id = d.member_id where g.kind = 'shared' and m.account_id is not null")
accountless_shared_devices=$(one "select count(*) from devices d join groups g on g.id = d.group_id join members m on m.id = d.member_id where g.kind = 'shared' and m.account_id is null")
[ "$owned_shared_devices" = "0" ] ||
  fail "$owned_shared_devices owned device(s) still sit in a shared group; V12 moves owned devices to their personal group"

# Permissions in the old shared groups (all pre-V12 groups are shared).
pre_board_private=$(awk -F '\t' '$1 == "board.private" { print $2 }' "$OUT/pre-permissions.tsv")
pre_group_manage=$(awk -F '\t' '$1 == "group.manage" { print $2 }' "$OUT/pre-permissions.tsv")
expected_approvals=$(tr -d '\n' < "$OUT/pre-approvals.txt")
post_board_private=$(one "select count(*) from member_permissions p join groups g on g.id = p.group_id where g.kind = 'shared' and p.permission = 'board.private'")
post_group_manage=$(one "select count(*) from member_permissions p join groups g on g.id = p.group_id where g.kind = 'shared' and p.permission = 'group.manage'")
post_board_write=$(one "select count(*) from member_permissions p join groups g on g.id = p.group_id where g.kind = 'shared' and p.permission = 'board.write'")
post_approvals=$(one "select count(*) from member_permissions p join groups g on g.id = p.group_id where g.kind = 'shared' and p.permission = 'approve.for'")
[ "$post_board_private" -ge "$pre_board_private" ] ||
  fail "shared board.private grants $post_board_private are fewer than the pre-V12 $pre_board_private"
[ "$post_group_manage" -ge "$pre_group_manage" ] ||
  fail "shared group.manage grants $post_group_manage are fewer than the pre-V12 $pre_group_manage"
[ "$post_board_write" = "$pre_members" ] ||
  fail "shared board.write grants $post_board_write do not match the $pre_members old members"
[ "$post_approvals" = "$expected_approvals" ] ||
  fail "approve.for grants $post_approvals do not match the expected $expected_approvals"

# The family group keeps the old id and the epoch-0 copy of its old key.
missing_family=$(psql "$TARGET_URL" -v ON_ERROR_STOP=1 -q -At <<SQL
create temp table hopa_pre_households(id uuid primary key);
\copy hopa_pre_households from '$OUT/pre-households.tsv'
select count(*)
from hopa_pre_households p
left join groups g on g.id = p.id and g.kind = 'shared' and g.type = 'family'
where g.id is null;
SQL
)
[ "$missing_family" = "0" ] || fail "$missing_family old household id(s) are not a shared family group"

missing_wraps=$(psql "$TARGET_URL" -v ON_ERROR_STOP=1 -q -At <<SQL
create temp table hopa_pre_wraps(group_id uuid, device_id uuid, wrapped_key text);
\copy hopa_pre_wraps from '$OUT/pre-wraps.tsv'
select count(*)
from hopa_pre_wraps p
left join scope_key_wraps w
  on w.group_id = p.group_id
 and w.device_id = p.device_id
 and w.scope = 'shared'
 and w.key_epoch = 0
 and encode(w.wrapped_key, 'hex') = p.wrapped_key
where w.device_id is null;
SQL
)
[ "$missing_wraps" = "0" ] || fail "$missing_wraps household key wrap(s) did not become a shared epoch-0 wrap"

# Admin lookups, when the operator asked for them.
admin_phone="not checked"
if [ "$ADMIN" = "1" ]; then
  functions=$(one "select count(*) from pg_proc where proname in ('admin_resolve_member', 'admin_resolve_phone', 'admin_resolve_group', 'admin_list_devices', 'admin_list_all_devices', 'admin_list_groups')")
  [ "$functions" = "6" ] || fail "only $functions of the six admin lookup functions exist after db/admin V7-V9"
  phone=$pre_phone
  if [ -n "$phone" ]; then
    found=$(one "select count(*) from admin_resolve_phone('$phone')")
    [ "$found" -ge 1 ] || fail "admin_resolve_phone('$phone') returned no row on the migrated copy"
    # Never put the phone number in the pasted summary.
    admin_phone="resolved"
  fi
fi

# ---------------------------------------------------------------------------
# 5. Write the evidence summary.
# ---------------------------------------------------------------------------
{
  echo "V12 rehearsal (restored pre-V12 dump)"
  echo "dump: $DUMP"
  echo "target: $(safe_target "$TARGET_URL")"
  echo "migrations: ${v12[*]}"
  echo "row counts: preserved for ${#preserved[@]} tables; households=$households groups=$groups"
  echo "personal groups: $personal (accounts with members: $accounts)"
  echo "devices in shared groups: $owned_shared_devices owned, $accountless_shared_devices account-less (allowed)"
  echo "permissions (shared groups): board.private=$post_board_private group.manage=$post_group_manage board.write=$post_board_write approve.for=$post_approvals"
  echo "family groups: $(count_in households "$before") old ids kept, $(count_in household_key_wraps "$before") epoch-0 wraps copied"
  echo "admin lookups: $admin_phone (phone masked)"
  echo "result: PASS"
} | tee "$OUT/summary.txt"

echo "evidence written to $OUT"
