# Restore drill

Run this drill against the Railway **staging** database only. Never point the restore command at production.
Have the `age` private identity file and rclone's remote credentials available in a controlled operator
environment. Do not commit either credential.

1. Choose a dated object from the bucket and download it to a temporary directory:

   ```sh
   mkdir -m 700 -p /tmp/classquiz-restore
   rclone copyto "remote:$BACKUP_BUCKET/classquiz-YYYYMMDD-HHMMSS.sql.gz.age" \
     /tmp/classquiz-restore/backup.sql.gz.age
   ```

2. Restore into staging. Supply the staging connection values through the operator's secure environment or
   secret manager, and use the matching private age identity:

   ```sh
   age -d -i /secure/path/age-identity.txt /tmp/classquiz-restore/backup.sql.gz.age \
     | gunzip \
     | mariadb --host="$STAGING_DB_HOST" --port="$STAGING_DB_PORT" \
         --user="$STAGING_DB_USER" --password="$STAGING_DB_PASSWORD" "$STAGING_DB_NAME"
   ```

3. Compare row counts for `students`, `attendance`, and `run_answers` in staging with counts recorded from
   production for the backup time. Use the application's approved read-only reporting process; do not include
   credentials or student data in the drill report. Investigate any mismatch before marking the drill complete.

4. Remove the local encrypted archive and record the date, backup object, three count comparisons, and outcome
   in the B30 notes. Keep no decrypted dump after the drill.
