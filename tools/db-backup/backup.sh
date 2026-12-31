#!/usr/bin/env bash
# Pistio's database, every night, encrypted, to the private R2 bucket. Runs on the Raspberry Pi from root's crontab; see README.md.
# The server removes copies older than 30 days and emails when a night is missing (server/dbbackup.js).
set -euo pipefail
umask 077
HERE=$(cd "$(dirname "$0")" && pwd)
KEYS=${KEYS:-/etc/pistio-backup}   # pi.crt, pi.key and mac.crt

exec 9>/run/lock/pistio-db-backup; flock -n 9 || { echo 'already running'; exit 1; }
trap 'echo "$(date -Is) FAILED (line $LINENO)"' ERR

APP=$(docker ps --format '{{.Names}} {{.Image}}' | awk '!n && $2 ~ /\/pistio:/ {print $1; n = 1}')
[ -n "$APP" ] || { echo "$(date -Is) FAILED: Pistio's server isn't running"; exit 1; }
of() { docker exec "$APP" printenv "$1"; }
R2_ENDPOINT=$(of R2_ENDPOINT) R2_BUCKET=$(of R2_BUCKET) R2_ACCESS_KEY_ID=$(of R2_ACCESS_KEY_ID) R2_SECRET_ACCESS_KEY=$(of R2_SECRET_ACCESS_KEY)
. "$HERE/r2.sh"
DB=$(of DATABASE_URL | sed -E 's#^.*@([^:/]+).*$#\1#')   # the name of the database's container

TMP=$(mktemp -d /var/tmp/pistio-db.XXXXXX)
trap 'rm -rf "$TMP"' EXIT
NAME=db/$(date -u +%Y-%m-%dT%H%MZ).dump.cms

# Live positions stay out: the privacy page promises there is never a history of them. The other one is a cache.
docker exec "$DB" pg_dump -U postgres -Fc --exclude-table-data=locations --exclude-table-data=overpass_cache pistio > "$TMP/dump"
# To a file: a reader that stops early (grep -q, awk's exit) breaks the pipe, and pipefail then calls a good copy a failure.
docker exec -i "$DB" pg_restore --list < "$TMP/dump" > "$TMP/list"
grep -q 'TABLE DATA public users' "$TMP/list"

# Either key opens it: the Pi's, or the one on Bogdan's Mac when the Pi is gone.
openssl cms -encrypt -binary -stream -outform DER -aes-256-cbc -in "$TMP/dump" -out "$TMP/sealed" "$KEYS/pi.crt" "$KEYS/mac.crt"
r2_put "$TMP/sealed" "$NAME"

# What R2 has must open again and be the same, or the copy goes and the night counts as missed.
r2_get "$NAME" "$TMP/back"
if ! openssl cms -decrypt -binary -inform DER -in "$TMP/back" -inkey "$KEYS/pi.key" -recip "$KEYS/pi.crt" | cmp -s - "$TMP/dump"; then
  r2 "/$NAME" -X DELETE -o /dev/null
  echo "$(date -Is) FAILED: the copy in R2 doesn't open"; exit 1
fi
echo "$(date -Is) ok: $NAME, $(stat -c %s "$TMP/sealed") bytes"
