# ClassQuiz frontend

Preact web app for students, lecturers and admins. Branch: `frontend`.
Project-wide rules (branches, Git, API contract, agreed decisions) are in `../AGENTS.md`. Read it first.

## Stack

- Preact 11 with `preact/compat`. Imports from `"react"` resolve to Preact through the `tsconfig.json` paths.
  Keep it that way, and don't add React itself.
- Vite 8, TypeScript (strict), Tailwind CSS 4 via `@tailwindcss/vite`, pnpm 10, Node 22 (`.mise.toml`).
- No state library: use component state and `@preact/signals` where state is shared.
- Vitest for unit tests (`src/**/*.test.ts`, Node environment, `vitest.config.ts`). `lean-qr` draws QR codes.

## Commands

Run these from `Frontend/`:

| Task | Command |
| --- | --- |
| Install | `pnpm install` |
| Dev server (http://localhost:5173, proxies `/api` → `:8080`) | `pnpm dev` |
| Production build | `pnpm build` |
| Format (whole project; one file: `pnpm exec oxfmt <file>`) | `pnpm format` |
| Unit tests (Vitest) | `pnpm test` |
| End-to-end tests | `pnpm e2e` (Playwright, to be added) |
| Regenerate API types | `pnpm gen:api` (openapi-typescript from `../backend_DB/api/openapi.yaml`, to be added) |

`.env.local` must sit in `Frontend/` and contain `VITE_API_BASE_URL=/api`. It holds no secrets.
Never put a secret in any `VITE_*` variable, because these are compiled into the public bundle.

## Structure

- `src/main.tsx`: entry point and path-based routing.
- `src/api/`: **the only place that calls `fetch`.**
    - `client.ts` holds `request()`, `ApiError` and token handling.
    - `endpoints.ts` holds every path.
    - There is one module per area (`sessions.ts`, `play.ts`, …).
- `src/api/types.ts`: API types. Once `gen:api` exists, these come from `openapi.yaml`. Don't hand-edit
  generated types.
- `src/components/Foundation.tsx`: shared UI parts (Button, TextInput, Card, Icon, …). Reuse them before
  adding new ones.
- Screens:
    - `StudentEntryFlow.tsx`, `QuizPlay.tsx` and `StudentResults.tsx` are the student flow.
    - `LecturerApp.tsx` and `LecturerOperations.tsx` are the lecturer flow.
    - Planned: `CheckIn*`, `Admin*` and `Venue*` screens for attendance.
- CSS: `index.css` is global and the Tailwind entry. There is one stylesheet per flow. Keep `@import` first
  and global element styles in `@layer base`.

## Task lock

Tasks are in `TASKS.md`. Work only on the task the prompt names, and change only the files it lists under
"May change". The full lock rules are in `../AGENTS.md` under "Task lock", and they override anything else
here. If you need to touch a locked file, stop and ask.

## Rules

### Code

- Components are default exports. Strings that contain apostrophes use double quotes.
- Write readable, multi-line code and run `pnpm format` on files you change. Much of the existing code is
  dense one-liners. Reformat a file only when you are already changing it, in a separate commit.
- No `any`. Type every API call with the contract types.
- Every screen handles loading, empty, error and offline states. Follow the existing patterns.
- Accessibility: label every input, give icon-only buttons an `aria-label`, use `role="alert"` for errors,
  and keep focus inside dialogs.

### Security

- Never use `dangerouslySetInnerHTML`. Never build HTML strings from data without escaping `& < > " '`.
  This applies to `downloadQuizSummary` in `src/auth.ts`, which currently needs fixing.
- CSV exports: prefix any cell starting with `=`, `+`, `-`, `@`, tab or carriage return with `'`, and quote
  every cell.
- Tokens: the target is the access token in memory and the refresh token in an `HttpOnly` cookie set by the
  backend. `localStorage` tokens are temporary and must be removed when the cookie flow lands. Never add new
  data to `localStorage`.
- Validate forms on the client (Zod) for fast feedback only. The server always decides.
- Never decide on the client whether a student is inside a geofence. Send the coordinates and accuracy and
  show the server's answer.

### Live data and geolocation

- Live updates (lecturer headcount, quiz state) use `EventSource` (server-sent events), not polling.
  Remove the existing 4-second polling as each SSE endpoint becomes available.
- Geolocation: `navigator.geolocation.getCurrentPosition` with `enableHighAccuracy: true` and a timeout.
  Show the accuracy to the student and explain any permission errors.

### Known issues to fix

1. Script injection in `downloadQuizSummary` (`src/auth.ts`): escape every interpolated value.
2. Formula injection in the CSV export in `LecturerOperations.tsx`.
3. `SessionQrCode` draws a fake QR. Replace it with a real QR library or remove it.
4. Tokens in `localStorage`. Move to the cookie flow.
5. 4-second polling of `/state` by every student. Move to SSE.

## Testing

- Vitest: API client error handling, validation, CSV and HTML escaping, and any logic outside components.
- Playwright: the check-in flow and the quiz join flow end to end, against the real backend on `:8080`.
