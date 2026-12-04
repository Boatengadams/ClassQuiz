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
