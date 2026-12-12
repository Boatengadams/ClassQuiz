# P1 – v1.0 Production Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or
> superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for
> tracking. Each task below is also copied into `backend_DB/TASKS.md` or `Frontend/TASKS.md` by the lead before
> it starts; its **Files** list is the task's "May change" list.

**Goal:** One hall of 500 students runs on Railway at p95 < 500 ms with 0 errors, survives restarts, is
monitored, and is backed up off-site.

**Architecture:** Keep one backend copy (in-memory state stays valid). Add a public health route, graceful
shutdown that releases event streams, scrubbed error tracking on both sides, jittered client reconnects, an
app-shell service worker, encrypted off-site backups, and a staged load test that drives the tuning.

**Deviation from spec §4.3 (no idempotency keys):** the code already makes resends safe. A repeated answer is
acknowledged with the stored mark (`PlayService`, first write wins on the `run_answers` key), and a repeated
check-in returns `already_checked_in`, which the web client already treats as success (`src/api/checkin.ts`).
B29 Step 7 pins the answer case with a test instead of adding a new header to the contract.

**Tech Stack:** Spring Boot 4.1 / Java 21 / MariaDB 11 · `io.sentry:sentry-spring-boot-4-starter` (latest 8.x) ·
Spring Boot Actuator + `micrometer-registry-prometheus` · Preact + Vite 8 · `@sentry/browser` ·
`vite-plugin-pwa` · k6 · `rclone` + `age` for backups.

**Spec:** `docs/superpowers/specs/2026-12-12-production-and-offline-design.md` (§4). Roadmap:
`docs/superpowers/plans/2026-12-12-roadmap.md`.

## Global Constraints

- Load profile: 500 check-ins in 120 s; 500 answers per question within 10 s, 2 laps × 10 questions; 500 student
  streams + 1 lecturer + 1 projector stream open for 60 min. Pass: **p95 < 500 ms and 0 errors**.
- Budget: Railway ≤ **$40/month**; spending limits soft **$30**, hard **$40**.
- **One backend replica.** No Redis.
- Load tests run only on the Railway `staging` environment with `SPRING_PROFILES_ACTIVE=prod,dev`. **Never on
  production.**
- Error reports carry **no personal data**: no names, index numbers, ref IDs, emails, tokens, tickets, cookies,
  request bodies, query strings or locations. Sentry is off when its DSN is empty.
- Backups: nightly, **14 kept**, encrypted with `age` before upload (owner holds the private key offline).
- All existing rules in `AGENTS.md` apply: contract first, task lock, tests for every rule, no pushes,
  commits `<area>: <what changed>` in the owner's name only.

## Review Focus

1. **Server restart in the middle of a lap.** Answers sent during the restart wait in the client queue and are
   resent; a resent answer already stored must be acknowledged, not refused (pinned in B29 Step 7). Time lost
   to a restart still counts against the student; the deploy guard in B30's runbook is the mitigation.
2. **No Sentry DSN set** (local dev, staging without a project): both apps start and work normally (pinned in
   B29 Step 9 and F49 Step 5).
3. **Database down:** `GET /health` answers 503 with `{"status":"down","database":"down"}`, never a stack trace
   or 500 (pinned in B29 Step 1).
4. **Backup upload fails** (bucket unreachable, bad key): the job exits non-zero and **deletes nothing**
   (pinned in B30 Step 1).
5. **500 phones reconnect at once after a restart:** reconnect delays are spread, never all in the same second
   (pinned in F49 Step 1).

---

### Task B29: Operations – health route, graceful shutdown, JSON logs, scrubbed Sentry, private metrics

**Agent:** Codex #1 · **Branch:** `backend` (`backend_DB/`) · **Wave:** 1

