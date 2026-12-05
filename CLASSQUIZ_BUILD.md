# CLASSQUIZ – FULL BUILD INSTRUCTIONS FOR CLAUDE CODE

You are building ClassQuiz from its current state to a finished, tested, deployable system. This file is the
complete brief. It contains the goal, the design, the architecture, the rules, the setup, and one prompt for each
of the 23 build phases. Follow it from top to bottom. Stop only where it says STOP.

Start every session (including a resumed one) by reading, in this order: this file, `AGENTS.md`,
`Frontend/AGENTS.md`, `Frontend/TASKS.md`, `backend_DB/AGENTS.md`, `backend_DB/TASKS.md` and `PROGRESS.md`
(if it exists). Where this file and an `AGENTS.md` disagree, `AGENTS.md` wins on rules and this file wins on
order of work.

---------------------------------------------------------------------------------------------------------------

## 1. WHAT WE ARE BUILDING

ClassQuiz is a lecture-room attendance and quiz system for a university in Ghana.

1. A lecturer or admin loads each course's student register: **name, ref ID, index number** (CSV or manual).
2. A student signs in the first time with **Continue with Google** and links the account by typing their
   **ref number**. They accept a consent notice and register a **passkey**. After that, sign-in is automatic.
3. In a lecture, the lecturer opens a session and shows **one code**. The student types the code and their
   **index number**, and the browser sends its location. The server checks the time window, the index, the GPS
   accuracy (≤ 50 m) and whether the point is inside the venue polygon, then records attendance. Suspicious
   check-ins are flagged for the lecturer, not rejected.
4. **Lap 1 of the quiz then loads** for that student. The lecturer can switch **randomisation** on or off per
   quiz, so each student gets their own question order (student 1: 1,5,3,2,4; student 2: 4,5,1,2,3). They can
   also set a **pool**, where each student gets x of a lap's n questions (nCx). The order is stable across
   reloads.
5. The lecturer unlocks the following laps and watches the headcount, flags and leaderboard live.
6. AI (Gemini (default) or Claude via `APP_AI_PROVIDER`) drafts questions **scoped to the course offering** and framed around **real-world business
   problems**. The lecturer approves drafts before they can be played. There's a monthly cap per lecturer.
7. Attendance is exported per course and period (CSV/XLSX) for the allowance office. No payments.

Web first (Preact). An Expo mobile app comes later and is out of scope here.

---------------------------------------------------------------------------------------------------------------

## 2. REPOSITORY AND CURRENT STATE

```
~/Desktop/ClassQuiz/            ← Git repo, branch `frontend` (this folder's own files)
├── AGENTS.md  CLAUDE.md  .gitignore  .claude/settings.json  CLASSQUIZ_BUILD.md  PROGRESS.md
├── Frontend/                   ← Preact app (branch `frontend`)
│   ├── AGENTS.md  CLAUDE.md  TASKS.md  package.json  vite.config.ts  src/  docs/
└── backend_DB/                 ← linked Git worktree, branch `backend` (ignored by `frontend`)
    ├── AGENTS.md  CLAUDE.md  TASKS.md  pom.xml  api/openapi.yaml  db/  src/
```

- The two branches are **never merged**. Each is pushed separately by the user.
- Running Git inside `backend_DB/` commits to `backend`. Running it anywhere else commits to `frontend`.
- **Frontend today:** Preact 11 + Vite 8 + TS strict + Tailwind 4. The quiz screens exist (PIN join, laps,
  rankings, results, review), and so do the lecturer screens (login, quiz library/editor, AI dialog, live control,
  reports). Known bugs: HTML injection in `downloadQuizSummary`, CSV formula injection, a fake QR, tokens in
  `localStorage`, 4-second polling.
- **Progress so far:** P0 setup, B1 and F1 are **done** (see `PROGRESS.md`). Continue from P3 (B2).
- **Backend today:** B1 is **done**. It's on Spring Boot 4.1 with Flyway V1 and env-only DB credentials. It has
  quiz sessions, join, laps, server-side marking, idempotent answers, an in-memory ranking and a lecturer SSE
  dashboard. There's no auth yet, plus index takeover, unlocked laps, client timing and offline-mode leftovers.
  Read B1's Notes in `backend_DB/TASKS.md`: it found a double-count bug that B8 fixes.
- The frontend `types.ts` and backend `openapi.yaml` disagree. B2 writes the one true contract.

---------------------------------------------------------------------------------------------------------------

## 3. ARCHITECTURE AND DESIGN

### 3.1 System

```
 Student browser        Lecturer browser          Admin browser
 (sign-in, check-in,    (courses, register, AI,   (venue map, unlink,
  quiz play)             live control, reports)    device reset)
        \                       |                        /
         \______ HTTPS: REST + Server-Sent Events ______/
                                |
        Caddy: HTTPS, serves Frontend/dist, proxies /api, streams SSE unbuffered
                                |
        Spring Boot 4.1 app, Java 21, one JAR, every route under /api
        ┌──────────┬──────────┬──────────┬──────────┐
        │ common   │ identity │ course   │ venue    │
        ├──────────┼──────────┼──────────┼──────────┤
        │attendance│ quiz     │ ai       │ reporting│
        └──────────┴──────────┴──────────┴──────────┘
            |                   |                    |
   MariaDB 11 (Flyway,     Google OAuth        Gemini (default) or Claude
   JdbcTemplate, POLYGON   (student sign-in)   via APP_AI_PROVIDER
   + spatial index)                            (quiz drafts, capped)
   + spatial index)
```

**Principle:** the server decides everything that matters (identity, presence, which questions, whether an
answer counts). The browser only collects input and shows results.

### 3.2 Backend modules (package `com.quiz.<module>`: Controller, Service, Repository with SQL only, record DTOs)

| Module | Owns |
| --- | --- |
| common | security config, JWT, refresh cookies, `@RestControllerAdvice` errors, Bucket4j limits, audit log, env check |
| identity | lecturer accounts, students' Google link by ref number, passkeys, refresh tokens |
| course | courses, enrolments, register import/edit |
| venue | polygons, `contains(lat, lng)` |
| attendance | lecture sessions, the one code, check-in, flags, live headcount SSE |
| quiz | quizzes, laps, randomisation, nCx pool, served questions, answers, ranking, student events SSE |
| ai | generation with Gemini (default) or Claude via `APP_AI_PROVIDER`, scoped to course and real-world framing, usage cap |
| reporting | attendance CSV/XLSX, quiz report, retention purge, consent |

