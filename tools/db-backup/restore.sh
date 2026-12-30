#!/usr/bin/env bash
# Brings a nightly copy back into a NEW database. It never touches one that exists.
#   restore.sh <key.pem> <cert.pem> <Postgres container> <new database's name> [db/<time>.dump.cms, else the newest]
# Needs R2_ENDPOINT, R2_BUCKET, R2_ACCESS_KEY_ID and R2_SECRET_ACCESS_KEY, docker, openssl and curl. See README.md.
set -euo pipefail
umask 077
KEY=$1 CERT=$2 PG=$3 NEW=$4
. "$(cd "$(dirname "$0")" && pwd)/r2.sh"
[[ $NEW =~ ^[a-z][a-z0-9_]*$ ]] || { echo 'the name: small letters, digits and _'; exit 1; }
FILE=${5:-$(r2_list db/ | tail -1)}
[[ $FILE =~ ^db/([0-9]{4}-[0-9]{2}-[0-9]{2})T([0-9]{2})([0-9]{2})Z\.dump\.cms$ ]] || { echo "no copy: $FILE"; exit 1; }
TAKEN="${BASH_REMATCH[1]} ${BASH_REMATCH[2]}:${BASH_REMATCH[3]}:00+00"
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
sql() { docker exec -i "$PG" psql -U postgres -v ON_ERROR_STOP=1 -qAt "$@"; }

echo "Restoring $FILE into $NEW"
r2_get "$FILE" "$TMP/sealed"
openssl cms -decrypt -binary -inform DER -in "$TMP/sealed" -inkey "$KEY" -recip "$CERT" -out "$TMP/dump"
r2_list db-gone/ > "$TMP/gone"
sql -c "CREATE DATABASE $NEW"   # fails when it exists
docker exec -i "$PG" pg_restore -U postgres -d "$NEW" --no-owner --no-privileges --exit-on-error < "$TMP/dump"

# Accounts deleted after the copy was made are deleted again, as DELETE /api/me does (server/accounts.js).
{
  echo 'BEGIN; CREATE TEMP TABLE marks (at bigint, hash text);'
  sed -nE "s#^db-gone/([0-9]+)-([0-9a-f]{64})\$#INSERT INTO marks VALUES (\1, '\2');#p" "$TMP/gone"
  cat <<SQL
CREATE TEMP TABLE gone AS SELECT u.id FROM users u JOIN marks m ON m.hash = encode(sha256(convert_to(u.id, 'UTF8')), 'hex')
  WHERE to_timestamp(m.at) >= '$TAKEN';
UPDATE ski_groups g SET owner_id = COALESCE((SELECT m.user_id FROM group_members m WHERE m.group_id = g.id
  AND m.user_id NOT IN (SELECT id FROM gone) ORDER BY m.joined_at NULLS FIRST, m.user_id LIMIT 1), g.owner_id) WHERE g.owner_id IN (SELECT id FROM gone);
DELETE FROM group_notices n USING users u, gone WHERE u.id = gone.id AND (n.who = u.name OR n.by_name = u.name)
  AND n.group_id IN (SELECT group_id FROM group_members WHERE user_id = u.id);
DELETE FROM logs WHERE user_id IS NULL AND device_id IN (SELECT device_id FROM logs WHERE user_id IN (SELECT id FROM gone) AND device_id IS NOT NULL);
DELETE FROM logs WHERE user_id IN (SELECT id FROM gone);
DELETE FROM queue_samples WHERE user_id IN (SELECT id FROM gone);
DELETE FROM found_runs WHERE user_id IN (SELECT id FROM gone);
UPDATE webcams SET added_by = NULL WHERE added_by IN (SELECT id FROM gone);
DELETE FROM users WHERE id IN (SELECT id FROM gone);
DELETE FROM ski_groups g WHERE NOT EXISTS (SELECT 1 FROM group_members m WHERE m.group_id = g.id);
SELECT 'accounts deleted again: ' || count(*) FROM gone;
COMMIT;
SELECT 'users ' || count(*) FROM users; SELECT 'friendships ' || count(*) FROM friendships;
SELECT 'groups ' || count(*) FROM ski_groups; SELECT 'group messages ' || count(*) FROM group_messages; SELECT 'log lines ' || count(*) FROM logs;
SQL
} | sql -d "$NEW"
echo Done