**Files:**
- Modify: `api/openapi.yaml` (new `GET /health`, schema `Health`) – written by Claude #1 as Step 0
- Create: `src/main/java/com/quiz/common/HealthController.java`
- Create: `src/main/java/com/quiz/common/SentryScrubber.java`
- Modify: `src/main/java/com/quiz/common/SecurityConfig.java` (permit `GET /health`)
- Modify: `src/main/java/com/quiz/attendance/LectureLiveService.java`, `src/main/java/com/quiz/quiz/PlayEvents.java`
  (close all streams on shutdown)
- Modify: `pom.xml` (actuator, micrometer-registry-prometheus, sentry-spring-boot-4-starter)
- Modify: `src/main/resources/application.properties`, `src/main/resources/application-prod.properties`
- Modify: `deploy/railway/README.md` (health check path, new variables, deploy guard)
- Test: `src/test/java/com/quiz/common/HealthApiTest.java`, `src/test/java/com/quiz/common/SentryScrubberTest.java`,
  `src/test/java/com/quiz/attendance/StreamShutdownTest.java`, `src/test/java/com/quiz/quiz/QuizPlayApiTest.java`
  (one new test)

**Interfaces:**
- Produces: `GET /api/health` → `200 {"status":"up","database":"up"}` or `503 {"status":"down","database":"down"}`,
  public, no auth, not rate-limited. Used by Railway's health check, the uptime monitor and B32.
- Produces: env vars `SENTRY_DSN` (optional), `SENTRY_ENVIRONMENT` (default `production`).
- Produces: Prometheus metrics at `:8081/actuator/prometheus` on the private network only.

