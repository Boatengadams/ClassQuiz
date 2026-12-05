#!/usr/bin/env bash
# Nightly backup of the ClassQuiz database with mariadb-backup; keeps the newest 14.
# Run from cron on the VPS, e.g.  30 1 * * *  /opt/classquiz/deploy/backup.sh >> /var/log/classquiz-backup.log 2>&1
# Backups land in deploy/backups/ (mounted in the db container at /backups). Copy them off the server too.
set -euo pipefail

cd "$(dirname "$0")"
KEEP=${KEEP:-14}
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
NAME="classquiz-${STAMP}"

# The root password stays inside the container: it is read there from its own environment, never passed here.
docker compose exec -T db sh -c '
  set -e
  dir="/backups/'"${NAME}"'"
  MYSQL_PWD="$MARIADB_ROOT_PASSWORD" mariadb-backup --backup --user=root --target-dir="$dir" >/dev/null 2>&1 \
    || { echo "mariadb-backup failed" >&2; rm -rf "$dir"; exit 1; }
  mariadb-backup --prepare --target-dir="$dir" >/dev/null 2>&1 \
    || { echo "prepare failed" >&2; rm -rf "$dir"; exit 1; }
  tar -C /backups -czf "/backups/'"${NAME}"'.tar.gz" "'"${NAME}"'"
  rm -rf "$dir"
  # keep the newest '"${KEEP}"' archives (the files belong to the container, so prune them in there)
  ls -1t /backups/classquiz-*.tar.gz | tail -n +'"$((KEEP + 1))"' | xargs -r rm -f --
  echo "$(ls -1 /backups/classquiz-*.tar.gz | wc -l) kept"
' | sed "s/^/$(date -u +%FT%TZ) backup ${NAME}.tar.gz done; /"
