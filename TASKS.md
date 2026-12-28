# Backend tasks (branch `backend`)

Work on one task at a time, only when a prompt names it. The task lock rules are in `AGENTS.md`.
"May change" lists every file the task may touch. Everything else is locked.
Every task also requires: tests for its rules, all tests passing, and commits made in the user's name.

Run order across both folders:
B1 + F1 → B2 (the user reviews the contract) → B3 → F2 → B4 + F6 → B5 + F3 → B6 + F9 → B7 → B8 → F4 + F5 + F8
→ B9 + F7 → B10 + F10 → F11 → B11 → F12
Full prompts for every task: `../CLASSQUIZ_BUILD.md` §7

---

## B1 – Foundation upgrade
- **Depends on:** nothing
- **May change:** `pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/**`, `src/main/resources/application.properties`,
  `src/main/resources/db/migration/**`, `src/test/**`, `db/seed.sql`, `README.md`, `.gitignore`
- **Done when:**
  - Spring Boot 4.1.x, Java 21, Maven wrapper added. The app starts and the existing endpoints still respond.
  - Flyway added. `V1__baseline.sql` has the same content as `db/schema.sql`, minus `CREATE DATABASE`/`USE`.
  - The dev seed runs only under a `dev` profile and contains no plaintext password.
  - Database credentials come only from environment variables, with no defaults, and the app fails fast if
    they're missing. `server.error.include-message=never`. Virtual threads are on.
  - A Testcontainers MariaDB base test class exists, plus one smoke test that boots the app.
  - `README.md` describes this backend, not the frontend.
- **Status:** done
- **Notes:**
  - `SessionController.java` (locked) got only the approved 3-line Jackson 3 import change.
  - Existing bug, not fixed: the first answer of a session counts twice in the in-memory ranking when nothing
    has loaded that session's ranking yet (e.g. after a restart). `addScore` writes the score, then
    `RankingService.add` → `load()` reads that row from the database and adds the answer again. The
    response then shows `correct: 2` after one right answer. Database rows are correct. Recommend its own
    task (or B8). The smoke test checks the database instead of that field.
  - Missing `DB_URL` stops startup before any connection, but the error says `'url' must start with "jdbc"`,
    not the variable name. Missing `DB_USER`/`DB_PASSWORD` stops startup after one failed login with the
    literal placeholder. A clear startup check needs Java code in `common` (B3).
  - With `server.error.include-message=never`, error codes such as `unknown_pin` and `session_ended` no
    longer reach clients until B3's `@RestControllerAdvice` returns `{message, code}`.
  - `spring.jackson.use-jackson2-defaults=true` keeps the old JSON behaviour (missing `timeMs` → 0,
    record field order). Revisit when the DTOs are rewritten.
  - The dev lecturer's password is a BCrypt hash of a random, unkept password: replace it once B3 has login.
    The seed still has `unlock_code`/`fallback_code` values until B8 drops those columns.
  - `db/schema.sql` is kept (locked) and now duplicates `V1__baseline.sql`. Decide whether to delete it.
  - `CorsConfig` still allows every origin (B3).
  - `.idea/misc.xml` (not in Git) still points IntelliJ at JDK 25. Set the project SDK to 21 by hand.
  - The local `quizdb` was not touched. Its first start on this version records it as Flyway V1 (adds only
    `flyway_schema_history`) and needs `DB_URL`, `DB_USER` and `DB_PASSWORD` set.

## B2 – API contract
- **Depends on:** B1
- **May change:** `api/openapi.yaml` only
- **Done when:**
  - `openapi.yaml` describes every route for: lecturer auth, student Google sign-in + ref linking + passkeys,
    courses + register (name, ref ID, index; CSV import and manual entry), venues, lecture sessions
    (one code, check-in, live headcount via SSE, flags), quizzes (randomise on/off, questions per student per
    lap), quiz play (laps, answers as `"A"`–`"D"`/`null`, state via SSE), AI generation (course-scoped,
    real-world framing), reports and exports.
  - It follows the shared conventions in `../AGENTS.md` (error shape, camelCase, `/api`).
  - It covers what `../Frontend/docs/BACKEND_HANDOVER.md` and `../Frontend/src/api/types.ts` need, or notes
    each deliberate difference.
  - Stop after this task so the user can review the contract before anything is built on it.
- **Status:** done
- **Notes:**
  - **G1 revision 1 (user review, 4 Dec 2026), applied:**
    1. Lecturers sign up by invite only: `POST/GET /admin/invites`, `DELETE /admin/invites/{id}`; single-use,
       bound to one email, 7 days, token shown once and stored hashed; signup needs `inviteToken` + that email
       (`invite_invalid`). First admin from `ADMIN_EMAIL` + `ADMIN_INITIAL_PASSWORD` at startup, only when no
       admin exists.
    2. Per-course register rows (`/courses/{courseId}/students/{rowId}`), unique per course on index and on
       ref. `duplicate_index` / `duplicate_ref` only mean "on this course's register". The import report has
       no "enrolled existing" status any more. Linking checks index + ref against every row holding the index;
       rows that disagree on ref give `link_failed` and show to admins as `refConflict`.
    3. Lecturers edit only their own courses' rows; a linked student's index/ref needs an admin + `reason`
       (`student_linked`, `reason_required`).
    4. `refId` is write-only everywhere (`refSet: true` in responses; admin search no longer shows or
       searches refs).
    5. Stream tickets: lecturer only for their own session (admin any), student only for a run they're checked
       in to; 403 added to both stream routes.
    6. Paging (`limit` default 50 / max 200, `cursor`, `{items, nextCursor}`) on register rows, check-ins,
       lecture sessions, admin students and invites. `invalid_cursor` added.
    7. Manual attendance: `POST /lecture-sessions/{id}/check-ins/manual` and
       `PUT /lecture-sessions/{id}/check-ins/{studentId}`, status `present|absent|excused`, required reason,
       always audited, `source: manual`, shown as e.g. `present (manual)` in exports; excused sessions are
       left out of the percentage.
    - Leaderboard names: classmates see first name + surname initial, a student sees their own full name,
      lecturers see full names (`RankRow.displayName`).
    - G2 answered: no contact column; linking is index + ref + 3-try lockout + passkey.
  - **G1 approved (4 Dec 2026), final changes:**
    - The 3-try link lock is keyed on (index number + Google account), so a stranger can't lock a real student
      out. 10 failed attempts on one index within 24 h (any accounts) writes an admin alert to the audit log
      and lists the index under `GET /admin/students?alerts=true`, without locking. `StudentAccountStatus`
      gains `lockedAccounts`, `failedAttempts24h` and `alert`; unlink also clears the locks on the index. The
      Google redirect no longer has a `#result=link_locked` case (a lock is only known once an index is sent).
    - Excused sessions are left out of the attendance percentage (confirmed).
    - B5's Notes and Done-when (admin search paging) and `CLASSQUIZ_BUILD.md` §3.5 (admin env vars) updated.
    - B5's Done-when line "The link locks after 3 failed attempts" was left as worded; the contract and B5's
      Notes say the lock is per index + Google account.
    - Lint after these changes: 0 errors, 0 warnings, 3 explicitly ignored.
  - OpenAPI 3.1, 67 operations in 16 tags (the brief said "about 40"; the extra ones are invites, admin search,
    manual attendance, passkey list, check-in list, play state/ranking/result/review, release answers, stream
    tickets and the dev login). Every operation has `operationId`, `x-roles` and its error codes in the response descriptions.
  - Lint: `npx --no-install @redocly/cli lint api/openapi.yaml` (Redocly CLI 2.87.0) reports **0 errors and
    0 warnings**, with 3 problems explicitly ignored. Fixes after the user's first lint run (6 errors,
    6 warnings): every `description` inside a `{ … }` flow mapping is now quoted (commas had split them into
    bogus keys), `info.license` is `Proprietary` (`LicenseRef-Proprietary`), and the Google callback has a
    400 `oauth_state_invalid`.
  - `redocly.yaml` extends `recommended` with `no-server-example.com: off`. Redocly can't configure rules per
    path, so `.redocly.lint-ignore.yaml` ignores `operation-2xx-response` for the two Google redirect routes
    and `operation-4xx-response` for `/oauth2/authorization/google` only.
  - **Decisions made (review at G1):**
    - SSE auth: `EventSource` can't send headers, so `POST /stream-tickets` returns a 60-second single-use
      ticket for `?ticket=` on the two streams. Reconnect = new ticket.
    - One lecturer stream (`/lecture-sessions/{id}/live`) carries headcount, flags and quiz progress together.
    - Student linking takes **index number + ref number** (the index picks the student, the ref proves it),
      so the 3-try lockout is per index. Wrong index and wrong ref both give `link_failed`, so the register
      can't be probed. Consent and the notice version are sent with the link.
    - Student tokens carry `passkeyVerified`. Check-in needs it (`passkey_required`). Google sign-in alone
      gives `false`; registering or using a passkey gives `true`.
    - Google redirect results come back as `/student/signin#result=…`; an unlinked account gets a 10-minute
      `cq_link` cookie for `POST /students/link`.
    - Check-in adds `not_enrolled` after `index_mismatch` (a linked student who isn't on that course's
      register), and failures at steps 3, 5 and 6 count toward a limit of 5 attempts per session.
    - Admin search can't find a student by ref (refs are write-only); search is by name or index.
    - Lap 1 is unlocked when the lecture session opens with a quiz; answer time starts at the later of the
      lap's release and when the student was first served it (late check-ins aren't penalised).
    - Quiz runs have their own ID (`runId`); student play and lecturer control both live under
      `/quiz-runs/{runId}`. `GET /play/current` finds the student's run after a reload.
    - AI drafts are saved straight into a quiz, so `POST /ai/questions` takes `quizId` (its course scopes the
      prompt) instead of `courseId`. Quizzes now require a `courseId`.
    - Answers are acknowledged with `AnswerAck` (stored IDs + ranking), not 204, so retries can stop.
  - **Deliberate differences from `Frontend/src/api/types.ts` and `docs/BACKEND_HANDOVER.md`:**
    - All PIN routes (`/sessions/{pin}/…`), `joinMode`, nickname/index-and-name join, `getSession`,
      `SessionState` polling, `/unlock` codes and `removeParticipant` are gone (one lecture code + check-in;
      no takeover; SSE).
    - `Answer.option` is the letter `"A"`–`"D"` or `null`, not a number.
    - `Quiz.status` is lowercase `draft|ready`; quizzes gain `courseId`, `randomise`, per-lap
      `questionsPerStudent`, `version` (edit conflicts) and per-question `status`/`aiGenerated`/`explanation`.
      `laps` is now a list of lap settings, not a number. `lastEdited` → `updatedAt`.
    - `RankingSnapshot` sends raw numbers (`correct`, `total`, `totalTimeMs`) instead of preformatted
      `score`/`time` strings; `name` → `displayName`; `own` can be null; status is `provisional|final`.
    - The student's final result is `GET /quiz-runs/{id}/result` (`StudentResult`); the lecturer report is
      `GET /quiz-runs/{id}/report` (`QuizReport`). They are no longer one shape.
    - `AuthResponse` adds `expiresAt` and `user.id`/`role`; signup returns 201.
    - `AiDraft` → `QuizQuestion` with `status: draft`; `subject` → `topic`; adds `realWorld`, `quizId`.
    - `GET /ai/reports/{id}` (AI report) is dropped; it isn't in the plan.
    - Network errors keep the frontend-only code `NETWORK_ERROR` (client side, not in the contract).
  - **Open questions:** all five from the first review were answered in revision 1 (see above).

## B3 – Security, errors and audit
- **Depends on:** B2 approved
- **May change:** `pom.xml`, `src/main/java/com/quiz/common/**`, `src/main/java/com/quiz/identity/**`
  (lecturer accounts only), `src/main/java/com/quiz/CorsConfig.java` (move into `common`),
  `src/main/java/com/quiz/SessionController.java` (security annotations and error codes only),
  `src/main/resources/application.properties`, `db/seed.sql` (dev lecturer password only),
  new migration `V2__*.sql`, `src/test/**`
- **Done when:**
  - Lecturer signup, login, `me` and profile work. Passwords use BCrypt.
  - Access JWTs last 15 minutes. Refresh tokens rotate on every use, are stored hashed, and are sent in an
    `HttpOnly; Secure; SameSite=Strict` cookie.
  - The roles STUDENT, LECTURER and ADMIN exist, and method security is on.
  - CORS allows only `app.frontend-origin`.
  - One `@RestControllerAdvice` returns `{message, code, details}` for every error.
  - An insert-only `audit_log` table and an `AuditService` exist.
  - A Bucket4j rate-limit helper keyed by user exists.
  - Tests prove that unauthenticated and wrong-role calls are rejected.
  - A startup check in `common` names any missing required env var (`DB_URL`, `DB_USER`, `DB_PASSWORD`,
    `JWT_SECRET`) clearly before anything connects.
  - Existing error codes (`unknown_pin`, `session_ended`, …) reach clients again through the advice.
  - The lecturers table moves from username to email in `V2`. The dev seed gets a known dev-only password.
  - Lecturer signup is by invite only: `POST`/`GET /admin/invites` (paged) and `DELETE /admin/invites/{id}`
    (ADMIN). An invite is single-use, bound to one email, valid 7 days; only its token hash is stored and the
    token is shown once. Signup needs the token and that email (`invite_invalid`). Invites are audited.
  - At startup, when no admin exists, the first admin is created from `ADMIN_EMAIL` and
    `ADMIN_INITIAL_PASSWORD` (the startup check names them if they're missing in that case only).
- **Status:** done
- **Notes:**
  - **Dev-only sign-in (dev profile seed):** `lecturer@classquiz.local` / `dev-lecturer-pass-1`. Only its
    BCrypt hash is in `db/seed.sql`; the seed resets that hash on an existing dev database. Never use it
    anywhere else.
  - **Your `.env` needs two more lines before the app will start on the local `quizdb`** (it has no admin yet):
    `ADMIN_EMAIL=<your address>` and `ADMIN_INITIAL_PASSWORD=<10+ characters>`. They're used only while no
    admin exists. The session couldn't edit `.env` (access is blocked), so add them yourself.
  - Built: `common` (SecurityConfig, JwtService HS256 15 min, RefreshCookies, CorsConfig moved here,
    GlobalExceptionHandler + ApiErrorController + JsonErrorWriter for `{message, code, details}`,
    AuditService, RateLimiter on Bucket4j, RequiredEnvironmentCheck, Paging, Tokens, ClockConfig) and
    `identity` (signup by invite, login, refresh, logout, me, profile, admin invites, AdminBootstrap).
    `V2__security.sql`: lecturers username → email + role, `invites`, `refresh_tokens`, `audit_log` with
    triggers that reject UPDATE/DELETE.
  - Decisions: CSRF protection is off (bearer-token API; the only cookie is `SameSite=Strict`, scoped to
    `/api/auth`, CORS limited to the frontend). The bearer resolver ignores non-JWT bearer values so the B1
    participant UUID tokens keep working on the student PIN routes until B8. Rate limits: login 10 per
    15 min per email, signup 5 per hour per email, invites 50 per hour per admin (in memory, per instance,
    in a Caffeine cache capped at 200 000 keys with 2 h idle expiry). A refresh within 10 s of the same
    token's first use (two tabs) gets a new access token without rotating or revoking anything; older reuse
    still revokes the family.
    The refresh cookie lasts 30 days and each rotation restarts the 30 days. `APP_FRONTEND_ORIGIN`
    defaults to `http://localhost:5173` (fails closed for any other origin).
  - Found, not changed:
    - The contract says the first admin's password "must be changed later", but it has no change-password
      route. Add one to the contract (and a task) if wanted.
    - **Follow-up (decided 4 Dec 2026):** the per-email login limit let a stranger lock a lecturer out. It
      is replaced by `LoginThrottle`, which counts failures only: 10 per (email + client address) in 15 min
      → `login_rate_limited` for that pair only; 20 per email from any address → each attempt waits
      1 s, 2 s, 4 s … (max 30 s) plus one `login.alert` audit row, but a correct password still signs in.
      The contract was changed first. This deliberately uses the client address, which the AGENTS.md
      rule "never per IP" otherwise forbids (it only narrows the block, never widens it).
    - Security review of the follow-up: client addresses are grouped (IPv6 by /64). **Decided 4 Dec 2026: keep
      the limits as they are; parallel guessing is only slowed (accepted).** Background: the
      per-email slowdown makes each request wait but does not serialise them, so an attacker sending many
      requests in parallel still gets many guesses (bounded only by BCrypt cost and server capacity). Capping
      them means refusing attempts past a limit (which would also refuse the right password) unless the
      device is trusted (a trusted-device cookie, CAPTCHA or second factor), which is new scope.
    - **Before production (B11):** behind Caddy, `getRemoteAddr()` is the proxy's address, so every
      client would share one pair. Set `server.forward-headers-strategy=native` (Tomcat trusts private
      proxy addresses only) when deploying; `application.properties` is outside this follow-up's files.
    - Code review, deferred to B8: any lecturer (not only the owner) can start, end, stream or snapshot a
      B1 PIN session; the B1 tables have no owner link to check. The seeded quiz still has
      `owner = 'lecturer'`, which matches no account since V2 replaced usernames with emails.
    - Names are trimmed but not yet run through the OWASP sanitizer (that library arrives with B9's pom
      change); the frontend escapes on output.
    - The lecturer SSE route `/sessions/{pin}/live` now needs a bearer token, which `EventSource` can't send.
      The B1 frontend can't open it until B8 replaces it with the ticketed lecture stream.
    - `SessionController` still uses the deprecated `HttpStatus.UNPROCESSABLE_ENTITY` (locked file).
    - The Java language server created `.classpath`, `.project` and `.settings/` in this folder; they are not
      committed and not ignored (`.gitignore` is locked for B3).
  - Manual check for the user: load `.env` (with the two admin lines), run `./mvnw spring-boot:run`, then
    `curl -si -X POST localhost:8080/api/sessions -H 'Content-Type: application/json' -d '{}'` → 401 with
    `"code":"unauthenticated"`; log in as the admin (`/api/auth/login`), create an invite
    (`POST /api/admin/invites`), and sign up with its token → 201 + `Set-Cookie: cq_refresh=…; HttpOnly`.

## B4 – Courses and student register
- **Depends on:** B3
- **May change:** `pom.xml` (Commons CSV, Apache Tika only), `src/main/java/com/quiz/course/**`,
  `src/main/java/com/quiz/identity/**` (register only),
  new migration `V3__*.sql`, `src/test/**`
- **Done when:**
  - Courses exist, and each course keeps its own register rows (name, ref ID, index number), unique per
    course on index and on ref. A student (the person behind one index number) exists separately from rows.
  - Register CSV import with columns name, ref ID and index: max 2 MB, file type checked with Tika, a
    per-row validation report, and no duplicate index or ref **within the course**. `duplicate_index` /
    `duplicate_ref` never reveal anything about other courses.
  - Manual add, edit and remove of rows, each written to the audit log. A lecturer changes only rows in
    their own courses. Once a student is linked, only an admin can change their index or ref, with a reason.
  - The ref ID is write-only: accepted on import, add and edit and never returned (`refSet: true`).
  - The register list is paged (`limit` default 50 / max 200, `cursor`).
  - Only a lecturer or admin can manage their own courses.
  - Manual attendance is not part of B4; it belongs to B7.
- **Status:** done
- **Notes:**
  - Hooks for later tasks: `StudentLinks` (which index numbers are linked; B5 provides the real bean) and
    `CourseUsage` (course has sessions or quizzes; B7/B8). Until then nobody is linked and no course is in use.
  - The ref ID is stored in plain text (the data model needs it for linking in B5); it is never returned or
    written to the audit log (`refChanged` only).
  - Names are stored as entered (trimmed, no control characters). The OWASP sanitizer arrives with B9.
  - Import row numbers are file line numbers; a quoted field that spans lines reports its last line.
  - `UploadLimitAdvice` (in `course/`) adds `details.maxBytes` to the multipart 413, ahead of the general
    handler. Register writes lock the course row (`SELECT … FOR UPDATE`) so duplicate checks can't race.
  - Lookups by index and ref follow the database collation, so they are case-insensitive.
  - `FlywayMigrationTest` and `LegacyDatabaseBaselineTest` now expect migration 3.
  - Follow-up (security review, approved): removing a linked student's row needs an admin + reason
    (`student_linked` / `reason_required`); adding, importing or editing a row onto a linked index needs the
    linked ref (`ref_mismatch_linked`; `StudentLinks.refMatches`, real bean in B5). Because that answer tells a
    caller whether a ref is the linked one, every attempt on a linked index (right or wrong) uses one of 10 per
    hour per caller (429), and wrong refs and refused attempts are audited (`register.ref_mismatch`, in their
    own transaction, index numbers only).

## B5 – Student Google sign-in, ref linking and passkeys
- **Depends on:** B4
- **May change:** `pom.xml`, `src/main/java/com/quiz/identity/**`, `src/main/java/com/quiz/common/**`
  (security config only), new migration `V4__*.sql`, `src/test/**`
- **Done when:**
  - Google sign-in links on the Google `sub` ID, not the email.
  - First sign-in: the student enters their ref number, it's matched to a register row, and the link is
    stored. The link locks after 3 failed attempts, and an admin can unlink. Both are audited.
  - Later sign-ins are automatic.
  - Passkey registration and login, with up to 2 devices per student, and admin device reset.
  - Under the `dev` profile only, `POST /dev/test-login {role, indexNumber|email}` for end-to-end tests.
    A test proves it doesn't exist in any other profile.
  - The admin student search (`GET /admin/students`) is paged (`limit` default 50 / max 200, `cursor`).
  - The linked ref's hash is stored on the student record, so the link never depends on register rows.
    B5 provides the real `StudentLinks` bean (`linked`, `refMatches`) from it.
- **Status:** done
- **Notes:** Decided at G1: no contact column; index + ref + per-account lockout + passkey.
  - Manual Google test (G2, 5 Dec 2026): redirect to Google with scope `openid`, PKCE and nonce; Google showed
    its sign-in page; a real sign-in came back with `#result=link_required` and one pending link.
  - Google sign-in loads only when `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` are set; otherwise its routes
    are 404. The OAuth state is bound to the browser by a `cq_oauth` cookie (fixes a login-CSRF found in review).
  - OAuth state and passkey ceremonies live in server memory: one instance only. Several instances need a shared
    store.
  - Unlink also deletes the student's passkeys (so a wrongly linked account can't keep its passkey).
  - Passkeys use webauthn4j-core directly (Spring Security's WebAuthn filter is session-based and doesn't fit
    the contract's `ceremonyId` flow). Attestation "none"; user verification required.
  - `POST /passkeys/authentication/options` has a global limit (3000/min), not per IP.
  - Admin search filters combine with AND.
  - Not changed: the B1 `SessionController` still has its own participant tokens (replaced in B8).

## B6 – Venues
- **Depends on:** B3
- **May change:** `src/main/java/com/quiz/venue/**`, new migration `V5__*.sql`, `src/test/**`
- **Done when:**
  - Create, read, update and delete venues with a `POLYGON` (GeoJSON in the API) and a `SPATIAL INDEX`.
  - Admin only.
  - A Testcontainers test checks point-in-polygon with `ST_Contains`.
- **Status:** done
- **Notes:**
  - MariaDB 11.4's `ST_Contains` counts a point exactly on an edge or corner as inside (OGC says outside);
    `VenueApiTest` pins this, and a point 1 m beyond the edge is outside. Fine for check-in (GPS is coarser).
  - Positions are stored as x = longitude, y = latitude (GeoJSON order); a test with lat/lng swapped proves it.
  - Outline checks also reject zero-area and self-touching rings (`self_intersecting`); WKT is built only from
    checked numbers.
  - `venue_in_use` uses a `VenueUsage` stand-in (always false). B7 must provide the real bean as `@Primary`.
  - Coordinates that aren't nested number arrays fail JSON reading and return `validation_failed` (the contract
    allows it); well-formed but wrong shapes return `invalid_polygon` with `details.reason`.
  - Manual check on the dev server: a GeoJSON square POSTed and read back unchanged, then deleted.

