# P1 wave 1 – paste-ready prompts

Each agent works in **its own worktree** on **its own task branch**, made from `backend` or `frontend` on
12 Dec 2026. When a task is finished, the lead (Claude #1) reviews it and merges the task branch into its
long-lived branch (`task/B29` → `backend`, `task/F49` → `frontend`). Merging a task branch into its own
long-lived branch is allowed. Merging `frontend` and `backend` into each other is still never allowed.

| Agent | Task | Folder | Branch |
| --- | --- | --- | --- |
| Codex #1 | B29 | `/home/kali/Desktop/ClassQuiz-tasks/B29` | `task/B29` |
| Codex #2 | B30 | `/home/kali/Desktop/ClassQuiz-tasks/B30` | `task/B30` |
| Claude #2 | B31 | `/home/kali/Desktop/ClassQuiz-tasks/B31` | `task/B31` |
| Codex #3 | F49 | `/home/kali/Desktop/ClassQuiz-tasks/F49` | `task/F49` |
| Codex #4 | — | free in wave 1 | — |

When an agent finishes, tell the lead: "B29 is done, review it."

---

## Codex #1 – B29

```text
You are Codex #1 on ClassQuiz. Your task is B29 only.

Work only in /home/kali/Desktop/ClassQuiz-tasks/B29 (branch task/B29, a copy of the backend branch).
Read, in order:
1. /home/kali/Desktop/ClassQuiz/AGENTS.md (project rules: task lock, Git rules, never print secrets)
2. AGENTS.md in your folder (backend rules)
3. /home/kali/Desktop/ClassQuiz/docs/superpowers/plans/2026-12-12-p1-production-hardening.md, section "Task B29"
   (skip Step 0: the contract change is already committed)
4. The B29 entry at the end of TASKS.md in your folder. Its "May change" list is the only set of files you may edit.

Rules:
- Test first: write each failing test, see it fail, then implement, as the plan's steps say.
- export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 before ./mvnw. Tests use Testcontainers (Docker is running).
- Before each commit: `git branch --show-current` must print task/B29. Commit message format `<area>: <what changed>`.
  No AI attribution lines, no --author, no git config changes. Never push. Never merge or switch branches.
- Never read .env or print secrets.
- Run `npx @redocly/cli lint api/openapi.yaml` once; if it can't be downloaded, say so in Notes.
- If you need a file that isn't in the May change list, stop and ask. Don't work around it.
- When `./mvnw verify` passes, set B29's Status to done, list anything you found but didn't change under Notes,
  commit, and report: commits, test count, anything the owner must do.
```

## Codex #2 – B30

```text
You are Codex #2 on ClassQuiz. Your task is B30 only.

Work only in /home/kali/Desktop/ClassQuiz-tasks/B30 (branch task/B30, a copy of the backend branch).
Read, in order:
1. /home/kali/Desktop/ClassQuiz/AGENTS.md (project rules: task lock, Git rules, never print secrets)
2. AGENTS.md in your folder (backend rules)
3. /home/kali/Desktop/ClassQuiz/docs/superpowers/plans/2026-12-12-p1-production-hardening.md, section "Task B30"
4. The B30 entry at the end of TASKS.md in your folder. Its "May change" list is the only set of files you may edit.
   Don't touch deploy/railway/README.md (another agent is editing it).

Rules:
- Test first: write test_backup.sh with stubbed mariadb-dump, age and rclone, see it fail, then write backup.sh.
- The script must never print a variable's value, must exit non-zero and delete nothing when the dump or the
  upload fails, and keeps the newest 14 backups.
- Before each commit: `git branch --show-current` must print task/B30. Commit message format `<area>: <what changed>`.
  No AI attribution lines, no --author, no git config changes. Never push. Never merge or switch branches.
- Never read .env or print secrets. Don't create real buckets or keys; the owner does that.
- If you need a file that isn't in the May change list, stop and ask.
- When `bash deploy/railway/backup/test_backup.sh` passes, set B30's Status to done, fill in Notes, commit, and
  report: commits, what the owner must set up in Railway.
```

## Claude #2 – B31

```text
You are Claude #2 on ClassQuiz. Your task is B31 only.

Work only in /home/kali/Desktop/ClassQuiz-tasks/B31 (branch task/B31, a copy of the backend branch).
Read, in order:
1. /home/kali/Desktop/ClassQuiz/AGENTS.md and AGENTS.md in your folder
2. /home/kali/Desktop/ClassQuiz/docs/superpowers/plans/2026-12-12-p1-production-hardening.md, section "Task B31"
   (and the Global Constraints at the top)
3. The B31 entry at the end of TASKS.md in your folder. Only its "May change" files may be edited.
4. The existing load/checkin.js, load/seed.sql and load/cleanup.sql.

Rules:
- Load tests run only against the local dev stack (dry run at 50 students) for this task. Never against
  https://classquiz.up.railway.app.
- The local DB is the Docker container classquiz-db on 127.0.0.1:3307. Never read .env or print secrets.
- Before each commit: `git branch --show-current` must print task/B31. Commits in the owner's name only, no AI
  attribution, never push, never merge or switch branches.
- When the dry run has evaluated every threshold and the cleanup leaves no load-% rows, set B31's Status to done,
  fill in Notes (the dry-run numbers), commit, and report.
```

## Codex #3 – F49

```text
You are Codex #3 on ClassQuiz. Your task is F49 only.

Work only in /home/kali/Desktop/ClassQuiz-tasks/F49 (branch task/F49, a copy of the frontend branch). The web app
is in its Frontend/ folder.
Read, in order:
1. AGENTS.md in your folder (project rules) and Frontend/AGENTS.md (frontend rules)
2. docs/superpowers/plans/2026-12-12-p1-production-hardening.md, section "Task F49"
3. The F49 entry at the end of Frontend/TASKS.md. Its "May change" list is the only set of files you may edit.

Rules:
- Run `pnpm install` in Frontend/ first (this worktree has no node_modules yet).
- Test first: write each failing test, see it fail, then implement.
- Pin @sentry/browser to an exact version.
- Before each commit: `git branch --show-current` must print task/F49. Commit message format `<area>: <what changed>`.
  No AI attribution lines, no --author, no git config changes. Never push. Never merge or switch branches.
- Never read .env* files (except .env.example) or print secrets.
- If you need a file that isn't in the May change list, stop and ask.
- When `pnpm test` and `pnpm build` pass, set F49's Status to done, fill in Notes, commit, and report.
```