- [ ] **Step 0 (Claude #1): contract.** Add `GET /health` (operationId `getHealth`, tag `ops`, `security: []`)
  with schema `Health { status: "up"|"down", database: "up"|"down" }`, responses 200 and 503. Lint:
  `npx --no-install @redocly/cli lint api/openapi.yaml` → no errors. Commit `api: public health route`.

- [ ] **Step 1: Write the failing health tests** in `HealthApiTest` (same Testcontainers setup as `AttendanceApiTest`):

```java
@Test void healthIsPublicAndUp() {
    mvc.perform(get("/health")).andExpect(status().isOk())
       .andExpect(jsonPath("$.status").value("up")).andExpect(jsonPath("$.database").value("up"));
}
@Test void healthIsDownWhenTheDatabaseFails() {  // JdbcTemplate mocked to throw DataAccessResourceFailureException
    mvc.perform(get("/health")).andExpect(status().isServiceUnavailable())
       .andExpect(jsonPath("$.status").value("down")).andExpect(jsonPath("$.database").value("down"))
       .andExpect(jsonPath("$.trace").doesNotExist());
}
```

- [ ] **Step 2: Run them, expect FAIL (404).** `./mvnw -q test -Dtest=HealthApiTest`

- [ ] **Step 3: Implement `HealthController`** – `@GetMapping("/health") ResponseEntity<Health> health()`;
  runs `SELECT 1` with a 2 s query timeout; any `DataAccessException` → 503 body above. Permit
  `HttpMethod.GET, "/health"` in `SecurityConfig`.

- [ ] **Step 4: Run, expect PASS.**

- [ ] **Step 5: Write the failing stream-shutdown test** in `StreamShutdownTest`: open two watchers with
  `LectureLiveService.watch(id)` and two with `PlayEvents.watch(run, studentId)`, call each service's new
  `void closeAll()`, assert every emitter completed (its completion callback ran) and `watcherCount() == 0`.

- [ ] **Step 6: Implement `closeAll()`** in both services (send the `keep-alive` comment, then `complete()` each
  emitter, clear the map) and call it from an `@EventListener(ContextClosedEvent.class)` method. In
  `application.properties`: `server.shutdown=graceful`, `spring.lifecycle.timeout-per-shutdown-phase=20s`.
  Run the test, expect PASS.

- [ ] **Step 7: Pin the resend case** – add `resentAnswerIsAcknowledgedNotRefused` to `QuizPlayApiTest`: post the
  same answer for the same question twice; both responses 200, `acknowledged` contains the question id both
  times, the second `results` mark equals the first, and `run_answers` has exactly one row. (Current code should
  already pass; the test guards it.)

- [ ] **Step 8: Write the failing scrubber test** in `SentryScrubberTest`: build a `SentryEvent` with a `Request`
  (url `https://x/api/quiz-runs/42/answers?ticket=abc`, query string, cookies, headers `Authorization` and
  `Cookie`, data body), a `User` (id, email, ip), an extra `indexNumber`, and a breadcrumb with data
  `{"url":"/api/checkin?code=123456"}`. After `new SentryScrubber().execute(event, hint)`:
  `request.url == "https://x/api/quiz-runs/{id}/answers"`, query string, cookies, headers and data are null,
  `user` is null, extras are empty, breadcrumb data is empty, and the exception stack trace is unchanged.

- [ ] **Step 9: Implement `SentryScrubber implements SentryOptions.BeforeSendCallback`** as a `@Component`.
  Replace every path segment that is all digits with `{id}`. In `application.properties`:
  `sentry.dsn=${SENTRY_DSN:}`, `sentry.environment=${SENTRY_ENVIRONMENT:production}`,
  `sentry.send-default-pii=false`, `sentry.traces-sample-rate=0`, `sentry.max-request-body-size=none`.
  Add a test `appStartsWithoutSentryDsn` (the existing context tests run with no DSN, so asserting
  `Sentry.isEnabled() == false` in one of them is enough). Run, expect PASS.

- [ ] **Step 10: Metrics and logs.** `management.server.port=8081`,
  `management.endpoints.web.exposure.include=prometheus`, `management.endpoint.health.access=none` (our own
  route is the health check). In `application-prod.properties`: `logging.structured.format.console=ecs`.
  Confirm Caddy only forwards to `:8080` (it does; no change).

- [ ] **Step 11: Runbook.** In `deploy/railway/README.md`: health check path `/api/health` on `backend`;
  variables `SENTRY_DSN`, `SENTRY_ENVIRONMENT`; **deploy guard**: open Admin → Lectures and deploy only when no
  lecture session is open.

- [ ] **Step 12: Full suite.** `./mvnw -q verify` → all tests pass. Commit
  `ops: health route, graceful stream shutdown, JSON logs and scrubbed Sentry`.

---

### Task B30: Off-site encrypted backups and a restore drill guide

**Agent:** Codex #2 · **Branch:** `backend` · **Wave:** 1

**Files:**
- Create: `deploy/railway/backup/Dockerfile` (mariadb client, rclone, age; non-root)
- Create: `deploy/railway/backup/backup.sh`
- Create: `deploy/railway/backup/test_backup.sh`
- Create: `deploy/railway/backup/RESTORE.md`
- Create: `deploy/railway/backup/README.md` (the cron service, schedule `30 1 * * *` UTC, variables; not the main Railway README, which B29 edits in the same wave)

**Interfaces:**
- Consumes env: `DB_HOST DB_PORT DB_NAME DB_USER DB_PASSWORD BACKUP_AGE_RECIPIENT RCLONE_CONFIG_REMOTE_TYPE=s3
  RCLONE_CONFIG_REMOTE_PROVIDER RCLONE_CONFIG_REMOTE_ENDPOINT RCLONE_CONFIG_REMOTE_ACCESS_KEY_ID
  RCLONE_CONFIG_REMOTE_SECRET_ACCESS_KEY BACKUP_BUCKET` (owner fills them in Railway).
- Produces: objects `remote:$BACKUP_BUCKET/classquiz-YYYYMMDD-HHMMSS.sql.gz.age`, newest 14 kept.

- [ ] **Step 1: Write the failing test script** `test_backup.sh` (plain bash, stubs `mariadb-dump`, `age` and
  `rclone` as functions on `PATH` in a temp dir). Cases:
  1. success with 16 existing objects → one upload named `classquiz-<14 digits+dash>.sql.gz.age`, exactly the 3
     oldest deleted (16 + 1 − 14), exit 0;
  2. `rclone copyto` fails → exit non-zero, **no** `rclone deletefile` call;
  3. `mariadb-dump` fails → exit non-zero, no upload, no delete;
  4. `BACKUP_AGE_RECIPIENT` empty → exit non-zero before dumping.
- [ ] **Step 2: Run it, expect FAIL** (`bash deploy/railway/backup/test_backup.sh` → "backup.sh not found").
- [ ] **Step 3: Implement `backup.sh`** with `set -euo pipefail`: dump with `--single-transaction --routines
  --triggers` | `gzip` | `age -r "$BACKUP_AGE_RECIPIENT"` to a temp file, `rclone copyto` it, then list
  `classquiz-*.sql.gz.age`, sort by name, delete all but the newest 14. Never print variable values.
- [ ] **Step 4: Run the test, expect PASS** (all 4 cases).
- [ ] **Step 5: `RESTORE.md`:** download one object, `age -d -i key.txt | gunzip | mariadb` into the **staging**
  database, then check row counts of `students`, `attendance`, `run_answers` against production's. The drill is
  done by Claude #2 and the owner during B32 and its result recorded in this task's Notes.
- [ ] **Step 6: Commit** `deploy: nightly encrypted off-site backups with a restore guide`.

---

### Task B31: Load scenarios for a full hall

**Agent:** Claude #2 · **Branch:** `backend` · **Wave:** 1

**Files:**
- Create: `load/hall.js`
- Modify: `load/seed.sql`, `load/cleanup.sql` (a quiz with 2 laps × 10 questions, 20 s each, on the seeded lecture)
- Create: `load/README.md`
- Create: `deploy/railway/STAGING.md` (how to create the Railway `staging` environment: same services, own
  database, `SPRING_PROFILES_ACTIVE=prod,dev`, its own domain, never real data)

**Interfaces:**
- Consumes: existing `load/checkin.js` setup (`/api/dev/test-login`, seeded course/venue/students), `GET /health` (B29).
- Produces: `k6 run -e BASE_URL=… load/hall.js` with scenarios `streams`, `checkin`, `answers` and thresholds
  that encode the Global Constraints. B32 runs it.

- [ ] **Step 1: Seed.** Extend `seed.sql` / `cleanup.sql` with the quiz; check locally:
  `mariadb … < load/seed.sql` then `< load/cleanup.sql` leaves no `load-%` rows.
- [ ] **Step 2: Scenarios in `hall.js`:**
  - `streams`: 500 VUs, each gets a stream ticket and holds `GET /quiz-runs/{id}/events?ticket=…` open
    (`timeout: "3600s"`, `responseType: "none"`) for the whole test; plus 1 lecturer `/live` stream.
  - `checkin`: the existing 500-in-120 s flow.
  - `answers`: after check-in, each student fetches lap 1; the lead VU unlocks laps; for each of the 10
    questions every student posts its answer at a random moment within a 10 s window aligned to the question
    start, then lap 2 the same.
  - Thresholds: `http_req_duration{name:checkin}` and `{name:answer}` and `{name:lap}` `p(95)<500`;
    `http_req_failed: rate==0`; a `streams_dropped` counter `count==0`.
- [ ] **Step 3: Dry run locally at 50 students** (`-e STUDENTS=50`) against the dev stack; all thresholds
  evaluated (pass or fail is fine on a laptop); cleanup leaves no rows.
- [ ] **Step 4: Write `load/README.md` and `STAGING.md`.** Commit `load: full-hall k6 scenarios and the staging guide`.

---

### Task F49: Scrubbed web error tracking and jittered stream reconnects

**Agent:** Codex #3 · **Branch:** `frontend` (`Frontend/`) · **Wave:** 1

**Files:**
- Create: `src/observability/sentry.ts`, `src/observability/sentry.test.ts`
- Modify: `src/main.tsx` (call `initSentry()` before render)
- Modify: `src/api/play.ts` (replace `RECONNECT_DELAYS_MS` with `reconnectDelay`), `src/api/lecture.ts` (use it)
- Modify: `src/api/play.test.ts`, `src/api/lecture.test.ts`
- Modify: `package.json`, `pnpm-lock.yaml` (`@sentry/browser`, exact version)
- Modify: `deploy/railway/Caddyfile` (CSP `connect-src 'self' https://*.ingest.sentry.io https://*.ingest.de.sentry.io`)
- Modify: `.env.example` (`VITE_SENTRY_DSN=` empty)

**Interfaces:**
- Produces: `reconnectDelay(failures: number, random?: () => number): number` in `src/api/play.ts`.
- Produces: `initSentry(dsn?: string): boolean` and `scrubEvent(event: ErrorEvent): ErrorEvent` in
  `src/observability/sentry.ts`.

- [ ] **Step 1: Write the failing reconnect tests** in `play.test.ts`:

```ts
expect(reconnectDelay(0, () => 0)).toBe(250);      // routine drop: 0.25–3 s
expect(reconnectDelay(0, () => 1)).toBe(3000);
expect(reconnectDelay(1, () => 0)).toBe(1000);     // then 2^n s × (0.5–1), capped at 30 s
expect(reconnectDelay(1, () => 1)).toBe(2000);
expect(reconnectDelay(5, () => 1)).toBe(30000);
expect(reconnectDelay(10, () => 0)).toBe(15000);
```

  Update the existing stream tests that assumed the fixed delays to pass a fixed `random`.
- [ ] **Step 2: Run, expect FAIL.** `pnpm test -- play`
- [ ] **Step 3: Implement** `failures === 0 ? 250 + random() * 2750 : Math.min(30000, 1000 * 2 ** failures) * (0.5 + random() / 2)`,
  rounded to whole ms; use it in both stream clients. Run, expect PASS.
- [ ] **Step 4: Write the failing scrub tests** in `sentry.test.ts`: an event with `user`, `request`
  (url with `?code=123456&ticket=abc`, cookies, headers, data), `extra`, and breadcrumbs of category `fetch`
  (data.url with a query), `console` and `ui.click` → after `scrubEvent`: no `user`, request url has no query
  and digit-only path segments become `{id}`, no cookies/headers/data, no `extra`, `console` breadcrumbs removed,
  fetch breadcrumb url has no query, `ui.click` kept without `message`.
- [ ] **Step 5: Implement** `initSentry(dsn = import.meta.env.VITE_SENTRY_DSN)`: returns `false` and does nothing
  when `dsn` is empty; otherwise `Sentry.init({ dsn, sendDefaultPii: false, tracesSampleRate: 0,
  beforeSend: scrubEvent, beforeBreadcrumb })`. Test `initSentry("")` returns false. Run, expect PASS.
- [ ] **Step 6: CSP + env example**, then `pnpm test && pnpm build` → pass. Commit
  `web: scrubbed error tracking and jittered stream reconnects`.

---

### Task F50: App-shell service worker and answer resend on reconnect

**Agent:** Codex #3 (or #4) · **Branch:** `frontend` · **Wave:** 2 (after F49: shares `package.json`)

**Files:**
- Modify: `package.json`, `pnpm-lock.yaml` (`vite-plugin-pwa`, exact version), `vite.config.ts`
- Create: `src/hooks/useResendOnReconnect.ts`, `src/hooks/useResendOnReconnect.test.ts`
- Modify: `src/QuizPlay.tsx` (call the hook with the existing answer queue's flush)
- Modify: `index.html` only if the manifest link is missing

**Interfaces:**
- Consumes: the answer queue already in `QuizPlay.tsx` (`queue.current.pending()` / `remove()`) and its send path.
- Produces: `useResendOnReconnect(flush: () => void): void`.

- [ ] **Step 1: Write the failing hook test:** render a component using the hook with a spy; dispatch
  `window` `online` → spy called once; set `document.visibilityState` to `visible` and dispatch
  `visibilitychange` → called again; `hidden` → not called; after unmount, events don't call it.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement the hook;** in `QuizPlay.tsx` pass the function that sends `queue.current.pending()`.
  Run, expect PASS.
- [ ] **Step 4: Service worker:** `VitePWA({ registerType: "autoUpdate", workbox: { navigateFallback: "/index.html",
  navigateFallbackDenylist: [/^\/api\//], globPatterns: ["**/*.{js,css,html,svg,png,woff2}"] } })`. Never cache
  `/api/`. A new version activates on the next load, not mid-quiz (`skipWaiting: false`).
- [ ] **Step 5: Check:** `pnpm build` lists `sw.js`; `pnpm preview`, load `/`, go offline in DevTools, reload →
  the app shell renders and shows the existing "Can't reach ClassQuiz" message. `pnpm test` passes.
  Commit `web: cache the app shell and resend queued answers on reconnect`.

---

### Task B32: Load run on staging, tuning and report

**Agent:** Claude #2 · **Branch:** `backend` · **Wave:** 2 (after B29, B31 are committed and deployed to staging)

**Files:**
- Create: `load/REPORT-2026-12.md`
- Modify (only if the numbers call for it): `src/main/resources/application-prod.properties` (pool size),
  `Dockerfile` (`JAVA_TOOL_OPTIONS`), new `src/main/resources/db/migration/V16__load_indexes.sql`,
  `src/main/java/com/quiz/quiz/RankingService.java` + `src/test/java/com/quiz/quiz/RankingServiceTest.java` (new)
- Modify: `deploy/railway/README.md` (final sizes)

- [ ] **Step 1: Baseline.** Staging sized backend 2 vCPU / 2 GB, MariaDB 1 vCPU / 1 GB
  (`innodb_buffer_pool_size=512M`). Seed, run `k6 run -e BASE_URL=https://<staging> load/hall.js`, record p50/p95/p99
  per scenario, CPU, memory, Hikari pending connections (from `:8081/actuator/prometheus`), errors. Cleanup.
- [ ] **Step 2: Hot-query check.** `EXPLAIN` the check-in insert path, `targets()`, `insertAnswer`, and the two
  ranking queries; any full scan of `run_answers`, `served_questions` or `attendance` → index in `V16`.
- [ ] **Step 3: Leaderboard decision.** Only if `answer` p95 ≥ 500 ms **and** ranking queries are > 30 % of DB
  time: keep per-run running totals in memory (updated in `changed(runId)` from the inserted answer, rebuilt from
  the DB on a cache miss). Test first: `RankingServiceTest` asserts the incremental board equals a full rebuild
  after 1,000 random answers across 50 students, including ties on correct count broken by time.
- [ ] **Step 4: Re-run** after each change; stop when the Global Constraints pass. Try the cheapest change first
  (pool size, then index, then running totals, then size up).
- [ ] **Step 5: Restore drill** from B30's `RESTORE.md` into staging; record the result in B30's Notes.
- [ ] **Step 6: Report** in `load/REPORT-2026-12.md`: sizes, every run's numbers, what changed, projected monthly
  cost (must be ≤ $40). `./mvnw -q verify` passes. Commit `load: full-hall report and tuning`.

---

## Owner steps (not agent tasks)

| When | Step |
| --- | --- |
| Before wave 1 ends | Create a Sentry org (EU region), projects `classquiz-api` and `classquiz-web`; put the DSNs in Railway (`SENTRY_DSN` on `backend`, `VITE_SENTRY_DSN` as a build variable on `web`) |
| Before B30 is deployed | Create an R2 or B2 bucket and an access key; run `age-keygen` on your own computer, keep the private key offline (USB + password manager), give the agent only the public `age1…` recipient |
| Before B32 | Create the Railway `staging` environment following `deploy/railway/STAGING.md` |
| Any time | Uptime monitor on `https://classquiz.up.railway.app/api/health` (after B29 is live); Google Auth Platform → Publish app; paid AI key; Railway spending limits soft $30 / hard $40 |
