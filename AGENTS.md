# ClassQuiz

ClassQuiz is a lecture-room attendance and quiz system. Students check in to a lecture with the lecturer's
code, their index number and their location, then play a short quiz the lecturer made (by hand or with AI).
Attendance is recorded and exported for the allowance office. ClassQuiz does not handle payments.

The full plan, including the library list and the reasons behind it, is in the doc
"Attendance System – Skills, Plugins and Tooling Analysis":
https://claude.ai/artifact/MRGpyh1jQzWFCLySdUf1jK

## Folder and branch layout

This folder is one Git repository with two long-lived branches. They are never merged.

| Folder | Branch | What it holds | Its own rules |
| --- | --- | --- | --- |
| `./` (this folder) and `Frontend/` | `frontend` | Preact web app | `Frontend/AGENTS.md` |
| `backend_DB/` | `backend` (a linked Git worktree) | Spring Boot API + MariaDB schema | `backend_DB/AGENTS.md` |

- `backend_DB/` is ignored by the `frontend` branch (see `.gitignore`). It is a separate checkout of the
  `backend` branch, not part of this branch's files.
- Run Git commands from inside the folder whose code you changed. Committing inside `backend_DB/`
  commits to `backend`, and committing anywhere else commits to `frontend`.
- Before committing, run `git branch --show-current` and confirm it is the branch you expect.
- Never run `git checkout` or `git switch` to move between `frontend` and `backend`. Each folder stays on its
  own branch. Never merge or rebase one of these branches onto the other.

## Git rules (both branches)

- Commit freely: small commits, one logical change each, with tests passing.
- Commits are made **in the user's name only**. Never add `Co-Authored-By`, `Claude-Session`,
  "Generated with Claude Code" or any other AI attribution line to a commit message or PR description.
  `.claude/settings.json` turns attribution off as well.
- Never change Git identity (`git config user.name` / `user.email`) and never pass `--author`.
- **Never push.** The user pushes each branch themselves.
- Never rewrite published history (`push --force`, `rebase` of pushed commits, `reset --hard` on pushed work).
- Never commit secrets or `.env*` files (except `.env.example`), `node_modules/`, `dist/`, `target/`, `.idea/`
  or log files.
- Never print tokens, cookies, auth responses, passwords or .env values. When a command returns them, pipe it
  through jq and keep only non-secret fields, or redirect to /dev/null and check the HTTP status only.
- Commit message format: `<area>: <what changed>` in the imperative, for example
  `checkin: reject GPS accuracy above 50 m` or `auth: rotate refresh tokens`.

## The API contract

`backend_DB/api/openapi.yaml` is the single source of truth for every route, request and response.

1. Change `openapi.yaml` first, in a commit on `backend`.
2. Implement the backend to match it, with tests.
3. Regenerate the frontend types from it (`pnpm gen:api` in `Frontend/`, once added) and update the screens,
   in a commit on `frontend`.

Never invent a route or field on one side only. If the frontend needs something the contract doesn't have,
add it to the contract first.

Shared conventions:
- All routes live under `/api`. The Vite dev server proxies `/api` to `http://localhost:8080`.
- JSON field names are camelCase. Times are ISO-8601 UTC strings. IDs are strings in JSON.
- Errors are `{ "message": string, "code": string, "details"?: object }` with a stable, lower_snake_case `code`
  (for example `session_ended`, `gps_accuracy_too_low`). The frontend's `ApiError` reads exactly this shape.
- Quiz answers are sent as the option letter `"A"`–`"D"`, or `null` for a timeout.

## Agreed decisions

- **Scope now:** connect the quiz flow and build attendance in parallel.
- **Backend:** Java 21, Spring Boot 4.1.x, `JdbcTemplate` (no JPA), Flyway migrations, MariaDB 11 LTS.
- **Frontend:** Preact + Vite + TypeScript + Tailwind 4, web first. Expo mobile app later.
- **Lecturer sign-in:** email + password (BCrypt), Google later.
- **Student sign-in:** Google account linked to the CSV register (index number + ref number + one-time code),
  then a passkey, with up to 2 devices.
- **Check-in:** static lecturer code, ~10-minute window, venue polygon + GPS accuracy ≤ 50 m,
  per-student attempt limit, live headcount, flag list for suspicious check-ins.
- **Quiz:** AI questions on Claude Haiku, approved by the lecturer, with a monthly cap per lecturer.
  Quiz scores are kept separate from attendance. Only checked-in students can join the quiz.
- **Offline mode is dropped:** no encrypted laps, no unlock/fallback codes and no placeholder keys.
  Laps are unlocked on the server.
- **Data protection:** Ghana Data Protection Act (Act 843). Store only the inside/outside result, accuracy and
  a rounded location (3 decimals). Show a consent notice at account linking.

## Added scope (4 Dec 2026)

- **Register:** each course's student list holds name, ref ID and index number (CSV import or manual).
- **Sign-in:** the first time, a student continues with Google and links the account with their **ref number**.
  After that sign-in is automatic, and each session asks only for the **index number**.
- **One code per lecture:** the lecturer's code + the student's index number records attendance (with all the
  check-in checks). Lap 1 of that lecture's quiz then loads.
- **Randomisation:** a per-quiz setting the lecturer switches on or off. When on, each student gets their own
  question order within each lap, stable across reloads (seeded from session + student).
- **Question pool (nCx):** optional per-lap setting: each student gets x questions drawn from the lap's n,
  also seeded per student.
- **AI scope:** generation uses the course offering's content and frames questions around real-world business
  situations or problems.

## Task lock (both branches)

Work is split into numbered tasks in `Frontend/TASKS.md` (F1, F2, …) and `backend_DB/TASKS.md` (B1, B2, …).
Every prompt names exactly one task. While working on it:

1. **Do only the assigned task.** Don't start, finish or "improve" any other task, even one that looks related
   or quick.
2. **Touch only the files that task lists under "May change".** Every other file is locked: don't edit,
   rename, move, delete, reformat or "tidy" it.
3. **No unrequested changes:** no dependency upgrades, refactors, renames, style changes or new features beyond
   the task's "Done when" list.
4. **If you can't finish without touching a locked file, or the task conflicts with these rules, stop.**
   Explain what you need and why, and wait for approval. Don't work around the lock.
5. When the task is done, change only that task's `Status` line in `TASKS.md` to `done` and list anything you
   found but did not change under that task's `Notes`.
6. Don't begin the next task until the user names it.

## Testing (both branches)

Every endpoint, business rule and security check gets a test. All tests must pass before a commit.
Pure styling changes need no tests.

## When unsure

Ask the user rather than guessing about anything that changes the contract, the database schema,
security behaviour or what data is stored about students.
