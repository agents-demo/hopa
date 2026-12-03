#!/usr/bin/env bash
# Build a synthetic pre-V12 database, dump it, and rehearse the V12 series on a
# restored copy. This is the local proof for tools/scripts/rehearse-v12.sh; the
# Render dump is still the operator's real rehearsal.
#
# Usage (psql, pg_dump and pg_restore must be on PATH):
#   HOPA_REHEARSAL_SERVER_URL=postgresql://USER:PASSWORD@db:5432 \
#   tools/scripts/rehearse-v12-synthetic.sh
#
# Optional:
#   HOPA_REHEARSAL_SOURCE_DB=hopa_rehearsal_source
#   HOPA_REHEARSAL_TARGET_DB=hopa_rehearsal_target
#   HOPA_REHEARSAL_OUT=tools/rehearsal/v12-synthetic
#   HOPA_REHEARSAL_ADMIN=0|1 (default 1)
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
SERVER=${HOPA_REHEARSAL_SERVER_URL:?set HOPA_REHEARSAL_SERVER_URL, e.g. postgresql://USER:PASSWORD@db:5432}
SOURCE_DB=${HOPA_REHEARSAL_SOURCE_DB:-hopa_rehearsal_source}
TARGET_DB=${HOPA_REHEARSAL_TARGET_DB:-hopa_rehearsal_target}
OUT=${HOPA_REHEARSAL_OUT:-"$ROOT/tools/rehearsal/v12-synthetic"}
ADMIN=${HOPA_REHEARSAL_ADMIN:-1}
MIGRATIONS=${HOPA_MIGRATIONS_DIR:-"$ROOT/services/backend/src/main/resources/db/migration"}

mkdir -p "$OUT"
SOURCE_URL="${SERVER%/}/$SOURCE_DB"
TARGET_URL="${SERVER%/}/$TARGET_DB"

psql "$SERVER/postgres" -v ON_ERROR_STOP=1 -c "drop database if exists \"$SOURCE_DB\" with (force)"
psql "$SERVER/postgres" -v ON_ERROR_STOP=1 -c "drop database if exists \"$TARGET_DB\" with (force)"
psql "$SERVER/postgres" -v ON_ERROR_STOP=1 -c "create database \"$SOURCE_DB\""
psql "$SERVER/postgres" -v ON_ERROR_STOP=1 -c "create database \"$TARGET_DB\""

mapfile -t pre_v12 < <(
  find "$MIGRATIONS" -maxdepth 1 -type f -name 'V*.sql' -printf '%f\n' |
    grep -Ev '^V12' |
    sort -V
)
[ "${#pre_v12[@]}" -eq 11 ] || {
  echo "expected V1..V11, found ${#pre_v12[@]}: ${pre_v12[*]}" >&2
  exit 1
}

echo "== migrating $SOURCE_DB to V11"
for migration in "${pre_v12[@]}"; do
  psql "$SOURCE_URL" -v ON_ERROR_STOP=1 -q -1 -f "$MIGRATIONS/$migration"
done

echo "== seeding the synthetic pre-V12 rows"
psql "$SOURCE_URL" -v ON_ERROR_STOP=1 -q -f "$ROOT/tools/scripts/rehearse-v12-synthetic.sql"

echo "== dumping $SOURCE_DB"
pg_dump --no-owner --no-privileges --format=plain --file="$OUT/pre-v12.sql" "$SOURCE_URL"

echo "== rehearsing the V12 series on $TARGET_DB"
HOPA_REHEARSAL_DATABASE_URL="$TARGET_URL" \
HOPA_REHEARSAL_DUMP="$OUT/pre-v12.sql" \
HOPA_REHEARSAL_ADMIN="$ADMIN" \
HOPA_REHEARSAL_OUT="$OUT" \
  "$ROOT/tools/scripts/rehearse-v12.sh"

echo
echo "Synthetic pre-V12 dump: $OUT/pre-v12.sql"
echo "Evidence: $OUT/summary.txt"