## B7 – Lecture sessions and check-in
- **Depends on:** B4, B5, B6
- **May change:** `src/main/java/com/quiz/attendance/**`, `pom.xml` (Caffeine only), new migration
  `V6__*.sql`, `src/test/**`
- **Done when:**
  - A lecturer opens a lecture session (course, venue, window of about 10 minutes) and gets one code.
  - Check-in takes the code + index number + latitude, longitude and accuracy, and runs the checks in the
    order given in `AGENTS.md`.
  - One insert per student, protected by a unique constraint. Flags are recorded.
  - Live headcount over SSE for the lecturer.
  - Manual attendance: `POST /lecture-sessions/{id}/check-ins/manual` and
    `PUT /lecture-sessions/{id}/check-ins/{studentId}` (the course's lecturer or an admin) mark
    present/absent/excused with a required reason, are always audited, and are recorded as `manual`.
  - Stream tickets (`POST /stream-tickets`) are bound to the caller and one stream: a lecturer only for their
    own lecture session, a student only for a quiz run they're checked in to; otherwise 403, on both the ticket
    and the stream route.
  - Check-ins and lecture sessions lists are paged (`limit` default 50 / max 200, `cursor`).
  - A test simulates 500 check-ins within 2 minutes and finds no duplicates.
- **Status:** done
- **Notes:**
  - `V6__lecture_sessions_attendance.sql`: `lecture_sessions`, `attendance` (UNIQUE(lecture_session_id, student_id);
    lat/lng `DECIMAL(6,3)/(7,3)`, accuracy, inside flag, IP, `flags` SET) and `check_in_attempts`.
  - Check-in runs the contract's order; failures at steps 3, 5 and 6 count, 5 per student per session. Plus a
    per-student limit of 20 check-in calls per 10 minutes (`rate_limited`). Open sessions by code are cached
    (Caffeine, 15 s, cleared on open and close).
  - `app.campus-cidrs` is read with an empty default because `application.properties` is locked for B7: with no
    ranges set, nothing gets `off_campus_ip`. Add `app.campus-cidrs=${APP_CAMPUS_CIDRS:}` with the next task that
    may change it, and set the real KNUST ranges in `.env`.
  - The IP is `request.getRemoteAddr()`. Behind a reverse proxy this is the proxy's address; set
    `server.forward-headers-strategy=native` (locked file) when deploying behind one.
  - Real `@Primary` `CourseUsage` and `VenueUsage` (a course or venue with lecture sessions can't be deleted).
  - `LectureQuizzes` is the hook B8 implements (`@Primary`): until then `quizId` gives `quiz_not_found`,
    `quizTitle`/`runId`/`quiz` are null and `stream: play` tickets give `run_not_found`.
  - The live route `GET /lecture-sessions/{id}/live` has its own security chain (`StreamSecurity`, ticket only).
    B8's `/quiz-runs/{runId}/events` needs the same: add its path to that chain.
  - Tickets are one-time, 60 s, stored hashed in Caffeine (per instance: a multi-instance deployment needs a shared
    store). SSE sends a snapshot every 2.5 s and a keep-alive comment every 15 s.
  - Tests: `AttendanceApiTest` (14, including 500 students tapping twice at once over HTTP: 500 × 201, 500 × 409,
    500 rows) and `CampusNetworkTest` (3). Full suite 155 passed. Manual: `curl -N` on the live stream while
    posting check-ins on the dev server (422 GPS, 422 outside, 201, 409; count 0 → 1).
  - Not changed: the legacy `LiveStreamService`/`SessionController` (B8 moves them).
  - Follow-up (approved after the security review): attempts are taken atomically (`UPDATE … WHERE failures < 5`)
    before steps 5–6 and given back on success, so parallel failures stop at exactly 5; the check-in insert
    checks in the same statement that the session is still open, so a stale cached session can't accept a
    check-in after close. Regression tests for both; suite 157 passed.

## B8 – Quiz on the new rules
- **Depends on:** B7
- **May change:** `src/main/java/com/quiz/quiz/**`, `src/main/resources/application.properties`
  (Jackson setting only), `db/seed.sql`, the existing
  `SessionController.java`/`QuizRepository.java`/`RankingService.java`/`LiveStreamService.java`/`Dto.java`
  (move them into `quiz`), new migration `V7__*.sql`, `src/test/**`
- **Done when:**
  - Quizzes have CRUD and are linked to a lecture session.
  - Only checked-in students can play.
  - Offline mode is removed: `PROTOTYPE_KEY`, `unlock_code` and `fallback_code` are gone.
  - The server stores the unlocked lap and serves and accepts only unlocked laps.
  - Answer time is measured on the server.
  - The **randomise** setting (on/off per quiz) gives each student their own order, seeded by
    session + student + lap, so it's the same after a reload.
  - Optional **questions per student (x of n)** per lap, using the same seed. Scoring counts only the
    questions that student was served.
  - Student quiz state is pushed over SSE.
  - The double-count bug from B1's Notes is fixed: the first answer after a restart must not count twice in
    the in-memory ranking. A regression test covers it.
  - `spring.jackson.use-jackson2-defaults` is removed once the new DTOs are records with explicit fields.
  - All of it matches the contract.
- **Status:** done
- **Notes:**
  - The B1 `SessionController`, `QuizRepository`, `RankingService`, `LiveStreamService` and `Dto` are replaced by
    `com.quiz.quiz` (contract routes for quizzes, play and run control); the PIN routes, nickname join, index
    takeover, `PROTOTYPE_KEY` and participant tokens are gone. `SessionApiSmokeTest` went with them.
  - `V7__quiz_runs.sql`: quizzes get a course, status, randomise, default seconds, version and `updated_at`;
    `quiz_laps` (x of n), `quiz_runs` (`unlocked_lap`, `lap_released_at`, `ended_at`, `answers_released`),
    `served_laps`, `served_questions`, `run_answers`; drops `question_stats` and `sessions.unlock_code`/
    `fallback_code`. The old `sessions`/`participants`/`answers`/`scores` tables stay only for their data.
    Removed questions are hidden (`deleted_at`), not deleted, so run reports keep them.
  - Served questions: seeded Fisher–Yates (SplittableRandom seeded with the first 8 bytes of
    SHA-256("runId:studentId:lap")), then the first x; stored at the first fetch (`INSERT IGNORE` on
    `served_laps` inside the transaction), so reloads give the same list. No correct option or explanation in
    any student response before release.
  - Time: from when the student was served the lap (or their previous answer in it), capped at the question's
    seconds; a client `elapsedMs` may only lower it, bounded by the time since the lap was served (so a batch of
    retried answers keeps per-question times). Under 300 ms = no credit. Answers 15 s after the end still count.
  - Double count (B1): the ranking is now computed from `run_answers` (cached 2 s per run, cleared on each new
    answer and unlock), never accumulated in memory. Regression test clears the cache ("restart") before the first
    answer; the manual check restarted the dev server between two answers (counted 2, not 3).
  - `spring.jackson.use-jackson2-defaults` is removed; every response is an explicit record. Full suite passes.
  - Student events: `/quiz-runs/{runId}/events` (ticket only, re-checks that the ticket's student is checked in).
  - Approved lock exception (5 Dec 2026): attendance's `StreamTickets` (ticket owner readable),
    `LectureQuizzes` (`title`), `LectureSessionService` (`quizTitle`) and `StreamSecurity` (play stream path).
  - Text cleaning: control characters removed and trimmed (`Text`). The OWASP sanitizer named in the contract is
    not in `pom.xml`, which B8 may not change: add it with the next task that may (B9 stores AI text).
  - `SecurityConfig` (locked) still permits the removed `/sessions/*/join|unlock|answers` and `/sessions/*/laps/*`
    paths; they now answer 404. Remove those matchers when `SecurityConfig` is next open.
  - Body validation runs before method security (as in every controller), so a student posting an invalid quiz
    gets 400, a valid one 403.
  - Dev seed: course `DEV101` for the dev lecturer with the sample quiz (found through the course, never id 1).
  - Tests: `QuizPlayApiTest` (13). Suite 171 passed. Manual: two students, randomise on and 3 of 5: orders
    3,4,5 and 3,1,5, stable on reload; `lap_locked`, `not_checked_in`; restart between answers counted once.
    The dev DB's `sessions` and `question_stats` were dumped to the scratchpad before V7 ran.
  - Follow-up (approved after the security review): answer times are allotted inside the server's window per
    request (since the lap was served or the previous stored answer): a client time may only lower an answer's
    time, and the answers must together account for the window except 1.5 s (or all of their question times,
    when the window is longer), so claiming short times gains at most 1.5 s per request, whatever the batch size; retried batches keep their per-question times. A student whose register row was
    removed shows to classmates as "Student" (staff see the index). `AnswerTimeTest` + API tests; suite 177.

## B9 – AI question generation
- **Depends on:** B8
- **May change:** `pom.xml` (Google Gen AI Java SDK, Anthropic Java SDK, OWASP sanitizer, Tika if not present),
  `src/main/java/com/quiz/ai/**`,
  `src/main/java/com/quiz/course/**` (add an optional course `description` only),
  `src/main/java/com/quiz/common/RequiredEnvironmentCheck.java` (require only the chosen provider's key),
  `src/main/resources/application.properties` (the `app.ai.*` lines only),
  `api/openapi.yaml` (the AI route's summary and its invalid-output code only),
  new migration `V8__*.sql`, `src/test/**`
- **Done when:**
  - Contract first, in its own commit: `POST /ai/questions` names no single provider in its summary, and its
    invalid-output error code `ai_failed` becomes `ai_bad_output`.
  - An interface `QuestionGenerator` in `com.quiz.ai` has two implementations:
    - `GeminiQuestionGenerator` (Google Gen AI Java SDK, model from `app.ai.gemini-model`, key from
      `GEMINI_API_KEY`);
    - `ClaudeQuestionGenerator` (Anthropic Java SDK, `claude-haiku-5-5`, key from `ANTHROPIC_API_KEY`).
  - `app.ai.provider` (`APP_AI_PROVIDER`) picks one: `gemini` (the default) or `claude`. At startup only the
    chosen provider's key is required, and a missing key is named in the startup error.
  - Both use the same prompt rules: the course offering's content plus a topic, notes or PDF text (PDF max
    20 MB, type checked), framed around real-world business situations or problems, asking for strict JSON
    (text, 4 options, the correct letter, explanation, topic, lap). Prompts stay under 100,000 tokens; the
    system prompt is cached where the provider supports it.
  - Output is validated and sanitised, and the questions are saved as drafts until the lecturer approves them.
  - Invalid JSON from the provider is retried once, then the call fails with `ai_bad_output` (nothing saved).
  - The same monthly cap per lecturer and `ai_usage` tracking apply whichever provider is used.
  - Tests mock both implementations. At most 2 real calls in testing, both to Gemini.
- **Status:** done
- **Notes:**
  - Done 5 Dec 2026. Commits on backend: contract (`9a788cb`), AI generation (`6f6bf4e`), quiz text sanitising
    (`08412f3`), upload limits (`88795b7`), rate limit before PDF parsing (`3341d68`), `/sessions` matchers
    (`bc9d3bc`), check-in IP removal and new flags (`32cd961` contract, `080a35b` code), Gemini v1beta fix
    (`cb1b4b0`). Suite: 208 tests pass.
  - `com.quiz.ai`: `QuestionGenerator` with `GeminiQuestionGenerator` (default) and `ClaudeQuestionGenerator`
    (`claude-haiku-5-5`, system prompt with `cache_control`), picked by `app.ai.provider`. One `PromptBuilder` and
    one `DraftParser` for both (code fences stripped, 4 different options, letter A–D, OWASP-cleaned, same limits as
    a lecturer's question; any bad question makes the reply invalid → retried once → `ai_bad_output`). PDFs: 20 MB,
    Tika content check, text capped at 240,000 characters (~80k tokens at 3 chars/token); `notes` is capped at
    50,000 by the contract. The source is trimmed silently past that cap: the contract has no field to say so.
  - V8: `ai_usage` (atomic `used < cap` counter per lecturer per UTC month; failures are given back) and
    `ai_generations` (provider, model, source kind, counts, outcome; no prompt text is stored). Drafts go after
    each lap's last live question; missing `quiz_laps` rows are added; the quiz version is bumped. Rate limit 3
    per minute per lecturer, checked before any PDF is read. The caller's own allowance is spent, even an admin's
    generating into someone else's quiz.
  - Approved extras (5 Dec): OWASP sanitising of all lecturer question text in `quiz` (a question that is only
    markup is refused with `validation_failed`; tag names such as "<div>" written as question text are removed);
    multipart 20 MB / 21 MB with `UploadLimitAdvice` naming each route's limit (tests: 21 MB PDF → 413 "20 MB",
    3 MB CSV → 413 "2 MB", over real HTTP); old `/sessions` matchers removed (401 signed out, 404 signed in);
    the B8 scratchpad dump deleted. Revised campus item: `app.campus-cidrs` added empty (feature off), the check-in
    IP is no longer stored (V9 drops the column), and two new flags, `same_coordinates` (raw points kept in memory
    only, `SamePoints`, 2 h; both students flagged) and `suspicious_accuracy` (< 3 m or a whole number ≤ 5 m).
  - Not asked for but needed: `server.tomcat.max-swallow-size=25MB` in application.properties. Without it Tomcat
    drops the connection on an oversized upload, and the browser never sees the 413.
  - Real calls (2 of 2 used, synthetic notes): both 404. The first used `gemini-2.5-flash`. The second showed the
    cause: SDK 2.7.0 calls Google's `v1` API, which doesn't serve `gemini-flash-latest`. Fixed by pinning
    `v1beta` and defaulting to `gemini-flash-latest` (override with `APP_AI_GEMINI_MODEL`). Both failures were
    logged as `unavailable` and given back (`used` stayed 0). A third call (approved by the user) succeeded:
    201 in ~30 s, 4 business-framed questions over 2 laps, all stored as `draft` with `ai_generated`, lap 2 added,
    usage 1 of 30. Follow-up: the correct letters came back A, B, C, D in order. Shuffling the options before
    saving would stop students learning a pattern.
  - Open for the user: (1) the contract says a failed generation is "not counted", so `ai_bad_output` and
    `ai_unavailable` don't use the cap; only the rate limit bounds paid calls (at most 6 provider calls a minute per
    lecturer). (2) The 21 MB multipart limit is global, so public routes can also receive a 21 MB body; it is
    parsed only after the security filter chain. (3) The Tika parse has no time limit. (4) `backend_DB/AGENTS.md`
    (lines 128–129) still says the IP is stored and the campus range flags. It is locked, so it was not changed.
    (5) `same_coordinates` matches only within one server instance.
  - Frontend: `pnpm gen:api` adds `same_coordinates` and `suspicious_accuracy` to `FlagReason`. `FLAG_TEXT` in
    `Frontend/src/api/lecture.ts` is a `Record<FlagReason, string>`, so it needs the two labels before `tsc`
    passes.
  - Decided at G3 (4 Dec 2026): pluggable provider, Gemini by default, instead of Claude only.
    `GEMINI_API_KEY` is in `backend_DB/.env` (per the user; not checked, `.env` is not read).
  - **Data protection:** on the Gemini free tier Google may use the prompts it is sent, which include the
    lecturer's notes and PDF text, to improve its products. Use a paid tier (or `claude`) before real
    lecture material is sent, and tell lecturers in the AI screen.
  - Follow-up decided by the user (5 Dec 2026) and done:
    - Options shuffled on the server before saving (`OptionShuffle`, `SecureRandom`); the correct letter moves
      with its option. Tests: 20 drafts all answered "A" don't all keep their order, and every answer stays right.
    - Daily limit: 20 generation attempts per lecturer per UTC day (`app.ai.daily-attempts`, V10
      `ai_daily_attempts`), failures included, counted after the per-minute limit and before any PDF is read, never
      given back; 429 `ai_daily_limit` with `{ attempts, limit, resetsAt }`. This answers open point (1).
    - `RequestSizeFilter` limits every body before parsing: 21 MB on `POST /ai/questions`, 2 MB elsewhere; 413
      `file_too_large` (multipart) or `request_too_large` with `maxBytes`. A chunked JSON body is read up to the
      limit; a chunked multipart body is left to the multipart limits (21 MB request, 20 MB file). This answers
      open point (2). Caddy gets the same limits in B11.
    - PDFs: at most 200 pages (422 `ai_source_too_large`, `maxPages`) and read within 20 s on a virtual thread
      (422 `ai_source_unreadable`, also for damaged or protected PDFs). On timeout the read is interrupted, but
      PDFBox/Tika may not stop at once. This answers open point (3).
    - `backend_DB/AGENTS.md` check-in rules updated: no IP stored, campus range off, the two new flags. This
      answers open point (4).
    - (5) `same_coordinates` single-instance: noted only, no change (a shared store is needed if the app ever runs
      on more than one instance).
    - Frontend: `api/ai.ts` needs messages for `ai_daily_limit`, `ai_source_too_large`, `ai_source_unreadable` and
      `request_too_large` after `pnpm gen:api`.

## B10 – Reports, exports and retention
- **Depends on:** B7, B8
- **May change:** `src/main/java/com/quiz/reporting/**`, `pom.xml` (Commons CSV, POI),
  new migration `V9__*.sql`, `src/test/**`
- **Done when:**
  - Attendance export per course and period, as CSV and XLSX, with formula injection neutralised.
  - Quiz report per session.
  - A scheduled retention purge for check-in data.
  - Consent is recorded when a student links their account.
  - Every export is audited.
- **Status:** done
- **Notes:**
  - `GET /reports/attendance` (CSV with every cell quoted and a UTF-8 BOM; XLSX via POI 6.0.0 with a title row,
    frozen header and numeric totals). Rows: the course register by name; columns: each lecture session opened in
    the range (UTC dates, labelled by start time), then Attended, Absent, Excused, Attendance %. "Attended" counts
    present and flagged; excused sessions are left out of the %. A student nobody has signed in for, or with no
    row, is absent. Register rows are hard-deleted, so removed students don't appear. Open sessions are included.
  - Every text cell (header, index, name, marks, XLSX title) goes through `CellSafe`; tests read the XLSX back
    and check `=SUM(1)` is a text cell and no cell is a formula. Also opened in LibreOffice (dev DB export).
  - Every successful export is audited (`attendance.export`, `course:<id>`, from/to/format/sessions/students).
    Refused requests are not. The quiz report is a view, not an export, so it is not audited.
  - `GET /quiz-runs/{runId}/report`: from `served_questions` only. Accuracy = correct ÷ served (a served question
    never answered counts as not correct); the average time is over answered (not timed-out) answers; the ranking
    uses the live rule (most correct, least time, ties share a rank) and lists students with at least one answer;
    questions with no topic are grouped as "No topic". It reproduces `RankingService`'s rule rather than calling it
    (package-private in the locked `quiz` package).
  - Retention: `RetentionPurge` daily at 02:30 UTC clears `lat`, `lng`, `accuracy_m` and `inside_venue` of
    check-ins older than `app.retention.days`; the mark, flags and manual reason stay. Default 400 days (decided by
    the user at B10), env `APP_RETENTION_DAYS`. The default is in code because `application.properties` is not in
    B10's list; a line there would document it. A purge that clears rows is audited (`retention.purge`, SYSTEM).
  - Consent at linking was already recorded and tested in B5 (`consent_at`, `consent_version`,
    `StudentLinkApiTest`); nothing changed.
  - No migration was needed (the task listed `V9__*.sql`, which B9 used).
  - Contract unchanged; its shapes were followed as written.

## B11 – Deployment, CI and load test
- **Depends on:** B10, F11
- **May change:** `Dockerfile`, `.dockerignore`, `deploy/**`, `.github/workflows/backend.yml`, `load/**`, `README.md`
  (+ `src/main/resources/application-prod.properties` and `src/test/java/com/quiz/identity/ForwardedForTest.java`,
  approved by the user on 5 Dec 2026)
- **Done when:**
  - A multi-stage Dockerfile builds on a Java 21 JRE and runs as a non-root user.
  - `deploy/docker-compose.yml` runs `mariadb:11` (volume and healthcheck), the app, and Caddy.
  - `deploy/Caddyfile` gives HTTPS for `${DOMAIN}`, serves `./frontend-dist`, proxies `/api` and streams SSE
    without buffering.
  - `deploy/Caddyfile` limits request bodies with `request_body { max_size }` to the app's limits: 21 MB for
    `POST /api/ai/questions` and 2 MB for every other `/api` route (added 5 Dec 2026).
  - `deploy/.env.example` lists the variable names only, with no values.
  - `deploy/backup.sh` takes a nightly `mariadb-backup` and keeps 14 copies.
  - A GitHub Actions workflow runs `./mvnw verify`, Gitleaks and OWASP Dependency-Check (fails on CVSS ≥ 7).
  - `server.forward-headers-strategy=native` in the prod profile, and a test that the login limit uses the client
    IP from `X-Forwarded-For` only when the request comes from the proxy.
  - The k6 script `load/checkin.js` checks in 500 students within 120 s with p95 under 500 ms and under 1 %
    errors. If it fails, report the results rather than changing app code.
- **Status:** done
- **Notes:**
  - Checked locally with `DOMAIN=localhost` and a throwaway `.env`, removed afterwards:
    - `docker compose up --build` started all three containers; the db was healthy.
    - `https://localhost` served the web app (also `/lecturer/reports` through the SPA fallback) with HSTS.
    - `/api` answered through Caddy.
    - A 3 MB JSON body got 413 at Caddy.
    - An SSE stream's first event arrived in 0.04 s, not compressed.
    - The app runs as uid 10001.
    - `backup.sh` made a prepared backup, and keeping 14 worked with 15 dummy archives.
  - **Load test (k6, on this 4-core, 7 GB laptop running k6, Caddy, the app and MariaDB together):**
    - 50 at a time (the script's default): 500 of 500 checked in, each once, with 0 errors, in about 7 s
      (about 70 a second). **p95 was 865 ms, so the 500 ms threshold failed.** Reported, not tuned; no app change.
    - 10 at a time: 500 of 500 in 5 s (about 100 a second), p95 72 ms. Passes.
    - The real load is 500 in 120 s (about 4 a second), so the slow p95 at 50 at a time looks like queueing on
      one shared machine. Rerun on the real VPS before term.
  - Data in the load test: `load/seed.sql` (LOAD999, "Load test hall", 500 linked fake students LOAD-####) and
    `cleanup.sql`. Tokens come from `/dev/test-login`, so the stack runs with
    `SPRING_PROFILES_ACTIVE=prod,dev`. Local and test stacks only (user's decision at B11).
  - Compose sets `SPRING_SQL_INIT_MODE=never`, because the dev profile otherwise loads `db/seed.sql`, which isn't
    (and shouldn't be) in the image.
  - Empty optional values in `.env` would override the app's defaults: an empty `APP_RETENTION_DAYS` failed
    start-up. Compose therefore repeats the app's defaults for the provider, the monthly cap, daily attempts and
    retention (gemini, 30, 20, 400). Keep them in step if the app's defaults change.
  - Caddy uses MiB (21 MiB, 2 MiB) to match the app's 1024-based limits.
  - Small differences from the Done-when list:
    - The image is `mariadb:11.4` (the agreed LTS) rather than `mariadb:11`.
    - `deploy/.gitignore` ignores `.env`, `frontend-dist/` and `backups/`; the root `.gitignore` is locked.
  - CI isn't run yet (nothing is pushed). Dependency-Check needs a repository secret `NVD_API_KEY`.
  - Follow-up (5 Dec 2026, approved): the Docker `Dependency-Check_Action` failed with "JAVA_HOME is not defined
    correctly" (setup-java's JAVA_HOME leaked into its container). It was replaced by `dependency-check-maven`
    13.0.0 in a `security-scan` profile of `pom.xml`, so normal `test` and `verify` don't run it. CI runs
    `./mvnw -Psecurity-scan dependency-check:check` with `NVD_API_KEY` from secrets. NVD data lives in
    `~/.dependency-check/data` and is cached by month with `actions/cache` restore and save. It is saved even when
    the scan fails, so the next run skips the download. The HTML report is uploaded on failure.
  - Follow-up (5 Dec 2026, approved): fixes for what the scan found. `dependency:tree` showed where each came from:
    - **Kotlin (CVE-2026-53914, fixed in 2.4.20).** `anthropic-java` pulls `kotlin-stdlib`, `-jdk7`, `-jdk8` and
      `kotlin-reflect` (2.3.21). `google-genai` pulls okhttp 4.12.0, which pulls okio 3.6.0, which pulls
      `kotlin-stdlib-common` 1.9.10. Now `kotlin-bom` 2.4.21 (the latest 2.4.x) is imported in
      `dependencyManagement`, and every Kotlin artifact resolves to 2.4.21. `kotlin-stdlib-common` is excluded
      from `google-genai`: its contents have been part of `kotlin-stdlib` since 1.9.20, and 2.4.21 has no
      `kotlin-stdlib-common` jar.
    - **Tika (CVE-2026-66755, fixed in 3.3.2).** `tika-core` and `tika-parser-pdf-module` are now 3.3.3 (the
      latest 3.3.x), sharing one `tika.version` property.
    - **PDFBox and xmpbox (CVE-2026-33929, fixed in 3.0.8; the issue is in the ExtractEmbeddedFiles example).**
      Tika 3.3.3 brings `pdfbox`, `xmpbox`, `fontbox`, `pdfbox-io` and `pdfbox-tools` 3.0.8, the newest.
    - **opentelemetry-api (CVE-2026-54285): no fix exists for Java, because it is a false positive.** The CVE is in
      opentelemetry-js (fixed in JS 2.8.0). NVD's language-neutral CPE (versions before 2.8.0) matches every Java
      1.x release, so no upgrade can clear it. It is the only suppression in `dependency-check-suppressions.xml`:
      limited to `io.opentelemetry/opentelemetry-(api|context|common)` and this CVE, with a written reason and
      expiry 2027-03-05.
    - No API changed: no AI or Tika code was touched. `./mvnw verify`: 241 tests pass, including PdfTextTest,
      UploadLimitsTest (20 MB) and AiApiTest. The scan wasn't run locally (no local NVD data); CI runs it.
    - GitHub's own actions moved to their current majors (all on Node 24): checkout v7, setup-java v6,
      setup-node v7, upload-artifact v7, cache/restore and cache/save v6. The pinned `gitleaks-action` v2.3.9
      still runs on Node 20 and will keep its warning; v3 exists but isn't adopted yet.
  - `backup.sh` prunes inside the db container, because the archives are owned by the container's root.
  - The forwarded-header test checks both cases (trusted proxy: per client; untrusted: the header is ignored). It
    fails with the strategy set to `none`.
  - Follow-up (6 Dec 2026, approved): Railway rejected the `Dockerfile` ("flag '--mount=type=cache,target=/root/.m2'
    is missing an id argument"). Both cache mounts are gone, with no Railway-specific IDs. Dependencies keep their
    own layer (`.mvn`, `mvnw` and `pom.xml` first, then `./mvnw -B -ntp dependency:go-offline`). Then `src/` and
    `package -DskipTests` run offline (`-o`), so nothing missed by go-offline is fetched silently.
    - Checked: `docker build --no-cache .` succeeds. With only a `src/` change, the go-offline layer stays CACHED.
      The image runs as uid 10001 (`quiz`).
    - `deploy/docker-compose.yml` (throwaway env, project `cq-check`, removed afterwards): db healthy, the app
      started, `/` 200, `/api/courses` 401, `/api/dev/test-login` 404, the app runs as uid 10001.
    - Now `deploy/railway/backend.Dockerfile` (B12) is the same build as `Dockerfile` and could be dropped, with
      the Railway README pointing at `Dockerfile`. Not changed here.

## B12 – Railway deployment
- **Depends on:** B11 (the Docker Compose setup stays)
- **May change:** `deploy/railway/**` (new), `README.md`, `src/main/resources/application-prod.properties` (proxy
  trust only), the stream-reconnect code and its tests (the frontend part is F13 on `frontend`). Approved by the
  user on 6 Dec 2026.
- **Done when:**
  - `deploy/railway/README.md` is a step-by-step Railway setup in EU West (Amsterdam) with three services:
    - `mariadb:11.4` with a volume and Railway volume backups, private only;
    - the backend from branch `backend` using the Dockerfile, private only, env vars listed by name
      (`SPRING_PROFILES_ACTIVE=prod` only);
    - "web": Caddy serving the Frontend build (built from branch `frontend`, root `Frontend/`) and proxying `/api`
      to the backend's private hostname over plain HTTP (Railway terminates TLS), keeping the 2 MiB / 21 MiB body
      limits and unbuffered SSE. It is the only public service and has the custom domain.
  - The prod profile trusts `X-Forwarded-For` only from Railway's private network/edge, so the login limits see
    real client IPs. Tested.
  - Live streams survive Railway's 15-minute limit: on disconnect the client fetches a NEW stream ticket and
    reconnects within 3 s, with no lost state (snapshot on reconnect). A forced disconnect is tested in e2e.
  - The startup check is documented, and `/api/dev/test-login` returns 404 in this setup.
  - A cost estimate, and how to set a Railway hard usage limit (e.g. $30/month).
- **Status:** done
- **Notes:**
  - Railway facts were checked in docs.railway.com on 6 Dec 2026:
    - The edge sends `X-Real-IP` and `X-Forwarded-Proto: https`. `X-Forwarded-For`, and the edge's source
      addresses, are not documented.
    - Responses close after 15 min (5 min without data); websockets are exempt.
    - Projects after 16 Oct 2025 get IPv4 and IPv6 on the private network.
    - Cache mounts need `id=s/<service-id>-…`. Hard limits start at $10, and at the limit everything goes offline.
    - Region: EU West Metal, Amsterdam (`europe-west4-drams3a`).
    - Volume backups: daily (6 days), weekly (27), monthly (89).
  - **Proxy trust:**
    - Because Railway doesn't document `X-Forwarded-For`, the "web" Caddy sets it to the edge's `X-Real-IP` and
      drops what the client sent.
    - The prod profile now names its trusted proxies:
      `10/8, 172.16/12, 192.168/16, 100.64/10, fc00::/7, 127/8, ::1`. That is Spring Boot's default minus
      link-local (169.254/16, fe80::/10), so the Compose network still works.
    - `RailwayProxyTrustTest` (19 tests): the prod list trusts Railway-style and Compose addresses, refuses public
      IPv4/IPv6, link-local and addresses just outside the ranges. With the prod settings over real HTTP, the
      limit is per forwarded client. It failed before the property was added.
    - **Not verifiable before deploy:** whether Railway's edge replaces a client-sent `X-Real-IP`. The startup
      check (step 4 of the Railway README) tests it on the live domain. If it isn't replaced, the per-address
      limit can be dodged, but the per-email slowdown still applies.
  - **Streams:**
    - The backend already sends a `snapshot` first on every connect, and tickets are single-use. No app code
      changed.
    - New `QuizPlayApiTest.aReconnectWithANewTicketStartsWithTheMissedState`: drop, unlock lap 2, then reconnect
      with a new ticket. The snapshot has lap 2; after the end it has `ended`.
    - The client part (waits 0.5 → 3 s, e2e forced disconnect) is F13 on `frontend`.
  - **`deploy/railway/backend.Dockerfile`:** a copy of `Dockerfile` without the BuildKit cache mounts, because
    Railway rejects cache mounts without a per-service id and `Dockerfile` is shared with Compose. Keep the two
    in step. The "web" image (`Dockerfile` + `Caddyfile`) lives on `frontend` under `Frontend/deploy/railway/`,
    because Railway builds it from that branch (user's decision, 6 Dec 2026).
  - **Local rehearsal** of the Railway layout: one Docker network with `mariadb`, `backend` (the Railway
    Dockerfile, prod only) and `web` (the Railway web image, only it published), throwaway secrets, curl as the
    edge. Removed afterwards. Results:
    - `/` and `/lecturer/reports`: 200. `/api/courses`: 401. **`POST /api/dev/test-login`: 404.**
    - 3 MB body: 413. The OAuth `redirect_uri` is `https://…`.
    - 10 failed logins from one `X-Real-IP` with 10 different forged `X-Forwarded-For` values: 401 ×10, then 429.
      Another client still gets 401.
    - SSE through Caddy: events arrived as sent (0 s, 2 s, 4 s) with gzip/zstd accepted.
  - The API won't start without the key for `APP_AI_PROVIDER` (found in the rehearsal). The README marks it as
    required.
  - Tests: `./mvnw verify`, 258 pass.
  - Found, not changed:
    - There is no unauthenticated health endpoint, so the `backend` service has no Railway healthcheck path
      (`web` uses `/`). Adding one would be a contract change.
    - The cost estimate is a guess from list prices (about $11 of usage a month; Hobby about $11–15). Check
      Workspace → Usage after the first weeks.
    - Railway's docs don't say whether `RAILWAY_DOCKERFILE_PATH` is relative to the root directory. The README
      gives the fallback path.
  - Follow-up (6 Dec 2026): `mariadb` and `backend` already run on Railway, and `backend` builds the repo's
    `Dockerfile` (no cache mounts since the B11 follow-up). `deploy/railway/backend.Dockerfile` was the same build,
    so it was removed. The Railway README now points `backend` at `Dockerfile`, drops its
    `RAILWAY_DOCKERFILE_PATH`, and sends existing setups straight to section 4 (web and custom domain) and
    section 6 (startup check).

## B13 – Change password (lecturers and admins)
- **Depends on:** B3 (lecturer auth)
- **May change:** `api/openapi.yaml` (the new route and its schema only), `src/main/java/com/quiz/identity/**`
  (`AuthController`, `AuthService`, `AuthDtos`, `LecturerRepository`), `src/test/java/com/quiz/identity/**`, this
  task's Status/Notes (approved by the user on 6 Dec 2026: "continue till the end", after the change-password
  item was offered as the fix for the admin keeping `ADMIN_INITIAL_PASSWORD`)
- **Done when:**
  - `PUT /auth/password` (LECTURER, ADMIN) takes the current and a new password (the sign-up rules: 10–128
    characters). A wrong current password gives 400 `current_password_wrong`; the same password again gives 400
    `password_unchanged`; 5 attempts per account per 15 minutes, then 429 `rate_limited`.
  - On success: the new BCrypt hash is stored, every refresh token of the account is revoked (all other devices
    are signed out), and this browser gets a new session (body + cookie). Audited without any password.
  - Students get 403. Tests for each rule. The frontend part is F18 on `frontend`.
- **Status:** done
- **Notes:**
  - Contract: `PUT /auth/password` with `PasswordChange {currentPassword, newPassword}` returns `AuthResponse` and
    a new refresh cookie. The "First admin" text now points to this route.
  - `AuthService.changePassword` follows the steps below. The audit row `lecturer.password_changed` stores only
    the number of sessions signed out.
    1. The rate limit (`password_change`, 5 per account per 15 minutes; every attempt counts).
    2. The current password is checked with BCrypt, and the same password again is refused.
    3. The new hash is stored.
    4. `revokeOwner` revokes every refresh token of the account.
    5. A new session starts for this browser.
  - `PasswordChangeApiTest` (9 tests):
    - the change, after which only the new password works and only a BCrypt hash is stored;
    - two other sessions are signed out while the new cookie works;
    - an admin can change their own password;
    - a wrong current password changes nothing;
    - the same password is refused;
    - the 10–128 character rule;
    - 5 attempts, then 429;
    - the audit row has no password;
    - a student gets 403 and no token gets 401.
  - The full suite passes (270 tests).
  - Found, not changed:
    - The 5-attempt bucket is in memory, like the other limits (fine with 1 replica).
    - An already-issued access token stays valid until it expires (15 minutes at most), as with logout.

## B14 – Courses: several lecturers, admin assignment and a default room
- **Depends on:** B4 (courses), B5 (venues), B6 (lecture sessions)
- **May change:** `api/openapi.yaml` (Course, CourseInput, the new `/courses/{courseId}/lecturers` and
  `/admin/lecturers` routes), a new migration `V11__course_lecturers.sql`, `src/main/java/com/quiz/course/**`,
  `src/main/java/com/quiz/identity/**` (the admin lecturer list), and the course-ownership checks and queries in
  `com/quiz/quiz/**`, `com/quiz/attendance/**`, `com/quiz/reporting/**`, `com/quiz/ai/**`; the matching tests
  under `src/test/java/**`; `db/seed.sql` (dev seed only); this task's Status/Notes
  (approved by the user on 6 Dec 2026: the admin creates courses, adds the course to a venue, adds lecturers to
  the course and students to it; several lecturers per course; the room is a default the lecturer can change
  per lecture)
- **Done when:**
  - A course has any number of lecturers (`course_lecturers`). Each of them manages it exactly as the single owner
    did before: register, quizzes, lectures, live view, reports, AI. `courses.lecturer_id` becomes `created_by`
    (who made it) and decides nothing.
  - A lecturer who creates a course is its first lecturer. An admin who creates one starts it with no lecturers.
  - `PUT /courses/{courseId}/lecturers` (ADMIN) sets the course's lecturers (0–20 ids, each an existing lecturer
    account, not the admin). Audited. `GET /admin/lecturers` (ADMIN) lists lecturer accounts (id, name, email).
  - A course has an optional default room `venueId` (CourseInput and Course, with `venueName`). Deleting the
    venue clears it. Opening a lecture still takes any venue.
  - Course responses list `lecturers` (id, name) instead of `lecturerId` / `lecturerName`.
  - Tests for every rule above, including a second lecturer reaching and a removed lecturer losing each area.
- **Status:** done
- **Notes:**
  - `CourseAccess` (in `course`) is the one check: an admin, or a row in `course_lecturers`. Courses, register,
    quizzes, quiz runs, lecture sessions, live-stream tickets, reports and AI all ask it by course id. List queries
    use its `teachesClause` (a fixed column name, the lecturer id is a `?`).
  - V11 copies every existing course's owner into `course_lecturers` before renaming `lecturer_id` to
    `created_by`, so no lecturer loses a course on deploy. The copy isn't covered by a test with data (the
    migration tests start from an empty or pre-Flyway database); it is one `INSERT … SELECT`.
  - The AI monthly cap and daily attempts stay per lecturer (whoever clicks), not per course.
  - Opening a lecture with a quiz of another course: `quiz_course_mismatch` only when the caller can manage the
    quiz's course, else 404 `quiz_not_found` (a co-lecturer can't probe for quizzes of courses they don't teach;
    raised by the automated security review and tested).
  - 276 backend tests pass (8 new in `CourseLecturersApiTest`, plus the V11 check); the two migration-history
    tests now expect version 11.

## B15 – Maps: the room outline for a check-in, and the turned-away count
- **Depends on:** B5 (venues), B6 (check-in), B14
- **May change:** `api/openapi.yaml` (the new `GET /checkin/venue` route, `CheckInVenue`, `LectureLive.refused`),
  `src/main/java/com/quiz/attendance/**`, `src/test/java/com/quiz/attendance/**`, this task's Status/Notes
  (asked for by the user on 6 Dec 2026: students, lecturers and the admin see the room on a map; lecturer/admin
  maps show inside/outside counts only, no student positions; nothing new is stored)
- **Done when:**
  - `GET /checkin/venue?code=` (STUDENT, passkey-verified, on that course's register) returns the open lecture's
    room name and outline, so the check-in screen can draw it under the student's own dot. Same errors as check-in
    for the code (`unknown_code`, `session_closed`, `not_enrolled`, `passkey_required`); it shares check-in's
    20-per-10-minutes limit per student, then 429 `rate_limited`. It never counts as a check-in attempt and stores nothing.
  - `LectureLive.refused`: students with a failed check-in attempt who aren't checked in. From the existing attempt
    counter; no new data.
  - Tests for every rule above.
- **Status:** done
- **Notes:**
  - The lookup returns only the room name and outline (no session id or course), and only to a student on that
    course's register, so it can't be used to learn about other courses. It shares check-in's rate-limit bucket
    (a security review pointed out that a separate bucket would add to the code-guessing budget).
  - `refused` counts students with `failures > 0` in `check_in_attempts` and no `present` record. It includes
    every refusal reason that counts as an attempt (outside, GPS too rough, wrong index), not only "outside".
  - 280 backend tests pass (4 new). The contract lint was blocked by a permission check on the second run; the
    frontend's `gen:api` parses the new spec.

## B16 – Say why AI generation fails: no key or a refused key, or the provider's limit
- **Depends on:** B9
- **May change:** `api/openapi.yaml` (two new error codes on `POST /ai/questions`),
  `src/main/java/com/quiz/ai/QuestionGenerator.java`, `GeminiQuestionGenerator.java`,
  `ClaudeQuestionGenerator.java`, `AiService.java`, `src/test/java/com/quiz/ai/**`, this task's Status/Notes
  (asked for on 7 Dec 2026: generation from a topic, notes and a PDF all fail on the live site. Locally all three
  reach the provider; with a wrong key every one answered the generic `ai_unavailable`, which hides the cause)
- **Done when:**
  - No key for the chosen provider → 503 `ai_not_configured` at once, before any attempt is counted or a PDF read.
  - The provider refuses the key (Gemini 401/403, or 400 "API key not valid"; Claude 401/403) → 503
    `ai_not_configured`. The provider's own quota or rate limit (429) → 503 `ai_provider_limit`. Other failures
    stay `ai_unavailable`. None of them uses up a monthly generation (as before).
  - The server log names the cause (as before), never the key.
  - Tests for each case.
- **Status:** done
- **Notes:**
  - Found while checking the report: with a wrong Gemini key the server already reached Google for a topic, notes
    and a PDF alike; Google answered 400 "API key not valid", which became the generic `ai_unavailable`. So the
    live failure is most likely the key (missing, wrong, or a free-tier key with no quota for the model), not the
    sources. The live log line "AI provider gemini …" says which.
  - `ai_generations.outcome` keeps its three values: the new cases log as `unavailable` (no migration).
  - A generator with no key is still created (no startup failure), but no call is made.
  - 286 backend tests pass (6 new).

## B17 – A student's own courses and quizzes
- **Depends on:** B6, B8, B14
- **May change:** `api/openapi.yaml` (`GET /students/me/courses`, `GET /students/me/quizzes`, two schemas),
  `src/main/java/com/quiz/attendance/StudentHistoryController.java` and `StudentHistoryRepository.java` (new),
  `src/test/java/com/quiz/quiz/QuizPlayApiTest.java`, this task's Status/Notes
  (asked for by the user on 7 Dec 2026: students see their courses and the quizzes they did, and review them)
- **Done when:**
  - `GET /students/me/courses` (STUDENT, passkey-verified): the courses whose register has the student's linked
    index, with term, lecturer names, lectures held and lectures attended (present).
  - `GET /students/me/quizzes` (STUDENT, passkey-verified): the quiz runs the student was served questions in,
    newest first (at most 100), with course, quiz title, when, ended, answers released, and their score
    (correct of served). Review and results use the existing `/quiz-runs/{runId}/result` and `/review`.
  - Only the caller's own data; staff get 403; nothing new is stored. Tests.
- **Status:** done
- **Notes:**
  - In the attendance package because it reuses `Who` (student + passkey check), like check-in.
  - Courses follow the register by index number, so a student removed from a register stops seeing that course;
    their own quiz runs stay listed.
  - The lecturer names use a fixed `IN (?, ?, …)` list built from the number of courses, values bound.
  - 288 backend tests pass (2 new).

## B18 – Classes: groups of students (CS1, CS2…) whose courses keep their registers in sync
- **Depends on:** B4 (registers), B14
- **May change:** `api/openapi.yaml` (the `/classes` routes and schemas, `class_*` error codes, the `ImportRow`
  reason `student_in_other_class`), `src/main/resources/db/migration/V12__classes.sql` (new),
  `src/main/java/com/quiz/course/Class*.java` (new), `src/test/java/com/quiz/course/ClassesApiTest.java` (new),
  `src/test/java/com/quiz/FlywayMigrationTest.java` and `LegacyDatabaseBaselineTest.java` (expect version 12),
  this task's Status/Notes
  (asked for on 7 Dec 2026. Decisions: one class per student; registers kept in sync; add by CSV, one by one or
  picking existing students; admin and lecturers)
- **Done when:**
  - A class has a unique name, members (name, ref, index; the ref is never returned) and assigned courses. A student
    is in at most one class.
  - Every member is on the register of every assigned course (rows marked with the class). Adding a member or
    assigning a course adds rows; removing a member or unassigning a course removes only the rows the class added
    (a row the course had already is kept). Past attendance and quiz results are untouched.
  - Linked students keep their protections: adding one needs the ref they linked with (same rate limit and audit
    as the register); removing one from a class, or unassigning/deleting in a way that removes their rows, needs
    an admin and a reason.
  - Admin or any lecturer creates a class; its creator or an admin renames it, deletes it and changes members.
    Assigning a course needs the right to manage that course and the class (a security review: otherwise a
    lecturer could pull any class onto their register); unassigning needs the course. Members are shown to the admin, the
    creator and the lecturers of the class's courses; others see only the name and counts.
  - "Pick existing students": search the register rows the caller can see (admin: all), and add them by index; the
    server copies name and ref, the ref never leaves the server.
  - Every change audited. Tests for every rule.
- **Status:** done
- **Notes:**
  - `RegisterRepository.java` was listed but not changed: the sync SQL lives in `ClassRepository`.
  - Sync uses `INSERT IGNORE` on the register's unique keys, so a course that already has a member's index or ref
    keeps its own row (`kept`), and only rows carrying the class id are ever removed.
  - The class-level linked-ref check reuses the register's per-caller limit (`RegisterService.REF_MISMATCH`) and is
    audited as `class.ref_mismatch`. Adding existing students copies the ref from a register row, which already
    had to match a linked student's ref, so no extra check is made there.
  - Security review (on the contract): assigning a course now needs the class too, and another class's name is
    only named to callers who may see its members (others get "another class" in search, no name in errors).
  - A student removed from a class keeps their past attendance and quiz results (those don't hang off register
    rows). A lecturer may still delete a class-added row by hand on a course register, as before; it returns only
    if the student is re-added or the course re-assigned.
  - 296 backend tests pass (8 new, incl. the V12 migration).

## B19 – Geofence margin per room, and a "test a spot" check for admins
- **Depends on:** B5 (venues), B6 (check-in), B15
- **May change:** `api/openapi.yaml` (`Venue`, `VenueInput`, `CheckInVenue`, the new `/venues/check-point` route and
  its schemas), `src/main/resources/db/migration/V13__venue_margin.sql` (new), `src/main/java/com/quiz/venue/*`
  (incl. a new `VenueGeometry.java`), `src/main/java/com/quiz/attendance/AttendanceDtos.java` (`CheckInVenue`),
  `src/main/java/com/quiz/attendance/CheckInService.java` (the venue lookup only), `src/test/java/com/quiz/venue/*`,
  `src/test/java/com/quiz/attendance/AttendanceApiTest.java`, `src/test/java/com/quiz/FlywayMigrationTest.java` and
  `LegacyDatabaseBaselineTest.java` (expect version 13), `AGENTS.md` (check-in rule 6), this task's Status/Notes
  (asked for on 8 Dec 2026. Decisions: a margin per room set by the admin, default 20 m; GPS limit stays 50 m)
- **Done when:**
  - A venue has `marginM` (0–100, default 20). Create without it uses 20; update without it keeps the current one.
  - Check-in counts a point inside the outline (MariaDB `ST_Contains`, as before) or within `marginM` metres of its
    edge as inside; anything else is `outside_venue`. Distances are metres on the ground (local projection).
  - `GET /checkin/venue` returns `marginM` so the student's map can draw the margin.
  - `POST /venues/check-point` (admin only) takes an outline (saved or not), a margin and a point and answers
    `inside`, `margin` (within the margin) or `outside`, with the distance to the edge. Stores nothing; same
    polygon checks as saving. Same rule as check-in.
  - Tests for every rule, both roles' access, and the V13 migration.
- **Status:** done
- **Notes:**
  - "Inside the outline" still comes from MariaDB `ST_Contains` (edges count as inside); only the margin is measured
    in Java (`VenueGeometry`, a local flat projection, exact to well under a metre at room sizes). The check-point
    route runs `ST_Contains` on the unsaved outline, so admins see exactly what check-in would decide.
  - A check-in within the margin is stored as `inside_venue = true` with no extra flag. A `near_edge` flag would
    need a contract change; not added.
  - Existing venues get 20 m from the migration. The strict-outline test now sets margin 0.
  - 301 backend tests pass (new: margin default/keep/limits, margin rule incl. beyond a corner, check-point results,
    roles and validation, geometry unit tests, a check-in within and beyond the margin, V13).
  - The frontend needs `pnpm gen:api` (F39).

## B20 – "Near the edge" flag; better AI questions, no repeats, more control, and rewriting one draft
- **Depends on:** B19, B9 (AI), B16
- **May change:** `api/openapi.yaml` (`FlagReason`, `AiQuestionsRequest`, the `/ai/questions` description, the new
  `/ai/questions/{questionId}/rewrite` route and its schemas), `src/main/resources/db/migration/V14__near_edge_and_ai_rewrite.sql`
  (new), `src/main/java/com/quiz/venue/VenueService.java` (a "where is this point" method),
  `src/main/java/com/quiz/attendance/CheckInService.java` (the venue step and flags), `src/main/java/com/quiz/ai/*`
  (incl. a new `QualityCheck.java`), `src/test/java/com/quiz/ai/*`, `src/test/java/com/quiz/attendance/AttendanceApiTest.java`,
  `src/test/java/com/quiz/FlywayMigrationTest.java` and `LegacyDatabaseBaselineTest.java` (expect version 14),
  `AGENTS.md` (the flag list), this task's Status/Notes (asked for on 8 Dec 2026. Decisions: better questions, no
  repeats of the quiz, rewrite one question, more control)
- **Done when:**
  - A check-in outside the outline but within the margin is accepted and flagged `near_edge`; inside the outline it
    isn't.
  - The prompt asks for a mix of application, analysis and understanding (not bare recall), distractors from
    common mistakes of similar length, no "all/none of the above", clear positive stems, Ghanaian context where it
    fits, and an explanation of why the tempting wrong answer is wrong. `style` (mixed, scenario, concept,
    calculation; default mixed) steers the kind of question.
  - The quiz's existing questions go into the prompt as "don't repeat"; the server drops drafts that repeat them or
    each other, or use "all/none of the above". It asks the model for a few extra so the lecturer still gets the
    number asked for; a reply with no usable question is retried once like an invalid one.
  - `perLap` (optional) gives each lap exactly that many (at most 20 in all); without it, drafts keep their laps.
  - `POST /ai/questions/{questionId}/rewrite` with `mode` rewrite, harder or easier replaces one draft question in
    place (still a draft, AI-made); approved questions can't be rewritten (`question_not_draft`). Same access,
    limits, errors and counting as generating (one generation).
  - Tests for every rule, both routes' access, and the V14 migration.
- **Status:** done
- **Notes:**
  - V14 also widens `ai_generations.source` with `rewrite`, so rewrites are logged like generations (the file is
    `V14__near_edge_and_ai_rewrite.sql`, renamed from the planned name).
  - The quality check drops: options like "all/none/both of the above", "both A and B"; a draft whose text matches
    an existing question or an earlier draft exactly (after removing case and punctuation), or shares 80 % of its
    words with one (texts of 5+ words only, so short distinct questions aren't caught). The model is asked for a
    quarter more (2 to 5 extra); `requested` in the log stays what the lecturer asked for.
  - Generating and rewriting now share one failure path (`spend`): give back the generation, log, and the same
    error codes as before. The generate order (limit → daily attempt → PDF read → monthly cap) is unchanged.
  - A rewrite is refused (`question_not_draft`) before anything is counted, and again if the question is approved
    while the model writes (then the generation is given back). The draft keeps its id, lap, position and time.
  - Two older tests changed: the old prompt test passes the new request fields; the rate-limit test now sends new
    questions on each call (the same reply three times is now, rightly, refused as repeats).
  - 316 backend tests pass (new: quality check, lap fitting, prompt parts, per-lap and style, repeats dropped,
    nothing usable retried, rewrite in place/approved refused/access/failure, near_edge, V14).
  - The frontend needs `pnpm gen:api` (F40).

## B21 – Quiz autopilot: laps open and the quiz ends on their own
- **Depends on:** B8 (runs), B6, B13
- **May change:** `api/openapi.yaml` (descriptions of the unlock and end routes and the run state only),
  `src/main/java/com/quiz/quiz/RunAutopilot.java` (new), `src/main/java/com/quiz/quiz/RunRepository.java` (the
  autopilot's query), `src/main/java/com/quiz/quiz/RunControlService.java` (automatic unlock/end beside the
  lecturer's), `src/main/resources/application.properties` (its timings), `src/test/java/com/quiz/quiz/RunAutopilot*Test.java`
  (new), `AGENTS.md` (the quiz rules), this task's Status/Notes (asked for on 8 Dec 2026: students stayed stuck
  in the waiting room after the lecture, because a quiz only ended when the lecturer ended it. Decisions: laps
  fully automatic; the quiz ends after the last lap or when idle; the next lap opens when everyone is done, at
  most 1 minute after the lap's question time)
- **Done when:**
  - Every few seconds the server checks each live run. Once the lecture's check-in has closed: the next lap opens
    when every checked-in student has finished the current one, or at the latest 1 minute after the lap's question
    time (counted from when the lap opened, or from when check-in closed if later); after the last lap the quiz ends
    the same way. While check-in is open nothing opens on its own (late students still have lap 1).
  - A quiz also ends when nothing has happened for 30 minutes after check-in closed.
  - Automatic steps send the same events as the lecturer's (students and the live screen follow at once), are
    audited as SYSTEM, and never race the lecturer (the same guarded updates). Lecturers can still open a lap
    early or end the quiz.
  - Timings are settings (`app.quiz.lap-grace`, `app.quiz.idle-end`, `app.quiz.autopilot-tick-ms`).
  - Tests for every rule (all done, time up, check-in still open, nobody checked in, last lap ends, idle end,
    already ended, lecturer and autopilot together).
- **Status:** done
- **Notes:**
  - The cause of the bug: a quiz run stayed live until the lecturer pressed End quiz / End lecture. Check-in closing
    (by the lecturer or when the 10-minute window ran out) never ended it, so a student who refreshed went back
    into a live run and waited for a lap nobody opened.
  - "The lap's question time" is the longest total of question seconds served to any student in that lap (so a
    question pool counts what was served); before anyone is served, the lap's whole approved total.
  - "Everyone finished" counts students checked in to the lecture who answered every question served to them in
    the lap. A checked-in student who never opens the lap holds it only until the time is up. With nobody checked
    in, only the time counts.
  - The step runs every 5 s (`app.quiz.autopilot-tick-ms`), one run at a time; a failing run is logged and skipped.
    `RunRepository.end` now returns whether it ended the run (the lecturer's route ignores it, as before).
  - Tests: the rule alone (check-in open, all done, time up, start from check-in closing, nobody checked in, last
    lap, idle) and end to end (lap opens and quiz ends with events, state and SYSTEM audit; nobody checked in;
    lecturer and autopilot never act twice; lecturer can still open early). Their lectures close check-in an hour
    ahead, so the real scheduler shared by all test classes never touches them. 327 backend tests pass.
  - Frontend follow-up (F45): the lecturer's live screen should say laps open on their own.

## B22 – Instant right/wrong feedback (the lecturer's choice per quiz) and a student haptics setting
- **Depends on:** B8, B17
- **May change:** `api/openapi.yaml` (Quiz/QuizInput settings, `AnswerAck`, the student's own profile and a route to
  change their haptics setting), `src/main/resources/db/migration/V15__instant_feedback_and_haptics.sql` (new),
  `src/main/java/com/quiz/quiz/**` (settings + the answer ack), the student profile code under
  `src/main/java/com/quiz/**` that serves the student's own profile, their tests, `FlywayMigrationTest` and
  `LegacyDatabaseBaselineTest` (expect version 15), this task's entry (approved on 8 Dec 2026. Sent as "B21";
  numbered B22 because B21 was already the autopilot task)
- **Done when:**
  - Quizzes have `instantFeedback` (boolean, default false; existing quizzes false). Create/update/read like the
    other quiz settings, with the same version/conflict rules.
  - When the run's quiz has instantFeedback on, `AnswerAck` includes `results: [{questionId, correct}]` for the
    answers in that request (duplicates too, from the stored mark); a timeout (null option) is not included.
    When off, `results` is absent. Never send the correct letter, option or explanation.
  - The setting is read from the run's quiz; changing it mid-run applies to later answers only.
  - Students' own profile has `haptics` (boolean, default true); the student can change it (only their own).
  - Tests: on/off, duplicates, timeout excluded, no correct letter in any ack, another student can't change my
    haptics, lecturer access to the setting, V15. `./mvnw verify` passes.
  - Server timing is unchanged: confirm in Notes that a short pause before the next question shows can't cost the
    student time (`elapsedMs` only lowers the server time).
- **Status:** done
- **Notes:**
  - Contract: `QuizInput.instantFeedback` (optional, left out = false), `QuizSummary`/`Quiz.instantFeedback`
    (always there), `AnswerAck.results` of `AnswerResult {questionId, correct}`, `User.haptics` (students only) and
    `PUT /students/me/settings` with `StudentSettings {haptics}`, which returns the student's `User`. The frontend
    needs `pnpm gen:api`.
  - A quiz update replaces the settings, so an update that leaves `instantFeedback` out turns it off. Today's
    frontend never sends it, so it can't be on before the frontend task adds the switch.
  - `results` holds the stored mark: a repeat gets the first answer's mark whatever it sends, a stored timeout never
    has a result, and when two requests race for one answer both report the stored one. With the setting on and
    only timeouts in a request, `results` is an empty list; with it off the field is absent.
  - A right letter under 300 ms is stored without credit (the existing rule), so its result is `correct: false`.
    The pop-up would say "Not this time" for it. Not changed.
  - "Changing it mid-run": the setting is read from the quiz on every answers request. A quiz can't be edited
    while it has a live run (`quiz_in_use`, unchanged), so through the API the change can only land in the 15 s
    after the run ends, while answers are still accepted; the test does exactly that.
  - The settings route is for any signed-in linked student, passkey or not (it is not a check-in). It takes no
    student ID; one sent in the body or the query is ignored. Lecturers and admins get 403, and their profile has
    no `haptics`. Changing it is not audited (not an account link, reset, override or export).
  - **Server timing: one number changed, asked for on 8 Dec 2026 after the first version of this note.** An
    answer's time runs on the server from the student's previous stored answer (or from when the lap was served)
    to this one; `elapsedMs` may lower it, but each request must still account for that window less a tolerance
    (`PlayService.TOLERANCE_MS`). At the old 1.5 s a 900 ms pop-up was free only on a connection with a round trip
    under about 600 ms. The tolerance is now 2.5 s: the pop-up (900 ms) plus a round trip of up to 1.6 s costs
    nothing, and the pop-up only shows when the result came back within 800 ms. Beyond 2.5 s the extra is still
    the student's time (capped at the question's seconds). It can never change right/wrong, only the time used to
    split equal scores. The other side of it: a student who sends made-up short times can now take up to 2.5 s
    off a request instead of 1.5 s, with instant feedback on or off. For the frontend task: keep the pause at
    900 ms or less.
  - Tests: the setting (default, create, update, version conflict, list, admin, another lecturer, a student);
    results on (right, wrong, timeout left out, repeats from the stored mark, a lone timeout, only
    `questionId` + `correct` in a result and no letter, option or explanation in any ack); under 300 ms; off and
    read per request; haptics (default, change, another student, lecturer/admin, unlinked, bad body); V15 in
    `FlywayMigrationTest` and `LegacyDatabaseBaselineTest`. 342 backend tests, `./mvnw verify` passes.
  - New files: `identity/StudentSettingsController.java`, `identity/StudentSettingsApiTest.java`.

## B23 – Clean course titles and descriptions with the OWASP sanitizer
- **Depends on:** B4
- **May change:** `src/main/java/com/quiz/course/CourseService.java`, `api/openapi.yaml` (CourseInput: say the
  text is cleaned), `src/test/java/com/quiz/course/CourseTextCleaningTest.java` (new), this task's entry
  (approved on 9 Dec 2026, from the security test of the same day)
- **Done when:**
  - Course code, title and term are cleaned like quiz lines (markup removed with `PlainText`, control characters
    replaced, spaces collapsed); the description like quiz blocks (line breaks and tabs kept).
  - Text that is too short after cleaning (code, title or term under 2 characters) is `400 validation_failed`.
  - Tests: markup and control characters removed on create and update, `AT&T` kept, too short after cleaning
    refused. `./mvnw verify` passes.
- **Status:** done
- **Notes:**
  - Uses the same `PlainText` cleaner as quizzes, so entities are decoded once (`AT&amp;T` is stored as `AT&T`).
    Course text is still shown as text, never as HTML, so this keeps markup out of storage and exports.
  - Courses stored before this task are not re-cleaned; they are cleaned the next time they are saved.
  - The 400 has the usual shape: `details.fields.<code|title|term>`.
  - New file: `CourseTextCleaningTest.java`. 342 backend tests, `./mvnw verify` passes.

## B24 – Guava without CVE-2026-102554
- **Depends on:** B9
- **May change:** `pom.xml` (dependencyManagement only), this task's entry (approved on 9 Dec 2026)
- **Done when:**
  - Guava (through google-genai → google-auth-library) resolves to a version with the fix (33.7.2-android or later).
  - `trivy fs` reports no HIGH or CRITICAL finding for `pom.xml`. `./mvnw verify` passes.
- **Status:** done
- **Notes:**
  - Pinned `com.google.guava:guava` to 33.8.0-android (the newest android build) in dependencyManagement, next to
    the Kotlin BOM. It stays the android flavour google-auth-library asks for.
  - `trivy fs` now reports 0 HIGH/CRITICAL for `pom.xml`. 342 backend tests, `./mvnw verify` passes.
  - Drop the pin once google-genai ships a google-auth-library with a fixed Guava.

## B25 – The k6 load test's seed and cleanup match the schema again
- **Depends on:** B11, B14
- **May change:** `load/seed.sql`, `load/cleanup.sql`, this task's entry (approved on 9 Dec 2026)
- **Done when:**
  - `load/seed.sql` creates the LOAD999 course with `created_by` and puts the admin in `course_lecturers`
    (courses have had no `lecturer_id` since V11).
  - `load/cleanup.sql` removes the `course_lecturers` row too, and leaves no load data behind.
  - Seed, `k6 run load/checkin.js` and cleanup run against the local dev stack.
- **Status:** done
- **Notes:**
  - seed.sql also failed on `created_by` (NOT NULL, no default); it now sets it to the admin.
  - cleanup.sql also left every load student's refresh tokens behind (`refresh_tokens` has no foreign key to
    students): 500 rows per run. It now deletes them first. The 1,500 left by the three runs of the 9 Dec security
    test were removed from the dev database by hand.
  - Audit rows from load runs (opened/closed lectures) stay: the audit table is insert-only.
  - Run on the dev stack (dev profile, port 8080, 50 VUs): seed, `k6 run load/checkin.js` (500 of 500 checked in,
    p95 283 ms, 0 errors, every threshold met) and cleanup (no LOAD rows, no orphaned tokens).
  - Not run by `./mvnw verify`; no Java changed.

## B26 – A failed-link limit per index number, across Google accounts
- **Depends on:** B5
- **May change:** `api/openapi.yaml` (`/students/link`), `src/main/java/com/quiz/identity/LinkService.java`,
  `src/main/java/com/quiz/identity/StudentRepository.java`, `src/test/java/com/quiz/identity/StudentLinkApiTest.java`,
  this task's entry (approved on 9 Dec 2026: 10 failed attempts per index per hour)
- **Done when:**
  - When an index has had 10 failed link attempts in the last hour, from any Google accounts, a further attempt on
    it is refused with `429 rate_limited` and `Retry-After` (until the oldest of those 10 is an hour old), before
    the ref is checked. The existing 3-failure lock per (index + Google account) and the 24 h alert are unchanged.
  - Tests: 10 failures from different accounts, then the right ref from another account is refused with 429 and
    Retry-After; it works again after the hour; other indexes are not affected. `./mvnw verify` passes.
- **Status:** done
- **Notes:**
  - Counted from `link_attempts` (every failed link, any account), so it survives a restart and needs no new table.
    A refused attempt is not counted, so the hour runs from the failures, not from the refusals.
  - Order of checks: per-account rate limit, then the 3-failure lock (423 stays more specific), then this limit,
    then the ref.
  - **Trade-off (in the contract), corrected the same day after a security review:** the first version said a
    stranger could delay a student's first link "by up to an hour". In fact someone who knows the index can keep
    failing on purpose (3 tries per Google account, so about 4 new accounts an hour) and keep the block going.
    Follow-up approved on 9 Dec 2026: an admin unlink (`clearFailures`) now also deletes the index's
    `link_attempts`, which ends the block and the alert at once; the failures stay in the audit log. Linked students
    are not affected: later sign-ins don't go through linking.
  - **Race, fixed in the same follow-up:** the limit was checked before the failure was recorded, so simultaneous
    guesses could all pass. Attempts on one index now run one at a time (64 striped locks, held until the
    transaction has committed; `link` uses a `TransactionTemplate` instead of `@Transactional` so the lock wraps
    the commit). With the lock off, 20 simultaneous guesses recorded 16 failures; with it, exactly 10. The lock is
    in memory, like the rate limits: it holds for one app instance.
  - `tenFailuresOnOneIndexRaiseOneAlert` now makes 10 failures and expects the 11th to be refused (429); it still
    checks there is exactly one alert.
  - For a frontend task: `linkErrorMessage` says "Wait a few minutes" for `rate_limited`; the wait can now be up
    to an hour (`details.retryAfterSeconds`). Contract types are unchanged (descriptions only), `pnpm gen:api`
    only refreshes the comments.
  - **Index spelling, second follow-up (a further security review, same day):** the database compares index
    numbers ignoring case, accents and character width (`utf8mb4_uca1400_ai_ci`): `９０００００１`, `f3-tést-1` and a
    trailing space all match the plain index, but each would have used a different lock. The index is now
    normalised (NFKC, trim) and must match the register's own format (`A-Z a-z 0-9 / -`), else
    `400 validation_failed`, not counted. Case is then the only difference left, and the lock key folds it.
    Multi-instance would need a database lock (`GET_LOCK`); like the rate limits, this assumes one instance.
  - Tests added in the follow-ups: an admin unlink ends the block and the student links at once; 20 simultaneous
    guesses record exactly 10 failures; full-width digits count against the same index; accented, spaced or
    zero-width index numbers are refused and not counted. 351 backend tests, `./mvnw verify` passes.

## B27 – Production database pool size and a Content-Security-Policy header
- **Depends on:** B11
- **May change:** `src/main/resources/application-prod.properties`, `deploy/Caddyfile`,
  `src/test/java/com/quiz/ConfigurationTest.java`, this task's entry (approved on 9 Dec 2026)
- **Done when:**
  - The prod profile sets the Hikari pool to 20 connections (the load test levelled off at the default 10).
  - `deploy/Caddyfile` sends a Content-Security-Policy that allows only the app itself plus the two map tile hosts,
    and blocks framing. The built frontend shows no CSP violations on its main screens.
  - `./mvnw verify` passes.
- **Status:** done
- **Notes:**
  - Pool: `spring.datasource.hikari.maximum-pool-size=20` in the prod profile only; dev keeps 10. **Not measured:**
    the running dev server is started outside this task, so the 150-student k6 run was not repeated with 20.
    Re-run `k6 run -e VUS=150 load/checkin.js` on the prod-like stack to confirm.
  - CSP: `default-src 'self'`, scripts, styles, fonts and API calls from the app only, images also from
    `data:`/`blob:` and the two tile hosts (`tile.openstreetmap.org`, `server.arcgisonline.com`),
    `object-src 'none'`, `base-uri`/`form-action 'self'`, `frame-ancestors 'none'`. No `'unsafe-inline'`.
    Google sign-in is a page navigation, not a form, so `form-action 'self'` doesn't block it.
  - Checked by serving `pnpm build` with `pnpm preview` on :5173 and adding the header in Chrome: 19 screens
    (landing, sign-in, sign-up, lecturer quizzes, quiz editor, lectures, reports, courses, a course, classes, admin
    venues, students, invites, the student home) with 0 CSP violations; a tile from each map host loads, an image
    from another host is blocked. `caddy adapt` (caddy:2 image) accepts the file. The live check-in map with a
    student's GPS dot was not opened (needs an open lecture and location).
  - The Railway Caddyfile gets the same header in F48.
  - 346 backend tests, `./mvnw verify` passes.

## B28 – Pin the Gemini model
- **Depends on:** B20
- **May change:** `src/main/resources/application.properties`, `src/main/java/com/quiz/ai/AiProperties.java`,
  their tests, this task's entry (approved on 9 Dec 2026)
- **Done when:**
  - The default Gemini model is the fixed `gemini-3.8-flash` instead of `gemini-flash-latest`;
    `APP_AI_GEMINI_MODEL` still overrides it. The comment explains why it is pinned.
  - `./mvnw verify` passes.
- **Status:** done
- **Notes:**
  - `gemini-3.8-flash` is the newest stable Flash model on Google's models page (checked 9 Dec 2026;
    `gemini-3.7-flash` is deprecated). Not checked with a live call: reading `.env` is blocked here, and a test
    generation would use the lecturer's monthly AI cap. **Restart the backend** to pick it up, then generate one
    quiz to confirm. If Google answers "model not found", set `APP_AI_GEMINI_MODEL`.
  - The free-tier data note stays: Gemini's free tier may use lecture PDFs to improve Google's products. Use a paid
    key or `APP_AI_PROVIDER=claude` (`claude-haiku-5-5`) before real lecture material is sent.
  - Tests: the default constant, an override, and the properties default (no "latest"). 347 backend tests,
    `./mvnw verify` passes.

## B29 – Operations: health route, graceful shutdown, JSON logs, scrubbed Sentry, private metrics
- **Agent:** Codex #1 · **Wave:** P1 wave 1 · **Plan:** `docs/superpowers/plans/2026-12-12-p1-production-hardening.md`
  (on the `frontend` branch, top-level folder), Task B29
- **Depends on:** none (the contract change for `GET /health` is already committed by the lead)
- **May change:** `src/main/java/com/quiz/common/HealthController.java` (new),
  `src/main/java/com/quiz/common/SentryScrubber.java` (new), `src/main/java/com/quiz/common/SecurityConfig.java`,
  `src/main/java/com/quiz/attendance/LectureLiveService.java`, `src/main/java/com/quiz/quiz/PlayEvents.java`,
  `pom.xml`, `src/main/resources/application.properties`, `src/main/resources/application-prod.properties`,
  `deploy/railway/README.md`, `src/test/java/com/quiz/common/HealthApiTest.java` (new),
  `src/test/java/com/quiz/common/SentryScrubberTest.java` (new),
  `src/test/java/com/quiz/attendance/StreamShutdownTest.java` (new), `src/test/java/com/quiz/quiz/QuizPlayApiTest.java`
  (one new test), this task's Status/Notes (approved by the owner on 12 Dec 2026)
- **Done when:**
  - `GET /api/health` is public and returns 200 `{"status":"up","database":"up"}`, or 503 with both `down` when the
    database fails (2 s query timeout), never a stack trace.
  - Graceful shutdown (`server.shutdown=graceful`, 20 s per phase) completes every lecture and play stream.
  - A resent answer is acknowledged with the stored mark and stored once (test only; the code already does this).
  - Sentry (`sentry-spring-boot-4-starter`) is off when `SENTRY_DSN` is empty; `SentryScrubber` removes request
    query, cookies, headers and body, the user, extras and breadcrumb data, and turns digit-only path segments
    into `{id}`. `send-default-pii=false`, no tracing.
  - Prometheus metrics on the private port 8081 only; JSON (ECS) console logs in `prod`.
  - Railway guide: health check path `/api/health`, the Sentry variables, and the deploy guard (deploy only when
    Admin → Lectures shows no open session).
  - `./mvnw verify` passes.
- **Status:** done
- **Notes:**
  - `./mvnw -q verify`: 350 tests, 0 failures, 0 errors, 0 skipped; focused scrubber and shutdown tests rerun after final edits (2 tests, all passed).
  - No B29 findings were left unchanged. Added `resentAnswerIsAcknowledgedNotRefused` to `QuizPlayApiTest` to verify the stored result is returned and persisted once.
  - Redocly lint run by the owner on 12 Dec 2026: valid. Its one warning (no 4xx on `GET /health`, which only
    answers 200 or 503) is accepted in `.redocly.lint-ignore.yaml` (commit `9fb3e29`).
  - Follow-up (12 Dec 2026, fix for the failed Railway build the owner reported): after B29's new dependencies, the
    Dockerfile's offline `package` step failed ("commons-io 2.20.0 has not been downloaded"), because
    `dependency:go-offline` misses artifacts that dependency mediation picks later. `Dockerfile` now packages
    without `-o`; a clean local `docker build --no-cache` passes. The live site kept the previous backend.

## B30 – Nightly encrypted off-site backups and a restore guide
- **Agent:** Codex #2 · **Wave:** P1 wave 1 · **Plan:** as B29, Task B30
- **Depends on:** none
- **May change:** `deploy/railway/backup/Dockerfile`, `deploy/railway/backup/backup.sh`,
  `deploy/railway/backup/test_backup.sh`, `deploy/railway/backup/RESTORE.md`, `deploy/railway/backup/README.md`
  (all new: how to add the cron service and its variables), this task's Status/Notes (approved by the owner on
  12 Dec 2026). Not `deploy/railway/README.md`: B29 edits it in the same wave; the lead adds a link later.
- **Done when:**
  - A Railway cron service (schedule `30 1 * * *` UTC) dumps the database with `--single-transaction`, gzips it,
    encrypts it with `age` to `BACKUP_AGE_RECIPIENT`, uploads it with `rclone` as
    `classquiz-YYYYMMDD-HHMMSS.sql.gz.age`, and keeps the newest 14.
  - A failed dump or upload exits non-zero and deletes nothing; an empty recipient fails before dumping. No
    variable value is ever printed.
  - `bash deploy/railway/backup/test_backup.sh` covers those 4 cases with stubbed tools and passes.
  - `RESTORE.md` restores into the **staging** database and compares row counts.
- **Status:** done
- **Notes:** Backup script and stubbed test pass. The live restore drill remains for B32; the owner must configure
  the Railway cron service at `30 1 * * *` UTC and supply the database credentials, age recipient, and S3-compatible
  rclone endpoint, access key, secret key, provider, and bucket. No real bucket or key was created.

## B31 – Load scenarios for a full hall and the staging guide
- **Agent:** Claude #2 · **Wave:** P1 wave 1 · **Plan:** as B29, Task B31
- **Depends on:** B25 (seed), and B29's `GET /health` for the run itself (B32), not for writing the scripts
- **May change:** `load/hall.js` (new), `load/seed.sql`, `load/cleanup.sql`, `load/README.md` (new),
  `deploy/railway/STAGING.md` (new), this task's Status/Notes (approved by the owner on 12 Dec 2026)
- **Done when:**
  - `load/hall.js` has scenarios `streams` (500 student play streams + 1 lecturer live stream held open),
    `checkin` (500 in 120 s) and `answers` (2 laps × 10 questions, every student answering within a 10 s window
    per question), with thresholds p95 < 500 ms on `checkin`, `answer` and `lap`, `http_req_failed` rate 0 and
    `streams_dropped` count 0.
  - The seed adds the 2-lap quiz; cleanup leaves no `load-%` rows.
  - A local dry run at 50 students evaluates every threshold.
  - `STAGING.md` explains the separate Railway `staging` environment (`prod,dev` profiles, own database and domain,
    never real data). Load tests never run on production.
- **Status:** done
- **Notes:**
  - Dry run on 12 Dec 2026 against the local dev backend (`dev` profile, `classquiz-db`), 50 students: every
    threshold passed. p95 check-in 45.7 ms, lap 29.6 ms, answer 27.2 ms; 0 of 1,314 requests failed; 0 streams
    dropped; 50 check-ins, 100 laps and 1,000 answers recorded. Cleanup before and after left 0 load rows.
  - The lead ran the dry run: the agents may not read `.env`, so the owner approved a dev backend started from it
    in a terminal, and the seed was loaded with `docker exec` inside `classquiz-db` (no password printed).
    `STAFF_EMAIL` was set to the local admin account.
  - `hall.js` accepts only localhost, `127.0.0.1` or `[::1]`, or a host with a `staging` label plus
    `ALLOW_STAGING=1`; it always refuses `classquiz.up.railway.app`.
  - `./mvnw verify` passed (348 tests). The full 500-student run on Railway staging is B32.

## B40 – Web push: subscriptions, VAPID sender and the four events
- **Agent:** Claude #2 · **Design:** `docs/superpowers/specs/2026-12-12-install-and-push-design.md` (frontend branch,
  top-level folder), approved by the owner on 12 Dec 2026
- **Depends on:** the contract change (already committed by the lead: `GET /push/public-key`,
  `POST`/`DELETE /push/subscriptions`, schemas `PushPublicKey`, `PushSubscription`, `PushSubscriptionRef`)
- **May change:** `src/main/java/com/quiz/push/**` (new), `src/test/java/com/quiz/push/**` (new),
  `src/main/resources/db/migration/V16__push_subscriptions.sql` (new), `src/main/java/com/quiz/common/SecurityConfig.java`
  (permit `GET /push/public-key`), `src/main/resources/application.properties` (VAPID properties),
  `src/main/java/com/quiz/attendance/LectureSessionService.java`, `src/main/java/com/quiz/quiz/RunControlService.java`,
  `src/main/java/com/quiz/quiz/RunAutopilot.java` (one call each to the notifier, after the action commits),
  `src/main/java/com/quiz/identity/StudentAdminService.java` (delete a student's subscriptions on unlink),
  `src/main/java/com/quiz/reporting/RetentionPurge.java` (purge subscriptions unused 400 days), `pom.xml` (only if a
  library is used; see Notes), `deploy/railway/README.md` (the three VAPID variables), this task's Status/Notes,
  `src/test/java/com/quiz/FlywayMigrationTest.java` and `src/test/java/com/quiz/LegacyDatabaseBaselineTest.java`
  (approved by the lead: V16 in the expected migration list)
- **Done when:**
  - Table `push_subscriptions`: id, owner role (STUDENT/LECTURER/ADMIN) + owner id, endpoint (unique, max 2048),
    p256dh, auth, created_at, last_success_at. Nothing else is stored.
  - `GET /push/public-key` (public) returns `{publicKey}` from `VAPID_PUBLIC_KEY`, or null when the VAPID variables
    are unset; the app starts and every other route works without them. `POST /push/subscriptions` saves or moves
    the endpoint to the caller (idempotent), 409 `too_many_subscriptions` at 5, 409 `push_not_configured` when push
    is off; `DELETE` removes the caller's own (204 even if unknown). Rate-limited per user like other routes.
  - Sending follows RFC 8291 (`aes128gcm`) with VAPID (RFC 8292, ES256 JWT, `sub` from `VAPID_SUBJECT`), TTL 1 hour,
    `Urgency: high` for lap/check-in. Verified against the RFC 8291 Appendix A test vector.
  - Events, each sent after the action commits, in the background (virtual threads, ≤ 500 concurrent), one retry at
    most, never slowing the lecturer's request:
    - lecture opened → students on that course's register: `checkin_opened`, body "Check-in is open in <room>";
    - lap unlocked (lecturer or autopilot) → students checked in to that lecture: `lap_opened`, "Lap <n> is open";
    - answers released, or run ended → students served questions in the run: `results_ready`,
      "Your results are ready";
    - check-in closed (the lecturer closes it or its window ends) → that course's lecturers: `lecture_summary`,
      "<n> checked in, <m> flagged".
    `title` is the course code; `url` is the app path to open; no scores, ranks or names in any payload.
  - A 404 or 410 from a push service deletes that subscription; other failures are logged without the endpoint or
    any personal data. `last_success_at` updates on success.
  - Unlinking a student deletes their subscriptions; the retention purge removes subscriptions unused for 400 days.
  - Tests for every route, rule and event (including: no payload contains a score or name; role checks; the 5 limit;
    moving an endpoint; push off).
  - `./mvnw verify` passes; `npx @redocly/cli lint api/openapi.yaml` is clean.
- **Status:** done
- **Notes:**
  - Library or JDK: prefer the JDK's own crypto (ECDH P-256, HKDF with HmacSHA256, AES-128-GCM, ES256) plus the
    RFC 8291 test vector, over an old library (e.g. `web-push` 5.1.1, last released 2021). If you use a library,
    pin it and check it passes the OWASP dependency check.
  - Lecturers receive only `lecture_summary`; the admin gets alerts later (B42).
  - Added to "Done when" by the lead (security review, SSRF), done: an endpoint must be https on port 443 (explicit
    or default), with no userinfo and no IP-literal host, on `fcm.googleapis.com`, `updates.push.services.mozilla.com`,
    `web.push.apple.com` or a subdomain of `push.apple.com` / `notify.windows.com`, else 400 `invalid_push_endpoint`
    on POST. Before every send the host is resolved and private, loopback, link-local, unique-local, multicast and
    other non-public addresses (IPv4 and IPv6, including IPv4 inside IPv6) are refused; redirects are never followed;
    timeouts 5 s connect / 10 s request. Tests: each allowed host passes; IP literal, userinfo, other port, http,
    unknown host, and hosts resolving to 127.0.0.1 / 10.x / 169.254.x / ::1 are refused (`PushEndpoints`).
  - Done with the JDK only (no library, `pom.xml` unchanged): `WebPushCrypto` reproduces the RFC 8291 Section 5 body
    byte for byte (the RFC's `Content-Length: 145` is an erratum; the body is 144 octets); `Vapid` signs ES256 with
    `SHA256withECDSAinP1363Format`. Keys: `VAPID_PUBLIC_KEY` (65-byte point) and `VAPID_PRIVATE_KEY` (32 bytes),
    base64url; partial or mismatched keys also leave push off, with a warning naming the variables (never values).
  - The lead approved changing the two Flyway tests above: each only gains "16" in its expected version list.
  - Tests: 31 new in `com.quiz.push` (WebPushCryptoTest 6, VapidTest 3, PushEndpointsTest 3, PushApiTest 11,
    PushEventsApiTest 7, PushOffApiTest 1); `./mvnw clean verify` 384 tests, 0 failures; redocly lint clean.
  - The lecture summary comes from `LectureSummaryWatch`, which every 10 s looks for check-ins that ended (lecturer
    close or window end), so it can arrive up to 10 s late. Its mark starts at app start: a check-in that ends while
    the app is down gets no summary.
  - Results: both quiz end and answer release send `results_ready`, with the same `tag` (`results-<runId>`), so the
    second replaces the first on the device. Student notifications open `/`, lecturer ones `/lecturer/sessions`
    (F60 may want other paths).
  - Found, not changed: the consent sentence about notifications is frontend text (the backend only stores the
    consent version the app sends), so it belongs to F60. The DNS check runs before the HTTP client connects, and the
    client resolves again, leaving a small DNS-rebinding window. `RunControlService.end` ignores its guarded update's
    result (existing behaviour), so two simultaneous lecturer "end" clicks could each send `results_ready` (same tag,
    so one notification shows). In `application.properties` the B21 `app.quiz.*` lines sit after the dev-profile
    `#---` separator, so they apply only under `dev` (the code's defaults are the same values).
  - A stale `target/classes` (from the IDE's background compiler) once broke the test context; `./mvnw clean verify`
    fixed it.

## B43 – Remove one device (passkey), by the student or the admin
- **Agent:** Codex #1 · asked for by the owner on 12 Dec 2026 ("can the admin remove or change a user's device")
- **Depends on:** B40 merged (uses its push subscription repository; both touch `StudentAdminService.java`). The
  contract change is already committed by the lead: `DELETE /students/me/passkeys/{passkeyId}`,
  `GET /admin/students/{studentId}/passkeys`, `POST /admin/students/{studentId}/passkeys/{passkeyId}/remove`, and
  the reset description (now also deletes push subscriptions).
- **May change:** `src/main/java/com/quiz/identity/**` (passkey and admin student services, repositories,
  controllers), `src/test/java/com/quiz/identity/**`, this task's Status/Notes
- **Done when:**
  - A student removes one of their own passkeys: 204; another student's or an unknown id → 404 `passkey_not_found`;
    all the student's refresh tokens are revoked; audited (`passkey.remove`, actor the student).
  - The admin lists a student's passkeys (id, label, created, last used) and removes one with a reason: 200 with
    the account status; refresh tokens revoked; audited with the reason; the other passkey stays.
  - **Reset passkeys** (existing) now also deletes all the student's push subscriptions.
  - After removing one passkey a student can register a new device again (the 2-device limit counts what's left).
  - Role checks: only the student for `/students/me/...`, only ADMIN for `/admin/...`. Rate limits as on other routes.
  - Tests for every rule above; `./mvnw verify` passes.
- **Status:** done
- **Notes:**
  - Codex #1 built the routes and tests, then hit its usage limit during the final full test run; the lead reviewed,
    fixed and committed.
  - Lead fixes: a duplicate import; the admin removal is audited with actor type `LECTURER` (as every other admin
    action, e.g. the reset), not `ADMIN`, and its test now checks that.
  - Students may remove at most 10 passkeys an hour (`passkey-removal` limit). Every removal revokes all the
    student's refresh tokens. Reset passkeys also deletes the student's push subscriptions (count in the audit row).
  - `./mvnw clean verify` passes (2 new tests in `PasskeyAndAdminApiTest`: student removal incl. another student's
    passkey → 404; admin list + remove one + reset removes push subscriptions).
  - Follow-up (security review, 12 Dec 2026): a student can remove a passkey only from a passkey-verified session
    (`pkv`); a Google-only session gets 403 `passkey_required`. Otherwise a stolen Google account could clear the
    student's passkeys and register its own phone. A student who lost every passkey asks the admin (Remove one or
    Reset). Contract and test updated; `./mvnw clean verify` passes. F63 must show this message.

## B44 – Admin student directory, detail page and password-confirmed account actions
- **Agent:** Claude session · **Design:** `docs/superpowers/specs/2026-12-12-students-attendance-tas-design.md`
  (frontend branch, top-level folder), approved by the owner on 12 Dec 2026
- **Depends on:** B43. Contract already committed by the lead: `GET /admin/students` (no filter needed; `classId`,
  `courseId`, `sort` name|index|attendance, `order`; `attendancePercent` on each row), `GET /admin/students/{studentId}`
  (`StudentDetail`), and `AdminPasswordConfirm {password}` replacing the reason on unlink, reset and remove-one
  (403 `password_incorrect`, 429).
- **May change:** `src/main/java/com/quiz/identity/**`, `src/test/java/com/quiz/identity/**`, this task's Status/Notes,
  `src/test/java/com/quiz/push/PushApiTest.java` (approved by the lead: the unlink body in one push test)
- **Done when:**
  - The list returns every student with no filter; each filter narrows; sort and order work, ties broken by index;
    cursor paging stays stable under each sort; `attendancePercent` leaves out excused sessions and is null when no
    lecture was held.
  - The detail route returns everything in `StudentDetail` (caps: 20 check-ins, 50 history rows, 100 quiz runs),
    never the ref ID, and 404 `student_not_found` for an unknown id.
  - Unlink, reset and remove-one check the admin's own password (the same BCrypt check as sign-in) before anything
    changes; a wrong one is 403 `password_incorrect` and counts toward the admin's sign-in throttle (the same
    per-email limits), so guessing here is as slow as at `/login`. The password is never logged, audited or kept.
    Audit rows say reason "confirmed with admin password".
  - Only ADMIN reaches these routes. Tests for every rule above; `./mvnw clean verify` passes; redocly lint clean.
- **Status:** done
- **Notes:**
  - `./mvnw clean verify`: 398 tests, 0 failures (12 new in `AdminStudentDirectoryApiTest`; `PasskeyAndAdminApiTest`
    and `StudentLinkApiTest` moved to `{password}`). Redocly lint clean.
  - New `StudentDirectoryRepository` (identity) holds the list and detail SQL; it reads attendance, quiz, class, push
    and audit tables and writes nothing. `AuthService.confirmPassword` uses the same BCrypt check and `LoginThrottle`
    as `/login` (wrong password = a failed sign-in for that email and address; 429 `login_rate_limited` when blocked);
    it runs in the controller before the action's transaction, since the throttle may wait.
  - Approved outside the list: one line in `push/PushApiTest.java` (the unlink body now sends the test admin password).
  - Choices made: "held" = lecture sessions on the student's register courses that have opened (`opens_at <= now`);
    attended = `present` (flagged check-ins included), as in the attendance export. With `sort=attendance` students
    with no % come last in both orders. Name sort uses the register name (alphabetically first), else the Google
    name. History = audit rows targeting `student:<id>`, plus `passkey.remove` / `attendance.manual` /
    `attendance.override` whose details name the student; by staff or SYSTEM only (the student's own actions are
    left out). Cursors now encode sort + order + key + index; old cursors give `invalid_cursor`.
  - Found, not changed: the list covers every row of `students`, which also keeps students removed from every
    register (the contract says "one row per index on any register"). Per-row attendance subqueries are fine at
    today's size but may need a summary table for many thousands of students. A class member with no student row
    (class not assigned to any course) doesn't show under `classId`.

## B45 – Quick manual attendance: look up a register student by index
- **Agent:** Claude session · **Design:** as B44
- **Depends on:** none (contract already committed: `GET /lecture-sessions/{lectureSessionId}/register-lookup?indexNumber=`
  → `RegisterLookup`)
- **May change:** `src/main/java/com/quiz/attendance/**`, `src/test/java/com/quiz/attendance/**`, this task's
  Status/Notes
- **Done when:**
  - Exact match on the session's course register after the same index normalisation linking uses (so every spelling
    of one index finds it); never by ref number; 404 `not_enrolled` otherwise; `status` and `checkedInAt` from this
    session's record, or null.
  - Only that course's lecturers or an admin (403 otherwise); 404 `lecture_session_not_found`; rate-limited per
    caller (e.g. 120 per 10 minutes), 429 after.
  - Marking still goes through the existing manual-mark route (unchanged; the client pre-fills the reason).
  - Tests for every rule above; `./mvnw clean verify` passes.
- **Status:** done
- **Notes:** `RegisterLookupTest` (12 tests, MariaDB); `./mvnw clean verify`: 398 tests, 0 failures.
  - `LinkService.canonicalIndex` is package-private in `identity` (locked), so it can't be called from `attendance`.
    `attendance/IndexNumbers` repeats the same rule (NFKC, strip, `[A-Za-z0-9/-]{1,30}`, else 400
    `validation_failed`), and a test compares it with `canonicalIndex` by reflection so they can't drift. Lead: make
    `canonicalIndex` public later and delete `IndexNumbers` if you prefer one copy.
  - A lecturer who doesn't teach the course gets 404 `lecture_session_not_found` (same as the manual-mark route via
    `sessions.managed`); students get 403, no token 401.
  - The limit (120 per 10 minutes) is per caller and is checked after the access check, so a lecturer can't burn
    another's budget; 429 `rate_limited` after.
  - Not changed: `markManually` still trims but doesn't normalise the index (full-width digits fail there).

## B47 – Admin one-time link code (manual Google link)
- **Agent:** Claude session · **Decided by the owner (12 Dec 2026):** the admin can link a student manually with a
  one-time code instead of the ref number; no student email is collected (Google sign-in stays `openid` only).
- **Depends on:** B44. **Contract first**, in its own commit on `backend`:
  - `POST /admin/students/{studentId}/link-code` with `AdminPasswordConfirm` → `201 LinkCode { code, expiresAt }`;
    403 `password_incorrect` (counts toward the admin's sign-in throttle), 404 `student_not_found`, 429.
  - `LinkRequest` takes **either** `refNumber` **or** `linkCode` (exactly one; both or neither → 400
    `validation_failed`). New error `link_code_invalid` (wrong, used or expired code; counted as a failed attempt).
  - `StudentDetail.account` gains `linkCodeExpiresAt` (null when no code is pending). The code itself is never
    returned again.
- **May change:** `api/openapi.yaml` (the contract commit), `src/main/resources/db/migration/V17__link_codes.sql`
  (new), `src/main/java/com/quiz/identity/**`, `src/test/java/com/quiz/identity/**`, this task's Status/Notes
- **Done when:**
  - Codes: 8 characters from an unambiguous alphabet (no 0/O, 1/l/I), shown once, stored only as a SHA-256 hash,
    single use, valid 24 h; issuing a new code replaces the student's pending one. One table
    (`student_link_codes`: student id, code hash, created by, expires, used at); purged with the retention job
    after use or expiry.
  - Linking with index + code: the same flow as index + ref (consent required, Google account not already linked,
    passkey step after), and it also works for an index with a ref conflict. Wrong, used or expired codes count
    toward the existing per-account and per-index link limits (B26), so codes can't be guessed.
  - Audited: `student.link_code_issued` (admin, "confirmed with admin password") and `student.link` noting it used a
    code. Never logged: the code or the password.
  - Tests for every rule above (issue, replace, expiry, single use, wrong code throttled, conflict index, consent,
    admin-only, password); `./mvnw clean verify` passes.
- **Status:** done
- **Notes:**
  - With the owner's approval (12 Dec 2026): the migration is **V18** (`V18__link_codes.sql`; B48 took V17), and
    `"18"` was added to the migration list in `FlywayMigrationTest` and `LegacyDatabaseBaselineTest`.
  - Purge: instead of changing the locked `reporting/RetentionPurge.java`, `identity/LinkCodePurge` deletes used and
    expired codes daily at 02:40 UTC (owner's choice). Not audited (nothing about a student is in a code row).
  - `linkCodeExpiresAt` is on `StudentAccountStatus`, so it shows in the directory and the action responses as well
    as the detail page's `account`.
  - Code input ignores case, spaces and `-`; the hash is of the normalised code. A code-linked student has no
    `ref_hash`, so the register's ref check (`refMatches`) doesn't apply to them, as for a student not linked yet.
  - A code can be issued for a student who is already linked; linking with it then gets `already_linked` and leaves
    the code unused. Not refused at issue time, since the contract has no error for it.
  - An unknown index with a code is `link_code_invalid` and counted, like a wrong code.
  - Security review fixes: a code link stores the register's ref hash when the rows agree, so the "linked
    student's ref must match" register check still applies; when they disagree (the code's main use) no hash is
    kept and that check is skipped for them until an admin unlinks. Unlink and a ref link cancel any pending code.
  - `./mvnw clean verify`: 427 tests, 0 failures.

## B48 – Device limits: 1 passkey per student, 2 signed-in devices per lecturer or admin
- **Agent:** Claude session · **Decided by the owner (12 Dec 2026):** students go from 2 devices to 1 and keep only
  their oldest; lecturers and admins stay on email + password but are signed in on at most 2 devices at once.
- **Depends on:** none. **Contract first**, in its own commit on `backend`: the student passkey lists go to
  `maxItems: 1`; `passkey_limit_reached` reads "the student already has a passkey; remove it first or ask an admin";
  `POST /auth/login` says that a third sign-in signs out the least recently used device.
- **May change:** `api/openapi.yaml` (the contract commit), the next free migration
  (`src/main/resources/db/migration/V{next}__one_student_device.sql`; B47 takes V17 if it ships first),
  `src/main/java/com/quiz/identity/**`, `src/test/java/com/quiz/identity/**`, this task's Status/Notes
- **Done when:**
  - **Students:** registering a passkey when one exists → 409 `passkey_limit_reached` (the passkey step after
    linking or Google sign-in included). The migration deletes every student passkey but the oldest (by
    `created_at`, then id) and revokes those students' refresh tokens, so the removed phone can't keep a
    passkey-verified session; one `student.passkeys_trimmed` audit row per student, actor SYSTEM.
  - **Lecturers and admins:** at most 2 live sessions (refresh-token families). A successful sign-in that would make
    a third revokes the family used least recently (by its newest token's time) in the same transaction;
    audited `auth.session_signed_out` (actor SYSTEM, the account as target). Password change still signs out every
    other device. Refresh rotation never counts as a new session.
  - Students' Google/passkey sessions are not limited by the staff rule.
  - Tests: second passkey refused; migration keeps the oldest and revokes sessions (run against a seeded DB);
    third staff sign-in signs out the least recently used one and leaves 2; refresh doesn't count; old device's
    refresh → 401. `./mvnw clean verify` passes.
- **Status:** done
- **Notes:**
  - The migration is **V17** (`V17__one_student_device.sql`). B47's entry still says it takes V17; it must now take
    V18 (B47's entry is locked to this task, so not changed).
  - With the owner's approval (12 Dec 2026), `"17"` was added to the expected migration list in
    `FlywayMigrationTest` and `LegacyDatabaseBaselineTest` (both outside `identity`); nothing else in them changed.
  - Staff: every new staff sign-in goes through one place (`AuthService.startSession`): login, signup, password
    change (which first signs out every device, as before) and the dev-only test login. It locks the account row,
    so two sign-ins at the same moment still end with 2. A "device" is a refresh family whose newest token is still
    usable; least recently used = oldest newest token (then id). Audit details: `{reason: device_limit, limit: 2}`.
  - The signed-out device's access token (15 minutes) keeps working until it expires, as with logout today; its
    next refresh gets 401 `refresh_invalid`.
  - Students: the limit is checked both when asking for options and when saving, so options fetched earlier can't
    add a second passkey. After deploy, students who had 2 passkeys are signed out once and sign in again on the
    device they kept.
  - Frontend follow-up: F69's `passkey_limit_reached` wording can now be done (the message reads "Remove it first,
    or ask an admin to reset it").
  - `./mvnw clean verify`: 416 tests, 0 failures.

## B46 – Teaching assistants: TA accounts, lecturer invites, per-course access
- **Agent:** Claude session · **Design:** `docs/superpowers/specs/2026-12-12-students-attendance-tas-design.md`
  (decision 5, owner 12 Dec 2026). Written 12 Dec 2026, **for the owner's review before it is built.**
- **Depends on:** B44, B45, B48 (merged). **Contract first**, in its own commit on `backend`:
  - `Role` gains `TA`. `User.role` can be `TA`; a TA's `User` also has `lecturerName` (who they work under).
  - `POST /assistants/invites` `{ email, courseIds[] }` → `201 { id, email, token, expiresAt }` (LECTURER only;
    every course must be one the caller teaches, else 404 `course_not_found`; an email that already has an account
    → 409 `email_taken`). Single use, 7 days, like the admin's lecturer invites. `DELETE /assistants/invites/{id}`.
  - `GET /assistants` → the caller's TAs and pending invites, each with its courses. `PUT /assistants/{taId}/courses`
    `{ courseIds[] }` changes the ticks. `DELETE /assistants/{taId}` removes the TA.
  - `POST /auth/signup` accepts a TA invite token: the account is created with role `TA` under the inviting
    lecturer, with the invite's courses.
  - `GET /admin/assistants` (every TA: name, email, lecturer, courses, created) and `DELETE /admin/assistants/{taId}`
    (ADMIN). Errors: 404 `assistant_not_found`.
- **May change:** `api/openapi.yaml` (the contract commit), the next free migration
  (`src/main/resources/db/migration/V19__teaching_assistants.sql`), `src/main/java/com/quiz/identity/**`,
  `src/main/java/com/quiz/course/CourseAccess.java`, the `@PreAuthorize` lines (and only those) in the controllers of
  `course`, `attendance`, `quiz`, `ai`, `reporting`, `src/main/java/com/quiz/ai/AiService.java` (whose cap a TA
  uses), the matching test folders under `src/test/java/com/quiz/**`, `FlywayMigrationTest` and
  `LegacyDatabaseBaselineTest` (add `"19"` only), this task's Status/Notes
- **Done when:**
  - **Data:** `lecturers.role` gains `TA`; `lecturers.lecturer_id` (the inviting lecturer, TAs only) and
    `disabled_at`; `invites` gains `kind` (`LECTURER`/`TA`) and `invited_by`; new `invite_courses` and
    `course_assistants (course_id, ta_id)`. No new data about students.
  - **Access:** `CourseAccess.teaches` (and `teachesClause`) also counts a TA's ticked courses, **only while their
    lecturer still teaches that course**, so every course area (lectures and live view, manual marks and look-up,
    register and CSV import, quizzes, AI, reports and exports) works for the TA on those courses and nowhere else.
    The listed `@PreAuthorize` lines add `TA` where lecturers are allowed.
  - **Not for TAs** (403 `forbidden`): creating, editing or deleting courses, changing a course's lecturers,
    inviting or managing TAs, classes (create/rename/delete/members), venues, admin routes. `GET /courses` lists
    only their ticked courses.
  - **AI:** a TA's generations count against their lecturer's monthly cap (the same counter).
  - **Sign-in and sessions:** TAs use `/auth/login` with email + password; B48's 2-device limit applies. Removing a
    TA (by the lecturer or an admin) sets `disabled_at`, deletes their course links and revokes every refresh token;
    a disabled account can't sign in (`invalid_credentials`, so it doesn't reveal the account) or refresh. A TA with
    every course unticked stays signed in but sees no courses.
  - **Audit:** every write a TA makes is audited with actor `TA` and `details.lecturerId`; invites, tick changes and
    removals are audited as the lecturer or admin who made them.
  - **Push:** TAs get no notifications in this task (`push_subscriptions.owner_role` has no `TA`); the
    subscription route returns 403 for them.
  - Tests for every rule above, including: a TA reaches a ticked course and gets 404 on an unticked one; loses it
    when unticked, when the lecturer stops teaching the course, and when removed; can't do any "Not for TAs"
    action; AI counts against the lecturer; invite only for the caller's own courses; signup creates a TA;
    `./mvnw clean verify` passes.
- **Open for the owner:** one TA works under one lecturer (a second lecturer gets `email_taken`). Say if a TA should
  be able to help several lecturers.
- **Status:** done
- **Notes:**
  - Contract `f20de4f` (on `backend`). Migration `V19__teaching_assistants.sql`: `lecturers.role` gains `TA`, plus
    `lecturer_id` and `disabled_at`; `invites.kind`; new `invite_courses` and `course_assistants`. The inviting
    lecturer is the existing `invites.created_by`, so no separate `invited_by` column was needed.
  - Access is one view, `course_staff`: a course's lecturers, plus each active TA ticked on it whose lecturer still
    teaches it. `CourseAccess.teaches` and `teachesClause` read it, so every course area follows without other
    changes. Unticking, the lecturer leaving the course and removal all take effect on the next request, including
    for an access token issued earlier.
  - Role lines: `TA` is added on lectures, check-ins, look-up, stream tickets, quizzes and runs, AI, reports, the
    register, `GET /courses` and `GET /courses/{id}`, and reading rooms. Creating, editing and deleting courses,
    classes, room writes, push, `/assistants` and every admin route stay closed to TAs.
  - Approved locked files: `venue/VenueController.java` (the 2 read lines), `common/AuditService.java` (an actor
    whose account is a TA is stored as `TA` with `details.lecturerId`, so the existing audit calls in 5 areas
    needed no change), `common/SecurityConfig.java` (`/auth/invite-preview` is public), and `"19"` in the two
    migration-list tests.
  - New public `POST /auth/invite-preview` (in the contract) tells the sign-up screen whether a token is a lecturer or TA
    invite, and whose. It is limited to 30 an hour per address and refuses used, revoked or expired tokens.
  - AI: a TA spends their lecturer's **daily attempts and monthly cap** (both counters, so a TA doesn't multiply
    the daily limit). The per-minute limit stays per person, and the generation log records the TA. The cap
    message still says "You have used this month's…" (wording left as is).
  - One lecturer per TA (owner, 12 Dec 2026): any existing account's email gets `email_taken`. A removed TA's
    account is disabled, not deleted (their lectures and quizzes keep their author), so **that email can't be
    invited again**. A later task could reactivate a removed TA on a new invite.
  - The admin's `/admin/invites` list and revoke ignore TA invites (they belong to their lecturer).
  - `AssistantApiTest` (11 tests, MariaDB). `./mvnw clean verify`: 438 tests, 0 failures.

## B41 – Usage analytics collection (events, opt-out, server API timing)
- **Agent:** Claude session · **Design:** `docs/superpowers/specs/2026-12-12-usage-analytics-design.md` (owner,
  12 Dec 2026). Written 13 Dec 2026, **for the owner's review before it is built.**
- **Depends on:** B46 (merged). **Contract first**, in its own commit on `backend`:
  - `POST /analytics/events` (any signed-in user; 204): `{ sessionId, events: [{ name, at, screen?, code?, durationMs?,
    courseId?, lectureSessionId?, device: { class, os, osMajor, browser, browserMajor, installed }, appVersion }] }`,
    at most 50 events per batch. `name` must be on the fixed list (the design's funnel, error, Web Vitals,
    reconnect and push events), else that event is dropped; an unknown field is a 400.
  - `PUT /analytics/settings` `{ shareUsage: boolean }` and `shareUsage` on `User` (students, lecturers, TAs,
    admins); default `true`.
- **May change:** `api/openapi.yaml` (the contract commit), `V20__usage_analytics.sql`, `src/main/java/com/quiz/analytics/**`
  (new), `src/test/java/com/quiz/analytics/**` (new), `identity/AuthDtos.java` and `identity/AuthService.java`
  (`shareUsage` on `User`), `identity/LinkService.java` and `identity/StudentAdminService.java` (delete the
  student's events and analytics ID on unlink), `reporting/RetentionPurge.java` (90-day raw purge),
  `common/SecurityConfig.java` only if the route needs it, `FlywayMigrationTest` and `LegacyDatabaseBaselineTest`
  (add `"20"` only), this task's Status/Notes
- **Done when:**
  - **Tables:** `analytics_ids` (owner type + owner id → random 128-bit id; the only link back, used only to
    delete), `analytics_events` (raw, the design's "holds" fields only), `api_timings` (per route template, minute
    bucket, count, p50/p95 inputs; no user id). No name, index or ref number, email, token, GPS reading, IP address,
    full user-agent, free text, answer or score is stored anywhere; a test sends each kind and proves it is
    refused or dropped.
  - **Opt-out:** with `shareUsage` false the route stores nothing (204, so the client needn't know). Server API
    timing still counts, without any ID.
  - **Limits:** 30 batches a minute per account; 413/400 on oversize; strings capped; `screen` and `code` must
    match `^[a-z0-9_./-]{1,60}$`.
  - **Deletion:** unlinking a student, removing a TA, or the admin's reset deletes that account's events and
    analytics ID. Raw events older than 90 days are purged nightly by `RetentionPurge`.
  - **Consent:** the contract's consent wording gets the one design paragraph; `CONSENT_VERSION` moves on (F61
    shows it).
  - Tests for every rule above; `./mvnw clean verify` passes.
- **Status:** done
- **Notes:**
  - Contract `815dc28`. Migration `V20__usage_analytics.sql`: `analytics_ids` (account → random 128-bit hex ID, and
    the share switch, default on), `analytics_events`, `api_timings` (route template, minute, latency buckets).
  - Owner's choices (13 Dec 2026): sharing **on by default**, and **a one-time notice for students who already
    linked**. `User.consentVersion` (students) tells the app which notice they last accepted. Sending
    `consentVersion` with `PUT /analytics/settings` saves it (`student.consent_accepted`, audited). The notice
    itself is F61's.
  - Approved locked files: `identity/StudentRepository.java` (consent version on `Student`, `acceptConsent`) and
    `identity/AssistantService.java` (a removed TA's events and ID are deleted). `identity/LinkService.java`, which
    was listed, wasn't needed.
  - Extra fields: Jackson ignores `@JsonIgnoreProperties(ignoreUnknown = false)` and `@JsonAnySetter` on record
    constructors, so `StrictFields` checks the JSON tree against the contract's field lists before the body is read.
    Any other field is a 400 `validation_failed`, and tests send index numbers, names, emails, locations,
    user-agents, IPs, answers and scores. Unknown event names, and times over 2 days old or 10 minutes ahead, are
    dropped (204).
  - Security review fixes: (1) an access token still valid after an unlink or TA removal can't recreate events or
    the ID (`requireActive`, 401); (2) the HTTP method is limited to a fixed set ("OTHER" otherwise), and a failed
    timing write is logged instead of stopping later minutes.
  - API timing is kept in memory and written once a minute. Event streams are skipped. Requests that match no
    route count as "unmatched". Raw events and timings older than 90 days are deleted by `RetentionPurge`
    (`retention.purge_analytics`).
  - `AnalyticsApiTest` (12 tests). `./mvnw clean verify`: 450 tests, 0 failures.

## B42 – System health API and alerts
- **Agent:** Claude session · **Design:** as B41. Written 13 Dec 2026, **for the owner's review before it is built.**
- **Depends on:** B41 (merged). Contract first: `GET /admin/health/overview|funnels|difficulties|speed|devices`
  (ADMIN only; filters `from`, `to`, `courseId`, `lectureSessionId`, `device`, `installed`) and
  `GET /admin/health/alerts`.
- **May change:** `api/openapi.yaml`, `V21__usage_totals.sql` (daily totals, 400 days; alert state),
  `src/main/java/com/quiz/analytics/**`, `src/test/java/com/quiz/analytics/**`, `push/PushNotifier.java` (one
  "system alert" notification to admins), `reporting/RetentionPurge.java` (400-day totals purge), the two
  migration-list tests (`"21"` only), this task's Status/Notes
- **Done when:**
  - Every response is counts and timings only. A group under 5 accounts is shown as "fewer than 5", so no one can
    be picked out; analytics IDs are never returned.
  - A nightly job writes daily totals; the overview compares today with the same weekday's usual (median of the
    last 4).
  - Alert rules every 5 minutes, as in the design (3× the usual with a minimum count, p95 > 500 ms for 5 minutes,
    health check failures, push failures > 20 %); each is pushed to admins at most once an hour per rule.
  - Tests for every rule; `./mvnw clean verify` passes.
- **Status:** done
- **Notes:**
  - Contract `d2eb1c2` (tag Health). Migration `V21__usage_totals.sql`: `analytics_daily` (per day, name, code,
    device class and `all`; `_active` rows), `health_checks`, `health_alerts`, `health_alert_pushes`.
  - Owner's choices (13 Dec 2026): admin alerts are pushed (approved locked file `push/PushRepository.java`, one
    `admins()` query: active admin accounts' devices only); the health check is a database ping (≤ 1 s) every
    5 minutes, alerting on 2 failures in a row or a gap of over 10 minutes. Uptime = passed checks / checks due.
  - Privacy: every group carries its distinct accounts; 1–4 accounts → `{value: null, fewerThan5: true}` (0 is
    shown). Vitals timings and slowest screens are hidden or left out under 5 accounts. Analytics IDs never leave
    `HealthQueries` (a test checks the body). Days and hours come from epoch seconds, so they are UTC whatever the
    session time zone.
  - Overview: today so far against the median of the full day on the same weekday in the last 4 weeks (daily
    totals); `outOfLine` at 3× the usual (and ≥ 10), p95 over 500 ms, or uptime under 99 %. Totals are written
    nightly at 02:10 UTC for yesterday, plus any of the last 7 days still missing.
  - Rules (`HealthMonitor`, every 5 minutes): spike per code (last hour vs the median of the same hour in the 4
    weeks before, ≥ 10 and ≥ 3×), spike per lecture (refusals vs the median per lecture over 28 days), slow API
    (each of the last 5 minutes p95 > 500 ms with ≥ 10 requests), health check, push failures (> 20 % of ≥ 20
    sends in the last hour; `PushNotifier` counts sent/failed in memory, a gone subscription isn't a failure).
    Alerts open, stay and close with their rule; a newly opened one is pushed (`system_alert`, `/admin/health`)
    at most once an hour per rule.
  - Funnels: student = linked → passkey → check-in → lap 1 → results (`student.google_start` isn't recorded, see
    F61); lecturer = opened → lap unlocked → run ended → answers released. API p50/p95 are latency-bucket upper
    bounds.
  - Retention: totals 400 days; health checks and closed alerts 90 days (`retention.purge_health`).
  - Renamed to `SystemHealthController` / `SystemHealthApiTest`: `common/HealthController` and its test already
    exist.
  - Found, not changed: `PushNotifier`'s send counting has no test of its own (the push tests are outside this
    task's list); the rule itself is tested through `PushOutcomes`.
  - `SystemHealthApiTest` (14 tests). `./mvnw clean verify`: 464 tests, 0 failures.

## B49 – The ranking cache must not freeze the API when a class answers at once
- **Agent:** Claude session · **From:** the audit of 19 Dec 2026. **For the owner's review before it is built.**
- **Depends on:** B8. **Contract:** no change.
- **Problem (reproduced):** `RankingService.board` runs its SQL inside the cache's lock. `PlayService.answer` waits
  for that lock while its transaction holds a database connection, and the request filling the cache waits for a
  connection, so everything stops until Hikari's 30 s timeout. 200 students sending an answer and a ranking request
  at once, three times, pool of 20: 922 of 1,200 requests got a 500 (Java 25) and 23 (Java 21, 4 carrier threads).
  With the cache bypassed: 0 failures, slowest 5 s.
- **May change:** `src/main/java/com/quiz/quiz/RankingService.java`, `src/main/java/com/quiz/quiz/PlayService.java`,
  `src/test/java/com/quiz/quiz/**`, this task's Status/Notes
- **Done when:**
  - No request waits for another request's ranking while it holds a database connection: the answers are committed
    and the connection released before the ranking is read.
  - A new answer no longer throws the ranking away each time: under load it is rebuilt at most about once a second
    per run. The answering student's own score in the ack still includes the answers just sent.
  - No ranking built from uncommitted answers is ever cached.
  - Final rankings, ties, retries and instant feedback behave as before.
  - Tests: the burst above (200 students, pool of 20) has no 5xx and stores all 600 answers; the ack includes the
    new answer; a rolled-back answer never shows in a ranking. `./mvnw clean verify` passes.
- **Status:** done
- **Notes:**
  - Fix `d451746`. `PlayService.answer` stores the answers in its own transaction, then reads the ranking.
    `RankingService` shares one ranking per run for 1 s (`REFRESH`) and reads the asking student's own row fresh, so
    classmates' scores can be up to about 1 s old during play. An unlock or the end of the grace period starts a new
    one. A caller inside a transaction builds its own ranking, which is never shared.
  - The old code also cached rankings built from answers that were later rolled back (a test shows it).
  - `RankingLoadTest` (5 tests; 4 failed on the old code) also passes on Java 21. `./mvnw clean verify`: 472 tests,
    0 failures.
  - Not run: the k6 hall scenario (`load/hall.js`) on staging.

## B50 – Importing a list with many linked students must work
- **Agent:** Claude session · **From:** the audit of 19 Dec 2026. **For the owner's review before it is built.**
- **Depends on:** B4, B18. **Contract first**, in its own commit on `backend`: the `rate_limited` text of the
  register and class imports.
- **Problem (reproduced):** every linked index in a CSV uses one of the caller's 10 attempts an hour
  (`REF_MISMATCH`), even when its ref is right. A list with 11 linked students and correct refs gets 429 and saves
  nothing. The contract describes this limit, so it is a change of rule, not only of code.
- **Proposed rule:** an import uses 1 attempt, plus 1 for each **wrong** ref of a linked student. Right refs cost
  nothing more. Adding or editing one student stays as it is (1 attempt, right or wrong).
- **May change:** `api/openapi.yaml` (the contract commit), `src/main/java/com/quiz/course/RegisterService.java`,
  `src/main/java/com/quiz/course/ClassService.java`, `src/test/java/com/quiz/course/**`, this task's Status/Notes
- **Done when:**
  - A list with 500 linked students and correct refs imports in one go, on a course register and on a class.
  - Refs still can't be guessed: a spent limit answers 429 before any ref is checked, right or wrong; an import that
    runs past the limit saves nothing; wrong refs are still skipped as `ref_mismatch_linked` and audited, also
    when the import is refused.
  - Tests for each rule, for both imports; the existing `LinkedStudentRulesTest` limits for single adds still hold.
    `./mvnw clean verify` passes.
- **Status:** done
- **Notes:**
  - Contract `9a929c4`, fix `00ff488`. The owner approved the rule on 19 Dec 2026.
  - `LinkedImportTest` (4 rules, each on a course and on a class). `./mvnw clean verify`: 480 tests, 0 failures.
  - Found, not changed: a list with 10 or more wrong refs of linked students is always refused, and the 429 doesn't
    say which rows are wrong (the audit log has the index numbers).
  - The frontend types need `pnpm gen:api` afterwards only if the contract's schemas change (text alone doesn't).

## B51 – A late answer gets no credit
- **Agent:** Claude session · **From:** the audit of 19 Dec 2026. **For the owner's review before it is built.**
- **Depends on:** B49 (same files). **Contract first**, in its own commit on `backend`: `POST
  /quiz-runs/{runId}/answers` says when an answer is too late.
- **Problem (reproduced):** the server caps an answer's time at the question's seconds but never refuses credit. A
  correct answer sent 10 minutes after a 30-second question counted as correct, with a time of 30 s. From reading
  the code, reloading the page also gives the student a full timer again.
- **Owner to decide:** (1) how much extra time a slow connection gets; proposed: 10 s per answer. (2) Answers
  written in time but sent late, after a lost connection: the server can't check the phone's clock, so the proposal
  is that they are stored without credit. This changes the app's "Your answers are safe" promise.
- **May change:** `api/openapi.yaml` (the contract commit), `src/main/java/com/quiz/quiz/PlayService.java`,
  `src/main/java/com/quiz/quiz/RunRepository.java`, `src/test/java/com/quiz/quiz/**`, this task's Status/Notes
- **Done when:**
  - An answer that arrives after its question's time plus the allowance is stored and acknowledged (so the app stops
    resending it) but marked not correct.
  - The limit uses the server's clock only. It allows for the questions before it in the lap and for several
    answers sent together, so a student who uses the full time on every question loses nothing.
  - Reloading the page gives no extra time for credit.
  - Tests: in time, inside the allowance, just past it, 10 minutes late, a batch, a retry, and a lap played at full
    time. `./mvnw clean verify` passes.
- **Status:** done
- **Notes:**
  - Frontend follow-up (a separate F task): the timer should continue after a reload, and the offline message must
    match the decision above.
  - Owner's decision (25 Dec 2026): 10 s per answer. The question at position p must arrive within the lap's start
    (first serving) + seconds of questions 1..p + p × 10 s; later answers are stored, acknowledged and never correct.
    A reload doesn't move the start. `PlayService.deadlines`; tests in `QuizPlayApiTest` (in time, inside the
    allowance, just late, 10 minutes late, full time on every question, a late batch, retry and reload) and
    `AnswerTimeTest`. `RankingLoadTest` now serves 35 s back (was 60 s, which B51 makes late).
  - The frontend half (the timer continuing after a reload) is still open.
  - Built on 25–26 Dec 2026 with B51, B52, B55 and B56 together: they share `openapi.yaml`, `RunRepository`,
    `CheckInService`, the quiz tests and the migration list, so they landed in one contract commit and one code
    commit. `./mvnw verify`: 513 tests, then the 4 that needed changes rerun and passing.


## B52 – One signed-in, passkey-verified device per student
- **Agent:** Claude session · **From:** the audit of 19 Dec 2026. **For the owner's review before it is built.**
- **Depends on:** B48. It changes B48's rule "Students' Google/passkey sessions are not limited by the staff rule".
- **Problem (reproduced):** a student has one passkey, but any number of passkey-verified sessions (six at once in
  the test), and each can check in. A student can sign in on a friend's phone, and the friend can then check in for
  them.
- **Owner to decide:** when a student signs in with their passkey on another device,
  (a) the old device is signed out (easier when a phone is lost or replaced), or
  (b) the new sign-in is refused until the old one signs out or an admin resets it (stricter, more admin work).
- **Contract first**, in its own commit on `backend`: the passkey sign-in and registration text, and for (b) a new
  error code.
- **May change:** `api/openapi.yaml` (the contract commit), `src/main/java/com/quiz/identity/**`,
  `src/main/java/com/quiz/attendance/CheckInService.java`, `src/test/java/com/quiz/identity/**`,
  `src/test/java/com/quiz/attendance/**`, this task's Status/Notes
- **Done when:**
  - At most one live passkey-verified session per student, also when two sign-ins happen at the same moment.
    Refreshing never counts as a new sign-in.
  - Check-in is refused at once on a device whose session has ended, not up to 15 minutes later when its access
    token expires.
  - A session ended by this rule is audited (actor SYSTEM, the student as target).
  - Tests for each rule, including two sign-ins at once. `./mvnw clean verify` passes.
- **Status:** done
- **Notes:**
  - This makes sharing harder but doesn't stop it: with (a), a student could still sign in on a friend's phone just
    before check-in. Flagging one phone used by several students would store new data about students, so it needs
    its own decision and isn't part of this task.
  - Owner's decision (25 Dec 2026): option (b), refuse the second phone (`409 another_phone_signed_in`, audited
    `student.second_phone_refused` as SYSTEM in its own transaction). Each browser gets a `cq_device` cookie
    (HttpOnly, Path=/api/passkeys, 400 days); only its SHA-256 is kept on the session (`refresh_tokens.device_hash`,
    V22). The same browser signing in again ends its older session (`student.session_replaced`), so a student who
    lost their cookie on their own phone isn't locked out; a cleared browser counts as a new phone and needs B61.
  - The student row is locked and live sessions are read with a locking read (a plain read missed a sign-in that
    committed while waiting, found by the same-moment test). Access tokens carry `fam`; check-in refuses at once
    (`403 session_ended`) when that sign-in has ended. Tokens without `fam` (minted in tests) skip that check.
  - Built on 25–26 Dec 2026 with B51, B52, B55 and B56 together: they share `openapi.yaml`, `RunRepository`,
    `CheckInService`, the quiz tests and the migration list, so they landed in one contract commit and one code
    commit. `./mvnw verify`: 513 tests, then the 4 that needed changes rerun and passing.


## B53 – Ready to move from Railway to Oracle Cloud in January 2027
- **Agent:** Claude session · asked for by the owner on 19 Dec 2026 ("do the backend so that later by january we can
  move the backend, database and even the frontend from railway to oracle cloud")
- **Depends on:** B12, B30. **Contract:** no change. Nothing on Railway changes.
- **May change:** `deploy/**`, `README.md`, this task's Status/Notes
- **Done when:**
  - `deploy/docker-compose.yml` runs the whole system on one server, with every setting the app has on Railway (web
    push and Sentry were missing), a health check, a memory limit and small logs.
  - Encrypted off-site backups run from the same Compose file.
  - A restore script fills an empty database from an encrypted backup, refuses one that has tables, and prints row
    counts to compare with the old server.
  - A step-by-step guide covers the domain, server, firewall, backups, moving day, checks and the way back.
  - The move is rehearsed with made-up data, and the API starts on ARM (Oracle's free servers).
- **Status:** done (the move itself is the owner's, with `deploy/oracle/README.md`)
- **Notes:**
  - Rehearsed on 19 Dec 2026 on one computer: 500 fake students, encrypted backup to an S3 test bucket, restore into a
    new stack, all 46 tables' counts equal, admin sign-in, audit log still insert-only, ten 401 then 429 with forged
    addresses, dev login 404. The API also started on emulated ARM64. **Not tested:** a real Oracle server, its
    firewall, real certificates, a real Railway backup, and `load/hall.js` on 2 CPUs.
  - **Found and fixed: the B30 backup image never built** (Debian already has a `backup` group), so Railway's nightly
    backup can't have run from this Dockerfile. The owner must redeploy it and check that a file reaches the bucket.
  - The backup image's `age` can't use post-quantum keys (`age1pq...`), which newer `age-keygen` makes by default.
  - **Owner to decide:** the domain. The live address is on `up.railway.app`, which can't move, and passkeys are tied to
    the address. Students who linked there need a passkey reset once; doing many at a time would be a new task.
  - `deploy/Caddyfile` now allows Sentry like the Railway one.

## B54 – Visits, navigation and clicks for System health
- **Agent:** Claude session · asked for by the owner on 19 Dec 2026; design approved the same day
- **Design:** `docs/superpowers/specs/2026-12-19-visits-and-clicks-design.md`
- **Plan:** `docs/superpowers/plans/2026-12-19-visits-and-clicks.md`, Task 1 (both on the `frontend` branch)
- **Depends on:** B41, B42. **Contract first:** events `screen.view` and `ui.click`, `AnalyticsClickName`,
  `GET /admin/health/visits`, metric `visits`.
- **May change:** `api/openapi.yaml`, `src/main/java/com/quiz/analytics/**`, `src/test/java/com/quiz/analytics/**`, this
  task's Status/Notes
- **Done when:**
  - Only listed clicks and screen views with a screen are stored; sharing off stores nothing.
  - Visits (30-minute gap, counted on the day they start), people, top screens with typical time and where visits end,
    next screens and button use; groups under 5 accounts hidden; ADMIN only; no analytics ID returned.
  - Nightly `_visits` totals; the overview compares visits with the usual, ignoring days before they were recorded.
  - No migration. 90 days with 500,000 screen views answers within 500 ms, or stop and report.
  - `./mvnw clean verify` passes.
- **Status:** done (the owner accepted the missed speed target, 28 Dec 2026; see Notes)
- **Notes:**
  - Contract `60a4b31`, then the approved plan's names (`views`, `endedVisits`) and 21 clicks (no `checkin.location`).
  - `VisitQueries` reads the screen views once, in order, and adds them up in memory.
  - `_visits` is also written when it is 0, but not before the first recorded view, nor on a day without any event.
  - **Speed target missed.** 500,000 views + 100,000 other events, 2,000 accounts, on a laptop that was also busy:
    7 days about 2 s, 31 days 3.5 to 5 s, 90 days 10 to 13 s. With an index on (name, at, analytics_id, screen, code,
    device_class, installed): 0.5 to 1 s, 1.5 to 2 s, 5 to 6.5 s. `EXPLAIN`: without it a full scan, with it an index
    read; both need a filesort by account. 200,000 views over 90 days without the index: about 2 s.
  - Review by the other session, fixed in `4996a69`: the points above on `_visits`; rows are streamed; the Overview
    hides the same groups as Visits; clicks keep no screen; only the 30 names of `AnalyticsScreenName` are stored (a new
    screen must be added to the contract and `EventNames`); a visit begun before the range doesn't count in its
    screens per visit or endings.
  - Timed again after that, computer still busy: 500,000 views: 7 days 1 to 2 s, 31 days 3.5 to 5.5 s, 90 days 4 to
    12 s (once 75 s). 200,000 views: 0.4 to 0.8 s, 1 to 2 s, 2 to 3 s.
  - **Waiting for the owner:** keep 90 days with 5-minute reuse and one query at a time; and rounding, because a hidden
    group can be worked out by subtracting filters or dates (B42's views too).
  - `VisitsApiTest` (11 tests). `./mvnw clean verify`: 491 tests, 0 failures.
  - **Owner's decisions, 28 Dec 2026:** keep 90 days with 5-minute reuse and one query at a time (the 500 ms
    target is accepted as missed for a first 90-day load; no index migration), and round every count to the
    nearest 5. Contract `2bc903f`.
  - `VisitQueries` reuses each answer per filter set for 5 minutes (Caffeine, `expireAfterWrite`), and a fair
    `ReentrantLock` lets one screen-view scan run at a time (not `synchronized`, which pins virtual threads);
    a request that waited finds the answer ready and doesn't scan again. A new view can take up to 5 minutes to
    show.
  - Rounding is in `Count.of` (every count of Visits and of B42's views) and in the Overview's `metric()` (today
    and usual; `apiP95Ms` and `uptimePercent` are not counts and stay exact). Out-of-line is judged on the exact
    numbers. Funnel drop-offs come from the rounded counts, as before.
  - From the commit security review, also fixed: `viewsPerVisit` comes from the rounded counts (an exact ratio gave
    the exact numbers back); the Overview's usual leaves out a past day whose largest group behind it had 1–4
    accounts; spike alerts count distinct accounts, give no number with 1–4 behind a spike, and otherwise round
    the count and the usual.
  - Found but not changed: a lecture spike alert still names the lecture's ID with 1–4 accounts behind it (a
    lecture, not a person; admins see attendance anyway). Percentages in Speed and Devices still come from exact
    numbers inside the shown groups.
  - New `HealthRoundingTest` (4), `VisitsApiTest` + 3 (rounded ratio, 5-minute reuse with a fake ticker, one scan
    at a time with waiters reusing it), `SystemHealthApiTest` + 1 (a small day left out of the usual); earlier
    exact counts in these tests now expect the rounded ones.
  - Full run on B54's changes alone: 541 tests, 539 pass; 2 in `AttendanceApiTest` fail only when it runs within
    9 minutes after `PasskeyAndAdminApiTest`, which leaves an open lecture with the code `ZZZZZZ` that the
    "unknown code" checks then find (`not_enrolled`, 403). `AttendanceApiTest` alone: 26 of 26. Found, not changed
    (identity tests are outside B54).

<!-- Proposed 25 Dec 2026 from the system review (frontend + backend). None starts until the owner names it. -->

## B55 – Rotating check-in code, interval set by the lecturer
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done
- **Problem:** one code is valid for the whole check-in window, so it can be forwarded to someone on another floor
  of the same building, where GPS gives the same reading.
- **Contract first:** opening a lecture takes `codeRotateSeconds` (lecturer's choice, bounded by admin settings, e.g.
  15–120; null keeps today's fixed code); the lecturer's live stream carries the current code and when it changes.
- **May change:** `api/openapi.yaml` (contract commit), `src/main/java/com/quiz/attendance/**`, the next free migration,
  `src/test/java/com/quiz/attendance/**`, this task's Status/Notes
- **Done when:** the server derives each code from a per-session secret and the time slot (nothing stored per code);
  check-in accepts the current and the previous code only; a wrong or expired code counts as an attempt as today;
  tests for rotation, the previous-code grace, expiry and the fixed-code fallback. `./mvnw clean verify` passes.
- **Notes:**
  - Owner's decision: 30–300 s, default 60 s, rotating is the default and `fixedCode: true` keeps one code. Codes
    are HMAC-SHA256(per-lecture secret, interval) in the lecture alphabet (`RotatingCodes`, V23); nothing is stored
    per code. Check-in accepts the current and previous code; a code from 2–5 intervals back answers
    `409 code_expired` and costs an attempt (never on the room lookup). A rotating lecture's stored code is never
    accepted. Closed rotating lectures still answer `session_closed` for their last codes.
  - The lecture view and live snapshots carry the current `code` and `codeChangesAt`; the snapshot changes when the
    code does, so the projector updates over the existing stream with no polling.
  - Built on 25–26 Dec 2026 with B51, B52, B55 and B56 together: they share `openapi.yaml`, `RunRepository`,
    `CheckInService`, the quiz tests and the migration list, so they landed in one contract commit and one code
    commit. `./mvnw verify`: 513 tests, then the 4 that needed changes rerun and passing.


## B56 – Start-quiz step and lecturer-controlled laps
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done
- **Problem:** lap 1 opens the moment each student checks in, so early arrivals play while others are still checking in.
- **Contract first:** a run starts `waiting`; `POST /quiz-runs/{id}/start` (lecturer or TA of the course) opens lap 1
  for everyone at once. Quiz setting `lapMode: auto | lecturer` (default `auto`, today's `RunAutopilot` behaviour).
- **May change:** `api/openapi.yaml` (contract commit), `src/main/java/com/quiz/quiz/**`, the next free migration,
  `src/test/java/com/quiz/quiz/**`, this task's Status/Notes
- **Done when:** checked-in students get `waiting` until start; `lecturer` mode never opens a lap on its own (idle end
  still applies); start and every unlock are audited; served time counts from the start, not from check-in; tests.
- **Notes:**
  - A run starts at `unlockedLap: 0`; `POST /quiz-runs/{id}/start` opens lap 1 for everyone (guarded like an
    unlock, `409 already_started`, audited `quiz_run.start`, sends `lap_unlocked` and the lap push). The autopilot
    never starts a quiz, ends one never started once idle, and with `lapMode: lecturer` (V24, a quiz setting,
    default `auto`) opens no laps but still ends after the last lap. Test helpers now start the quiz.
  - Built on 25–26 Dec 2026 with B51, B52, B55 and B56 together: they share `openapi.yaml`, `RunRepository`,
    `CheckInService`, the quiz tests and the migration list, so they landed in one contract commit and one code
    commit. `./mvnw verify`: 513 tests, then the 4 that needed changes rerun and passing.


## B57 – Locked preload: encrypted lap bundles, keys on unlock
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done (the owner re-opened
  encrypted laps on 25 Dec and named this task on 28 Dec 2026)
- **Depends on:** B51, B56.
- **Idea:** after a correct lecturer code, the student downloads one encrypted bundle per lap (their own order, no
  answers); each lap's key goes only to checked-in students, only when that lap opens, over the event stream.
- **May change:** `api/openapi.yaml` (contract commit), `src/main/java/com/quiz/quiz/**`,
  `src/main/java/com/quiz/attendance/CheckInService.java`, `src/test/java/com/quiz/**`, this task's Status/Notes
- **Done when:** keys are per run, per student, per lap and never logged; a student who isn't checked in never gets a
  key; bundles never contain the correct option; answer timing still counts from the lap opening on the server;
  tests for each rule.
- **Notes:**
  - Built to the contract of `8f19c44` (26 Dec): `GET /checkin/bundles?code=` and
    `GET /quiz-runs/{runId}/laps/{lap}/key`. The key comes from its own call, not the event stream as the Idea
    line said: the phone asks for it when the stream says a lap is open.
  - **Keys (owner, 28 Dec):** HKDF-SHA256 of `JWT_SECRET` under the salt `classquiz/lap-bundles/v1`, with info
    `lap|run|student|lap|` + SHA-256 of the lap's exact question JSON (`LapKeys`). Nothing is stored or logged;
    `LapKey.toString()` leaves the key out. Rotating `JWT_SECRET` changes every key (bundles live one lecture).
  - Binding the key to the questions means a bundle that no longer matches what the student is served (a
    question edited or approved after the download) can't be opened, so the phone fetches the lap instead. No
    fingerprint field was needed in the contract.
  - A bundle download claims nothing: no lap is served and no time starts. The key call is the lap fetch
    (`PlayService.serve`, shared with `GET …/laps/{lap}`): same checks, and the first one fixes the questions and
    starts `servedAt`, so timing and the B51 deadlines are unchanged. A lap already served is bundled as served
    (a reload keeps the same key).
  - Bundles go to a student with a passkey, on the course's register, with a correct code: the room lookup's
    checks, moved into one `CheckInService.openForStudent`. Never an attempt; they share the check-in rate
    limit (20 per 10 minutes), so a phone that looks up the room and the bundles for one code uses 2.
  - The bundle holds `ServedQuestion`s only (id, number, topic, text, options, seconds): never the correct option
    or the explanation.
  - `LapBundleApiTest` (8 tests): bundles start no time and can't be read in the clear or with another key; the
    code checks (`unknown_code`, `passkey_required`, `not_enrolled`, `no_quiz`, staff refused, never an attempt);
    a key opens exactly the served lap without answers; only checked in, only open laps; keys per run, student
    and lap; the first key starts the time like the lap; an edited question locks the old bundle; a key never
    in the log. `./mvnw clean verify`: 549 tests, 0 failures.

## B58 – The correct answer in the answer reply (when the quiz allows it)
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done — changes the rule
  "the correct option is never included in any student response"; owner to confirm option (a) of the review
- **May change:** `api/openapi.yaml` (contract commit), `src/main/java/com/quiz/quiz/**`,
  `src/test/java/com/quiz/quiz/**`, this task's Status/Notes
- **Done when:** with `instantFeedback` on, each stored answer's ack carries `correct` and `correctOption`; never before
  the answer is stored; never for questions not yet answered; tests.
- **Notes:**
  - Owner's decision (option a): the server checks; each instant-feedback result carries `correctOption`, and
    timeouts now get a result too. After a security review of the contract: a timeout shows the letter only when
    its server-side time reached the question's seconds less 2.5 s, so an instant batch of timeouts can't collect
    the key (`anInstantBatchOfTimeoutsGetsNoRightLetters`). Left as accepted risk: tapping random letters still
    reveals each right letter after the tap, as with any instant feedback (the editor already warns students may
    share answers).
  - `students.sound` (V25, default on), `User.sound`, and `PUT /students/me/settings` takes `haptics` and/or
    `sound` (each left out stays; neither is `400`).
  - B58, B59 and B60 share `QuizDtos` and `RunRepository`, so their code is one commit (their contracts are their
    own commits).


## B59 – Live option counts per question on the lecturer stream
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done
- **May change:** `api/openapi.yaml` (contract commit), `src/main/java/com/quiz/quiz/**`,
  `src/main/java/com/quiz/attendance/LectureLiveService.java`, `src/test/java/com/quiz/**`, this task's Status/Notes
- **Done when:** the lecturer's and TA's live stream carries, per question of the open lap, counts for A–D, timed out,
  correct share and median time, updated at most once a second; no student names; tests, including load (B49 style).
- **Notes:**
  - `RunLive.questions`: per question of the open lap, in quiz order: served, answered, timed out, right, A–D,
    average time and `closed` (everyone served answered, or the lap is over). One grouped query per snapshot.
    Average, not median (MariaDB has no cheap median per group); noted for later if wanted.
  - B58, B59 and B60 share `QuizDtos` and `RunRepository`, so their code is one commit (their contracts are their
    own commits).


## B60 – AI coach per question and per quiz
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done
- **Depends on:** B59.
- **May change:** `api/openapi.yaml` (contract commit), `src/main/java/com/quiz/ai/**`, `src/main/java/com/quiz/quiz/**`,
  the next free migration, `src/test/java/com/quiz/ai/**`, this task's Status/Notes
- **Done when:** a quiz setting chosen at creation turns the coach on (after each question, after the quiz, or both);
  after a question closes it sends the question, options, correct option, counts, times and the class's programme
  (never student data) to Claude Haiku and returns a short note: the likely confusion and a real-life example for that
  programme; each call counts toward the lecturer's monthly cap and stops at the cap; tests with a stub generator.
- **Notes:**
  - Quiz setting `aiCoach` (off, questions, end, both; V26). `CoachService` runs every 5 s: at most one note per
    run per pass, for a question that closed with at least one answer, then a summary after the run ends. It sends
    only the question, options, right letter and counts/times, framed for the course's class names (else the course
    title); never names. Replies are sanitised to plain text, max 1,200 characters, stored once
    (`run_coach_notes`), and shown newest first in `RunLive.coach`.
  - The owner did not tick "counts toward the AI cap" (30 generations a month), so the coach has its own monthly
    allowance per lecturer, `app.ai.coach-monthly-notes` (default 300). B63 can make it an admin setting.
  - Security review fixes: every provider call is counted before it is made (`coach_attempts`, V27), so failures
    use the allowance too; at most 3 tries per question (waits of 30 s, then 60 s), then it is skipped; the
    provider's own limit or a missing key stops the pass. A TA-opened lecture is charged to their lecturer
    (`CourseAccess.allowanceOwner`, as for question generation). Tested with a failing stub provider.
  - B58, B59 and B60 share `QuizDtos` and `RunRepository`, so their code is one commit (their contracts are their
    own commits).


## B61 – Phone-change requests
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done
- **Depends on:** B52 (option b: a second phone is refused).
- **May change:** `api/openapi.yaml` (contract commit), `src/main/java/com/quiz/identity/**`, the next free migration,
  `src/test/java/com/quiz/identity/**`, this task's Status/Notes
- **Done when:** a student signed in with Google on a refused phone can file one open request with a reason; an admin,
  or a lecturer or TA of one of the student's courses, approves or refuses with a reason; approval removes the old
  passkey, revokes every refresh token and push subscription, and lets the new phone register; refused while a lecture
  the student is enrolled in has check-in open; every step audited; tests for each role and rule.
- **Notes:**
  - Student: `GET/POST /passkeys/phone-change` (under /passkeys, so the `cq_device` cookie comes with it; a Google-only
    sign-in is enough). Reasons lost/broken/new_phone/other plus an optional note; one open request (a persistent
    `pending_student` unique column, V28); refused while a lecture on their registers has check-in open; 3 an hour.
  - Staff: `GET /phone-changes` (admin all; lecturer/TA only students on their courses' registers) and
    `POST /phone-changes/{id}/decision` with a reason. After the contract's security review: approving needs the
    approver's own password (`AuthService.confirmPassword`, throttled like sign-in), is refused while check-in is
    open (checked again under the student's lock), and binds the new passkey to the asking browser for 24 h, once
    (`403 phone_not_approved` elsewhere). Approval removes the passkey, ends every session and push subscription.
    An admin reset clears a waiting approval. Everything audited (requested, approved, refused).
  - Tests in `PasskeyAndAdminApiTest`: full flow with a lecturer, other staff 404, wrong password, already decided,
    old phone signed out, wrong browser refused, right browser registers, approval used up; check-in open blocks
    both; an admin reset clears the binding.
  - Second security review fixes: authority comes only from a register row that existed before the request (so a
    lecturer adding the student to their own register can't decide it; `list` applies the same rule); an unlink or
    a passkey reset cancels pending requests and uses up waiting approvals (`closeOpen`). Tests for both.
  - Also in this commit (found by the full suite): the coach's 5 s background pass is switched off in tests
    (`app.ai.coach-tick-ms` = a day in `MariaDbTestBase`), so a stubbed provider in one test is never called for a
    quiz another test left behind. `./mvnw verify`: 521 tests, the 1 affected rerun and passing.


## B62 – Admin activity log and live monitor API
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done
- **May change:** `api/openapi.yaml` (contract commit), `src/main/java/com/quiz/common/AuditService.java`, a new
  `src/main/java/com/quiz/analytics/` controller and repository, `src/test/java/com/quiz/**`, this task's Status/Notes
- **Done when:** `GET /admin/activity` (admin only) pages the audit table with filters (actor type and id, action,
  target, date range) and resolves names; `GET /admin/live` lists open lectures and live quizzes with headcount,
  flags, refusals and playing counts; reading the log is itself audited; tests.
- **Notes:**
  - `GET /admin/activity`: the audit table newest first with actor names (staff display name, student name or
    index), reason and parsed details; filters by actor type/id, exact action or a prefix ending in "." (LIKE with
    escaping), target and dates; keyset paging. Each read is audited (`admin.activity_viewed`, with its filters).
  - `GET /admin/live`: lectures with check-in open or a running (unended) quiz, with headcount, register size,
    flags, lecturer and the quiz's lap and playing count. A snapshot the dashboard reloads on request or focus; an
    admin SSE stream is left for later (it would need its own ticket flow).
  - `AdminActivityApiTest` (3 tests): names, filters, prefix, paging, audit of reads, admin-only, live listing.


## B63 – Admin-editable settings and limits
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done
- **May change:** `api/openapi.yaml` (contract commit), the next free migration, `src/main/java/com/quiz/**` where a
  constant becomes a setting, `src/test/java/com/quiz/**`, this task's Status/Notes
- **Done when:** check-in max accuracy, flag accuracy, attempts, last-minute window, default window, rotating-code
  bounds, lap grace, idle end and the AI monthly cap are read from a settings table (defaults = today's values),
  cached, changed only by an admin with a reason, audited with old and new values; tests.
- **Notes:**
  - `AppSettings` (V29 `app_settings`, only changed values stored): check-in max accuracy, flag accuracy, failed tries,
    last-minute flag; default window and code interval; lap grace and idle end; AI monthly cap and coach allowance.
    Defaults are today's constants, or the server property where one existed (lap grace, idle end, AI cap, coach).
    `GET /admin/settings`, `PUT /admin/settings/{name}` (range-checked `setting_out_of_range`, reason required,
    audited `settings.changed` with old and new). Read through a 30 s cache, so a change applies within 30 s.
  - Wired into CheckInService, LectureSessionService, RunAutopilot, AiService and CoachService (setter injection, so
    code that builds them without Spring keeps its constants). The full suite caught a recursion I introduced in
    `maxFailures()` (every failed check-in overflowed the stack); fixed and rerun.
  - `AppSettingsApiTest` (3 tests, each puts its setting back): list, range, audit, a changed default used by the
    next lecture, admin-only.


## B64 – Usage and attendance trend reports
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done
- **Depends on:** B54.
- **May change:** `api/openapi.yaml` (contract commit), `src/main/java/com/quiz/reporting/**`,
  `src/test/java/com/quiz/reporting/**`, this task's Status/Notes
- **Done when:** admin-only attendance and quiz-participation trends per course, lecturer and term, with CSV export
  (cells neutralised as today); small groups hidden the way B54 decides; tests.
- **Notes:**
  - `GET /admin/reports/trends?groupBy=course|lecturer|term&from&to&format=json|csv` (default the last 90 days):
    lectures, register size, average share present, quizzes run (started) and average share of present students who
    played. Groups with registers under 5 students are left out (B54's rounding decision is still the owner's).
    CSV cells quoted and neutralised (`CellSafe`). The grouping column comes from a fixed switch, never input.
  - `TrendApiTest` (2 tests): rates, the small group left out, CSV escaping, admin-only, bad parameters.


## B65 – TA: phone approvals, live board, export switch
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done
- **Depends on:** B59, B61.
- **May change:** `api/openapi.yaml` (contract commit), `src/main/java/com/quiz/identity/AssistantService.java`,
  `src/main/java/com/quiz/course/CourseAccess.java`, `src/main/java/com/quiz/reporting/**`, the next free migration,
  `src/test/java/com/quiz/**`, this task's Status/Notes
- **Done when:** a TA approves phone changes only for students on their ticked courses; sees the live board; exports
  only when their lecturer has switched `mayExport` on for them; AI questions a TA generates stay drafts until the
  lecturer approves; tests for each.
- **Notes:**
  - `lecturers.may_export` (V30, off by default); `PUT /assistants/{id}/export` by the TA's own lecturer (audited
    `assistant.export`); `Assistant.mayExport`. A TA without it gets `403 export_not_allowed` from
    `/reports/attendance` (the B46 test now switches it on first).
  - A TA can't approve questions (`403 ai_needs_lecturer`), and questions a TA adds or edits in the editor are saved
    as drafts. Tightened after a security review: approving only AI-written questions left a path (re-enter an AI
    draft as a new question, which the editor stored as approved). So, a little stricter than the task asked: the
    lecturer (or an admin) approves everything a TA writes.
  - Already true from B46/B61 and covered by their tests: a TA decides phone changes only for students on their
    ticked courses (course access counts only live ticks) and sees the lecture's live board (stream ticket).
  - `AssistantApiTest` (2 new tests plus the updated export check). `./mvnw verify` passes with everything through B65.

## B66 – Claude is the default AI provider
- **Agent:** Claude session · **From:** the code trace of 28 Dec 2026 · **Status:** done
- **Depends on:** B9, B28.
- **May change:** `src/main/resources/application.properties`, `src/main/java/com/quiz/ai/AiProperties.java`,
  `src/main/java/com/quiz/ai/ClaudeQuestionGenerator.java`, `src/main/java/com/quiz/ai/GeminiQuestionGenerator.java`
  (added by the owner, 28 Dec), `src/main/java/com/quiz/common/RequiredEnvironmentCheck.java`,
  `deploy/docker-compose.yml`, `deploy/.env.example`, `deploy/railway/README.md`, `README.md`,
  `src/test/java/com/quiz/MariaDbTestBase.java` (added by the owner, 28 Dec),
  `src/test/java/com/quiz/common/StartupChecksTest.java`, `src/test/java/com/quiz/ai/**`, this task's Status/Notes
- **Done when:** with `APP_AI_PROVIDER` unset, the app uses `claude` (`claude-haiku-5-5`) and needs only
  `ANTHROPIC_API_KEY` at startup, failing with a clear message when it is missing; `APP_AI_PROVIDER=gemini` still
  works as before with `GEMINI_API_KEY`; the defaults agree everywhere (`app.ai.provider`, the
  `RequiredEnvironmentCheck` fallback, `deploy/docker-compose.yml`, the `AiProperties` comment); the docs say
  Claude is the default and Gemini the option; tests for both providers' startup checks and for the unset default.
- **Notes:**
  - Before switching: a deployment that sets only `GEMINI_API_KEY` and not `APP_AI_PROVIDER` stops starting after
    this change. Railway is safe (it sets `APP_AI_PROVIDER=claude`); check any `deploy/.env` that relied on the old
    default and add `APP_AI_PROVIDER=gemini` or an Anthropic key.
  - The default moved in five places: `app.ai.provider`, the `RequiredEnvironmentCheck` fallback, `matchIfMissing`
    (from the Gemini generator to the Claude one), `deploy/docker-compose.yml` and the `AiProperties` comment. The
    owner added both generators and `MariaDbTestBase` (now a fake Anthropic key) to "May change" on 28 Dec.
  - `README.md` names no provider, so it needed no change.
  - New `ProviderDefaultTest` (3 tests: unset → Claude, claude, gemini), `StartupChecksTest` updated (the default
    needs only `ANTHROPIC_API_KEY`; a Gemini key alone no longer starts it). `./mvnw clean verify`: 533 tests,
    0 failures.

