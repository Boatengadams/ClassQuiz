#!/usr/bin/env bash
set -euo pipefail

fail() {
  printf '%s\n' "$1" >&2
  exit 1
}

for required in DB_HOST DB_PORT DB_NAME DB_USER DB_PASSWORD BACKUP_AGE_RECIPIENT \
  RCLONE_CONFIG_REMOTE_TYPE RCLONE_CONFIG_REMOTE_PROVIDER RCLONE_CONFIG_REMOTE_ENDPOINT \
  RCLONE_CONFIG_REMOTE_ACCESS_KEY_ID RCLONE_CONFIG_REMOTE_SECRET_ACCESS_KEY BACKUP_BUCKET; do
  [[ -n ${!required:-} ]] || fail 'Required backup configuration is missing.'
done

tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
name="classquiz-$(date -u +%Y%m%d-%H%M%S).sql.gz.age"
remote="remote:${BACKUP_BUCKET}"

if ! MYSQL_PWD="$DB_PASSWORD" mariadb-dump --host="$DB_HOST" --port="$DB_PORT" --user="$DB_USER" \
  --single-transaction --routines --triggers "$DB_NAME" 2>/dev/null \
  | gzip 2>/dev/null \
  | age -r "$BACKUP_AGE_RECIPIENT" -o "$tmp" 2>/dev/null; then
  fail 'Database dump or encryption failed.'
fi

if ! rclone copyto "$tmp" "$remote/$name" >/dev/null 2>&1; then
  fail 'Backup upload failed.'
fi

if ! listing=$(rclone lsf "$remote" --files-only 2>/dev/null); then
  fail 'Could not list remote backups.'
fi

mapfile -t backups < <(printf '%s\n' "$listing" | LC_ALL=C sort | sed -n '/^classquiz-[0-9]\{8\}-[0-9]\{6\}\.sql\.gz\.age$/p')
remove_count=$((${#backups[@]} - 14))
if (( remove_count > 0 )); then
  for ((index=0; index<remove_count; index++)); do
    rclone deletefile "$remote/${backups[index]}" >/dev/null 2>&1 || fail 'Could not prune an old backup.'
  done
fi