The frontend mirrors this: `src/api/<module>.ts` for each module, with screens under `src/student/`,
`src/lecturer/` and `src/admin/`.

### 3.3 Data model (all changes are new Flyway migrations, never edits to applied ones)

| Table | Key columns | Constraints |
| --- | --- | --- |
| lecturers | id, email, password_hash, display_name, role | email unique; BCrypt; role LECTURER/ADMIN |
| invites | id, email, token_hash, created_by, created_at, expires_at, used_at, revoked_at | single-use; 7 days; hash only |
| refresh_tokens | id, owner_type, owner_id, token_hash, expires_at, replaced_by | hash only; rotated |
| audit_log | id, actor_type, actor_id, action, target, reason, created_at | insert-only |
| courses | id, code, title, description, lecturer_id, term | (code, term) unique |
| students | id, index_number | index unique; the person behind one index (no name or ref here) |
| register_rows | id, course_id, name, ref_id, index_number | UNIQUE(course_id, index_number), UNIQUE(course_id, ref_id); replaces enrolments; ref never returned |
| student_accounts | student_id, google_sub, linked_at, failed_attempts, locked_until, consent_at, consent_version | one Google per student |
| passkeys | id, student_id, credential_id, public_key, sign_count, label | ≤ 2 per student |
| venues | id, name, area POLYGON SRID 4326 | SPATIAL INDEX |
| lecture_sessions | id, course_id, venue_id, lecturer_id, quiz_id, code, opens_at, closes_at, status | code unique while open |
| check_ins | session_id, student_id, status, source, inside, accuracy_m, lat_r, lng_r, flags, reason, marked_by, marked_at, created_at | UNIQUE(session_id, student_id); 3-dp rounding; status present/absent/excused; source checkin/manual (manual rows have no location); no client IP is stored (V9 dropped it) |
| quizzes | + course_id, randomise, status | |
| quiz_laps | quiz_id, lap, questions_per_student | null = all |
| questions | + explanation, status draft/approved, ai_generated | correct option never sent to students |
| sessions (quiz run) | + lecture_session_id, unlocked_lap, lap_released_at; − unlock_code, fallback_code | offline mode removed |
| participants | + student_id; − device_id, token | UNIQUE(session_id, student_id) |
| served_questions | session_id, student_id, lap, question_id, position | the order each student got |
| answers, scores | unchanged | PK keeps retries idempotent |
| ai_usage | lecturer_id, month, quizzes_generated, tokens_in, tokens_out | monthly cap |
| question_stats | dropped in B8 | unused |

### 3.4 Key rules

