#!/usr/bin/env bash
# Restores a gzipped SQL dump from standard input into this server's EMPTY database, then prints the row counts.
# The decrypted dump is never written to disk, and the age identity stays on your own computer:
#   age -d -i identity.txt backup.sql.gz.age | ssh SERVER /opt/classquiz/deploy/oracle/restore.sh
# Run it before the API's first start (only the db container running). It refuses a database that has tables.
set -euo pipefail

cd "$(dirname "$0")/.."
fail() { printf '%s\n' "$1" >&2; exit 1; }

docker compose ps --status running --services | grep -qx db || fail 'Start the database first: docker compose up -d --wait db'
if docker compose ps --status running --services | grep -qx app; then
  fail 'Stop the API first: docker compose stop app'
fi

tables=$(docker compose exec -T db sh -c 'MYSQL_PWD="$MARIADB_PASSWORD" mariadb --user="$MARIADB_USER" --batch \
  --skip-column-names -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = \"$MARIADB_DATABASE\""' </dev/null)
[[ $tables == 0 ]] || fail "This database already has $tables tables. Nothing was changed."

gunzip | docker compose exec -T db sh -c 'MYSQL_PWD="$MARIADB_PASSWORD" mariadb --user="$MARIADB_USER" "$MARIADB_DATABASE"' \
  || fail 'Restore failed. The database may be half filled: empty it before you try again.'

echo 'Restored. Rows per table:'
docker compose exec -T db sh < oracle/counts.sh
