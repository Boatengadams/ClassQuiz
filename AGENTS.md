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

## Task lock

Tasks are in `TASKS.md` (B1, B2, …). Every prompt names exactly one task. While working on it:

1. Do only that task. Don't start or "improve" any other task.
2. Change only the files that task lists under "May change". Every other file is locked: no edits, renames,
   moves, deletes or reformatting.
3. No unrequested dependency upgrades, refactors, renames or features beyond the task's "Done when" list.
4. If you can't finish without touching a locked file, stop, explain what you need and wait for approval.
5. When done, change only that task's `Status` line to `done` and list anything you found but didn't change
   under its `Notes`.
6. Don't start the next task until the user names it.

## Added scope (4 Dec 2026)

- **Register:** each course's student list holds name, ref ID and index number (CSV import or manual).
- **Sign-in:** the first time, a student continues with Google and links the account with their **ref number**.
  After that sign-in is automatic, and each session asks only for the **index number**.
- **One code per lecture:** the lecturer's code + the student's index number records attendance (all check-in
  checks). Lap 1 of that lecture's quiz then loads.
- **Randomisation:** a per-quiz on/off setting. When on, each student gets their own question order within each
  lap. Derive it from a seed of `hash(sessionId, studentId, lap)`, so a reload gives the same order. The server
  decides the order, never the client.
- **Question pool (nCx):** an optional `questionsPerStudent` (x) per lap. Each student gets x of the lap's n
  questions, chosen with the same seed. Scoring and statistics count only the questions that student was served.
- **AI scope:** generation prompts include the course offering's content and ask for questions framed around
  real-world business situations or problems.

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
6. The point is inside the venue polygon (`ST_Contains` on a `POLYGON` column with a `SPATIAL INDEX`), or within
   the venue's `margin_m` metres of its edge (B19, default 20 m, set per venue by the admin, for indoor GPS drift).

Then do one insert, protected by a unique `(attendance_session_id, student_id)` constraint. Store the
inside/outside result, the accuracy and the location rounded to 3 decimals. Never store the client IP: students
check in over mobile data, so it says nothing about where they are. Flag (don't reject) check-ins with accuracy
over 30 m, in the last minute of the window, at the identical raw point as another student in the session
(`same_coordinates`), with an accuracy that looks made up (`suspicious_accuracy`: under 3 m, or a whole
number of 5 m or less), or outside the outline but within the venue's margin (`near_edge`, B20). Both are compared on the raw values before rounding. The campus IP range check
(`app.campus-cidrs`) stays off, so `off_campus_ip` is not raised.

### Quiz

- Only students checked in to the linked attendance session may join its quiz.
  Remove the "second device takes over the index" behaviour.
- The correct option is never included in any student response.
- Store the currently unlocked lap on the session. Serve and accept answers only for unlocked laps.
- Laps open and quizzes end on their own (B21, `RunAutopilot`). Once check-in has closed, the next lap opens when
  every checked-in student has finished the current one, or at the latest `app.quiz.lap-grace` (1 minute) after
  the lap's question time; after the last lap the quiz ends the same way, and a quiz idle for `app.quiz.idle-end`
  (30 minutes) after check-in closed ends too. Nothing opens on its own while check-in is open. Automatic steps
  use the lecturer's guarded updates and events and are audited as SYSTEM; lecturers can still act earlier.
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
