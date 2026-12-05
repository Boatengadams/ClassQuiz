# ClassQuiz build progress

Build brief: `CLASSQUIZ_BUILD.md`. One dated entry per phase, newest last.

---

## 2026-12-04 – P0 Setup

**Repo:** `frontend` at the top level, `backend` in `backend_DB/`. Git identity set. Both `.claude/settings.json`
files turn attribution off and deny `git push` and `git config user.*`. `Frontend/.env.local` exists (its
contents are deny-listed, so they weren't read).

**Tools**

| Tool | State |
| --- | --- |
| JDK 21 | present (`/usr/lib/jvm/java-21-openjdk-amd64`). The default `java` is 25, so set `JAVA_HOME` to 21 for Maven. |
| Docker + Compose | present (Compose 2.40.3); user is in the `docker` group |
| Node + pnpm | Node 24.22 (the brief and `.mise.toml` ask for 22; `mise` is not installed), pnpm 10.34.7 |
| Python 3 | 3.14 |
| jdtls | **installed** 1.63.0 in `~/.local/share/jdtls`, linked in `~/.local/bin`, sha256 checked |
| typescript-language-server | present 6.1.0 + TypeScript 6.0.3 (`~/.npm-global`) |
| k6 | **installed** v2.4.0 in `~/.local/bin`, sha256 checked |
| gitleaks | present (`/usr/bin/gitleaks`) |
| actionlint | **installed** 1.7.12 in `~/.local/bin`, sha256 checked |
| Redocly CLI | via `npx`, not checked until B2 |
| Playwright browsers | not installed yet (F11). Google Chrome is present. |

**Claude Code plugins (user scope):** `security-guidance` and `jdtls-lsp` **installed** now. `typescript-lsp`,
`code-review`, `context7`, `frontend-design` and `playwright` were already installed, as were `superpowers`,
`pr-review-toolkit`, `github` and `commit-commands`. `commit-commands` is not used in this build (§6.3);
commits follow §4.2. The new plugins load after `/reload-plugins` or a restart.

**Services**

- `classquiz-db` (mariadb:11, 11.8 LTS) runs on **`127.0.0.1:3307`**, not 3306: the system MariaDB service
  already listens on `127.0.0.1:3306` and was left alone. It's bound to localhost only.
- `backend_DB/.env` was created (mode 600, git-ignored) with `DB_URL` (port 3307), `DB_USER`, `DB_PASSWORD`, a
  generated `JWT_SECRET` and `APP_FRONTEND_ORIGIN`. It wasn't printed.

**Baseline:** backend `./mvnw -q test` passed with 22 tests, 0 failures, 0 skipped. Frontend `pnpm install` and
`pnpm build` passed. The backend started under `dev` against `classquiz-db`: Flyway applied V1, the seed loaded,
and `/api/sessions/123456/snapshot` returned 200.

**For the user**

- Run `/reload-plugins` (or restart Claude Code) so `security-guidance` and `jdtls-lsp` load.
- Optional: install `mise` to get Node 22 as pinned in `.mise.toml` (Node 24 builds fine).
- Still open from the plugin setup: Context7 sign-in (`/mcp`) and `GITHUB_PERSONAL_ACCESS_TOKEN` for the
  GitHub plugin. Neither is needed for the build.

**Open question for later:** `backend_DB/TASKS.md` has no B11 (deployment, CI, load test). P22 needs one.

---

## 2026-12-04 – P2 F1 Fix known issues and add test tooling (`Frontend/`, branch `frontend`)

**Commits:** `aa184b4` summary: escape HTML in the result download and add CSV helpers with Vitest tests ·
`3d9bcf3` lecturer: neutralise CSV formula cells and draw a real QR code · `da92ca6` docs: record F1 and document
Vitest in the frontend guide.

**Built**

- `downloadQuizSummary` escapes `& < > " '` in the title, date, score, rank and every topic.
- The report CSV export quotes every cell and prefixes cells starting with `= + - @` tab or CR with `'`.
- `SessionQrCode` is a real QR (`lean-qr` 2.7.4) for the app's address, dark on a white quiet zone.
- Vitest 5.1.2 with `pnpm test`.

**Tests:** `pnpm test` 16 passed, 0 failed, 0 skipped. `pnpm build` passed. `tsc --noEmit` reported 0 errors
(the same as before). The QR was decoded with jsQR back to the exact URL (a scratch check, not committed).

**Manual checks for the user**

- Lecturer UI → start a session → scan the QR with a phone. It should open ClassQuiz.
- Finish a quiz titled `<script>alert(1)</script>` and open the downloaded summary: the title shows as text.
- Export a report with a topic `=1+1`: the cell shows `'=1+1` in a spreadsheet.

**Open questions:** none. Details are in F1's Notes in `Frontend/TASKS.md`.

**Next:** P3 – B2 API contract (`backend_DB/`), then STOP at G1 for the user's review.

---

## 2026-12-04 – P3 B2 API contract (`backend_DB/`, branch `backend`)

**Commit:** `61f4066` api: write the full contract for attendance, quiz, AI and reports (on `backend`).

**Built:** `backend_DB/api/openapi.yaml` rewritten as OpenAPI 3.1: 62 operations in 16 tags (lecturer auth,
student Google sign-in + linking, passkeys, admin, courses, register, venues, lecture sessions, check-in,
quizzes, quiz play, quiz control, AI, reports, SSE stream tickets, dev login). No code changed.

**Tests:** no code tests for this phase. `npx @redocly/cli lint` was **not run**: the session's permission
classifier blocked downloading it. A local structural check passed (YAML parses, all `$ref`s resolve, unique
operation IDs, path params declared, 4xx on every operation, no unused components).

**For the user (G1 – STOP)**

- Run `cd backend_DB && npx @redocly/cli lint api/openapi.yaml`, then
  `npx @redocly/cli preview-docs api/openapi.yaml` and review the contract.
- Decisions to confirm and open questions are listed in B2's Notes in `backend_DB/TASKS.md` (SSE tickets,
  index + ref linking, `passkeyVerified`, `not_enrolled`, `quizId` for AI, open lecturer signup, leaderboard
  names, attendance override, pagination).
