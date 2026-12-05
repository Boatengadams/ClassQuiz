# ClassQuiz – HANDOFF (read this first in any new account or session)

Written 5 Dec 2026, when the owner moved to a different Claude Pro account. A new Claude account can't see the
previous chats, memory, or Claude Docs (they're private to the old account). **Everything needed to continue is in
this repo.** Read in this order: this file → `AGENTS.md` → `CLASSQUIZ_BUILD.md` → `PROGRESS.md` →
`Frontend/TASKS.md` → `backend_DB/TASKS.md`.

---------------------------------------------------------------------------------------------------------------

## 1. Where we are (one paragraph)

The **web version of ClassQuiz is finished and verified.** All 25 build tasks are done (B1–B11 on `backend`,
F1–F12 plus F1b and F1c on `frontend`). There are 241 backend tests and 189 frontend tests, an end-to-end test of
a full lecture, and a 500-student check-in load test. CI is **green on both branches** (backend run #4 and
frontend run #4), with tests, Gitleaks v3, and an OWASP Dependency-Check where every CVE is fixed and one false
positive is suppressed. Everything is pushed to GitHub (`Boatengadams/ClassQuiz`).
**What's left is real-world rollout (section 6), then the next phase, the Expo app (section 7).**

---------------------------------------------------------------------------------------------------------------

## 2. What ClassQuiz is

A lecture-room attendance and quiz system for a university in Ghana.
1. A lecturer or admin loads each course's register: **name, ref ID, index number** (CSV or manual).
2. The first time, a student uses **Continue with Google** (openid only) and links the account with
   **index + ref number**, accepts the consent notice, and registers a **passkey**. After that, sign-in is
   automatic.
3. In a lecture, the lecturer opens a session and shows **one code**. The student types the code and their
   **index**, and the browser sends its location. The server checks it, records attendance, and **lap 1 of the
   quiz loads**.
4. The quiz has **per-student randomised order** (on/off per quiz) and an optional **nCx pool** (x of n questions
   per student per lap). Laps are unlocked by the lecturer. Answer time is measured on the server. The lecturer
   gets a live headcount and a flag list.
5. AI drafts questions scoped to the course and framed around **real-world business problems**. The lecturer
   approves them.
6. Attendance is exported (CSV/XLSX) for the allowance office. There are no payments.

---------------------------------------------------------------------------------------------------------------

## 3. Repo, branches and machine

```
~/Desktop/ClassQuiz/          Git repo, branch `frontend` (owner pushes)
├── HANDOFF.md  AGENTS.md  CLAUDE.md  CLASSQUIZ_BUILD.md  PROGRESS.md  .github/workflows/frontend.yml
├── Frontend/                 Preact 11 + Vite 8 + TS + Tailwind 4 (AGENTS.md, TASKS.md)
└── backend_DB/               linked Git worktree, branch `backend` (ignored by `frontend`)
                              Spring Boot 4.1 + Java 21 + JdbcTemplate + Flyway + MariaDB
                              (AGENTS.md, TASKS.md, api/openapi.yaml, deploy/, load/)
```
- The two branches are **never merged**. Each is pushed separately: `git push origin frontend` from the
  top-level folder, `git push origin backend` from `backend_DB/`.
- **Machine:** Kali Linux.
    - The default `java` is 25, so always `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64` first.
    - Node 24 and pnpm 10.
    - The dev DB is the Docker container **`classquiz-db`** (MariaDB 11) on **127.0.0.1:3307**. The system
      MariaDB already uses 3306.
- **Run locally:**
  ```sh
  docker start classquiz-db
  cd ~/Desktop/ClassQuiz/backend_DB && set -a; source .env; set +a
  export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
  ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
  cd ~/Desktop/ClassQuiz/Frontend && pnpm dev        # http://localhost:5173
  ```
  The dev lecturer is `lecturer@classquiz.local` / `dev-lecturer-pass-1` (dev seed only).

---------------------------------------------------------------------------------------------------------------

## 4. Working rules (unchanged, also in AGENTS.md)

- **Commits are in the owner's name only.** No `Co-Authored-By`, `Claude-Session` or "Generated with" lines.
  Never change Git identity. **Never push** (the owner pushes). `.claude/settings.json` turns attribution off
  and denies `git push`. Under the new account, check this is still in place.
- **Task lock:** work on one named task at a time, and change only the files that task lists under "May
  change". Anything else → STOP and ask.
- **Never print secrets:** no tokens, cookies, auth responses, passwords or `.env` values. Never read `.env`.
- **The contract first:** `backend_DB/api/openapi.yaml` is the single source of truth. Change it on `backend`,
  then the frontend runs `pnpm gen:api`. It must lint clean
  (`npx --no-install @redocly/cli lint api/openapi.yaml`).
- Tests are needed for every rule and security check. Mode is GATES-ONLY (run phases back to back, stop at
  gates).
- `CLASSQUIZ_BUILD.md` holds the full design (§3), the rules (§4), the process (§5) and all phase prompts (§7).

---------------------------------------------------------------------------------------------------------------

## 5. Decisions already made (don't reopen without the owner)

**Identity and security**
- Lecturers are **invite-only**: an admin issues single-use invites (7 days, one email). The first admin comes
  from `ADMIN_EMAIL` and `ADMIN_INITIAL_PASSWORD`, used only when no admin exists.
- Lecturer login limits: 10 failures per 15 min per (email + IP), then growing delays per email after 20. A
  correct password is never hard-blocked. Parallel guessing is slowed only, and that's accepted.
- Students:
    - Google `openid` scope only, linked on the Google `sub`.
    - Linking needs **index + ref**. A wrong value gives `link_failed` (no hint which).
    - The lockout is **per (index + Google account)** after 3 tries. 10 failures on one index in 24 h raise an
      admin alert.
    - **No contact column** and no one-time code (decided at G2).
    - Passkeys: up to 2. Check-in requires a passkey sign-in.
    - The `cq_oauth` cookie ties the Google return to the browser that started it (login-CSRF fix).
- **The ref ID is write-only**: never returned, logged or audited. Registers are **per course**. Once a student
  is linked, only an admin can change or remove their row, with a reason, and it's audited.
- Access JWT lasts 15 min and is kept in memory. The refresh token rotates and is an HttpOnly cookie. Nothing is
  in `localStorage`.

**Attendance**
- One **static** code per lecture session, with a window of about 10 min (2–60).
- The check-in order is: JWT + passkey → code + window → index matches the link → attempt limit →
  accuracy ≤ 50 m → inside the venue polygon.
- **Flags (never rejections):** accuracy > 30 m, last minute, `same_coordinates` (identical raw lat/lng; kept in
  memory, single instance), `suspicious_accuracy` (< 3 m, or a whole number ≤ 5).
- **Students use mobile data:** campus IP ranges are meaningless, `app.campus-cidrs` stays empty, and the
  **client IP is not stored**.
- Stored data: inside/outside, accuracy, location rounded to 3 dp. Retention is 400 days (`APP_RETENTION_DAYS`).
  Consent is recorded (Ghana Act 843).
- Manual marks (present, absent, excused) need a reason and are audited. **Excused sessions don't count in the
  %.**

**Quiz**
- Served questions are seeded by SHA-256(run:student:lap) with a Fisher–Yates shuffle, take the first x for the
  pool, and are saved in `served_questions` at the first fetch. The client never shuffles.
- Laps unlock in order. Timing is on the server: client times may only lower it, a request gets at most 1.5 s of
  slack, and there's no credit under 300 ms.
- Leaderboard names: classmates see "Kwame A.", the student sees their own full name, lecturers see full names.

**AI**
- Pluggable `QuestionGenerator`: **Gemini by default** (`APP_AI_PROVIDER=gemini|claude`). Model from
  `APP_AI_GEMINI_MODEL` (default `gemini-flash-latest`, API v1beta).
- Caps: 30 per month and 20 attempts per day per lecturer. Uploads are a PDF up to 20 MB (Tika: 20 s timeout,
  200 pages). Options are shuffled before saving. Output is sanitised (OWASP) and saved as **drafts the lecturer
  approves**.
- ⚠ On Gemini's **free tier**, Google may use the lecture material it's sent. Use a paid key or Claude before
  real notes are uploaded.

**Limits and ops**
- Uploads: 2 MB everywhere, and 21 MiB only on `POST /ai/questions`. This is enforced in the app and in Caddy.
- Prod: `SPRING_PROFILES_ACTIVE=prod` **only**, so `/api/dev/test-login` must return **404**.
  `server.forward-headers-strategy=native` is set in prod. Compose sets `SPRING_SQL_INIT_MODE=never` and repeats
  the app's defaults (gemini/30/20/400), so keep those in step.
- CI:
    - The OWASP scan is the `dependency-check-maven` plugin in the `-Psecurity-scan` profile, using the
      `NVD_API_KEY` repo secret, with the NVD data cached monthly.
    - **Suppression:** OpenTelemetry Java, CVE-2026-54285 (a JavaScript-only CVE). It **expires 2027-03-05**, and
      the scan fails again after that date. Recheck it then.
    - Third-party actions are pinned by SHA, and gitleaks-action is on v3.0.0.
- Load test on one laptop: 500 recorded with 0 errors, p95 865 ms at 50 concurrent users and 72 ms at 10. **Rerun
  on the VPS** using a separate test stack (`prod,dev` is needed for test logins, so **never** on the real
  server).

**Environment variables (names only; values live in `backend_DB/.env`, mode 600, git-ignored)**
`DB_URL DB_USER DB_PASSWORD JWT_SECRET ADMIN_EMAIL ADMIN_INITIAL_PASSWORD GOOGLE_CLIENT_ID GOOGLE_CLIENT_SECRET
APP_AI_PROVIDER GEMINI_API_KEY ANTHROPIC_API_KEY APP_AI_GEMINI_MODEL APP_AI_MONTHLY_CAP APP_AI_DAILY_ATTEMPTS
APP_RETENTION_DAYS APP_FRONTEND_ORIGIN APP_CAMPUS_CIDRS(empty) DOMAIN SPRING_PROFILES_ACTIVE`

**External setup**
- Google Cloud project "ClassQuiz": the OAuth consent screen is in **Testing** mode (only listed test users can
  sign in). The client is a Web app, with redirect `http://localhost:8080/api/login/oauth2/code/google`
  (`http://localhost:5173/api/login/oauth2/code/google` is also needed for the full browser flow).
- GitHub repo `Boatengadams/ClassQuiz` has the secret `NVD_API_KEY`.

---------------------------------------------------------------------------------------------------------------

## 6. What's left: rollout checklist (owner does these, the assistant guides)

1. ☐ **Commit authors:** run `git log --format='%an <%ae>' | sort | uniq -c` in both folders. Only the owner
   should appear. A "second author" was mentioned once on `backend` and hasn't been checked yet.
2. ☐ A VPS (2 vCPU, 4 GB RAM) and a domain pointing at it. Tell the assistant the OS.
3. ☐ Deploy, following `backend_DB/README.md` (build the frontend into `deploy/frontend-dist`, then
   `deploy/.env`).
4. ☐ Production `.env`:
    - `SPRING_PROFILES_ACTIVE=prod` only;
    - a new `JWT_SECRET`;
    - a strong admin password;
    - `DOMAIN`.
5. ☐ Run `docker compose up -d --build`, then check that `curl -s -o /dev/null -w '%{http_code}' -X POST
   https://DOMAIN/api/dev/test-login` prints **404**.
6. ☐ Nightly backup cron (`deploy/backup.sh`, keeps 14) plus **one test restore**.
7. ☐ Google: add the production redirect URI `https://DOMAIN/api/login/oauth2/code/google`, then **Publish
   app**.
8. ☐ AI: a paid Gemini key, or `APP_AI_PROVIDER=claude` with `ANTHROPIC_API_KEY`.
9. ☐ Load test on a separate test stack on the VPS (`load/checkin.js`). Target p95 < 500 ms.
10. ☐ Rehearsal with 3–5 real phones: Google → ref → passkey → code + index in the hall → randomised laps →
    unlock → end → XLSX export.
11. ☐ Admin: change the initial password, invite lecturers, and draw the venue outlines.
12. ☐ First real lecture.

Small open items:
- Scan the session QR with a phone.
- After a "changed elsewhere" conflict in the quiz editor, edits are discarded rather than merged.
- The light theme exists but is switched off.
- Two check-in and login checks keep their state in one server's memory (fine for a single VPS).

---------------------------------------------------------------------------------------------------------------

## 7. Next phase (not started): Expo mobile app

React Native + Expo (TypeScript) against the **same** `openapi.yaml`, with `expo-auth-session` (Google),
`react-native-passkey`, `expo-secure-store`, `expo-location`, and **Play Integrity / App Attest**. That last one is
the only real defence against faked GPS. It needs its own build brief in the style of `CLASSQUIZ_BUILD.md`
(design, task lock, phases E1…, gates) before any coding.

---------------------------------------------------------------------------------------------------------------

## 8. How to resume

**Claude Code (on this machine):**
- `claude` → `/login` with the new account. The plugins are installed per Linux user, so they stay.
- Run `/plugin` and check that these are enabled: security-guidance, jdtls-lsp, typescript-lsp, code-review,
  context7, frontend-design, playwright.
- Then: **"Read HANDOFF.md, AGENTS.md, CLASSQUIZ_BUILD.md and PROGRESS.md. The web build is complete; help me
  with rollout item N."**

**Claude chat (claude.ai), as the reviewer and planner:**
- Upload this file and say: **"Continue ClassQuiz from this handoff. You review Claude Code's reports, write
  paste-ready prompts for it, and guide me through rollout."**
- If the chat can connect to this computer, give it access to `~/Desktop/ClassQuiz` so it can read the files
  directly.
- Working style that worked well:
    - The chat checks Claude Code's reports against the files and the contract.
    - It gives paste-ready prompts that name exactly which files are approved.
    - It never edits files while Claude Code is working on them (an earlier overwrite lost B11 once).
    - Secrets go into `.env` with `nano` only, never into chat.