- **Check-in order:** (1) valid JWT and passkey-verified device → (2) code matches an open session within
  its window → (3) index equals the account's linked index → (4) under the per-student attempt limit
  → (5) accuracy ≤ 50 m → (6) `ST_Contains(venue, point)`. Each failure has its own error `code`. Then do one
  insert. Flag (don't reject) for accuracy > 30 m, the last minute of the window, `same_coordinates` (raw lat/lng
  identical to another student's in the same session, compared in memory before rounding; both are flagged) or
  `suspicious_accuracy` (under 3 m, or a whole number ≤ 5 m). The client IP is not stored: students use mobile
  data, so `app.campus-cidrs` stays empty and the `off_campus_ip` flag is off.
- **Randomisation:** seed = `SHA-256(sessionId:studentId:lap)`, then a Fisher–Yates shuffle of the lap's
  approved question IDs. Pool: take the first x. Persist to `served_questions` on first fetch and reuse it. Score
  only served questions. The client never shuffles.
- **Quiz:** only checked-in students play, with no takeover. Laps are served and answered only when unlocked.
  Time is measured on the server from `lap_released_at` (client time may only lower it). There's no credit
  under 300 ms.
- **Auth:** lecturers use email + BCrypt and join **by invite only**: an admin creates a single-use invite
  bound to one email (7 days, token stored hashed, shown once), and signup needs that token and email. The
  first admin is created at startup from `ADMIN_EMAIL` and `ADMIN_INITIAL_PASSWORD`, only when no admin
  exists. Students use Google `sub` + index + ref link + passkey; no contact column or one-time code. The
  3-try link lock is keyed on (index number + Google account), so a stranger can't lock a real student out;
  an admin clears it with unlink. 10 failed attempts on one index within 24 h (any accounts) writes an admin
  alert to the audit log and lists the index under `GET /admin/students?alerts=true`, without locking. Access JWT lasts 15 min and stays in browser memory. The refresh token rotates, is stored
  hashed, and travels in an `HttpOnly; Secure; SameSite=Strict` cookie. Roles are STUDENT/LECTURER/ADMIN, with
  `@PreAuthorize` on every service method.
- **Register:** each course keeps its own register rows, unique per course on index and on ref.
  `duplicate_index`/`duplicate_ref` only ever mean "already on this course's register" and never reveal other
  courses. The ref ID is write-only (never in a response; `refSet: true`). Linking checks index + ref against
  every row holding that index; rows that disagree on ref fail with `link_failed` and show to admins as a ref
  conflict. A lecturer edits only rows of their own courses; a linked student's index/ref only by an admin
  (audited, with a reason).
- **Manual attendance:** the course's lecturer or an admin can mark a register student present, absent or
  excused, or override a check-in, always with a reason, always audited, recorded as `manual` and shown as
  manual in exports.
- **Streams:** SSE tickets are bound to the caller and one stream: a lecturer only for their own lecture
  session, a student only for a quiz run they're checked in to; otherwise 403.
- **Leaderboard names:** classmates see first name + surname initial ("Kwame A."); a student sees their own
  full name; lecturers see full names.
- **API:** `backend_DB/api/openapi.yaml` is the single source of truth. Everything is under `/api`, with
  camelCase JSON. Errors are `{message, code, details}` with lower_snake_case codes. Lists of register rows,
  check-ins, lecture sessions, admin students and invites are paged (`limit` default 50 / max 200,
  `cursor`). Quiz answers are `"A"`–`"D"` or `null`. The frontend types are generated by `pnpm gen:api`.
- **Security:** `?` placeholders only. Secrets come only from the environment, and the app refuses to start
  without them. CORS allows only the frontend origin. The OWASP sanitizer cleans stored text. Tika checks
  uploads. CSV cells starting with `= + - @` tab or CR are prefixed with `'`. Nothing is put into HTML
  unescaped. Every link, unlink, reset, override and export is audited. Rate limits are per user, never per IP.
- **Data protection (Ghana Act 843):** consent is recorded at linking. Store only the inside/outside result,
  accuracy and a 3-dp location. No location tracks. Retention purge is controlled by `app.retention.days`.

### 3.5 Environments

| | Frontend | Backend | DB | Secrets |
| --- | --- | --- | --- | --- |
| Dev | `pnpm dev` :5173, proxy `/api` → :8080 | `./mvnw spring-boot:run` (profile `dev`) :8080 | Docker `classquiz-db` mariadb:11 on **127.0.0.1:3307** (the system MariaDB holds 3306) | `backend_DB/.env` (git-ignored) |
| Test | Vitest, Playwright | JUnit 5 + Testcontainers MariaDB | throwaway containers | test values |
| Prod | `dist/` served by Caddy | container behind Caddy | container + nightly backup | Docker secrets / root-only `.env` |

Required env vars: `DB_URL`, `DB_USER`, `DB_PASSWORD`, `JWT_SECRET`, `ADMIN_EMAIL` and
`ADMIN_INITIAL_PASSWORD` (B3; the admin pair only while no admin exists), `GOOGLE_CLIENT_ID`,
`GOOGLE_CLIENT_SECRET` (B5), `APP_AI_PROVIDER` (B9; `gemini` (default) or `claude`) with only that
provider's key, `GEMINI_API_KEY` or `ANTHROPIC_API_KEY` (B9), `APP_FRONTEND_ORIGIN`, `DOMAIN` (B11).

---------------------------------------------------------------------------------------------------------------

## 4. THE RULES YOU ALWAYS FOLLOW

### 4.1 LOCK STATE (applies to every phase)

1. Work on **one phase/task at a time**, only the current one. Don't start, finish or "improve" any other task.
2. Change **only** the files listed under "May change" for that task in its `TASKS.md`. Everything else is
   **locked**: no edits, renames, moves, deletes or reformatting. The only exceptions are that task's own
   Status/Notes lines and `PROGRESS.md`.
3. No dependency upgrades, refactors, renames, style changes or features beyond that task's "Done when".
4. If you need a locked file, a contract change during a frontend task, or anything conflicts with
   `AGENTS.md`: **STOP and ask the user.** Never work around the lock.
5. Frontend tasks never edit `backend_DB/`, and backend tasks never edit `Frontend/`. Read-only across is fine.

### 4.2 Git

- Before every commit, run `git branch --show-current` in the folder you're committing from. It must be
  `backend` in `backend_DB/` and `frontend` everywhere else. Never `checkout`/`switch`/`merge`/`rebase` between
  them.
- Commit in the **user's name only**. Never add `Co-Authored-By`, `Claude-Session`, "Generated with Claude
  Code" or any AI line. Never change `git config user.*` and never pass `--author`. If a commit message ends up
  with an AI trailer, amend it out before moving on.
- **Never push.** Never commit `.env*` (except `.env.example`), `node_modules/`, `dist/`, `target/`, `.idea/` or
  logs.
- Small commits, message format `<area>: <what changed>`, with tests passing at every commit.

### 4.3 Quality bar (every phase)

- Every endpoint, business rule and security check gets a test. Backend: JUnit 5 + Testcontainers for SQL,
  Spring Security Test for roles. Frontend: Vitest for logic, Playwright for flows (F11).
- Run the full test suite of the folder you changed before marking a task done.
- Self-review the phase diff against §3.4 before finishing. If the `code-review` plugin command is available in
  this session, run it on the phase diff too and fix what it finds that is inside the task's scope.
- Frontend: run `pnpm format` on the files you changed. Accessible labels, `role="alert"` for errors, and
  loading/empty/error/offline states.

---------------------------------------------------------------------------------------------------------------

## 5. HOW TO RUN THIS BUILD

### 5.1 Mode

`CHECKPOINT MODE = GATES-ONLY` (the user can change this line to `EVERY-PHASE`).

- **GATES-ONLY:** run phases back to back. At the start of each phase, print the plan (files + tests) and
  continue. Stop only at the STOP gates in §5.3.
- **EVERY-PHASE:** after printing the plan, wait for the user's `go`. After finishing, wait for `next`.

### 5.2 The loop (repeat for every phase in §7 whose Status isn't `done`)

1. **Pick:** the first phase in §7 order whose task Status in `TASKS.md` is not `done`. Check that its
   "Depends on" tasks are `done`. If they aren't, STOP and report.
2. **Announce:** `=== PHASE Pn – <task id> <name> ===`, then the folder, the branch, and the plan (files you'll
   touch, all within "May change", and the tests you'll add).
3. **Build:** follow that phase's prompt in §7 under the LOCK STATE.
4. **Verify:** run the folder's full test suite plus every automated step in the phase's "How to test". Fix
   failures within scope (at most 3 attempts per failure, then STOP and report).
5. **Commit:** from the right folder and branch, in the user's name.
6. **Record:**
    - Set the task's Status to `done` in its `TASKS.md` and write its Notes: what you found but didn't change,
      decisions made, and manual checks left for the user.
    - Append a dated entry to `PROGRESS.md`: phase, commits, test results, manual checks to do, open questions.
    - Commit `TASKS.md` with the work and `PROGRESS.md` on `frontend`.
7. **Report:** print a short summary: what was built, what to expect, the manual tests for the user, and the
   next phase.
8. **Continue** to the next phase, or wait if the mode or a gate says so.

If the session's context gets long, finish the current phase, update `PROGRESS.md`, and tell the user:
"Start a new session and say: Read CLASSQUIZ_BUILD.md and PROGRESS.md and continue."

### 5.3 STOP gates (always stop and wait, in any mode)

- **G0** after §6 setup, if any tool, plugin or service is missing and needs the user (system packages,
  sudo, accounts).
- **G1** after P3 (B2): the user reviews `api/openapi.yaml`. Don't start P4 until they say it's approved.
- **G2** at the start of P8 (B5): ask the contact-column question in the B5 prompt. Before running the manual
  Google test, also ask the user to create the Google OAuth client and provide `GOOGLE_CLIENT_ID`/`SECRET` in
  `backend_DB/.env`.
- **G3** (decided 4 Dec 2026): Gemini (default) or Claude via `APP_AI_PROVIDER`; only the chosen provider's key
  (`GEMINI_API_KEY` or `ANTHROPIC_API_KEY`) in `backend_DB/.env` is needed. Make no real API call without it,
  and never more than 2 real calls in testing, both to Gemini. P17 does not stop for G3.
- **G4** any lock conflict, any failure still failing after 3 fixes, any change to what student data is stored,
  and anything irreversible.
- **G5** after P23: the final report (§8).

Never read the values in `.env` files back into the chat, and never print secrets. To create a dev secret (like
`JWT_SECRET`), generate it with `openssl rand -base64 48` and write it straight into `backend_DB/.env`.

---------------------------------------------------------------------------------------------------------------

## 6. SETUP – INSTALL EVERYTHING NEEDED (Phase P0, run once, then on every new session just verify)

### 6.1 Check the repo state
```sh
cd ~/Desktop/ClassQuiz
git branch --show-current                      # frontend
(cd backend_DB && git branch --show-current)   # backend  (if not: STOP – ask user to run `git worktree repair` in backend_DB)
ls Frontend/.env.local                         # must exist with VITE_API_BASE_URL=/api (if it's at the top level, ask the user to move it)
git config user.name && git config user.email  # must print the user's identity, otherwise STOP (G0)
cat .claude/settings.json                      # must contain "attribution": {"commit": "", "pr": ""} and deny "Bash(git push:*)"
```
If `.claude/settings.json` or `backend_DB/.claude/settings.json` is missing, show the user the exact content to
create. You can't write into `.claude/`. The content is:
```json
{ "attribution": { "commit": "", "pr": "" },
  "permissions": { "deny": [ "Bash(git push:*)", "Bash(git config user.name:*)", "Bash(git config user.email:*)", "Bash(git config --global:*)" ] } }
```

### 6.2 System tools (check each; list missing ones; install user-level ones yourself; ask before sudo – G0)

| Tool | Check | Needed for | Install hint (Kali/Debian) |
| --- | --- | --- | --- |
| JDK 21 | `java -version` | backend | `sudo apt install openjdk-21-jdk` |
| Docker + Compose | `docker ps`, `docker compose version` | MariaDB, Testcontainers, B11 | `sudo apt install docker.io docker-compose-plugin` + add user to `docker` group |
| Node 22 + pnpm 10 | `node -v`, `pnpm -v` | frontend | `mise install` in the repo (`.mise.toml`) or nvm + `corepack enable` |
| Python 3.8+ | `python3 --version` | `security-guidance` plugin | usually present |
| jdtls | `which jdtls` | `jdtls-lsp` plugin | download Eclipse JDT LS and put `jdtls` on PATH |
| typescript-language-server | `which typescript-language-server` | `typescript-lsp` plugin | `npm i -g typescript typescript-language-server` |
| k6 | `k6 version` | B11 load test | k6 apt repo or the release binary |
| gitleaks | `gitleaks version` | local secret scan, CI parity | release binary on PATH |
| Redocly CLI | `npx @redocly/cli --version` | B2 lint | via npx, no install |
| Playwright browsers | `pnpm exec playwright --version` | F11 | `pnpm exec playwright install --with-deps chromium` (F11) |
| actionlint (optional) | `actionlint -version` | B11/F12 YAML check | release binary |

### 6.3 Claude Code plugins (official marketplace)

Install with the CLI from a terminal (the user may need to run these if you can't), then `/reload-plugins` or
restart the session:
```sh
claude plugin marketplace add anthropics/claude-plugins-official   # only if not already registered
claude plugin install security-guidance@claude-plugins-official    # reviews every change for injection, XSS, secrets, IDOR
claude plugin install jdtls-lsp@claude-plugins-official            # Java code intelligence (needs jdtls)
claude plugin install typescript-lsp@claude-plugins-official       # TS code intelligence (needs typescript-language-server)
claude plugin install code-review@claude-plugins-official          # multi-agent review of each phase diff
claude plugin install context7@claude-plugins-official             # current docs for Spring Boot 4 / Security 7 / Vite 8
claude plugin install frontend-design@claude-plugins-official      # better UI for the new screens
claude plugin install playwright@claude-plugins-official           # drive the app in a browser for checks
```
Optional: `superpowers` (TDD and debugging skills) if it's available in the marketplace. Don't install
`commit-commands` or any plugin that commits or pushes for you. Commits follow §4.2.

### 6.4 Services
```sh
docker start classquiz-db 2>/dev/null || docker run -d --name classquiz-db \
  -e MARIADB_ROOT_PASSWORD=devroot -e MARIADB_DATABASE=quizdb -e MARIADB_USER=quiz -e MARIADB_PASSWORD=devpass \
  -p 127.0.0.1:3307:3306 mariadb:11
```
Create `backend_DB/.env` (git-ignored) if it's missing, with `DB_URL=jdbc:mariadb://localhost:3307/quizdb`,
`DB_USER=quiz`, `DB_PASSWORD=devpass`, a generated `JWT_SECRET`, `APP_FRONTEND_ORIGIN=http://localhost:5173`.
Load it with `set -a; source .env; set +a` before running the backend. The machine's default `java` is 25,
so always `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64` before `./mvnw`.

### 6.5 Baseline check
```sh
cd ~/Desktop/ClassQuiz/backend_DB && ./mvnw -q test        # must pass (B1 is done)
cd ~/Desktop/ClassQuiz/Frontend && pnpm install && pnpm build
```
Write the setup results (what's installed and what's missing) as the first entry of `PROGRESS.md`. If anything
needs the user, STOP at G0 with a short checklist. Otherwise continue to §7.

---------------------------------------------------------------------------------------------------------------

## 7. THE PHASES (run in this order; each phase = its prompt + the LOCK STATE of §4.1)

Order: P1 B1 (done) → P2 F1 → P3 B2 [G1] → P4 B3 → P5 F2 → P6 B4 → P7 F6 → P8 B5 [G2] → P9 F3 → P10 B6 → P11 F9
→ P12 B7 → P13 B8 → P14 F4 → P15 F5 → P16 F8 → P17 B9 [G3] → P18 F7 → P19 B10 → P20 F10 → P21 F11 → P22 B11 → P23 F12 [G5]

Before each frontend phase from P5 onwards, run `pnpm gen:api` first.

---

### P1 – B1 Backend foundation · `backend_DB/` · branch backend · **ALREADY DONE**
Skip it. Read its Notes, because they feed B3 and B8.

---

### P2 – F1 Frontend fixes and test tooling · `Frontend/` · branch frontend
**What it does:** fixes the three real frontend bugs and adds Vitest.
```text
TASK: F1 – Fix known issues and add test tooling
GOAL: In src/auth.ts make downloadQuizSummary escape & < > " ' in every interpolated value. In
src/LecturerOperations.tsx make exportReport quote every cell and prefix cells starting with = + - @ tab or CR
with '. Replace SessionQrCode with a real scannable QR from a small library (or remove it if none fits). Add
Vitest with "pnpm test" and unit tests for the escaping and the CSV export. Update only the stack and commands
sections of Frontend/AGENTS.md.
LOCK STATE: §4.1 for task F1.
```
**Expected:** a quiz titled `<script>alert(1)</script>` downloads as text, a topic `=1+1` exports as `'=1+1`, the
QR scans, and `pnpm test` passes.
**How to test:** `pnpm test && pnpm build`. Manual: start a session in the lecturer UI and scan the QR with a phone.

---

### P3 – B2 API contract · `backend_DB/` · branch backend · **then STOP at G1**
**What it does:** writes the single contract both sides follow. No code changes.
```text
TASK: B2 – API contract
GOAL: Rewrite api/openapi.yaml (OpenAPI 3.1) for the whole target system in §3: lecturer auth with refresh
cookie (signup, login, refresh, logout, me, profile); student Google sign-in, ref-number linking, passkeys;
courses and register (name, refId, indexNumber; CSV import with per-row report + manual CRUD); admin unlink and
passkey reset; venues as GeoJSON polygons; lecture sessions with one code (open, close, live SSE headcount +
flags); check-in (code, indexNumber, lat, lng, accuracy); quizzes with settings {randomise, laps[{lap,
questionsPerStudent?}]} and question approve; quiz play (this student's served questions per lap, answers
"A"-"D"|null, events SSE); quiz control (unlock, end, report); AI generation (courseId, topic|notes|pdf, count,
difficulty, realWorld) and usage; attendance export csv|xlsx; quiz report. Error shape {message, code,
details}; list every error code per route. Compare with Frontend/src/api/types.ts and
Frontend/docs/BACKEND_HANDOVER.md; list every deliberate difference in B2 Notes. Do not implement anything.
LOCK STATE: §4.1 for task B2 (only api/openapi.yaml + B2 Status/Notes).
```
**Expected:** a complete spec of about 40 operations in 11 groups that lints clean.
**How to test:** `npx @redocly/cli lint api/openapi.yaml`. **STOP (G1):** tell the user to run
`npx @redocly/cli preview-docs api/openapi.yaml` and approve the contract.

---

### P4 – B3 Security, errors and audit · `backend_DB/` · branch backend
**What it does:** adds real login, roles, JWT + refresh cookie, CORS, one error format, the audit log, rate
limits and a startup env check.
```text
TASK: B3 – Security, errors and audit
GOAL: Add Spring Security. Implement lecturer signup/login/refresh/logout/me/profile exactly as in
api/openapi.yaml. New migration: lecturers move from username to email, refresh_tokens, audit_log. BCrypt.
Access JWT 15 min signed with JWT_SECRET; rotating refresh tokens stored hashed, HttpOnly; Secure;
SameSite=Strict cookie. Roles STUDENT/LECTURER/ADMIN with method security. CORS only APP_FRONTEND_ORIGIN.
One @RestControllerAdvice returning {message, code, details} so codes like unknown_pin and session_ended reach
clients again. Insert-only audit_log + AuditService. Bucket4j helper keyed by user. Startup check naming any
missing DB_URL/DB_USER/DB_PASSWORD/JWT_SECRET before connecting. Protect the existing lecturer endpoints with
LECTURER. Give the dev seed lecturer a known dev-only password, and document it in Notes.
LOCK STATE: §4.1 for task B3.
```
**Expected:** signup/login return a token and set an HttpOnly refresh cookie. Lecturer routes return 401 with no
token and 403 with the wrong role. Every error is JSON with a `code`. A missing env var is named at startup.
**How to test:** `./mvnw test`. Then run the app with `.env` loaded and:
`curl -si -X POST localhost:8080/api/sessions -H 'Content-Type: application/json' -d '{}'` → 401 + code.
`curl -si -c c.txt -X POST localhost:8080/api/auth/signup -H 'Content-Type: application/json' -d '{"name":"Test Lecturer","email":"t@uni.edu","password":"longpassword1"}'` → 200 + `Set-Cookie: …HttpOnly`.

---

### P5 – F2 Generated types and secure client · `Frontend/` · branch frontend
**What it does:** generates the types from the contract, moves tokens out of localStorage, and connects lecturer
auth.
```text
TASK: F2 – Generated API types and secure client
GOAL: Add openapi-typescript and "pnpm gen:api" generating src/api/schema.d.ts from
../backend_DB/api/openapi.yaml. Point src/api at the generated types. Rewrite client.ts: access token in memory
only, fetch with credentials: "include", on 401 call /auth/refresh once and retry, else sign out. Remove every
localStorage token. Connect lecturer signup, login, logout and profile to the real API. Keep ApiError. Vitest
tests for refresh-and-retry and error mapping.
LOCK STATE: §4.1 for task F2. Never edit openapi.yaml; STOP if it lacks something.
```
**Expected:** a lecturer signs up, reloads and stays signed in, then signs out. There are no `class-quiz-*`
tokens in localStorage, and the refresh cookie is HttpOnly.
**How to test:** `pnpm test && pnpm build`. Manual: backend + `pnpm dev`, then sign up and reload
`/lecturer/quizzes`. Check DevTools > Application.

---

### P6 – B4 Courses and student register · `backend_DB/` · branch backend
**What it does:** courses, plus each course's student list (name, ref ID, index) by CSV or by hand.
```text
TASK: B4 – Courses and student register
GOAL: Implement courses (with optional description), students and enrolments as in api/openapi.yaml with a new
migration. CSV import (name, refId, indexNumber): max 2 MB, type checked with Tika, every row validated, a
per-row report (imported / skipped + reason), no duplicate ref or index. Manual add/edit/remove. Audit every
change. Lecturers manage only their own courses; admins manage all.
LOCK STATE: §4.1 for task B4.
```
**Expected:** a 500-row CSV imports in seconds with a report. Bad rows are listed and good rows still import.
Other lecturers can't see the course.
**How to test:** `./mvnw test`. Manual: a 3-row CSV with one duplicate index → 2 imported, 1 `duplicate_index`.

---

### P7 – F6 Courses and register screens · `Frontend/` · branch frontend
**What it does:** the lecturer screens for courses and registers.
```text
TASK: F6 – Courses and register
GOAL: Lecturer screens: course list + create; course page with the register (table, search by name/index); CSV
import with file preview and the server's row report; manual add/edit/remove with confirmation; "Courses" in the
lecturer navigation. Foundation components, existing lecturer styles, loading/empty/error/offline states.
LOCK STATE: §4.1 for task F6.
```
**Expected:** Lecturer > Courses > New > Import CSV shows the report, and the register lists the students.
**How to test:** `pnpm test && pnpm build`. Manual: import the P6 CSV through the UI, then add one student and
remove one.

---

### P8 – B5 Google sign-in, ref linking, passkeys · `backend_DB/` · branch backend · **G2 first**
**What it does:** students sign in with Google, link once by ref number, and register a passkey. After that,
sign-in is automatic.
```text
TASK: B5 – Student Google sign-in, ref linking and passkeys
GOAL: First ask the user (G2): "The register has no email/phone. Add a contact column for a one-time code, or
link with ref number + 3-attempt lockout only?" Then implement as in api/openapi.yaml: Google OAuth2 login
(GOOGLE_CLIENT_ID/SECRET from env), link on the Google sub, first sign-in requires the ref number matched to a
register row, lock after 3 failures, admin unlink, consent time stored. Passkeys with Spring Security WebAuthn,
max 2 per student, admin reset. Same JWT + refresh cookie with role STUDENT. Audit link, failed link, unlink,
reset. Under the "dev" profile ONLY add POST /dev/test-login {role, indexNumber|email} for end-to-end tests, with
a test proving it is absent in every other profile.
LOCK STATE: §4.1 for task B5.
```
**Expected:** an unlinked student gets `link_required`. The right ref links the account. 3 wrong refs give
`link_locked`. A third passkey is refused.
**How to test:** `./mvnw test`. Manual (the user creates a Google OAuth Web client with redirect
`http://localhost:8080/api/login/oauth2/code/google`): open `http://localhost:8080/api/oauth2/authorization/google`.

---

### P9 – F3 Student sign-in and linking screens · `Frontend/` · branch frontend
**What it does:** Continue with Google → ref number → consent → passkey → automatic sign-in.
```text
TASK: F3 – Student sign-in and linking
GOAL: Student sign-in screen with "Continue with Google" (redirect to backend). On return, if link_required show
the ref-number screen with the consent notice; clear messages for wrong ref and link_locked. Then passkey
registration with @simplewebauthn/browser. Later visits sign in automatically (refresh cookie + passkey). Route
unsigned-in students here. Unit-test the state logic.
LOCK STATE: §4.1 for task F3.
```
**Expected:** a new student finishes the flow once. Reopening the tab signs them in without Google.
**How to test:** `pnpm test && pnpm build`. Manual: a real Google account plus a test register student. Lock a
second student with 3 wrong refs, then admin-unlink.

---

### P10 – B6 Venues · `backend_DB/` · branch backend
**What it does:** campus and building outlines, and "is this point inside?"
```text
TASK: B6 – Venues
GOAL: Venues CRUD (admin only) as in api/openapi.yaml; POLYGON SRID 4326 with SPATIAL INDEX in a new migration;
GeoJSON in/out; validate closed ring, 4-500 points, valid ranges. VenueService.contains(venueId, lat, lng) with
ST_Contains. Testcontainers tests: inside, outside, edge of a campus-sized polygon.
LOCK STATE: §4.1 for task B6.
```
**Expected:** an admin saves an outline, `contains()` is correct, and lecturers get 403 on changes.
**How to test:** `./mvnw test`. Manual: POST a GeoJSON square around the lecture hall (from geojson.io) and GET it
back.

---

### P11 – F9 Venue map editor · `Frontend/` · branch frontend
**What it does:** admins draw outlines on a map.
```text
TASK: F9 – Venue map editor (admin)
GOAL: /admin/venues: venue list + Leaflet map (OpenStreetMap tiles) with Leaflet-Geoman to draw/edit/delete
one polygon per venue, a name field, save as GeoJSON via the API, clear server validation errors, admin-only
route. Unit-test the GeoJSON conversion.
LOCK STATE: §4.1 for task F9.
```
**Expected:** draw the faculty building, save, reload, and it's still there. A lecturer is refused.
**How to test:** `pnpm test && pnpm build`. Manual: as above.

---

### P12 – B7 Lecture sessions and check-in · `backend_DB/` · branch backend
**What it does:** the heart of attendance: one code, check-in, flags, live headcount.
```text
TASK: B7 – Lecture sessions and check-in
GOAL: Lecture sessions + check-in as in api/openapi.yaml with a new migration. Lecturer opens a session for own
course at a venue (window default 10 min, optional quiz) and gets one short code unique while open. POST
/checkin {code, indexNumber, lat, lng, accuracy} runs the §3.4 checks in order, each failure its own code. One
insert, UNIQUE(session_id, student_id); store inside, accuracy, lat/lng rounded to 3 dp, IP. Flags: IP outside
app.campus-cidrs, accuracy > 30 m, last minute. Open sessions cached in Caffeine. Per-student rate limit. Live
headcount + flags over SSE every 2-3 s. Test: 500 concurrent check-ins, no duplicates, all valid ones recorded.
LOCK STATE: §4.1 for task B7.
```
**Expected:** a valid check-in gives 201, a repeat gives 409 `already_checked_in`, and you also see
`outside_venue` and `gps_accuracy_too_low`. The SSE count rises.
**How to test:** `./mvnw test`. Manual: run `curl -N` on the live SSE in one terminal and post a check-in in
another.

---

### P13 – B8 Quiz on the new rules · `backend_DB/` · branch backend
**What it does:** links the quiz to attendance and adds randomisation, the nCx pool, locked laps and server
timing. Removes offline mode and fixes the B1 double-count bug.
```text
TASK: B8 – Quiz on the new rules
GOAL: Move SessionController, QuizRepository, RankingService, LiveStreamService, Dto into com.quiz.quiz and rework
to api/openapi.yaml with a new migration. Quiz CRUD + settings {randomise, laps[{lap, questionsPerStudent?}]};
question approve. Quiz run linked to a lecture session; only checked-in students play (remove nickname join and
index takeover). Remove PROTOTYPE_KEY, unlock_code, fallback_code; drop question_stats. unlocked_lap +
lap_released_at; serve/accept only unlocked laps. Served questions per §3.4 (seeded Fisher-Yates, first x,
persisted in served_questions). Never send the correct option. Server-side timing; no credit < 300 ms. Score only
served questions. Keep INSERT IGNORE. Fix the B1 double-count bug with a regression test. Remove
spring.jackson.use-jackson2-defaults once DTOs are explicit records. Student events over SSE.
LOCK STATE: §4.1 for task B8.
```
**Expected:** randomise on → two students get different, stable orders. x=3 of n=5 → 3 questions each.
`lap_locked` and `not_checked_in` both work. The first answer after a restart counts once.
**How to test:** `./mvnw test` (must cover all of the above). Manual: `curl` as two students.

---

### P14 – F4 Code + index check-in screen · `Frontend/` · branch frontend
**What it does:** replaces PIN + nickname with code + index + location, then lap 1.
```text
TASK: F4 – Code + index check-in
GOAL: For a signed-in student replace PIN + nickname join with: lecturer code, index number, location via
getCurrentPosition({enableHighAccuracy: true, timeout: 15000}) with accuracy shown in metres; submit to /checkin;
a clear message + next step for every error code in openapi.yaml and for permission denied; on success go
straight to lap 1. Keep the student look.
LOCK STATE: §4.1 for task F4.
```
**Expected:** code + index + allow location → "Checked in" → lap 1. Denied location explains how to turn it on.
**How to test:** `pnpm test && pnpm build`. Manual: inside and outside the outline, and with the wrong index.

---

### P15 – F5 Quiz play on the new contract · `Frontend/` · branch frontend
**What it does:** server order, letter answers, and SSE instead of polling.
```text
TASK: F5 – Quiz play on the new contract
GOAL: Update QuizPlay and StudentResults to the new play routes: show questions exactly in server order (never
shuffle), answers "A"-"D" or null, replace 4-second polling with EventSource on the play events stream with
reconnect; handle lap_locked and not_checked_in; keep timer, ranking, review working.
LOCK STATE: §4.1 for task F5.
```
**Expected:** two students see different orders, the next lap appears within seconds of the unlock, and there's
no repeated `/state` polling.
**How to test:** `pnpm test && pnpm build`. Manual: two browser profiles and the Network tab.

---

### P16 – F8 Live lecture control · `Frontend/` · branch frontend
**What it does:** the lecturer's screen during a lecture.
```text
TASK: F8 – Live lecture control
GOAL: Rework SessionsScreen into live lecture control: open a lecture session (course, venue, window, quiz),
show the code projector-size, live headcount vs register size and flag list (reason, time) from the lecture SSE,
quiz controls (unlock next lap, end). Remove the old PIN/QR flow and its polling. Clear connecting/live/closed/
error states.
LOCK STATE: §4.1 for task F8.
```
**Expected:** the code is big, "12 / 60 checked in" rises, flags appear, and an unlock moves students to lap 2.
**How to test:** `pnpm test && pnpm build`. Manual: a mini lecture with 1 lecturer + 2 student profiles.

---

### P17 – B9 AI question generation · `backend_DB/` · branch backend · G3 decided
**What it does:** Gemini (default) or Claude via `APP_AI_PROVIDER` drafts course-scoped, real-world business questions within a monthly cap.
```text
TASK: B9 – AI question generation
GOAL: first commit: in api/openapi.yaml rename ai_failed → ai_bad_output and make the AI route's summary
provider-neutral. POST /ai/questions and GET /ai/usage as in api/openapi.yaml; migration for ai_usage.
Interface QuestionGenerator in com.quiz.ai: GeminiQuestionGenerator (Google Gen AI Java SDK, app.ai.gemini-model,
GEMINI_API_KEY) and ClaudeQuestionGenerator (Anthropic Java SDK, claude-haiku-5-5, ANTHROPIC_API_KEY), chosen by
app.ai.provider / APP_AI_PROVIDER (default gemini); the startup check requires only the chosen key. Prompt = course offering (code, title, description) + topic,
notes or PDF text (≤ 20 MB, Tika-checked, extracted). realWorld=true → frame as real-world business situations
or problems. Strict JSON out: text, 4 options, correct letter, explanation, topic, lap. Keep prompts under
100,000 tokens (trim source); cache the system prompt where supported. Validate + OWASP-sanitise; save as draft,
ai_generated. Invalid JSON → retry once → ai_bad_output. Monthly cap app.ai.monthly-cap (default 30) →
ai_cap_reached, with ai_usage tracking for either provider. Tests mock both implementations; at most 2 real
calls, both to Gemini.
LOCK STATE: §4.1 for task B9.
```
**Expected:** about 8 drafts in a few seconds, each set in a business scenario. Request 31 → `ai_cap_reached`.
Cost is well under 1 US cent per call.
**How to test:** `./mvnw test`. Manual: one real call to the chosen provider, then check `status = draft` in the
DB and usage in that provider's console (Google AI Studio or the Claude Console).

---

### P18 – F7 Quiz settings and AI scope · `Frontend/` · branch frontend
**What it does:** the randomise switch, per-student pool, course-scoped AI and draft approval.
```text
TASK: F7 – Quiz settings and AI scope
GOAL: Quiz editor: "Randomise questions" switch; per lap optional "Questions per student" (1..n, short
explanation). AI dialog: course required, "Frame around real-world business problems" (on by default),
remaining monthly usage, ai_cap_reached handled. Drafts shown for approve one / approve all; unapproved never
played.
LOCK STATE: §4.1 for task F7.
```
**Expected:** randomise on with 3 of 5 for lap 1 → each student gets 3 questions in their own order.
**How to test:** `pnpm test && pnpm build`. Manual: repeat the P15 two-student test.

---

### P19 – B10 Reports, exports and retention · `backend_DB/` · branch backend
**What it does:** the allowance-office file, the quiz report, and the retention purge.
```text
TASK: B10 – Reports, exports and retention
GOAL: Report routes as in api/openapi.yaml. Attendance export per course + date range, CSV (Commons CSV) and
XLSX (POI): row per student, column per lecture (present/absent/flagged), totals and %. Neutralise formula
injection in every cell. Quiz report per lecture session (served questions only). @Scheduled purge of check-in
location fields older than app.retention.days. Audit every export. Lecturers own courses only; admins all.
LOCK STATE: §4.1 for task B10.
```
**Expected:** the XLSX opens correctly, `=SUM(1)` shows as text, and the purge works in tests.
**How to test:** `./mvnw test`. Manual: export after the P16 mini lecture and open it in LibreOffice or Excel.

---

### P20 – F10 Report screens · `Frontend/` · branch frontend
**What it does:** download exports and view quiz reports in the app.
```text
TASK: F10 – Reports and exports
GOAL: Rework ReportsScreen: course + date range → download attendance CSV/XLSX from the API (no browser-built
CSV); view the quiz report for a chosen lecture session with the existing layout. Remove the PIN-based lookup.
LOCK STATE: §4.1 for task F10.
```
**Expected:** the downloaded file matches P19, and the quiz report shows.
**How to test:** `pnpm test && pnpm build`. Manual: compare the downloads with P19.

---

### P21 – F11 End-to-end tests · `Frontend/` · branch frontend
**What it does:** an automatic full lecture in real browsers.
```text
TASK: F11 – End-to-end tests
GOAL: Playwright with "pnpm e2e" against the real backend on :8080 (dev profile + test seed), using
/dev/test-login and context.setGeolocation. Cover: lecturer opens a lecture session; two students check in (one
inside, one outside); the inside student plays lap 1 in own order; lecturer unlocks lap 2 and ends; results show;
headcount and flags right. No app code changes – if one is needed, STOP and say what.
LOCK STATE: §4.1 for task F11.
```
**Expected:** `pnpm e2e` runs a full lecture in about a minute and passes twice in a row.
**How to test:** run it twice. Break an error message on purpose to confirm a test fails, then revert.

---

### P22 – B11 Deployment, CI and load test · `backend_DB/` · branch backend
**What it does:** packages everything for one VPS, adds backend CI, and proves the 500-student burst.
```text
TASK: B11 – Deployment, CI and load test
GOAL: Multi-stage Dockerfile (Java 21 JRE, non-root). deploy/docker-compose.yml: mariadb:11 (volume,
healthcheck), app (env from .env), caddy (HTTPS for ${DOMAIN}, serves ./frontend-dist, proxies /api, SSE
unbuffered). deploy/Caddyfile, deploy/.env.example (names only), deploy/backup.sh (nightly mariadb-backup, keep
14). .github/workflows/backend.yml: ./mvnw verify with Testcontainers, Gitleaks, OWASP Dependency-Check (fail on
CVSS >= 7). load/checkin.js (k6): 500 students check in within 120 s; thresholds p95 < 500 ms, errors < 1 %.
Document deploy + load test in README.md. Report a failing load test; don't change app code.
LOCK STATE: §4.1 for task B11.
```
**Expected:** `docker compose up` serves https://localhost, k6 p95 < 500 ms, and no duplicates.
**How to test:**
```sh
cd ~/Desktop/ClassQuiz/Frontend && pnpm build && cp -r dist ../backend_DB/deploy/frontend-dist
cd ../backend_DB/deploy && cp .env.example .env   # user fills values
docker compose up -d --build && docker compose ps && k6 run ../load/checkin.js
```

---

### P23 – F12 Frontend CI · `~/Desktop/ClassQuiz` (top level of branch frontend) · **then G5**
**What it does:** GitHub Actions for the frontend branch.
```text
TASK: F12 – Frontend CI
GOAL: .github/workflows/frontend.yml at the top level (working-directory Frontend): on push/PR to frontend,
Node 22 + pnpm 10, pnpm install --frozen-lockfile, pnpm test, pnpm build, Gitleaks; upload dist as artifact;
Playwright e2e as a separate workflow_dispatch job.
LOCK STATE: §4.1 for task F12.
```
**Expected:** after the user pushes, Actions is green with a `dist` artifact.
**How to test:** `actionlint` if available. Manual: push, then check the Actions tab.

---------------------------------------------------------------------------------------------------------------

## 8. DEFINITION OF DONE (G5 final report)

The build is done when every task in both `TASKS.md` files is `done`, and all of these are true:

- `./mvnw verify` passes in `backend_DB/`. `pnpm test`, `pnpm build` and `pnpm e2e` pass in `Frontend/`.
- A full mini lecture works by hand: lecturer opens a session → students sign in with Google (first time: ref +
  passkey) → code + index check-in inside the venue → randomised lap 1 → lecturer unlocks lap 2 → end → the
  attendance XLSX shows the right present/absent/flagged values.
- k6 shows 500 check-ins in 120 s with p95 < 500 ms and no duplicates.
- No secrets in Git (a Gitleaks run is clean) and no AI attribution in any commit (check with
  `git log --format=%B | grep -i -E "co-authored|claude"`, which should return nothing).

Then print the final report:

- What was built.
- All manual checks still open for the user, from `PROGRESS.md`.
- The commands to push both branches: `git push origin frontend` in `~/Desktop/ClassQuiz` and
  `git push origin backend` in `backend_DB/`. The user runs these, not you.
- The deploy steps from the backend README.
- Known limits: browser GPS can be faked, and the Expo app with Play Integrity / App Attest is the next phase.
