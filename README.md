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

## Project rules

See `AGENTS.md` for the coding, security and Git rules, and `TASKS.md` for the task list.
