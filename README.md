# ClassQuiz backend

The Spring Boot API and MariaDB schema for ClassQuiz, a lecture-room attendance and quiz system.
This folder is the `backend` branch. The Preact frontend lives on the `frontend` branch.

- Java 21, Spring Boot 4.1 (Spring Web MVC on virtual threads)
- `JdbcTemplate` (no JPA), MariaDB 11 LTS, Flyway migrations
- Tests: JUnit 5 and Testcontainers (MariaDB)

The API is served on port `8080` under `/api`. `api/openapi.yaml` is the contract for every route.

## Requirements

- JDK 21 (`JAVA_HOME` must point to it; in IntelliJ, set the project SDK to 21)
- MariaDB 11 LTS for running the app
- Docker for the tests

Maven doesn't need to be installed: `./mvnw` downloads the pinned version (3.9.16) the first time.

## Configure the database

Create the database and a user once:

```sql
CREATE DATABASE quizdb CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'quiz'@'localhost' IDENTIFIED BY '<choose a password>';
GRANT ALL ON quizdb.* TO 'quiz'@'localhost';
```

The app reads its database settings only from these environment variables. They have no defaults, and the
app refuses to start if one is missing:

| Variable | Example |
| --- | --- |
| `DB_URL` | `jdbc:mariadb://localhost:3306/quizdb` |
| `DB_USER` | `quiz` |
| `DB_PASSWORD` | the password you chose |

Keep them in a `.env` file or your shell profile. Never commit `.env`.

## Run

```sh
export DB_URL=jdbc:mariadb://localhost:3306/quizdb DB_USER=quiz DB_PASSWORD=...
./mvnw spring-boot:run
```

To load the sample quiz from `db/seed.sql` as well, run with the `dev` profile:

```sh
SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run
```

The seed only adds rows that are missing, so restarting with `dev` is safe. Never use the `dev` profile in
production.

## Database migrations

Flyway owns the schema. On startup it applies every new script in `src/main/resources/db/migration`.

- `V1__baseline.sql` is the original `db/schema.sql` without its `CREATE DATABASE` / `USE` lines.
- A database that was created from `db/schema.sql` before Flyway was added is recorded as version 1 on the
  first start. Its tables and data are left as they are.
- Every schema change is a new `V<n>__<description>.sql`. Never edit a migration that has already been applied.
- `flyway clean` is disabled, so Flyway can never drop the database.

## Test and build

```sh
./mvnw test      # Docker must be running
./mvnw package   # builds target/quiz-server-0.1.0.jar
```

The tests start one MariaDB 11.4 container whose data stays in memory, so they don't need a local MariaDB.

## Deploying (one VPS)

`deploy/` runs three containers with Docker Compose:

- **db:** MariaDB 11.4, with a named volume and a healthcheck.
- **app:** this API, built by the multi-stage `Dockerfile` on a Java 21 JRE, running as a non-root user with the
  `prod` profile.
- **caddy:** HTTPS for `$DOMAIN`. It serves the web app from `deploy/frontend-dist`, proxies `/api` without
  buffering (for SSE) and limits request bodies to 21 MiB for `POST /api/ai/questions` and 2 MiB for the rest of
  `/api`.

Only Caddy is published (ports 80 and 443).

```sh
# 1. the web app
cd ../Frontend && pnpm build && rm -rf ../backend_DB/deploy/frontend-dist && cp -r dist ../backend_DB/deploy/frontend-dist
# 2. settings: copy and fill in (DOMAIN must point at the server for the certificate)
cd ../backend_DB/deploy && cp .env.example .env && chmod 600 .env && $EDITOR .env
# 3. start
docker compose up -d --build && docker compose ps
```

The `prod` profile sets `server.forward-headers-strategy=native`, so the failed-login limit sees the client's
address from Caddy's `X-Forwarded-For`. It does that only for requests from a trusted proxy: loopback or a private
range, which includes the compose network.

**Oracle Cloud:** moving here from Railway, step by step: [`deploy/oracle/README.md`](deploy/oracle/README.md).

**Encrypted off-site backups:** set `BACKUP_*` in `deploy/.env` and run `docker compose run --rm -T backup` from cron.

**Local backups:** `deploy/backup.sh` takes a `mariadb-backup` into `deploy/backups/` and keeps the newest 14. Run it
nightly from cron, and copy the archives off the server:

```cron
30 1 * * * /opt/classquiz/deploy/backup.sh >> /var/log/classquiz-backup.log 2>&1
```

To restore, stop the stack. Then extract an archive, run
`mariadb-backup --copy-back --target-dir=<dir>` into an empty data volume, and `chown -R mysql:mysql` it.

## Deploying (Railway)

The other option: three Railway services in EU West (Amsterdam). These are `mariadb` (private, with volume
backups), `backend` (private, the same `Dockerfile`) and `web` (public: Caddy with the frontend build,
from branch `frontend`). The step-by-step setup, startup check, cost estimate and usage limit are in
[`deploy/railway/README.md`](deploy/railway/README.md).

## CI

`.github/workflows/backend.yml` runs on pushes and pull requests to `backend`. It has three jobs:

- `./mvnw verify` (Testcontainers on the runner's Docker);
- Gitleaks;
- OWASP Dependency-Check on the runtime jars. This job fails on CVSS 7 or higher.

Dependency-Check needs a repository secret `NVD_API_KEY` (free from nvd.nist.gov).

## Load test (500 students checking in)

`load/checkin.js` (k6) opens a lecture for course LOAD999 and checks in 500 students within 120 s, 50 at a time.
It passes when:

- check-in requests have a p95 under 500 ms and under 1 % errors;
- every student is recorded exactly once.

The students are fake and get their tokens from `/api/dev/test-login`, so the stack must run with
`SPRING_PROFILES_ACTIVE=prod,dev`. **Use local or test stacks only, never production.**

```sh
cd deploy
cat ../load/cleanup.sql ../load/seed.sql | docker compose exec -T db sh -c 'mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE"'
cd .. && k6 run -e BASE_URL=https://localhost -e INSECURE=1 load/checkin.js
# afterwards
cd deploy && docker compose exec -T db sh -c 'mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE"' < ../load/cleanup.sql
```

Piping `cleanup.sql` in before `seed.sql` makes the seed safe to repeat.

## Project rules

See `AGENTS.md` for the coding, security and Git rules, and `TASKS.md` for the task list.
