# Railway database backup service

Create a Railway service from this directory's Dockerfile and attach it to the production environment. Set the
cron schedule to `30 1 * * *` (UTC). The job encrypts each MariaDB dump with `age` before uploading it to the
configured S3 compatible remote. It retains the newest 14 dated backup objects.

Add these variables to the Railway service. The owner supplies the database credentials, age recipient, and
object storage credentials and bucket; do not put them in this repository.

| Variable | Value |
| --- | --- |
| `DB_HOST` | MariaDB host from Railway's private network |
| `DB_PORT` | MariaDB port |
| `DB_NAME` | Production database name |
| `DB_USER` | Backup database user with dump permissions |
| `DB_PASSWORD` | Backup database password |
| `BACKUP_AGE_RECIPIENT` | Public `age` recipient; keep the matching private key outside Railway. Use a classic key (`age-keygen -pq=false`): this image can't use `age1pq...` |
| `RCLONE_CONFIG_REMOTE_TYPE` | `s3` |
| `RCLONE_CONFIG_REMOTE_PROVIDER` | Provider name supported by rclone |
| `RCLONE_CONFIG_REMOTE_ENDPOINT` | S3 compatible endpoint URL |
| `RCLONE_CONFIG_REMOTE_ACCESS_KEY_ID` | Object storage access key |
| `RCLONE_CONFIG_REMOTE_SECRET_ACCESS_KEY` | Object storage secret key |
| `BACKUP_BUCKET` | Destination bucket name |

The remote is named `remote` in the job. Uploaded objects use
`remote:$BACKUP_BUCKET/classquiz-YYYYMMDD-HHMMSS.sql.gz.age`.

Run the restore drill in [RESTORE.md](RESTORE.md) against staging. Alert on a failed cron run and verify the
retained objects periodically in the storage provider.
