FROM debian:bookworm-slim

RUN apt-get update \
    && apt-get install -y --no-install-recommends age ca-certificates gzip mariadb-client rclone \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system backup \
    && useradd --system --gid backup --home-dir /nonexistent --shell /usr/sbin/nologin backup

WORKDIR /app
COPY --chown=backup:backup backup.sh /app/backup.sh
RUN chmod 0555 /app/backup.sh

USER backup:backup
ENTRYPOINT ["/app/backup.sh"]
