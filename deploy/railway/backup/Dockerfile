FROM debian:bookworm-slim

# Debian already has a "backup" user and group, so this one has its own name.
RUN apt-get update \
    && apt-get install -y --no-install-recommends age ca-certificates gzip mariadb-client rclone \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 10002 dbbackup \
    && useradd --system --uid 10002 --gid dbbackup --home-dir /nonexistent --shell /usr/sbin/nologin dbbackup

WORKDIR /app
COPY --chown=dbbackup:dbbackup backup.sh /app/backup.sh
RUN chmod 0555 /app/backup.sh

USER dbbackup:dbbackup
ENTRYPOINT ["/app/backup.sh"]
