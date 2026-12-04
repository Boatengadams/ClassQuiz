# ClassQuiz backend

Spring Boot API and MariaDB schema for ClassQuiz, a lecture-room attendance and quiz system.
Branch: `backend`. This folder is a linked Git worktree of the same repository as `../` (branch `frontend`).
The two branches are never merged. Plan: https://claude.ai/artifact/MRGpyh1jQzWFCLySdUf1jK

## Git rules

- Run Git commands from this folder. They commit to `backend`. Confirm with `git branch --show-current`.
- Never `checkout`/`switch` to `frontend`, and never merge or rebase between the two branches.
- Commit freely: small commits with tests passing, message `<area>: <what changed>`.
- Commits are **in the user's name only**: no `Co-Authored-By`, `Claude-Session` or "Generated with" lines.
  Never change Git identity or pass `--author`.
- **Never push.** Never commit `.env`, `target/`, `.idea/` or secrets.

## Stack (agreed)

- Java 21. Spring Boot 4.1.x. Upgrade from 3.3.5 is the first task, and IntelliJ must be set to JDK 21.
- Spring Web MVC with virtual threads (`spring.threads.virtual.enabled=true`).
- **`JdbcTemplate` only, no JPA.** Every query uses `?` placeholders. Never build SQL by joining strings with
  user input. Fixed SQL fragments chosen in code (as in `setStatus`) are fine.
- MariaDB 11 LTS with `mariadb-java-client`.
- **Flyway** with migrations in `src/main/resources/db/migration`. `V1__baseline.sql` comes from
  `db/schema.sql`, and every later change is a new `V<n>__<name>.sql`. Never edit a migration that has been
  applied. `db/seed.sql` becomes a dev-only seed and must never contain real passwords.
- Spring Security 7: OAuth2 client (Google), resource server (JWT), WebAuthn (passkeys), method security.
- Bean Validation on every request record. Caffeine for in-memory caches. Bucket4j for rate limits.
- OWASP Java HTML Sanitizer for lecturer and AI text. Apache Tika for upload type checks.
- Commons CSV and Apache POI for import and export.
- Anthropic Java SDK on `claude-haiku-5-5` for quiz generation. Keep every prompt under 100,000 tokens.
- Tests: JUnit 5, Testcontainers (MariaDB), Spring Security Test.

## Commands

| Task | Command |
| --- | --- |
| Run | `./mvnw spring-boot:run` (add the Maven wrapper first; until then `mvn`) |
| Test | `./mvnw test` (Docker must be running for Testcontainers) |
| Build | `./mvnw package` |

The server listens on `:8080` with context path `/api`.

## The API contract

`api/openapi.yaml` is the single source of truth. Change it first, then the code, then tell the user the
frontend needs `pnpm gen:api`. The current spec and code **don't match the frontend yet**. Aligning them is
an early task, using the frontend's `src/api/types.ts` and `docs/BACKEND_HANDOVER.md` as input.

- Errors: `{ "message", "code", "details"? }` with a stable lower_snake_case `code`. Use one
  `@RestControllerAdvice` for all errors. Never return stack traces or internal messages
  (`server.error.include-message=never`).
- Request and response bodies are Java records (DTOs). Never return raw `Map`s or database rows from new code.

## Package layout

Group code by module under `com.quiz`, one package per area:

- `common` holds errors, security config, clock and audit.
- `identity` holds lecturers, students, the register, Google linking and passkeys.
- `course` holds courses and enrolments.
- `venue` holds polygons.
- `attendance` holds sessions, check-ins and flags.
- `quiz` holds quizzes, laps, answers and ranking.
- `ai` holds question generation.
- `reporting` holds exports.

Inside each package: `*Controller`, `*Service` (business rules), `*Repository` (SQL only), and records for
DTOs. Move the existing classes into this layout as you touch them.

## Security rules

- No defaults for secrets. `DB_PASSWORD`, the JWT signing key, the Google client secret and the Anthropic
  key come from environment variables (`.env`, never committed) and the app fails to start if they're missing.
  Remove the `quiz123` default.
- Every lecturer and admin endpoint requires authentication plus `@PreAuthorize` with the role. Students only
  ever see their own data.
- Passwords use BCrypt. Access JWTs last 15 minutes. Refresh tokens rotate on each use and are stored hashed.
- CORS allows only the configured frontend origin (`app.frontend-origin`), never `*`.
- Rate-limit per authenticated student and per session, never per IP (500 students may share one campus IP).
- Write an audit-log row (who, what, when, why) on every account link, unlink, device reset, manual override
  and export. The audit table is insert-only.
- CSV import: max 2 MB, check the real type with Tika, validate every row and report row errors.
  CSV export: prefix cells starting with `=`, `+`, `-`, `@`, tab or carriage return with `'`.
- Clean lecturer-entered and AI-generated text with the OWASP sanitizer before storing it.

## Business rules

### Check-in (attendance)

Run the checks in this order. The first failure rejects the check-in with a specific error `code`:

1. Valid JWT and a passkey-verified device.
2. The code matches an open attendance session (cached) within its window.
3. The index number matches the one linked to this account.
4. The student is under the attempt limit.
5. GPS accuracy is 50 m or better.
6. The point is inside the venue polygon (`ST_Contains` on a `POLYGON` column with a `SPATIAL INDEX`).

Then do one insert, protected by a unique `(attendance_session_id, student_id)` constraint. Store the
inside/outside result, the accuracy, the location rounded to 3 decimals and the IP. Flag (don't reject)
check-ins from outside the campus IP range, with accuracy over 30 m, or in the last minute of the window.

### Quiz

- Only students checked in to the linked attendance session may join its quiz.
  Remove the "second device takes over the index" behaviour.
- The correct option is never included in any student response.
- Store the currently unlocked lap on the session. Serve and accept answers only for unlocked laps.
- Measure answer time on the server, from when the lap was released. Client-sent times may only make it
  shorter, never longer, and get no credit under 300 ms.
- Keep `INSERT IGNORE` on the answers primary key, so retries never count twice.
- Offline mode is dropped: delete `PROTOTYPE_KEY`, `fallback_code`, `unlock_code` and the key responses.

### Data protection

- Keep check-in data for the academic year plus the agreed retention period. Purge it with a scheduled job.
- Never store raw location tracks.

## Testing

Every endpoint, business rule and security check gets a test. Use Testcontainers MariaDB for anything that
touches SQL, including spatial queries and unique constraints. Use Spring Security Test to check that each role
can and cannot reach each endpoint. All tests pass before a commit.
