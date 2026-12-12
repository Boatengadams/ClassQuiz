#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
BIN="$WORK/bin"
mkdir -p "$BIN"
export TEST_STATE="$WORK/state"
export TEST_REMOTE="$WORK/remote"
mkdir -p "$TEST_REMOTE" "$TEST_STATE"

cat > "$BIN/mariadb-dump" <<'STUB'
#!/usr/bin/env bash
set -euo pipefail
if [[ ${DUMP_FAIL:-0} == 1 ]]; then exit 31; fi
printf 'stub database dump\n'
STUB
cat > "$BIN/age" <<'STUB'
#!/usr/bin/env bash
set -euo pipefail
if [[ ${AGE_FAIL:-0} == 1 ]]; then exit 32; fi
output=''
while (($#)); do
  if [[ $1 == -o ]]; then output=$2; shift 2; else shift; fi
done
[[ -n $output ]]
cat > "$output"
STUB
cat > "$BIN/rclone" <<'STUB'
#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$*" >> "$TEST_STATE/calls"
case "$1" in
  copyto)
    [[ ${UPLOAD_FAIL:-0} == 1 ]] && exit 33
    cp "$2" "$TEST_REMOTE/${3##*/}"
    ;;
  lsf)
    for object in "$TEST_REMOTE"/classquiz-*.sql.gz.age; do
      [[ -e "$object" ]] && basename "$object"
    done
    ;;
  deletefile)
    rm -f "$TEST_REMOTE/${2##*/}"
    ;;
  *) exit 34 ;;
esac
STUB
chmod +x "$BIN"/*
export PATH="$BIN:$PATH"
export DB_HOST=localhost DB_PORT=3306 DB_NAME=quiz DB_USER=quiz DB_PASSWORD=stub
export BACKUP_AGE_RECIPIENT=age1stub
export RCLONE_CONFIG_REMOTE_TYPE=s3 RCLONE_CONFIG_REMOTE_PROVIDER=Other
export RCLONE_CONFIG_REMOTE_ENDPOINT=https://example.invalid
export RCLONE_CONFIG_REMOTE_ACCESS_KEY_ID=stub RCLONE_CONFIG_REMOTE_SECRET_ACCESS_KEY=stub
export BACKUP_BUCKET=classquiz

fail() { printf 'FAIL: %s\n' "$1" >&2; exit 1; }
reset_case() {
  rm -f "$TEST_STATE/calls"
  find "$TEST_REMOTE" -type f -delete
  unset DUMP_FAIL UPLOAD_FAIL AGE_FAIL || true
}
backup_count() { find "$TEST_REMOTE" -maxdepth 1 -type f -name 'classquiz-*.sql.gz.age' | wc -l; }

# Success: one new timestamped object and exactly the three oldest of 16 removed.
reset_case
for n in $(seq -w 1 16); do : > "$TEST_REMOTE/classquiz-20261212-0000${n}.sql.gz.age"; done
bash "$SCRIPT_DIR/backup.sh" >/dev/null 2>&1 || fail 'success case exited non-zero'
[[ $(backup_count) -eq 14 ]] || fail 'success case did not retain exactly 14 objects'
[[ $(find "$TEST_REMOTE" -maxdepth 1 -type f -name 'classquiz-20261212-000001*.age' | wc -l) -eq 0 ]] || fail 'oldest object was retained'
[[ $(grep -Ec '^copyto .+ remote:classquiz/classquiz-[0-9]{8}-[0-9]{6}\.sql\.gz\.age$' "$TEST_STATE/calls") -eq 1 ]] || fail 'upload name did not match timestamp format'
[[ $(grep -c '^copyto ' "$TEST_STATE/calls") -eq 1 ]] || fail 'expected one upload'
[[ $(grep -c '^deletefile ' "$TEST_STATE/calls") -eq 3 ]] || fail 'expected exactly three deletions'

# Failed upload must not trigger any deletion.
reset_case
for n in $(seq -w 1 16); do : > "$TEST_REMOTE/classquiz-20261212-0000${n}.sql.gz.age"; done
UPLOAD_FAIL=1; export UPLOAD_FAIL
if bash "$SCRIPT_DIR/backup.sh" >/dev/null 2>&1; then fail 'upload failure returned success'; fi
[[ $(grep -c '^deletefile ' "$TEST_STATE/calls" 2>/dev/null || true) -eq 0 ]] || fail 'upload failure deleted objects'
[[ $(backup_count) -eq 16 ]] || fail 'upload failure changed remote objects'

# Failed dump must not upload or delete.
reset_case
for n in $(seq -w 1 16); do : > "$TEST_REMOTE/classquiz-20261212-0000${n}.sql.gz.age"; done
DUMP_FAIL=1; export DUMP_FAIL
if bash "$SCRIPT_DIR/backup.sh" >/dev/null 2>&1; then fail 'dump failure returned success'; fi
[[ $(grep -c '^copyto ' "$TEST_STATE/calls" 2>/dev/null || true) -eq 0 ]] || fail 'dump failure uploaded an object'
[[ $(grep -c '^deletefile ' "$TEST_STATE/calls" 2>/dev/null || true) -eq 0 ]] || fail 'dump failure deleted objects'
[[ $(backup_count) -eq 16 ]] || fail 'dump failure changed remote objects'

# Empty recipient must fail before invoking dump.
reset_case
BACKUP_AGE_RECIPIENT=''; export BACKUP_AGE_RECIPIENT
if bash "$SCRIPT_DIR/backup.sh" >/dev/null 2>&1; then fail 'empty recipient returned success'; fi
[[ ! -e "$TEST_STATE/calls" ]] || fail 'empty recipient reached rclone'
BACKUP_AGE_RECIPIENT=age1stub; export BACKUP_AGE_RECIPIENT

printf 'backup tests passed\n'