- `backend_DB/AGENTS.md` has uncommitted edits (Task lock + Added scope sections) that this phase didn't make;
  they were left as they are.

**Next:** P4 – B3 Security, errors and audit, once the contract is approved.

---

## 2026-12-04 – P3 B2 API contract, G1 revision 1 (`backend_DB/`, branch `backend`)

**Commits:** `952eaf0` api: invite-only lecturers, per-course register rows, write-only refs, paging and manual
attendance (on `backend`, with `TASKS.md`) · this commit on `frontend` (`CLASSQUIZ_BUILD.md` §3.3/§3.4 +
`PROGRESS.md`).

**Changed (from the user's G1 review and the security-review finding)**

1. Lecturers by invite only: `POST`/`GET /admin/invites`, `DELETE /admin/invites/{id}`; signup needs the
   invite token + its email (`invite_invalid`). First admin from `ADMIN_EMAIL` + `ADMIN_INITIAL_PASSWORD`.
2. Per-course register rows (`/courses/{courseId}/students/{rowId}`), unique per course on index and ref;
   duplicate codes never reveal other courses. Linking checks index + ref against every row with that index;
   disagreeing rows → `link_failed` + admin `refConflict` list.
3. Lecturers edit only their own courses' rows; a linked student's index/ref only by an admin with a reason.
4. `refId` write-only everywhere (`refSet: true`).
5. Stream tickets bound to caller + stream; 403 on both stream routes.
6. Paging (`limit`/`cursor`) on register rows, check-ins, lecture sessions, admin students, invites.
7. Manual attendance (`POST …/check-ins/manual`, `PUT …/check-ins/{studentId}`), present/absent/excused,
   reason required, audited, shown as manual in exports.
- Leaderboard: classmates see "Kwame A.", own name in full, lecturers full names. G2: no contact column.
- `backend_DB/TASKS.md`: B2 Notes and the Done-when lines of B3, B4 and B7 updated.
- `CLASSQUIZ_BUILD.md` §3.3 (invites, students, register_rows, check_ins status/source) and §3.4 updated.

**Tests:** no code. Local structural check passed (67 operations, 16 tags, all `$ref`s resolve, unique
operation IDs, path params declared, 4xx everywhere, no unused components). `npx @redocly/cli lint` is still
not run here (blocked in this session); please run it.

**Not changed (outside the approved files):** B5's Notes still carry the old G2 question and B5's Done-when
doesn't mention admin-search paging; `CLASSQUIZ_BUILD.md` §3.5 doesn't list `ADMIN_EMAIL` /
`ADMIN_INITIAL_PASSWORD`. `backend_DB/AGENTS.md` still has uncommitted edits not made by this build.

**Next:** STOP at G1 for the user's review of the revised contract; then P4 – B3.

---

## 2026-12-04 – P3 B2 API contract, lint fixes (`backend_DB/`, branch `backend`)

**Commit:** `40f6ffd` api: fix lint errors, add a license and the OAuth callback 400, and add the Redocly config.

**Changed:** all 61 `description` values inside `{ … }` flow mappings are quoted (the user's lint found 6
errors where commas split them into bogus keys; a scan of the parsed file finds no other stray keys).
`info.license` = Proprietary (`identifier: LicenseRef-Proprietary`, which `info-license-strict` needs).
`GET /login/oauth2/code/google` gets a 400 `oauth_state_invalid`. New `backend_DB/redocly.yaml` (extends
`recommended`, `no-server-example.com: off`) and `backend_DB/.redocly.lint-ignore.yaml` (2xx/4xx rules ignored
only for the two Google redirect routes, since Redocly has no per-path rule config).

**Tests:** `npx --no-install @redocly/cli lint api/openapi.yaml` (2.87.0): **0 errors, 0 warnings**, 3 problems
explicitly ignored. Local structural check passed (67 operations, 16 tags).

**For the user (G1 – STOP):** review with `npx @redocly/cli preview-docs api/openapi.yaml` and approve.

**Next:** P4 – B3 Security, errors and audit, once the contract is approved.

---

## 2026-12-04 – P3 B2 API contract: G1 approved (`backend_DB/`, branch `backend`)

**Gates:** **G1 decided** (contract approved with the final changes below). **G2 decided** at G1: no contact
column; students link with index + ref + per-account lockout + passkey. P8 (B5) does not stop for G2 (the
Google OAuth client and `GOOGLE_CLIENT_ID`/`SECRET` are still needed before B5's manual Google test).

**Commits:** `858d86b` api: lock links per index and Google account and alert admins on repeated failures (on
`backend`, with B2's Notes and B5's Notes/Done-when) · this commit on `frontend` (`CLASSQUIZ_BUILD.md` §3.4,
§3.5 and `PROGRESS.md`).

**Changed**

- Link lock keyed on (index number + Google account), 3 tries; unlink clears all locks on the index.
  10 failures on one index in 24 h (any accounts) → audit-log alert + `GET /admin/students?alerts=true`, no
  lock. `StudentAccountStatus` gains `lockedAccounts`, `failedAttempts24h`, `alert`. The Google redirect's
  `#result=link_locked` case is removed.
- Excused sessions left out of the attendance percentage: confirmed.
- B5 Notes: "Decided at G1: no contact column; index + ref + per-account lockout + passkey"; B5 Done-when:
  admin student search is paged. §3.5 lists `ADMIN_EMAIL` and `ADMIN_INITIAL_PASSWORD` (B3).

**Tests:** `npx --no-install @redocly/cli lint api/openapi.yaml`: 0 errors, 0 warnings, 3 explicitly ignored.

**Left as worded:** B5's Done-when line "The link locks after 3 failed attempts" (not in the approved lines);
the contract and B5's Notes say the lock is per index + Google account.

**Next:** P4 – B3 Security, errors and audit.

## P4 – B3 Security, errors and audit (4 Dec 2026)

**Status:** done. **Commits:** `43dc3a2` security: add JWT auth, invite-only lecturer signup, audit log and
error handling (B3) (on `backend`) · this commit on `frontend` (`PROGRESS.md`).

**Built**

- Spring Security 7: stateless JWT resource server (HS256, 15 min), `@PreAuthorize` roles on the lecturer
  routes, CORS only for `APP_FRONTEND_ORIGIN`, CSRF off (bearer API; refresh cookie is `SameSite=Strict`).
- Lecturer auth: invite-only signup, login (BCrypt), rotating refresh cookie `cq_refresh` (stored hashed,
  `Path=/api/auth`, 30 days, reuse revokes the family, 10 s grace for concurrent refreshes), logout, me,
  profile. Admin invites (create / list paged / revoke). First admin from `ADMIN_EMAIL` /
  `ADMIN_INITIAL_PASSWORD`.
- One error shape `{message, code, details}` for every error, including container and Spring status errors.
- Insert-only `audit_log` (DB triggers), per-user Bucket4j rate limits in a bounded Caffeine cache, startup
  check naming every missing env var. `V2__security.sql` (lecturers → email + role, invites,
  refresh_tokens, audit_log).

**Tests:** `./mvnw test`: 72 run, 0 failures (Testcontainers MariaDB 11.4). Code review (medium) run; 5
findings fixed, 3 recorded in B3's Notes.

**Needs you**

- Add `ADMIN_EMAIL` and `ADMIN_INITIAL_PASSWORD` (10+ chars) to `backend_DB/.env`; the app won't start on
  your `quizdb` without them while it has no admin.
- Decide on the login rate-limit lockout risk (B3 Notes).
- `backend_DB/` holds untracked `..env.swp` (a Vim swap file of `.env`), `.classpath`, `.project` and
  `.settings/`. None is committed. Delete the swap file if no editor is open on `.env`.

**Known gap until B8:** the B1 lecturer live stream (`/sessions/{pin}/live`) now needs a bearer token,
which `EventSource` can't send.

**Next:** P5 – F2.

## G3 decided early (4 Dec 2026)

Pluggable AI provider for B9: `QuestionGenerator` with Gemini (default, `GEMINI_API_KEY`,
`app.ai.gemini-model`) and Claude (`claude-haiku-5-5`, `ANTHROPIC_API_KEY`), chosen by `APP_AI_PROVIDER`;
only the chosen key is required. Same prompt rules, cap and `ai_usage`; invalid JSON retried once, then
`ai_bad_output`; at most 2 real Gemini calls in testing. B9 in `backend_DB/TASKS.md` rewritten (its "May change"
now also lists the env check, the `app.ai.*` properties and the contract's AI error code); §3.5 lists
`APP_AI_PROVIDER` and `GEMINI_API_KEY`. B9 Notes record that the Gemini free tier lets Google use the material
sent. The user reports `GEMINI_API_KEY` is in `backend_DB/.env` (not checked). P17 no longer stops for G3.

## B3 follow-up and G3 extras (4 Dec 2026)

**Commits (backend):** `40cbeb4` api: limit failed logins per email and client address, delay instead of
blocking per email · `808cce1` auth: limit failed logins per email and address, slow down instead of blocking
per email · `6d89eb4` git: ignore editor swap files and Eclipse project files · `fc85d8b` auth: group IPv6
client addresses by /64 in the failed-login limit. **Commits (frontend):** `5b87ce1` docs: describe AI
generation as Gemini (default) or Claude via APP_AI_PROVIDER · this commit (`PROGRESS.md`).

- **Login lockout (decided):** the contract changed first. `/auth/login` 429 is now `login_rate_limited`:
  10 failures per (email + client address; IPv6 by /64) in 15 min block that pair only. 20 failures per email
  from any address → each attempt waits 1 s, 2 s, 4 s … (max 30 s) and one `login.alert` audit row; a correct
  password is never refused. Failures only count; a success clears that address's failures. The frontend
  (F2) must handle `login_rate_limited`.
- **Security review of it:** IPv6 grouping added. Open for the user: parallel requests each wait but aren't
  serialised, so many parallel guesses are still possible (see B3 Notes). Before deploying (B11), set
  `server.forward-headers-strategy=native`, or every client behind Caddy shares one address.
- **G3 extras confirmed:** the AI rename and extra B9 files are recorded in B9; every Anthropic-only line in
  `CLASSQUIZ_BUILD.md` (§1 item 6, the diagram, §3.2, G3, P17) now says Gemini (default) or Claude via
  `APP_AI_PROVIDER`.
- **`.gitignore`:** `*.swp`, `*.swo`, `.classpath`, `.project`, `.settings/`.
- **Dev start check:** with the user's `.env` (values not printed) and profile `dev`, the app started in 3.6 s
  and logged "Created the first admin account (id 3) from ADMIN_EMAIL." `POST /api/sessions` without a token →
  401 `unauthenticated`; dev lecturer login → 200 with `cq_refresh` (`Path=/api/auth; Secure; HttpOnly;
  SameSite=Strict`). Server stopped afterwards.

**Tests:** `./mvnw test`: 79 run, 0 failures. Redocly lint: valid, 0 warnings, 3 ignored.

**Next:** P5 – F2.

## P5 – F2 Generated types and secure client (4 Dec 2026)

**Status:** done. **Commits:** `2f641d1` auth: generate API types, keep the access token in memory and sign
lecturers in by invite (F2) · this commit (`PROGRESS.md`).

- `pnpm gen:api` (openapi-typescript 7.13) → `src/api/schema.d.ts`; auth and error types come from it.
- Access token in memory only; `credentials: "include"`; a 401 gets one shared refresh and one retry; a failed
  refresh signs out. Student cookies, late refreshes and unreadable replies are ignored; sign-in waits for a
  pending sign-out.
- Invite-only sign-up at `/signup#invite=<token>` (the admin invite screen must build this link); login
  messages by error code, including `login_rate_limited`.
- **User decisions at F2:** session restore and sign-out listener in `LecturerApp.tsx` approved; the legacy
  PIN-quiz participant token and PIN stay in `sessionStorage` until F3/F4; one line in `StudentEntryFlow.tsx`
  so the landing page restores the lecturer.

**Tests:** `pnpm test`: 44 passed; `tsc --noEmit` and `pnpm build` clean. Browser check against the real
backend (before the review fixes): invite sign-up, reload stays signed in, storage empty, cookie not readable,
sign-out, wrong-password message, login. Code review: 10 findings, 6 fixed, 3 decided by the user, 1 declined.

**Known:** `GET /api/quizzes` is 404 on the current backend (quiz library shows its error state). The test
lecturer `f2-check-…@classquiz.local` is in the dev database.

**Next:** P6 – B4 Courses and student register.

## F1b UI foundation and performance (4 Dec 2026)

**Status:** done. **Commits:** `106319c` style: format Foundation.tsx with oxfmt · `aa735c0` ui: add design
tokens, button sizes and states, modal, toast, skeleton and empty state (F1b) · this commit (`PROGRESS.md`).

- Tokens in `index.css`: space 4–48, radius sm/md/lg/full, shadows sm/md/lg, type scale, dark (default) and
  light (`[data-theme="light"]`, opt-in) colours, motion 120/200/320 ms with one easing, breakpoints 640/1024/1280.
- Button: primary/secondary/ghost/danger × sm/md/lg, hover/press/focus/disabled/loading (keeps width,
  `aria-busy`), ≥ 44 px. New `Modal` (focus trap, Escape, focus return), `ToastRegion`/`ToastItem`,
  `Skeleton`/`SkeletonList`, `EmptyState` with props. Font: Atkinson Hyperlegible Next, self-hosted, swap.
- Only transform/opacity animate; all motion off under reduced motion. Glass blur and card hover lifts removed.

**Measurements** (gzipped JS; Lighthouse mobile, `vite preview`):

| | Before | After |
| --- | --- | --- |
| Student entry route JS (index + StudentEntryFlow + logo chunk) | 21.21 kB | 21.66 kB |
| LecturerApp chunk (lazy) | 13.68 kB | 13.69 kB |
| Global CSS | 8.69 kB | 9.77 kB (+ 34 kB latin woff2, swap) |
| `/` Performance / Accessibility | 99 / 99 | 99 / 99 |
| `/login` Performance / Accessibility | 99 / 100 | 99 / 100 |

**Tests:** `pnpm test`: 54 passed; `tsc --noEmit` and `pnpm build` clean; 360 px: no horizontal scroll.
A first attempt started the page at opacity 0, which made Lighthouse fail with NO_FCP; the page enter now
starts at 0.6.

**Next:** P6 – B4 Courses and student register.

## P6 – B4 Courses and student register (4 Dec 2026)

**Status:** done. **Commits (backend):** `54b73c6` course: add courses and per-course student registers with CSV
import (B4) · this commit (`PROGRESS.md`, frontend).

- V3 migration: `courses` (unique code + term), `students` (one per index number), `register_rows` (unique per
  course on index and on ref, cascade on course delete).
- `/courses` CRUD (a lecturer's own; admin all; another lecturer's course is 404); `course_in_use` hook for B7/B8.
- Register: paged by name (keyset cursor), `q` filter, add/edit/remove with audit; the ref is write-only
  (`refSet: true`) and never audited in clear; linked students' index/ref only by an admin with a reason.
- CSV import: 2 MB (413 with `details.maxBytes`), Tika type check, strict UTF-8, header in any order, 5,000 rows,
  per-row report (`missing_field`, `invalid_*`, `duplicate_in_file`, `duplicate_index`, `duplicate_ref`).

**Tests:** `./mvnw test`: 106 run, 0 failures. Manual check on the dev server: 3-row CSV → 2 imported, 1
`duplicate_in_file`; list without refs; 2.1 MB and 2.5 MB uploads → 413 with `maxBytes`; check course deleted.

**Incident:** during the manual check one admin access token (15-minute lifetime, expired 15:45 UTC) and the
admin email were printed into the session output by a wrong redaction pattern. No password or refresh token was
shown.

**Next:** P7.

## B4 security follow-up, AGENTS rule, F1c (4 Dec 2026)

**Backend commits:** `a92738d`, `08dcef1`, `30319d8`, `bdf9568` (contract) · `b986e49`, `5c3b45f` (register).
- Removing a linked student's row: admin + reason only (`student_linked`, `reason_required`).
- Adding, importing or editing onto a linked index needs the linked ref (`ref_mismatch_linked`,
  `StudentLinks.refMatches`; B5 stores the linked ref's hash on the student record, added to B5's Done-when).
- Security review follow-ups: every attempt on a linked index uses one of 10 per hour per caller (429, so the
  limit can't test refs); wrong refs and refused attempts are audited in their own transaction.
- `./mvnw test`: 112 run, 0 failures.

**Frontend commits:** `5edeff6` (root AGENTS.md: never print secrets) · `a37c35c` F1c.
- F1c: 3.4 kB lossless WebP logo with size attributes, decorative alt, no "Enter text" placeholder, invite note
  instead of the sign-up link. Lighthouse mobile `/` 100/100, `/login` 99/100. `pnpm test` 54 passed.

**Next:** P7.

## P7 – F6 Courses and register screens (4 Dec 2026)

**Status:** done. **Commit:** `5755ce9` courses: lecturer course list, course page and register with CSV import (F6).

- `pnpm gen:api` run first. New `src/api/courses.ts` (all course/register routes, error and skip-reason wording) and
  `src/api/registerCsv.ts` (client-side preview only).
- Screens in `src/lecturer/`: course list (create), course page (edit, delete), register (search, "Show more"
  paging, add/edit/remove with confirmation and a reason field for linked students), CSV import (file, preview of
  the first rows and missing columns, the server's row-by-row report). Loading, empty, error and offline states.
- Built from the F1b parts (Modal, EmptyState, SkeletonList, toasts); lecturer chunk 13.7 → 19.5 kB gzipped.

**Tests:** `pnpm test` 62 passed; `pnpm build` clean. Browser check (headless Chromium against the dev backend,
the MCP browser hung): sign in → Courses → New course → Import the 3-row CSV → report 2 imported / 1
`duplicate_in_file` → add one student → remove one → search → 360 px without horizontal scroll. Fixed from the
screenshots: skip reasons wrap; phone toasts sit above the bottom navigation.

**Next:** P8 – B5 (stops at G2 for the Google OAuth client before the manual Google test).

## P8 – B5 Student Google sign-in, ref linking and passkeys (4–5 Dec 2026)

**Status:** done. **Backend commits:** `0698844` B5 · `a29e836` bind the Google sign-in state to the browser ·
`13239c5` TASKS.

- Google sign-in (scope `openid`, links on `sub`, no email stored), on only when the Google client is configured.
  Linking by index + ref against every register row holding the index; only a hash of the ref is stored on the
  student. 3 failures lock that Google account out of that index; 10 on one index in 24 h raise an admin alert.
  Consent time and notice version stored. Link and failed link audited.
- Passkeys (webauthn4j, user verification required, at most 2), passkey-verified sessions, admin unlink and
  passkey reset (reason + audit, sessions ended), paged admin student search, dev-only `POST /dev/test-login`.
- The real `StudentLinks` bean now reads the student record, so B4's register checks use the stored link.
- Security review fix: the OAuth state is bound to the starting browser (`cq_oauth` cookie), closing a login-CSRF
  that could have linked a student to an attacker's Google account.

**Tests:** `./mvnw test` 133 run, 0 failures (fake Google user and a software passkey in tests).
**G2 manual test (5 Dec):** redirect checked (scope, redirect URI, state/nonce/PKCE, cookie flags) without printing
secrets; Google accepted the client; a real sign-in returned `#result=link_required` with one pending link.

**Next:** P9 – F3.

## P9 – F3 Student sign-in and linking (5 Dec 2026)

**Status:** done. **Commit:** `47ba027` student: Google sign-in, account linking with consent notice and passkeys (F3).

- `/student` sign-in: Continue with Google → (first time) index + ref with the Act 843 notice and consent →
  passkey registration (`@simplewebauthn/browser` 14.0.0) → signed in. Later visits sign in from the refresh cookie;
  a session without a passkey asks for one; "I already set up a passkey" signs in without Google.
- Clear messages for every link and passkey error code (wrong ref, lockout, already linked, expired Google sign-in,
  passkey limit, cancelled prompt). Loading, error and offline states.
- Sign-in chunk 7.15 kB gzipped, loaded only on `/student`.

**Tests:** `pnpm test` 75 passed (13 new); `pnpm build` clean. Headless Chromium + virtual authenticator against the
dev backend (dev test-login student `F3-TEST-1`, a dev-DB leftover): all steps above at 360 px, no horizontal scroll,
no console errors.
**Still to run by hand:** the real Google round trip through `http://localhost:5173` needs
`http://localhost:5173/api/login/oauth2/code/google` added as a redirect URI in Google Cloud.

**Next:** P10 – B6.

## P10 – B6 Venues (5 Dec 2026)

**Status:** done. **Backend commits:** `b8becf8` B6 · `aee605e` TASKS.

- `/venues` CRUD as in the contract: lecturers and admins read, only admins change (audited). `POLYGON` SRID 4326
  with a `SPATIAL INDEX` (migration V5). GeoJSON in and out; outlines checked (closed, 4–500 points, ranges, no
  holes, no self-intersection) with `invalid_polygon` + `details.reason`.
- `VenueService.contains(venueId, lat, lng)` with `ST_Contains`. MariaDB counts the exact edge as inside; pinned by a
  test.

**Tests:** `./mvnw test` 138 run, 0 failures. Manual: a GeoJSON square POSTed to the dev server, read back unchanged,
deleted.

**Next:** P11 – F9.

## P11 – F9 Venue map editor (5 Dec 2026)

**Status:** done. **Commit:** see `git log` (admin: venue map editor with Leaflet and Geoman, GeoJSON save and paste).

- `/admin/venues`: venue list and a Leaflet map (OpenStreetMap) with Geoman to draw, edit, move and remove one outline
  per venue; name field; saved as GeoJSON through the API; server errors shown on the right field (`invalid_polygon`
  reasons, `venue_name_taken`, `venue_in_use`). "Paste GeoJSON instead" for outlines from geojson.io.
- Admin-only: lecturers see a refusal; the API answers them 403.
- Leaflet 1.9.4, Leaflet-Geoman 2.20.8 (lazy admin chunk, 119 kB gzipped); the student entry bundle is unchanged.

**Tests:** `pnpm test` 83 passed (8 new, GeoJSON conversion and paste parsing); `pnpm build` clean. Browser check:
draw → save → reload → still there; lecturer refused; delete; 360 px.

**Next:** P12 – B7.

## P12 – B7 Lecture sessions and check-in (5 Dec 2026)

**Status:** done. **Commits (backend):** `dc98bc4` attendance, `e84b864` TASKS.

- Lecturers (own courses) and admins open a lecture session at a venue (10 min by default, 2–60) and get one
  6-character code, unique among open sessions; close, get and paged list.
- `POST /checkin` runs the six checks in order with their own codes; one insert per student (unique constraint);
  stores only inside/outside, accuracy, location to 3 decimals and IP. Flags (off-campus IP, accuracy > 30 m,
  last minute) are recorded, never shown to students.
- Manual marks and overrides with a required reason, always audited, recorded as `manual`.
- Stream tickets (one-time, 60 s, bound to caller and stream) and the live SSE headcount + flags.

**Tests:** 155 passed (17 new), including 500 students checking in twice at once with no duplicates.
Manual dev check: 422 `gps_accuracy_too_low`, 422 `outside_venue`, 201, 409 `already_checked_in`; SSE count 0 → 1.

**Open points:** `app.campus-cidrs` (unset, so no off-campus flags yet) and proxy IP headers need
`application.properties`, which B7 may not change. Dev DB now also holds course `B7M101`, venue "B7 manual hall"
and one lecture session.

**Next:** P13 – B8.

## P13 – B8 Quiz on the new rules (5 Dec 2026)

**Status:** done. **Commits (backend):** `e7de43a` check-in race fixes (B7 follow-up, approved), `9287c2e` quiz,
`765b7a2` TASKS.

- Quizzes belong to a course: CRUD with optimistic version, lap settings (x of n), approve; a lecture session
  opens with a ready quiz and creates its run with lap 1 unlocked.
- Only checked-in students play. Served questions: seeded per run + student + lap, stored at the first fetch;
  randomise on/off; x of n. Laps unlock in order (`lap_locked`), answers are timed on the server (no credit under
  300 ms) and stored once. Ranking computed from the stored answers: the B1 double count is gone.
- Offline mode removed (V7 drops the unlock/fallback codes and `question_stats`); Jackson 2 defaults removed.
- Student events over SSE (`snapshot`, `lap_unlocked`, `run_ended`, `answers_released`).

**Tests:** 171 passed (13 new for B8, 2 for the B7 races). Manual: two students on the dev server, randomise on,
3 of 5 → different stable orders; restart between answers counted once.

**Approvals used:** B8 changed four attendance files (ticket owner, quiz title, play stream security); the B7 race
fixes after the security review.

**Open points:** OWASP sanitizer (pom locked), the old `/sessions` matchers in `SecurityConfig`. Before V7 ran,
the dev DB's `sessions` and `question_stats` tables were dumped to the scratchpad.

**Next:** P14 – F4.

## B8 follow-up – security review fixes (5 Dec 2026)

**Commits (backend):** `85ee01d`, `a500923` (approved). Client answer times are now allotted inside the server's
measured window per request: a client time may only lower an answer's time, and a request's answers must account
for the window except 1.5 s (or all their question times), so short claims gain at most 1.5 s per request. A
student whose register row was removed shows to classmates as "Student", never by index number. Tests: 178.

## P14 – F4 Code + index check-in (5 Dec 2026)

**Status:** done. **Commit (frontend):** `88264c6`.

- `/` is now check-in: lecture code (set large, like the lecturer's screen), index number and a fresh
  high-accuracy location (15 s timeout) with its accuracy shown in metres; every check-in error code has its own
  message and next step, including blocked location with how to turn it on.
- Success shows "Checked in" with the course and time; a reload finds the running quiz via `/play/current`.
- Lap 1 opens in F5: agreed that F5 may also change `StudentEntryFlow.tsx` to open QuizPlay with the run id.

**Tests:** 112 Vitest (new `checkin.test.ts`), build passes, student entry chunk 4.25 kB gzipped. Manual against
the dev server (DEV101, venue "B7 manual hall"): wrong index, outside the outline (3 tries left), ±87 m
(2 tries left), inside → checked in, reload stays checked in, blocked location, signed out.

**Open points:** `/student` has no link to check-in (SignIn.tsx locked). Dev DB: lecture session 3 on DEV101 (30 min
window) with one check-in for F3-TEST-1.

**Next:** P15 – F5.

## P15 – F5 Quiz play on the new contract (5 Dec 2026)

**Status:** done. **Commit (frontend):** `d9fb82b`.

- QuizPlay plays a run: questions exactly in the server's order, answers `"A"`–`"D"` or `null` with the
  client time, sent in the background and resent until acknowledged (retries never count twice). A reload
  resumes at the first unanswered question.
- Lap unlocks, the end of the run and released answers come from the play events stream (one-time ticket per
  connection, reconnect with 1–15 s backoff); the 4-second `/state` polling is gone.
- Results and review use the contract (`/result`, `/review`): provisional → final after the 15 s grace, rank
  change, accuracy by topic, the student's answer and the correct one with their text.
- Check-in hands over to lap 1 after 2 s (agreed: F5 may change `StudentEntryFlow.tsx` for this).

**Tests:** 131 Vitest (new `play.test.ts`: answer queue, resume, lap choice, messages, SSE reconnect with a fake
EventSource), build passes, student chunk 9.75 kB gzipped. Manual (two students, randomise on): different orders
in both laps, stable across a reload; no `/state` calls during a 9 s wait; lap 2 on both screens 119 ms after the
unlock; final results after the end; review after release; no console errors.

**Open points:** after a run ends, a reload goes to check-in (no link to the last results; CheckIn.tsx locked).
The contract's `/result` text doesn't mention the 15 s grace. Dev DB: quiz 1 now has randomise on; DEV101
sessions 3–6 (6 still open, 30 min) with runs 2–5 ended or live.

**Next:** P16 – F8.

## P16 – F8 Live lecture control (5 Dec 2026)

**Status:** done. **Commit (frontend):** `56a822b`.

- Sessions is now live lecture control: open a lecture (course, room, optional ready quiz, 2–60 minute
  window), project the code (one character per column, sized to the screen) with where to enter it and a local
  countdown, close check-in early (confirmed).
- Headcount vs register, flag count and the flag list (name, index, reasons in words, time, accuracy) arrive on
  the lecture SSE stream (ticket per connection, reconnect with backoff, ends after the last snapshot).
- Quiz controls: unlock the next lap, end the quiz (confirmed), release answers; playing / finished-lap counts.
- The old PIN/QR flow and its 4-second polling are gone from Sessions.

**Tests:** 155 Vitest (new `lecture.test.ts`), build passes (lecturer chunk 22.4 kB gzipped). Manual mini lecture
(1 lecturer + 2 students): 0 → 1 → 2 of 2 within ~2 s, a ±40 m check-in flagged, unlock → lap 2 on both students
in 239 ms, end → release → close → "Lecture finished"; the lecturer page used one stream and no polling.

**Open points:** dead PIN-era code outside `SessionsScreen` (QR, imports, `lean-qr`); manual marks and the
top ten not shown yet. Dev DB: DEV101 sessions 7–8 (closed), runs ended.

**Next:** P17 – B9 (G3 decided).

## P17 – B9 AI question generation (backend) – done 5 Dec 2026

- `POST /ai/questions` drafts questions with the configured provider: Gemini by default, or Claude Haiku 5.5
  with `APP_AI_PROVIDER=claude`. Only that provider's key is required at startup. The source is a topic, notes
  or a PDF (20 MB, type checked by content). The prompt includes the course offering and real-world business
  framing. The reply is validated, cleaned to plain text, retried once, and saved as drafts (`aiGenerated`) after
  the existing questions. `GET /ai/usage`; monthly cap 30 (failures given back); 3 a minute per lecturer.
- Contract: provider-neutral summary, `ai_failed` → `ai_bad_output`; check-ins store no IP; new flags
  `same_coordinates` and `suspicious_accuracy`.
- Approved extras: OWASP cleaning of all lecturer question text, 20 MB AI uploads with per-route 413 limits, the
  old `/sessions` matchers removed, `app.campus-cidrs` left empty (off), the B8 scratchpad dump deleted.

**Tests:** 208 backend tests pass (both generators against a local fake server, the API with a mocked generator,
upload limits over real HTTP, both new flags). Real Gemini calls: 2 of 2 used, both 404, caused by the SDK
calling the `v1` API; fixed by pinning `v1beta` with `gemini-flash-latest`. A third, approved call passed: 4 drafts
over 2 laps in ~30 s, stored as `draft`. The correct letters came back A–D in order (possible follow-up: shuffle).

**Open points:** see TASKS B9 notes (failed generations don't use the cap, the global 21 MB multipart limit, no
Tika time limit, AGENTS.md still mentions storing the IP). The frontend `FLAG_TEXT` needs the two new flags after
`pnpm gen:api`. Dev DB: V8 and V9 applied (the IP column is dropped); quiz 3 "B9 AI check" in DEV101 holds the 4 AI drafts.

**Next:** P18 – F7.

## P18 – F7 Quiz settings and AI scope – done 5 Dec 2026

- The quiz editor works on the contract: a **Randomise questions** switch, **questions per student** for each
  lap (All n, or 1…n−1, with a short explanation), up to 10 laps, an optional topic and explanation per question,
  and whole-quiz saves with optimistic locking (conflict → Reload).
- AI drafts are marked "Draft · not played", with **Approve** per question and **Approve all**; an edited draft
  stays a draft. "Mark as ready" needs an approved question in every lap and x ≤ approved.
- The AI dialog is scoped to the quiz's course, sends one source (topic, notes or PDF ≤ 20 MB), has **Frame around
  real-world business problems** on by default, shows the month's remaining use and explains every AI error code.
- Approved extra: the library and "New quiz" (course picker) moved to the contract as well.

**Tests:** 179 Vitest tests pass (24 new: save body and merge, lap clamping, ready rules, approval, duplicate,
AI form, usage and error texts, paths); `pnpm build` passes. Live on the dev backend: approve one and all, an
edited draft stays a draft, a hand question saved as approved, randomise and "2 of 3" saved; then two students
in a DEV101 lecture each got 2 of lap 1's 3 questions in their own order, the same after a reload, with no
correct option sent. Create and delete a quiz; deleting a quiz with a run is refused with a clear message.

**Open points:** see TASKS F7 notes. No AI generation was run from the UI (the real-call allowance is used).

**Next:** P18b – B9 follow-up, then P19 – B10.

## P18b – B9 follow-up (user decisions on the B9/F7 notes) – done 5 Dec 2026

- AI drafts' options are shuffled on the server before saving; the correct letter follows its option.
- A daily limit of 20 AI generation attempts per lecturer (UTC day), failures included: 429 `ai_daily_limit`.
- `RequestSizeFilter`: every request body limited before parsing, 21 MB on `POST /ai/questions` and 2 MB
  elsewhere (413 `file_too_large` / `request_too_large` with `maxBytes`). B11 now asks for the same limits in Caddy.
- PDFs: at most 200 pages (`ai_source_too_large`) and 20 s to read (`ai_source_unreadable`).
- `backend_DB/AGENTS.md` check-in rules match the new ones (no IP, campus range off, the two new flags).
  `same_coordinates` working within one instance only is noted, not changed.
- Contract first; the frontend regenerated its types and explains the four new error codes.

**Tests:** 226 backend tests pass (new: option shuffle, daily limit with a failed attempt counted, 200/201 pages,
time limit, damaged PDF, request size over real HTTP with and without `Content-Length`); 179 Vitest tests pass.

**Next:** P19 – B10.

## P19 – B10 Reports, exports and retention – done 5 Dec 2026

- `GET /reports/attendance`: per course and date range, CSV or XLSX. A row per student, a column per lecture
  (present / absent / flagged / excused, "(manual)" for manual marks), then attended, absent, excused and the %
  (excused left out). Formula injection neutralised in every text cell. Every export audited.
- `GET /quiz-runs/{runId}/report`: computed from the questions each student was served (per question, topic, lap
  and the ranking).
- Retention purge: daily, clears the location of check-ins older than 400 days (user's choice,
  `APP_RETENTION_DAYS`), keeps the mark; audited. Consent at linking was already done in B5.

**Tests:** 238 backend tests pass (12 new: the sheet, CSV and XLSX read back, the quiz report figures, ranges,
access, audit, the purge). Manual: DEV101's December export downloaded as CSV and XLSX from the dev server, and
the XLSX opened in LibreOffice; the F7 run's report showed both served questions.

**Next:** P20 – F10.

## P20 – F10 Reports and exports – done 5 Dec 2026

- Reports screen: choose a course, then download its attendance (Excel or CSV, any period up to 366 days) or
  review a quiz run's report (topics, laps, questions with picks, ranking with full names).
- Replaces the old PIN-based report. Downloads go through a new signed-in file request.

**Tests:** 189 frontend tests pass (10 new). Manual: real XLSX download opened in LibreOffice; a two-student run
with a timeout showed the right figures; 360 px has no horizontal scroll.

**Next:** P21 – F11.

## P21 – F11 End-to-end tests – done 5 Dec 2026

- `pnpm e2e` (Playwright, headless Chrome) runs a whole lecture against the real backend in about a minute:
  - open check-in with a two-lap quiz;
  - one student refused outside the room, one checked in and flagged;
  - headcount and flag on the lecturer's screen;
  - lap 1 played and survives a reload;
  - lap 2 unlocked and played, the quiz ended, final results shown.
- It uses the hand-made dev data (DEV101, two linked test students), configurable by env vars. A backend e2e seed
  would make it work on a fresh database.

**Tests:** e2e passed three runs in a row and failed when a message was broken on purpose (reverted). 189 unit
tests still pass.

**Next:** P22 – B11.

## P22 – B11 Deployment, CI and load test – done 5 Dec 2026

- Deployment for one VPS: Docker Compose runs MariaDB 11.4, the API (non-root, Java 21 JRE, `prod` profile) and
  Caddy (HTTPS, the web app, `/api` with SSE unbuffered, 21 MiB / 2 MiB body limits). Nightly backups keep 14.
- The prod profile trusts `X-Forwarded-For` only from the proxy, with a test (2 new files, approved).
- Backend CI: `./mvnw verify`, Gitleaks and OWASP Dependency-Check (CVSS 7 or higher fails; needs the secret
  `NVD_API_KEY`).
- k6 load test with 500 fake students (local and test stacks only).

**Tests:** 241 backend tests pass. The whole stack ran locally over HTTPS. Load test: all 500 recorded once with
0 errors. **p95 was 865 ms at 50 at a time (fails the 500 ms target) and 72 ms at 10 at a time**, all on one
laptop running everything. Rerun on the real VPS.

**Next:** P23 – F12.

## P23 – F12 Frontend CI – done 5 Dec 2026

- `.github/workflows/frontend.yml`: on every push and pull request to `frontend`, it runs the tests and the build,
  uploads `dist` as an artifact, and runs Gitleaks. The Playwright end-to-end job is started by hand. It starts
  the backend branch against a fresh MariaDB and adds its own course, venue and students.
- Third-party actions are pinned to commit SHAs in both workflows (after a security review flagged the backend
  workflow).

**Tests:** actionlint passes on both workflows. The end-to-end job's setup was rehearsed locally on a fresh
database and the whole lecture passed. GitHub runs happen once the branches are pushed.

**Next:** the formatting-only `LecturerApp.tsx` commit, then the G5 final report.

## B11 follow-up – Dependency-Check through Maven – done 5 Dec 2026

- The Docker Dependency-Check action failed in CI ("JAVA_HOME is not defined correctly"). It is now the
  `dependency-check-maven` 13.0.0 plugin, used only with `-Psecurity-scan`. It fails on CVSS 7 or higher and writes
  an HTML report. The NVD key comes from `NVD_API_KEY`, and the NVD data is cached by month in CI.
- **Tests:** actionlint passes. `./mvnw verify` still passes and doesn't run the scan. A local run of the goal
  without NVD data resolved the plugin and stopped only at "database does not exist", as expected.

## B11 follow-up – scanned CVEs fixed by upgrades – done 5 Dec 2026

- Kotlin 2.4.21 for everything through `kotlin-bom` (CVE-2026-53914). The stray `kotlin-stdlib-common` 1.9.10
  from google-genai → okhttp → okio is excluded.
- Tika 3.3.3 (CVE-2026-66755), which brings PDFBox and xmpbox 3.0.8 (CVE-2026-33929).
- opentelemetry-api (CVE-2026-54285) is a false positive: the CVE is in opentelemetry-js, and no Java release can
  clear NVD's match. It is the only suppression, with a reason and expiry 2027-03-05.
- Both workflows use GitHub's current action majors (Node 24). The pinned gitleaks-action v2 still runs on
  Node 20.
- **Tests:** `./mvnw verify` passes (241, including the PDF/Tika and 20 MB tests). actionlint passes. The scan
  runs in CI (no local NVD data).
