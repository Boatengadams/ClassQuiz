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

## Design system

Tokens and base component styles live in `src/index.css` (F1b). New CSS uses the tokens, never raw values.

- **Colour (F35, 8 Dec 2026; F72):** deep royal navy (`--color-background #030b33`, `--color-surface`) with sky blue.
  `--color-primary #38bdf8` is the accent (text, borders, focus, small fills with `--color-on-primary` text);
  primary buttons use `--gradient-primary` (`#0369a1 → #1d4ed8`) with white text. Dark is the default.
  `[data-theme="light"]` holds the light values and is opt-in.
- **Glass (F72):** page-level cards are frosted glass: `--glass-sheen` over `--glass-fill`, a `--glass-rim` top
  edge, `--glass-edge` + `--shadow-glass`, and the blur (`--glass-blur`) on the surface's `::before`, never on the
  surface itself (that would trap fixed dialogs rendered inside it). The shared surface list is in `index.css`.
  `--glass-fill-strong` + `backdrop-filter` stays on floating layers (dialogs, sheets, toasts, bars). Never glass
  on glass: nested panels use `--color-surface`. A still backdrop sits behind the page (`body::before`: faint
  line-drawing doodles from `public/doodles.svg` (F73), a line grid and royal-blue light, `--backdrop-grid/light`);
  `body` stays transparent so it shows. Reduced transparency and more contrast turn glass solid.
- **Space** `--space-1…7` = 4/8/12/16/24/32/48. **Radius** `--radius-sm/md/lg/full`: controls < cards < dialogs.
  **Shadow** `--shadow-sm` cards, `--shadow-md` raised/hover, `--shadow-lg` dialogs and toasts, `--shadow-glow`
  only for primary buttons and the active tab.
- **Celebration (F41):** `--color-gold` (top-3 rank numbers, trophy, avatar ring; large text only on the blue hero
  gradient) and `--color-gold-soft` (its fill), only for a top-3 rank with at least 60 % correct.
  `--shadow-glow-card` is the hero results card's glow and nothing else's. Silver and bronze places use
  `--color-text-muted` and `--color-student-orange`.
- **Type:** Atkinson Hyperlegible Next (self-hosted, `font-display: swap`), chosen so 0/O and 1/l/I differ in
  PINs and index numbers. Sizes `--text-xs…5xl`; roles `--type-display/title/question/body/label/caption`.
- **Motion:** `--duration-press 90ms` (instant press feedback), `fast 120ms / base 200ms / slow 320ms`,
  `--duration-spring 420ms` with `--ease-spring` (a little settle, no bounce) for releases and entrances;
  `--ease-standard` otherwise. Animate only `transform` and `opacity`. Everything stops under
  `prefers-reduced-motion`. Never start a page at opacity 0 (Chrome then records no first paint).
- **Breakpoints:** 640 / 1024 / 1280 px (`sm`/`lg`/`xl`). Design from 360 px, no horizontal scroll.
- **Touch:** every control is at least 44 px (`--touch-target`).
- **Components:** `Button` (`variant` primary/secondary/ghost/danger, `size` sm/md/lg, `loading` keeps the
  width and sets `aria-busy`), `TextInput` (`error`, `hint`), `Card`, `EmptyState` in `Foundation.tsx`;
  `Modal.tsx` (dialog or bottom sheet, focus trap, Escape), `Toast.tsx` (`ToastRegion`, `ToastItem`, and
  `ToastHost` for `showToast()` from `components/toast.ts`: confirmations only, errors stay inline),
  `Skeleton.tsx` (`Skeleton`, `SkeletonList`). Pure helpers and their tests are in `components/ui.ts`.
- Lecturer and admin areas are lazy-loaded routes in `main.tsx`; the student entry route stays under
  150 kB gzipped JS.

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
- Geolocation: live tracking with `navigator.geolocation.watchPosition` (`enableHighAccuracy: true`, a timeout)
  while the check-in screen is open, sending the most accurate reading of the last 30 s (F39). Students see their
  reading on the map as a dot with its accuracy circle, never in metres (F38/F39); explain any permission errors.

### Known issues

None open (checked in F43, 8 Dec 2026). The earlier list, all fixed:

1. ~~Script injection in `downloadQuizSummary`~~: every value is escaped (`escapeHtml`, F1).
2. ~~Formula injection in the CSV export~~: cells are neutralised and quoted (`csvCell`, F1).
3. ~~A fake QR in `SessionQrCode`~~: a real QR from `lean-qr` (F1).
4. ~~Tokens in `localStorage`~~: the access token is in memory and the refresh token in an `HttpOnly` cookie (F2).
   The legacy PIN flow still keeps its participant token in `sessionStorage` (cleared on sign-out and when the
   tab closes) while `sessions.ts` and `results.ts` use it.
5. ~~4-second polling of `/state`~~: students follow laps over server-sent events (F5); nothing polls.

## Testing

- Vitest: API client error handling, validation, CSV and HTML escaping, and any logic outside components.
- Playwright: the check-in flow and the quiz join flow end to end, against the real backend on `:8080`.
