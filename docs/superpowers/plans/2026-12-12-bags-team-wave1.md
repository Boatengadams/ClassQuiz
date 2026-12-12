# BAGS team task: finish ClassQuiz P1 wave 1 (B29, F49, B31)

You are a team working on ClassQuiz. Finish **three tasks** that other agents started and stopped. Their unfinished
work is already on disk in each task's own folder. **Continue from it; don't start over or throw it away.**

## Read first (everyone)
1. `/home/kali/Desktop/ClassQuiz/AGENTS.md`: project rules (task lock, Git rules, never print secrets).
2. `/home/kali/Desktop/ClassQuiz/docs/superpowers/plans/2026-12-12-p1-production-hardening.md`: the plan.
   Read "Global Constraints", "Review Focus" and your task's section.
3. Your task's entry in its `TASKS.md` (the paths are below). **Its "May change" list is the only set of files you
   may edit.**

## The three tasks

| Task | Folder (work ONLY here) | Branch | Task entry | What is already there |
| --- | --- | --- | --- | --- |
| **B29** Operations: health route, graceful shutdown, JSON logs, scrubbed Sentry, private metrics | `/home/kali/Desktop/ClassQuiz-tasks/B29` | `task/B29` | `TASKS.md` (B29, at the end) | 3 new test files written (`HealthApiTest`, `SentryScrubberTest`, `StreamShutdownTest`); no production code yet. The contract change (`GET /health`) is already committed. |
| **F49** Web error tracking and jittered reconnects | `/home/kali/Desktop/ClassQuiz-tasks/F49` (app in `Frontend/`) | `task/F49` | `Frontend/TASKS.md` (F49, at the end) | Nearly done: `reconnectDelay`, `src/observability/sentry.ts`, CSP and env changes are written. Check, test, finish. |
| **B31** Full-hall k6 load scenarios and staging guide | `/home/kali/Desktop/ClassQuiz-tasks/B31` | `task/B31` | `TASKS.md` (B31, at the end) | `load/hall.js` started; `seed.sql` / `cleanup.sql` edited. `load/README.md` and `deploy/railway/STAGING.md` not written yet. |

## Who does what (for the login in charge)
- One builder per task, and a second login per task as its reviewer. The reviewer checks the work against the
  task's "Done when" list, its "May change" list and the plan, before it's marked done. Spare logins only review;
  they don't edit.
- **No two logins edit the same folder at the same time.** Nobody edits `/home/kali/Desktop/ClassQuiz` or
  `/home/kali/Desktop/ClassQuiz/backend_DB` (the long-lived branches). The lead session merges finished work.
- Don't start any other task (not F50, B32 or anything in P2). Stop when these three are done.

## Rules for every login
- Test first: write or finish the failing test, see it fail, then implement.
- Backend: `export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64` before `./mvnw`. The tests use Testcontainers, and
  Docker is running. Done means `./mvnw verify` passes.
- Frontend: run `pnpm install` in `Frontend/` first. Done means `pnpm test` and `pnpm build` both pass.
- B31: load tests run **only against the local dev stack** (dry run at 50 students). **Never against
  https://classquiz.up.railway.app.** The local DB is the Docker container `classquiz-db` on 127.0.0.1:3307.
- **Never read `.env` files and never print secrets** (tokens, passwords, cookies, keys).
- Git:
  - Before each commit, `git branch --show-current` must print the task's own branch.
  - Commit message format: `<area>: <what changed>`.
  - Commits are in the owner's name only: no `Co-Authored-By`, no AI attribution lines, no `--author`, no
    `git config` changes.
  - **Never push. Never merge, rebase, check out or switch branches.**
- If a task needs a file that isn't in its "May change" list, **stop that task**, write down why, and go on with the
  others. Don't work around the lock.
- When a task is done: set its `Status:` line to `done`, add what you found but didn't change under `Notes:`
  (with the test counts), and commit it on its branch.

## Final report (from the login in charge)
For each task: done or stopped, commits (hash and message), test results, anything the owner must do, and any
locked file that blocked it.
