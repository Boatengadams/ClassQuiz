# Frontend tasks (branch `frontend`)

Work on one task at a time, only when a prompt names it. The task lock rules are in `../AGENTS.md`.
"May change" lists every file the task may touch (paths are relative to `Frontend/`). Everything else is
locked. Every task also requires: tests for its logic, `pnpm build` passing, and commits made in the user's name.

Run order across both folders:
B1 + F1 → B2 (the user reviews the contract) → B3 → F2 → B4 + F6 → B5 + F3 → B6 + F9 → B7 → B8 → F4 + F5 + F8
→ B9 + F7 → B10 + F10 → F11 → B11 → F12
Full prompts for every task: https://claude.ai/artifact/AMvEtAiTy2siRsX2HK4rRG (tab "Build prompts")

---

## F1 – Fix known issues and add test tooling
- **Depends on:** nothing
- **May change:** `src/auth.ts`, `src/LecturerOperations.tsx` (only `exportReport` and `SessionQrCode`),
  `package.json`, `pnpm-lock.yaml`, `vitest.config.ts`, `src/**/*.test.ts`, `AGENTS.md` (the stack and
  commands sections only)
- **Done when:**
  - `downloadQuizSummary` escapes every interpolated value.
  - The CSV export neutralises formula cells and quotes every cell.
  - `SessionQrCode` produces a real, scannable QR code (a small library), or is removed.
  - Vitest is set up with `pnpm test`, and there are tests for the escaping and the CSV export.
- **Status:** done
- **Notes:**
  - The pure helpers (`escapeHtml`, `buildQuizSummaryHtml`, `csvCell`, `toCsv`) live in `src/auth.ts`, the only
    fully changeable file. Consider moving them to a `src/lib/` module in a later task.
  - `LecturerOperations.tsx`: only `exportReport` and `SessionQrCode` changed, plus three imports they need.
    The rest of the file wasn't reformatted, so only those two functions were formatted by hand.
  - The QR (`lean-qr` 2.7.4) encodes the app's address, not the PIN: the student flow has no PIN-from-URL
    support, so scanning opens ClassQuiz and the student types the PIN shown beside it. It's drawn dark on a
    white 4-module quiet zone inside the SVG, because the dark theme's `currentColor` would invert it and
    `lecturer.css` is locked. Verified by decoding it with jsQR. At 96 px it's small for a projector; F8
    replaces this flow.
  - `pnpm format` formats the whole project, so only F1's own files were formatted
    (`pnpm exec oxfmt <files>`).
  - The `code-review` plugin wasn't loaded in this session, so the diff was self-reviewed only.
  - Manual check for the user: open a session in the lecturer UI and scan the QR with a phone.

## F1b – UI foundation and performance
- **Depends on:** F1
- **May change:** `src/index.css`, `src/components/Foundation.tsx`, `src/main.tsx` (lazy routes only),
  `vite.config.ts`, `package.json` + `pnpm-lock.yaml` (only if a dependency is truly needed), new
  `src/components/*.tsx` primitives, `src/**/*.test.ts`, `AGENTS.md` (a short "Design system" section)
- **Locked:** every screen file (`App.tsx`, `LecturerApp.tsx`, `LecturerOperations.tsx`, `StudentEntryFlow.tsx`,
  `QuizPlay.tsx`, `StudentResults.tsx`, `SignUpScreen.tsx`) and their CSS files; they are rewritten in F3–F10.
- **Done when:**
  1. Design tokens in `index.css` (CSS variables): a spacing scale (4/8/12/16/24/32/48), radii (sm/md/lg/full),
     3 shadow levels (sm for cards, md for raised and hover, lg for dialogs), a type scale, colours with light
     and dark values, and motion tokens (fast 120 ms, base 200 ms, slow 320 ms, one standard easing).
  2. Buttons in Foundation: primary/secondary/ghost/danger × sm/md/lg, with hover, active (slight press),
     focus-visible ring, disabled and loading (spinner, keeps width, `aria-busy`) states. A minimum touch
     target of 44 px.
  3. Cards, inputs, dialogs and toasts use the tokens. A Skeleton loader and an EmptyState component.
  4. Animation only on transform and opacity, 120–320 ms, all off under `prefers-reduced-motion`. Page and
     dialog enter transitions.
  5. Responsive from 360 px up with no horizontal scroll; layout breakpoints at 640, 1024 and 1280.
  6. Speed: lecturer and admin areas load lazily (code-split); initial JS under 150 kB gzipped for the student
     entry route, reported by the build; fonts with `font-display: swap`; no layout shift from images.
  7. Lighthouse (mobile) on the landing and sign-in pages: Performance ≥ 90, Accessibility ≥ 95, scores
     reported.
  8. Visual direction from the frontend-design plugin's guidance, keeping the ClassQuiz colours and logo.
  9. `pnpm test` and `pnpm build` pass. Screens keep working, with the new styles.
- **Status:** done
- **Notes:**
  - Dependency added: `@fontsource-variable/atkinson-hyperlegible-next` (self-hosted font, `font-display: swap`).
    `main.tsx` and `vite.config.ts` were not changed: every route was already lazy.
  - Light theme values exist under `[data-theme="light"]` but nothing switches to them yet: the screens' own
    stylesheets hard-code dark colours (F3–F10 should move them onto the tokens).
  - Found in locked files, not changed: the logo is a 40 kB 512 px PNG shown at ~40 px (Lighthouse: modern
    format and responsive image; `ClassQuizLogo.tsx`/`src/assets`); `alt="Class Quiz"` next to the visible
    "Class Quiz" text is redundant (`image-redundant-alt`, landing page); `TextInput` placeholder "Enter text"
    on real fields (screens should pass their own); the sign-in page still links "Create an account" although
    sign-up is invite-only.
  - Removed from global CSS: glass `backdrop-filter` blur on every panel, the hover lift on every card, and the
    sheen sweep on buttons (non-transform/opacity transitions). Card hover is kept only on list rows.

## F1c – Fix the F1b findings in screens no later task rewrites
- **Depends on:** F1b
- **May change:** `src/App.tsx`, the login/landing parts of `src/LecturerApp.tsx`, `src/components/Foundation.tsx`,
  `src/assets/` (logo), `src/components/ClassQuizLogo.tsx`
- **Done when:**
  - The logo is an optimised SVG or WebP of 5 kB or less, with correct size attributes.
  - The logo's alt is empty when the name is shown next to it.
  - No field shows the placeholder "Enter text" (real hints or none).
  - "Create an account" becomes "Have an invite link? Check your email from the admin." (no sign-up link).
  - Lighthouse stays at 90 or above.
- **Status:** done
- **Notes:**
  - Logo: 128 px lossless WebP, 3.4 kB (was a 40 kB 512 px PNG), `width`/`height` 128. Vite inlines it (under
    4 kB), so the logo chunk grew 4.53 → 8.42 kB gzipped but the separate image request is gone.
  - `ClassQuizLogo` is decorative by default (`alt=""`) and takes `alt` where it stands alone. The tablet rail in
    `LecturerApp.tsx` shows it without the name; it isn't a login/landing part, so it wasn't changed (the rail is
    labelled "Creator navigation").
  - Lighthouse mobile: `/` 100 / 100, `/login` 99 / 100 (Performance / Accessibility).

## F2 – Generated API types and secure client
- **Depends on:** B2 approved, B3
- **May change:** `package.json`, `pnpm-lock.yaml`, `src/api/**`, `src/auth.ts`, `src/LecturerApp.tsx`
  (login only), `src/SignUpScreen.tsx`, `src/**/*.test.ts`
- **Done when:**
  - `pnpm gen:api` generates types from `../backend_DB/api/openapi.yaml`.
  - The client uses an in-memory access token and refreshes through the `HttpOnly` cookie, with
    `credentials: "include"`. There are no tokens in `localStorage`.
  - Lecturer signup, login and logout work against the real backend.
- **Status:** done
- **Notes:**
  - `pnpm gen:api` (openapi-typescript 7.13) writes `src/api/schema.d.ts`. `src/api/types.ts` takes the auth
    and error types from it; the legacy B1 PIN-quiz types stay hand-written until each area's task moves its
    screens to the contract (the current screens still call B1 routes).
  - `client.ts`: access token in memory only, every call with `credentials: "include"`, a 401 on a lecturer
    call triggers one shared `POST /auth/refresh` and one retry, and a failed refresh signs out
    (`onSignedOut`). A refresh that returns a student, an unreadable reply, or finishes after a sign-out is
    ignored, and sign-in waits for a pending sign-out. No token is in `localStorage`. `tokenStore` keeps its
    old API so the student screens still compile.
  - Invite link format (chosen here, the contract only says "from the invite link"): `/signup#invite=<token>`.
    A fragment is never sent to the server or in a Referer. The admin invite screen must build this link.
  - Sign-up asks for the invited email, a full name and a 10+ character password (the contract's rule);
    errors are shown by code, including `login_rate_limited` with the wait time.
  - Approved by the user at F2 (beyond "login only" / outside "May change"):
    - `LecturerApp.tsx`: the session restore on load (refresh cookie, with a short loading state) and the
      sign-out listener.
    - Until F3/F4 replace the PIN flow, the legacy participant token and PIN are kept in `sessionStorage`
      (cleared when the tab closes), so a student who reloads mid-quiz stays in it.
    - `StudentEntryFlow.tsx`: one line, so the landing page restores the lecturer from the cookie.
  - Checked by hand against the real backend (dev profile, Chromium): invite → sign-up → full page load →
    still signed in; storage empty; the refresh cookie is not readable from JavaScript; sign-out → refresh
    401 → sign-in screen; wrong password message; login works. The test lecturer
    `f2-check-…@classquiz.local` stays in the dev database.
  - Found, not changed:
    - Code review: 10 findings; 6 fixed (student cookie in the lecturer app, sign-out/sign-in cookie race,
      refresh after sign-out, non-JSON refresh reply, `rate_limited` wording, hard-coded refresh path),
      3 decided by the user (above). Not changed: formatting in the same commit as logic. `client.ts`,
      `api/auth.ts` and `SignUpScreen.tsx` were rewritten as a whole, not reformatted.
    - The sign-out, `sessionStorage` and landing-page changes after the browser check are covered by unit
      tests only; they were not re-run in a browser.
    - `GET /api/quizzes` is 404 on the current backend, so the quiz library shows its error state (quiz
      routes come with their backend task).
    - `vitest.config.ts` has no `react` → Preact alias, so `.tsx` screens can't be imported in tests; the
      testable sign-up helpers live in `src/api/auth.ts`.
    - `oxfmt` has no config file and runs with its defaults; only the files rewritten here were formatted.

## F3 – Student sign-in and linking
- **Depends on:** B5, F2
- **May change:** new `src/student/SignIn*.tsx`, `src/student/LinkAccount*.tsx`, `src/student/Passkey*.tsx`,
  `src/main.tsx` (routes only), `src/api/**`, `package.json`, `pnpm-lock.yaml` (`@simplewebauthn/browser`),
  `src/student-flow.css`, `src/**/*.test.ts`
- **Done when:**
  - "Continue with Google" works.
  - First time: a screen to enter the ref number, the consent notice, then passkey registration.
  - After that, sign-in is automatic.
  - Clear errors for a wrong ref and for the lockout.
- **Status:** done
- **Notes:**
  - Routes: `/student` and `/student/*` (the Google redirect lands on `/student/signin#result=…`; the fragment is
    read once and removed). `/` is still the legacy PIN flow until F4 replaces it.
  - The link screen asks for the index number and the ref number (the contract needs both) and shows the
    Act 843 notice (version `2026-12`) with a consent box.
  - Student access token in memory only (`src/api/student.ts`); the flow logic is pure and tested in
    `src/api/studentSignIn.ts` (moved out of `src/student/` because only `SignIn*.tsx` files may be created there).
  - Checked in headless Chromium with a virtual authenticator against the dev backend: link errors (wrong ref,
    lockout, expired Google sign-in), passkey registration, automatic sign-in on reload, passkey-only sign-in,
    and "Continue with Google" going to the backend. The real Google round trip through the Vite proxy needs
    `http://localhost:5173/api/login/oauth2/code/google` as a second redirect URI in Google Cloud (not yet run).
  - Found, not changed: `.student-form .field > small { display: none }` in `student-flow.css` hides field
    errors and hints in any `student-form`; the F3 forms don't use that class.
  - Found, not changed: `client.ts` `refreshSession` (lecturer pages) swaps a student's refresh cookie and drops
    the result; harmless (the cookie rotates), but a student who opens `/login` gets a new refresh token.

## F4 – Code + index check-in
- **Depends on:** B7, B8, F3
- **May change:** new `src/student/CheckIn*.tsx`, `src/StudentEntryFlow.tsx`, `src/api/**`,
  `src/student-flow.css`, `src/**/*.test.ts`
- **Done when:**
  - The student enters the lecturer's code and their index number.
  - Location is read with `enableHighAccuracy`, and the accuracy is shown.
  - Every server error `code` has a clear message.
  - On success, lap 1 of the quiz loads.
  - This replaces the old PIN + nickname join.
- **Status:** done
- **Notes:**
  - Agreed split (asked at the lock): F4 ends on "Checked in" with the run id, and F5 may also change
    `src/StudentEntryFlow.tsx`, only to open the new QuizPlay with that run id (the `CheckedInScreen`
    `onStartQuiz` prop shows "Start lap 1"). Until F5, the screen says the quiz opens there.
  - `/` now needs a signed-in student; signed-out or passkey-less students are sent to `/student`. The `/student`
    ready screen (`src/student/SignIn.tsx`, locked here) still has no link back to `/` for check-in.
  - The old PIN screens are gone from the entry; `src/api/sessions.ts` and the PIN routes in `endpoints.ts` stay
    until F5 drops QuizPlay's use of them.
  - A location reading the student saw is reused for 30 s; any location failure drops it so the next try reads
    again.

## F5 – Quiz play on the new contract
- **Depends on:** B8, F4
- **May change:** `src/QuizPlay.tsx`, `src/StudentResults.tsx`, `src/api/**`, `src/quiz-play.css`,
  `src/student-results.css`, `src/**/*.test.ts`
- **Done when:**
  - Questions show in the order the server sends (the server handles randomisation and the pool).
  - Answers are sent as `"A"`–`"D"` or `null`.
  - Lap and state updates use `EventSource`, with no 4-second polling.
- **Status:** done
- **Notes:**
  - As agreed at F4, F5 also changed `src/StudentEntryFlow.tsx`, only to open QuizPlay with the run id: lap 1
    opens 2 s after "Checked in" (or at once with "Start lap 1"); a reload during a live run resumes it at the
    first unanswered question. After a run ends, a reload starts at check-in, so results and review are then
    out of reach: a "last quiz results" link on the check-in screen would need `src/student/CheckIn.tsx`.
  - Results stay `provisional` for the 15 s answer grace after the end (the contract's `/result` text says
    "until the run ends"); no event marks the grace's end, so the client re-reads 16 s after `run_ended`.
  - The contract types are added under new names (`RunRanking`, `StudentResult`, `PlayReviewQuestion`, …): the
    hand-written `RankingSnapshot`, `SessionReport` and `ReviewQuestion` stay for `LecturerOperations.tsx`
    (locked) until F8/F10. `api/sessions.ts` and `getAnswerReview` in `api/results.ts` are now unused by students.
  - After the run ends, a stream that closes isn't reopened, so an `answers_released` sent after a dropped
    connection is missed until the student reloads the results.

## F6 – Courses and register
- **Depends on:** B4, F2
- **May change:** new `src/lecturer/Course*.tsx`, `src/lecturer/Register*.tsx`, `src/LecturerApp.tsx`
  (navigation and routes only), `src/api/**`, `src/lecturer.css`, `src/**/*.test.ts`
- **Done when:**
  - The lecturer can create courses.
  - Register CSV import (name, ref ID, index) shows a row-by-row error report.
  - Students can be added, edited and removed manually.
- **Status:** done
- **Notes:**
  - Routes `/lecturer/courses` and `/lecturer/courses/:id`; "Courses" in all three navigations. On phones it
    takes column 5 of the bottom bar, which held only a decoration (removed). Icon `user`: Foundation has no book
    icon and isn't in F6's lock.
  - The role isn't in `AppUser` (`src/auth.ts`, locked), so the screens don't decide who may change linked
    students: the reason field shows for linked rows and the server's `student_linked` / `reason_required` /
    `ref_mismatch_linked` answers are shown as messages.
  - The CSV preview (`src/api/registerCsv.ts`) is only a preview; the server's report decides.
  - The dev database has the test lecturer `f6-check-…@classquiz.local` with two "Strategic Management" courses.

## F7 – Quiz settings and AI scope
- **Depends on:** B8, B9, F2
- **May change:** `src/LecturerApp.tsx` (quiz editor and AI dialog only), `src/api/**`, `src/lecturer.css`,
  `src/**/*.test.ts`
- **Done when:**
  - The quiz editor has a **Randomise questions** on/off switch and an optional **questions per student**
    number for each lap (x of n).
  - The AI dialog requires a course offering and has a real-world business framing option.
  - Generated questions stay drafts until the lecturer approves them.
- **Status:** done
- **Notes:**
  - Approved by the user at F7 (beyond "quiz editor and AI dialog only"): the quiz library, the "New quiz"
    flow (now a course picker) and the quiz routing in `LecturerPrototype` moved to the contract too, since no
    task owned them and the editor couldn't be reached without them.
  - The editor saves the whole quiz with its `version` about 0.6 s after a change, one save at a time.
    Approve and "Draft with AI" wait until the quiz is saved. A stale version shows "Changed elsewhere" with a
    Reload; edits made after that conflict stay local until the reload (they are not merged).
  - "Questions per student" is clamped to the lap's questions as the lap changes, and a ready quiz that stops
    meeting the lecture rules (an approved question per lap, x ≤ approved) goes back to draft.
  - Drafts can't be duplicated: a copied question would be saved as hand-entered and so approved. Duplicating a
    quiz copies approved questions only and says how many drafts it left out.
  - The AI dialog sends one source (topic, notes or PDF), the quiz id (its course scopes the prompt) and
    `realWorld` (on by default), shows this month's remaining use, and stops at the cap.
  - Found, not changed:
    - `SessionsScreen` (locked, F8) still declares a legacy `quizzes` prop it doesn't read; it now gets `[]`.
    - The legacy `Quiz`/`QuizQuestion` types in `api/types.ts` remain for `LecturerOperations.tsx`
      (`ReportsScreen`, F10).
    - `LecturerApp.tsx` outside F7's parts (login, shell) is still dense one-liners; the new code is formatted
      by hand and the file was not run through `oxfmt`, so the reformat can be its own commit.
    - Checked live against the dev backend; no AI generation was run (no real calls left without approval).

## F8 – Live lecture control
- **Depends on:** B7, B8, F2
- **May change:** `src/LecturerOperations.tsx` (`SessionsScreen` only), new `src/lecturer/Live*.tsx`,
  `src/api/**`, `src/lecturer.css`, `src/**/*.test.ts`
- **Done when:**
  - The lecturer opens a lecture session (course, venue, window) and sees the code.
  - Live headcount and the flag list arrive over SSE.
  - The lecturer can unlock laps and end the session.
- **Status:** done
- **Notes:**
  - `SessionsScreen` now renders `src/lecturer/LiveLecture.tsx`; the one import line for it sits at the top of
    `LecturerOperations.tsx`. Outside `SessionsScreen` (locked), the old `SessionQrCode`, the `SessionView` type
    and the PIN-era imports (`api/sessions`, `getLiveResults`, `lean-qr`) are now unused: remove them, and the
    `lean-qr` dependency if nothing else needs it, in a task that may change them.
  - `LecturerApp.tsx` (locked) still loads the old quiz list and passes it as `quizzes`; the live screen ignores
    it and loads the course's ready quizzes from `/quizzes?courseId=`.
  - Manual marks and overrides (`/check-ins/manual`, `PUT /check-ins/{studentId}`) and the top ten in
    `RunLive.topTen` are not shown yet: not in F8's "Done when".
  - A select wrapped in its `<label>` gets the selected option's text in its accessible name in Chromium; the
    label still names it correctly for screen readers.

## F9 – Venue map editor (admin)
- **Depends on:** B6, F2
- **May change:** new `src/admin/**`, `src/main.tsx` (routes only), `package.json`, `pnpm-lock.yaml`
  (Leaflet, Leaflet-Geoman), `src/**/*.test.ts`
- **Done when:**
  - Admins can draw, edit and delete campus or building outlines on a map.
  - Outlines are saved as GeoJSON.
- **Status:** done
- **Notes:**
  - Route `/admin` and `/admin/*` (venues for now). Admin-only on the client (lecturers see "Only admins can
    manage venues"); the server refuses lecturers with 403 too.
  - The venue calls are in `src/admin/venueApi.ts` because F9 may not change `src/api/**`. They use `request()` from
    `src/api/client.ts` (nothing new calls `fetch`). Move them to `src/api/venues.ts` with the next `src/api` task.
  - Besides drawing (polygon or rectangle, drag corners, move, remove), "Paste GeoJSON instead" accepts a Polygon,
    a Feature or a one-feature FeatureCollection (geojson.io), which also gives a keyboard-only way in.
  - Leaflet + Geoman: 119 kB gzipped, loaded only on the admin route. OpenStreetMap tiles with attribution
    (fine for admin use; a busy deployment should use its own tile provider).
  - Leaflet's z-indexes are contained in the map frame so dialogs and toasts sit above the map.
  - Not changed: there is no link to `/admin/venues` from the lecturer app (`LecturerApp.tsx` is locked); admins open
    it by address for now.
  - Browser check (headless Chromium, dev backend): lecturer refused (page and API 403), admin draws a 4-corner
    outline, saves, reloads and it is still there, duplicate name shows the field error, delete with confirmation,
    360 px without horizontal scroll.

## F10 – Reports and exports
- **Depends on:** B10, F2
- **May change:** `src/LecturerOperations.tsx` (`ReportsScreen` only), `src/api/**`, `src/lecturer.css`,
  `src/**/*.test.ts`
- **Done when:**
  - The lecturer can download the attendance export (CSV/XLSX) per course and period.
  - The quiz report loads from the API.
- **Status:** done
- **Notes:**
  - `ReportsScreen` now picks a course and has two parts:
    - **Attendance export:** from/to dates (UTC, default the 1st of this month to today), Excel or CSV.
      The range is checked before sending (same rule as the server: to ≥ from, at most 366 days).
      The file downloads under the server's Content-Disposition name.
    - **Quiz report:** the course's lectures that had a run (newest first). The first one loads automatically and
      shows checked in, played, average accuracy and time, accuracy per topic and lap, every question (hardest
      first, with picks and the correct letter) and the ranking with full names and index numbers.
  - The old PIN-based report and its "Export CSV" of topics were removed. That changed the imports of
    `LecturerOperations.tsx` as well as `ReportsScreen`.
  - New `requestFile()` in `src/api/client.ts`: an authenticated download with the same one refresh and one retry
    as `request()`. Also new: `src/api/reports.ts` plus tests.
  - The run list reads the most recent 100 lecture sessions of the course and doesn't page. A course with more
    than 100 lectures shows only the newest 100 in the picker.
  - Found but not changed (locked):
    - `getSessionReport` in `src/api/results.ts` and `toCsv` in `src/auth.ts` are no longer used by any screen.
    - The lecturer sidebar background stops at about 690 px on tall pages.
  - Checked live:
    - DEV101 XLSX downloaded and opened in LibreOffice.
    - An invalid range disables Download and says why.
    - Run 8 (two students, one timeout) shows 25% accuracy and the right ranking.
    - A run with no answers shows "No answers yet".
    - No horizontal scroll at 360 px.

## F11 – End-to-end tests
- **Depends on:** F4, F5, F8
- **May change:** `package.json`, `pnpm-lock.yaml`, `playwright.config.ts`, `e2e/**`
- **Done when:**
  - Playwright covers sign-in → check-in → lap 1 → answers → results, and the lecturer's live view, against
    the real backend.
- **Status:** done
- **Notes:**
  - `pnpm e2e`: `@playwright/test` 1.65.2, headless Google Chrome (`channel: "chrome"`, so no browser download).
    One serial test, about 50 s. It passed three times in a row. With the outside-the-room message broken on
    purpose it failed; the change was then reverted.
  - What it covers:
    - The lecturer opens check-in with a two-lap quiz (randomise on) that the test creates through the API.
    - The inside student (40 m fix) checks in and is flagged `low_accuracy`. The outside student is refused.
    - The live headcount shows 1 / n, with "1 flagged" and the flagged index.
    - Lap 1 is played in the order served and survives a reload. The lecturer unlocks lap 2 and the student plays
      it. The lecturer ends the quiz and the student sees "Final results".
  - The spec is named `*.e2e.ts` because Vitest's default pattern would pick up `*.spec.ts` and `vite.config.ts`
    is locked. Run output goes to `e2e/.results/`, ignored by `e2e/.gitignore` (the root `.gitignore` is locked).
  - There is no e2e seed. Its data is the hand-made dev data (DEV101, two linked test students), set through env
    vars (see `e2e/README.md`). Linked students can't be created through the API, because linking needs Google.
    A backend dev seed for e2e (linked students, a course and a venue) would make this repeatable on a fresh DB.
    That would be a backend task.
  - Side effects on the dev DB: it closes the dev lecturer's open lectures first (the live screen always shows
    one), and leaves one closed lecture and one "E2E …" quiz per run.
  - Found, not changed:
    - After check-in the app moves on to lap 1 by itself within a moment, so "Start lap 1" is only briefly
      visible.
    - "Own order" is checked as the lap's set of questions shown once each. The students' orders aren't compared,
      because only one student plays.

## F12 – Frontend CI
- **Depends on:** F11
- **May change:** `../.github/workflows/frontend.yml` (the top level of this branch), this task's Status/Notes
- **Done when:**
  - On every push and pull request to `frontend`: Node 22 + pnpm 10, `pnpm install --frozen-lockfile`,
    `pnpm test`, `pnpm build`, and Gitleaks.
  - `dist/` is uploaded as an artifact.
  - Playwright end-to-end tests run as a separate, manually started job.
- **Status:** done
- **Notes:**
  - `.github/workflows/frontend.yml` runs on push and pull request to `frontend`, plus a manual run:
    - **build:** Node 22 and pnpm 10, `install --frozen-lockfile`, `test`, `build`, and `dist` uploaded as an
      artifact (14 days).
    - **gitleaks.**
    - **e2e:** only on a manual run (workflow_dispatch). It runs MariaDB 11.4 as a job service and checks out
      `backend` into `backend_DB/`, then starts the backend with the dev profile. The first admin's password and
      the JWT secret are random per run. Next it seeds an E2E101 course, an "E2E hall" venue and two linked
      students with SQL, then runs `pnpm e2e` with matching `E2E_*` env vars. On failure, the traces and the backend
      log are uploaded.
  - This answers F11's open point. The e2e test no longer needs hand-made dev data: it passed locally against a
    fresh MariaDB 11.4 container set up exactly like the workflow, which also surfaced the missing
    `ADMIN_EMAIL` and `ADMIN_INITIAL_PASSWORD`.
  - `actionlint` passes on both workflows. Third-party actions (`pnpm/action-setup`, `gitleaks-action`) are
    pinned to commit SHAs; GitHub's own `actions/*` stay on major tags. A security review also flagged the backend
    workflow's unpinned `Dependency-Check_Action@main`. That was fixed on `backend` as a B11 follow-up (commit
    "ci: pin third-party actions to commit SHAs").
  - Not run on GitHub yet: nothing is pushed. After pushing, check that the Actions tab is green and has the
    `dist` artifact, then start the e2e job once by hand.

## F13 – Railway: stream reconnect and the web service image
- **Depends on:** B12 (on `backend`)
- **May change:** the stream-reconnect code and its tests (`src/api/play.ts`, `src/api/play.test.ts`,
  `src/api/lecture.test.ts`), `e2e/**`, `deploy/railway/**` (new: the Railway "web" image, approved by the user on
  6 Dec 2026), this task's Status/Notes
- **Done when:**
  - Live streams survive Railway's 15-minute limit: on disconnect the client fetches a NEW stream ticket and
    reconnects within 3 s, with no lost state (the snapshot on reconnect). A forced disconnect is tested in e2e.
  - `deploy/railway/Dockerfile` builds the app and serves it with Caddy (`deploy/railway/Caddyfile`): plain HTTP on
    `$PORT`, `/api` proxied to the backend's private host name with the 2 MiB / 21 MiB body limits and unbuffered
    SSE. Setup steps: `deploy/railway/README.md` on branch `backend`.
- **Status:** done
- **Notes:**
  - Already in place before F13: every reconnect fetches a new one-time ticket, and the server sends a `snapshot`
    first on every connect. The only change is the waits: `RECONNECT_DELAYS_MS` went from 1, 2, 5, 10, 15 s to
    0.5, 1, 2, 3 s (the last repeats). It is shared by the quiz stream and the lecturer's live stream. Unit tests:
    10 drops in a row, each wait ≤ 3 s and each with a new ticket (both streams). 191 unit tests pass.
  - e2e (`pnpm e2e`, passed 3 times in a row): the student's stream is dropped by closing the EventSource and
    firing `error`, which is what the browser sees when Railway closes a response. An init script in the test
    browser only wraps `EventSource`; the app is unchanged. Chromium's offline mode doesn't cut a stream that's
    already open, so it is used only to keep the student disconnected.
    - Drop online: the new stream opens within 3 s with a ticket not used before.
    - Drop offline for ~9 s while the lecturer unlocks lap 2: ticket requests fail, lap 2 isn't shown. Back
      online, the new stream opens within 3.5 s (the 3 s wait plus the ticket request) and lap 2 appears.
    - With the old waits put back on purpose, the e2e failed (no new stream within 5 s); then restored.
    - The run is about 10 s longer (~60 s).
  - `deploy/railway/Dockerfile`: Node 22 + pnpm 10, `install --frozen-lockfile`, `build`, then `caddy:2-alpine`
    with the build in `/srv/frontend`. `Caddyfile`: `admin off`, `auto_https off`, plain HTTP on `:{$PORT:8080}`.
    `/api` goes to `{$API_UPSTREAM}` with `X-Forwarded-For` set from Railway's `X-Real-IP` (what the client sent is
    dropped), `X-Forwarded-Proto https` and `flush_interval -1`. Body limits are 21 MiB for `POST
    /api/ai/questions` and 2 MiB for the rest of `/api`. Headers and caching are as in the Compose Caddyfile.
  - Checked locally in a Railway-shaped Docker network (details in B12's Notes): SPA and deep links, `/api`, 413
    on a 3 MB body, SSE events arriving as sent, forged forwarded headers ignored, `https` OAuth redirect URI.
  - Found, not changed:
    - There is no `Frontend/.dockerignore` (not in the list). Railway builds from Git, so `node_modules/` and
      `dist/` aren't there. A local `docker build` of `Frontend/` would copy them.
    - The two stream doc comments still say "growing" waits. That's still true (0.5 → 3 s).

## F14 – Production bug: API and OAuth URLs without the /api prefix
- **Depends on:** F13
- **May change:** `src/api/client.ts`, `src/api/base.ts` (new), `src/api/base.test.ts` (new), `vite.config.ts`, this
  task's Status/Notes (approved by the user on 6 Dec 2026)
- **Done when:**
  - Every API and OAuth URL (the client, both live streams, the Google sign-in link) uses "/api" when
    `VITE_API_BASE_URL` is unset or empty; the env var still overrides it.
  - A unit test: with no `VITE_API_BASE_URL`, refresh goes to `/api/auth/refresh` and the Google link is
    `/api/oauth2/authorization/google`.
  - `pnpm build` fails if the bundle fetches "/auth/…" or links to "/oauth2/…" without the /api prefix.
  - `pnpm test` and `pnpm build` pass.
- **Status:** done
- **Notes:**
  - Cause: `apiBase()` fell back to "" and the base came only from the git-ignored `.env.local`, so the Railway build
    had none. Refresh went to Caddy's file server (405) and the Google link to the SPA document (sign-in loop).
  - `src/api/base.ts` holds `resolveApiBase()`: env value trimmed, "/api" if empty, trailing slashes dropped.
    `apiBase()` uses it, and every API/OAuth URL already went through `apiBase()` (`request`, the quiz and lecture
    streams, `googleSignInUrl`).
  - `base.test.ts`: unset, empty and blank env → `/api/auth/refresh` and `/api/oauth2/authorization/google`; an
    override (`https://api.example.test/v2/`) is kept.
  - The build check (`vite.config.ts`, plugin `classquiz:check-api-urls`) has two parts. A text scan alone can't
    catch this bug, because the endpoint table holds "/auth/refresh" by design and the prefix is added at run time.
    - Before the build it runs the app's own `resolveApiBase()` on this build's env and fails if the prefix is
      empty (for example `VITE_API_BASE_URL=/`).
    - After bundling it fails if any JS or HTML calls `fetch`/`EventSource`, or sets `href`/`src`/`action`/
      `location.assign`, with a literal "/auth/…" or "/oauth2/…".
  - Checked in a copy without `.env.local` (what Railway builds): the build passes and the bundle defaults to
    `/api`. Put back on purpose, each fails: the old "" fallback (build and 4 unit tests fail), a
    `fetch("/auth/refresh")` in the sign-in screen, and a direct `/oauth2/` link.
  - 196 unit tests pass; `tsc --noEmit` is clean.
  - Found, not changed: F13's local Docker check didn't catch this because there is no `Frontend/.dockerignore`, so
    a local `docker build` copies `.env.local` into the image build. Adding one (with `.env*` and `!.env.example`)
    would make local image builds match Railway's.

## F15 – Production bug: favicon, app icon and logo served as Git LFS pointers
- **Depends on:** F14
- **May change:** `../.gitattributes` (only new lines for the web app's asset folders), `public/class-quiz-icon.png`
  and `src/assets/class-quiz-mark.webp` (stored again as plain Git files, same images), `vite.config.ts`, this task's
  Status/Notes (approved by the user on 6 Dec 2026)
- **Done when:**
  - The live site serves the real favicon/app icon and logo.
  - `pnpm build` fails if any output file is a Git LFS pointer.
  - `pnpm test` and `pnpm build` pass.
- **Status:** done
- **Notes:**
  - Cause: the root `.gitattributes` puts every `*.png` and `*.webp` in Git LFS. Railway builds from Git without
    fetching LFS files, so `/class-quiz-icon.png` was served as a 130-byte text pointer ("version
    https://git-lfs.github.com/spec/v1 …"), and the logo was the same.
  - Fix: new last lines in `.gitattributes` set `Frontend/public/**` and `Frontend/src/assets/**` back to plain Git
    (`!filter !diff !merge !text`). The two images were re-added (`git add --renormalize`), so Git now stores the real
    files (31 KB PNG, 3 KB WebP). The other LFS rules are unchanged. History isn't rewritten: older commits still
    point to LFS.
  - Build check (`vite.config.ts`, plugin `classquiz:check-no-lfs-pointers`): after writing, it reads every file in
    the output folder, including the copied `public/` files, and fails if one starts with the LFS pointer header.
    With the pointers from the previous commit put back in a copy, the build failed and named both files.
  - 196 unit tests pass; `tsc --noEmit` is clean.
  - Found, not changed: `Frontend/public/.gitattributes` has an LFS exception for a `favicon.png` that doesn't
    exist. It's harmless and is now covered by the new root rule.

## F16 – Admin portal, separate from the lecturer area
- **Depends on:** F9 (venues), F7 (courses and registers)
- **May change:** `src/main.tsx`, `src/admin/**` (new screens `AdminApp`, `AdminInvites`, `AdminStudents`,
  `AdminCourses`, `adminRoutes`), `src/api/admin.ts` (new), `src/api/admin.test.ts` (new), `src/api/endpoints.ts`
  (admin paths only), `src/api/types.ts` (admin types only), `src/LecturerApp.tsx` (only: admins are sent to the admin
  portal, and the sign-in screen says it is for lecturers), this task's Status/Notes (approved by the user on
  6 Dec 2026: same app, own admin portal, admin portal only for the admin account, lecturers create courses)
- **Done when:**
  - `/admin` has its own "Admin sign in". A non-admin account is refused there and signed out again; a signed-in
    lecturer sees that this portal is for admins, with a way to the lecturer area or to sign out.
  - The admin portal has its own menu and sign-out: Venues (the F9 map), Invites (invite a lecturer by email, copy
    the one-time sign-up link, list and revoke invites), Courses (all courses with their lecturer; open one to manage
    its register), Students (search by name or index, filters for ref conflicts, locked and alerts; unlink Google and
    reset passkeys with a reason).
  - `/login` and `/lecturer/**` are for lecturers: an admin account is sent to `/admin`.
  - No API change. Unit tests for the admin API calls, error messages, invite link and routes. `pnpm test` and
    `pnpm build` pass.
- **Status:** done
- **Notes:**
  - `src/admin/AdminApp.tsx` is the portal: its own sign-in, menu (Venues, Invites, Courses, Students) and sign-out.
    `main.tsx` sends every `/admin/**` path to it. Paths: `/admin` and `/admin/venues`, `/admin/invites`,
    `/admin/courses`, `/admin/courses/:id`, `/admin/students` (`adminRoutes.ts`; unknown paths open Venues).
  - Sign-in rules (screens only; the server checks the role on every admin call as before):
    - The admin sign-in refuses a lecturer account and signs it out again at once.
    - A lecturer already signed in sees "This is the admin portal", with buttons to the lecturer area and to sign out.
    - `LecturerApp`: an admin who signs in at `/login`, or opens `/lecturer/**` with a session, is sent to `/admin`.
      The sign-in screen now says "Lecturer sign in" and links to the admin portal.
  - Both areas share the one refresh cookie, so one browser holds one session at a time. Signing in to one area
    signs the other out.
  - `AdminVenues.tsx` lost its own gate and header (now in `AdminApp`); the map editor is unchanged.
  - Invites: the token is shown once, as a `/signup#invite=…` link with Copy; the list shows Waiting/Used/Revoked/
    Expired, with Revoke for waiting invites and "Load more" paging.
  - Courses: all courses with their lecturer and a filter; opening one uses the lecturers' `CourseScreen`
    (register import, add, edit, remove). There is no "New course" for the admin, as agreed.
  - Students: search by name/index (2+ characters) or the ref-conflict / locked / alerts filters. "Unlink Google"
    (or "Clear locks" when only locked) and "Reset passkeys" ask for a reason of 5–500 characters (the server's
    rule), which goes into the audit log.
  - New `src/api/admin.ts` (+ 20 tests: paths, query, reason, error texts, invite link read back by the sign-up
    screen, routes). 216 unit tests pass; `tsc --noEmit` and `pnpm build` are clean.
  - Checked in Chrome against the dev backend on a throwaway MariaDB with test credentials, then removed:
    - Admin sign-in, then every menu page.
    - An invite created and used by a new lecturer through the link; the list then shows Used.
    - The lecturer is refused at `/admin`, and refused and signed out at the admin sign-in.
    - The admin is sent from `/lecturer/courses` to `/admin`.
    - The admin opens the lecturer's course and its register.
    - Student search and its "need 2 characters" hint, then sign out.
    - 360 px wide without horizontal scroll, and no page errors.
  - Found, not changed:
    - There is still no way to change a password (no route in `openapi.yaml`). The first admin keeps
      `ADMIN_INITIAL_PASSWORD`. Fixing this needs a backend task first.
    - The e2e suite wasn't run for this task. It signs in through `/dev/test-login`, not the screens changed here.

## F17 – Front page: students first, a clear lecturer/admin sign-in
- **Depends on:** F16
- **May change:** `src/StudentEntryFlow.tsx` (the signed-out screen only), `src/student-flow.css`, this task's
  Status/Notes (offered on 6 Dec 2026; the user asked to "continue till the end")
- **Done when:** a signed-out visitor to `/` sees "Join your lecture" with the three steps (sign in with Google,
  enter the lecture code and index number, play the quiz), a "Student sign in" button and a "Lecturer or admin?
  Sign in here" link to `/login`. The passkey and expired-sign-in screens are unchanged.
- **Status:** done
- **Notes:**
  - The code box can't come before sign-in: check-in needs a passkey-verified student, so the front page explains
    the order instead. After signing in, students land on the code screen as before.
  - Checked in Chrome at 360–390 px: both links go where they should, with no page errors.

## F18 – Change password screens (lecturers and admins)
- **Depends on:** B13 (on `backend`), F16
- **May change:** `src/api/schema.d.ts` (regenerated), `src/api/types.ts`, `src/api/endpoints.ts`,
  `src/api/auth.ts`, `src/api/password.test.ts` (new), `src/components/ChangePasswordDialog.tsx` (new),
  `src/components/UserProfileDialog.tsx`, `src/LecturerApp.tsx` (the profile dialog wiring only),
  `src/admin/AdminApp.tsx`, `src/index.css` (the dialog's styles), this task's Status/Notes
- **Done when:** lecturers (profile dialog) and the admin (portal header) can change their password: current,
  new (10–128) and repeat, with the server's errors shown on the right field, a "Password changed" toast, and this
  browser staying signed in while other devices are signed out. Unit tests; `pnpm test` and `pnpm build` pass.
- **Status:** done
- **Notes:**
  - `changePassword()` stores the new session's access token. `passwordChangeErrors()` mirrors the server's rules.
    `current_password_wrong` and `password_unchanged` have messages in `authErrorMessage`.
  - Fixed on the way, because the button lives there: the lecturer profile dialog took its styles from
    `student-flow.css`, which loads only on student pages. On a fresh lecturer page the dialog showed unstyled below
    the page (and with it Sign out). `UserProfileDialog` now imports that stylesheet. It has no global selectors.
  - Checked in Chrome against the dev backend on a throwaway MariaDB with test credentials, then removed:
    - The admin's wrong current password is shown on the field, and a mismatched repeat is caught.
    - After the change, this browser stays signed in after a reload.
    - A second admin session is signed out. The old password is refused and the new one works.
    - A new lecturer changes their password from the profile dialog, and the new password signs in.
    - No page errors.
  - 220 unit tests pass (4 new); `tsc --noEmit` and `pnpm build` are clean.

## F19 – Design pass: contrast, layout fixes and purposeful motion
- **Depends on:** F16, F17, F18
- **May change:** `src/quiz-play.css`, `src/student-flow.css`, `src/student-results.css`, `src/lecturer.css`,
  `src/admin/admin.css`, `src/lecturer/LiveLecture.tsx` and `src/lecturer/CourseScreen.tsx` (class names only),
  this task's Status/Notes
- **Done when:** the 32 audited screens (student, lecturer, admin; phone and desktop) have readable contrast, no
  stray decorative shapes over content, a centred podium winner, one-line buttons, a destructive-looking Delete and
  an admin header that matches the brand. Motion only shows a change (headcount, new flags, ranking reveal, section
  switch, errors), uses the motion tokens and only transform/opacity, and stops under reduced motion. No behaviour
  or API change. `pnpm test` and `pnpm build` pass.
- **Status:** done
- **Notes:**
  - Fixed: white question and "Your rank" text sat on light sky blue (about 1.6:1), now a deeper blue (4:1 or
    better). The podium put a lone winner in the left column, now always the middle one. The orange background
    circle read as a grey blob behind forms and was removed. The ring under the lecturer page headings sat behind
    buttons and was removed. "Draft with AI" wrapped onto two lines. Course Delete looked like Edit and is now red.
    Check-in errors are a tinted panel. The admin header logo has the brand tile and the header stays on screen.
  - Motion: the live headcount bumps when it changes, new flags rise in, the ranking rows and podium appear top
    first, admin sections and invite links rise in. The existing global reduced-motion rule turns all of it off.
  - Checked with before/after screenshots of all 32 screens in Chrome against the dev backend on a throwaway
    MariaDB with test credentials, with no page errors. 220 unit tests pass; `tsc --noEmit` and `pnpm build` are clean.
  - Not bugs: in full-page screenshots the lecturer sidebar stops at one screen height and the phone bottom nav sits
    mid-page. That is how a stitched capture draws a sticky 100dvh sidebar and a fixed nav; on screen both are fine.

## F20 – Quiz editor: keep my changes after an edit conflict
- **Depends on:** F6 (quiz editor)
- **May change:** `src/api/quizzes.ts`, `src/api/quizzes.test.ts`, `src/LecturerApp.tsx` (the editor's save
  conflict only), `src/lecturer.css` (the save indicator), this task's Status/Notes
- **Done when:** after "Changed elsewhere" (`quiz_edit_conflict`) the lecturer can choose **Keep my changes**
  (load the latest version, put their edits on top and save over it) or **Load latest** (the old Reload, which
  drops their unsaved edits). No contract change. Unit tests; `pnpm test` and `pnpm build` pass.
- **Status:** done
- **Notes:**
  - `rebaseOnLatest()` takes the latest `version` and keeps everything else from this tab. A question deleted
    elsewhere is sent again as a new question, because the server refuses ids no longer in the quiz
    (`question_not_in_quiz`). Questions added elsewhere are replaced, as the button says.
  - Only the quiz's owner can edit it, so a conflict is always the same lecturer in another tab or device.
  - Checked in Chrome with two tabs on the dev backend (throwaway MariaDB, test credentials): tab A saves, tab B
    gets "Changed elsewhere", Keep my changes saves B's title, and a fresh load shows it. No page errors.
  - 222 unit tests pass (2 new); `tsc --noEmit` and `pnpm build` are clean.

## F21 – Student pages without staff links; venue map with live location and deeper zoom
- **Depends on:** F16, F17
- **May change:** `src/StudentEntryFlow.tsx`, `src/student/SignIn.tsx` (the staff link only), `src/student-flow.css`,
  `src/admin/VenueMap.tsx`, `src/admin/venueGeo.ts`, `src/admin/venueGeo.test.ts`, `src/admin/admin.css`, this
  task's Status/Notes (asked for by the user on 6 Dec 2026)
- **Done when:** the student front page and the student sign-in page show no lecturer/admin sign-in link
  (lecturers use `/login`, the admin `/admin`). The venue map has a "Show my live location" button that follows the
  admin's position with a dot and accuracy circle (only in the browser, never sent), and zooms to level 22.
- **Status:** done
- **Notes:**
  - Zoom: OpenStreetMap has tiles to level 19; levels 20–22 enlarge them (`maxNativeZoom`), so the picture gets
    soft but corners can be placed more precisely. Sharper close-ups would need a satellite or aerial tile source
    with its own terms; not added.
  - Bug found while testing: a re-render changed the map container's `className` and wiped Leaflet's own classes,
    so the map went blank once location was on. The container's class is now fixed.
  - Checked in Chrome with a simulated GPS fix: the map centres on it at level 19, the dot and an 8 m circle show,
    zoom-in stops at 22, and the front page has no staff link. No page errors.

## F22 – Courses: admin creates and assigns lecturers; a default room for each course
- **Depends on:** B14 (on `backend`), F16, F7 (courses)
- **May change:** `src/api/schema.d.ts` (regenerated), `src/api/types.ts`, `src/api/endpoints.ts`,
  `src/api/courses.ts`, `src/api/courses.test.ts`, `src/api/lecture.ts`, `src/api/lecture.test.ts`,
  `src/admin/AdminCourses.tsx`, `src/admin/admin.css`, `src/lecturer/CourseScreen.tsx`,
  `src/lecturer/CourseFormDialog.tsx`, `src/lecturer/CourseLecturersPanel.tsx` (new), `src/lecturer/LiveLecture.tsx`
  (the room default only), `src/lecturer.css`, this task's Status/Notes (asked for by the user on 6 Dec 2026)
- **Done when:**
  - Admin → Courses has **New course** (code, title, term, content, room, lecturers) and each course shows a
    **Lecturers** panel where the admin ticks who teaches it. The course list shows lecturers and room.
  - Lecturers and the admin can set the course's **room** (one of the admin's venues, or none) when creating or
    editing a course. The course page shows its lecturers and room.
  - Opening a lecture pre-selects the course's room and still lets the lecturer pick another.
  - Unit tests for the new helpers; `pnpm test`, `tsc --noEmit` and `pnpm build` pass; checked in Chrome.
- **Status:** done
- **Notes:**
  - The admin's New course form has a room and a lecturer checklist. If the course is created but saving its
    lecturers fails, the dialog stays open with the reason and an "Open the course" button.
  - A lecturer's own new course makes them its lecturer (server side); they can't add co-lecturers, only the admin.
  - Opening a lecture: choosing a course with a room selects it and shows "This course's usual room"; a course
    without one keeps the room already chosen (`defaultRoom`, tested).
  - The course page uses the house icon for the room line; `Foundation.tsx` has no location icon and is locked.
  - Checked in Chrome on the dev backend (throwaway MariaDB, test credentials): the admin creates MKT 201 with
    Great Hall and two lecturers, removes and re-adds one; the second lecturer sees only that course and gets
    Great Hall pre-selected; on a phone the course switch keeps the room. No page errors. `pnpm e2e` passes.
  - 229 unit tests pass (6 new); `tsc --noEmit` and `pnpm build` are clean.

## F23 – Maps everywhere: satellite view, the room on the student's check-in, the lecturer's and admin's room card
- **Depends on:** F21, F22, B15
- **May change:** `src/api/schema.d.ts` (regenerated), `src/api/types.ts`, `src/api/endpoints.ts`,
  `src/api/checkin.ts` and its test, `src/api/lecture.ts` and its test, `src/components/mapLayers.ts` (new),
  `src/components/RoomMap.tsx` and `src/components/RoomMap.css` (new), `src/admin/VenueMap.tsx`, `src/student/CheckIn.tsx`, `src/student-flow.css`,
  `src/lecturer/LectureRoomCard.tsx` (new), `src/lecturer/LiveLecture.tsx`, `src/lecturer.css`,
  `src/admin/AdminLectures.tsx` (new), `src/admin/adminRoutes.ts` and `src/admin/adminRoutes.test.ts` (new), `src/admin/AdminApp.tsx`,
  `src/admin/admin.css`, this task's Status/Notes
  (asked for by the user on 6 Dec 2026: "shows as in the Google map" for students, lecturers and the admin;
  answers: all three places, inside/outside counts only for staff, satellite imagery without a Google key)
- **Done when:**
  - Every map uses satellite photos with road and place labels (Esri World Imagery, no key), with a switch to the
    street map. The venue editor keeps live location and zoom 22.
  - Student check-in: once the code is complete, the room's outline loads (`GET /checkin/venue`, once per code)
    and the student's location reading is drawn on it with its accuracy circle. The screen never says
    "inside" or "outside" itself: the server decides at check-in. The map code is lazy-loaded, so the student
    entry route stays under 150 kB gzipped.
  - Lecturer live view: a "Room" card with the outline and the live counts (checked in, turned away, flagged).
    No student positions.
  - Admin: a new **Lectures** tab lists recent lectures; opening one shows the same room card.
  - Tests for the new helpers; `pnpm test`, `tsc` and `pnpm build` are clean.
- **Status:** done
- **Notes:**
  - Satellite photos come from Esri's free World Imagery service (with its road and place-name layers) and need
    no key. Its terms ask for the credit line shown on every map, and heavy commercial use needs an ArcGIS account;
    the street map (OpenStreetMap) is one tap away on the layers button.
  - The student map shows the outline, the phone's reading and its accuracy circle, and never says inside or
    outside (AGENTS.md: the server decides). It uses the single reading taken by "Check location", not a live
    watch. The room is looked up once per complete code; the lookup shares check-in's rate limit (B15).
  - `RoomMap` is a region, not an image, so screen readers reach its zoom and layer buttons. Scroll-wheel zoom
    is off on these read-only maps so the page still scrolls.
  - The admin's Lectures tab follows each lecture's live stream, so counts update while check-in is open.
  - Checked in Chrome on the dev backend (throwaway MariaDB, test students): the satellite editor; a student's map
    appears only once the code is complete, then the dot after Check location (390 px, no sideways scroll);
    a student outside is turned away; lecturer and admin room cards show 1 checked in, 1 turned away, 0 flagged;
    the Satellite/Map switch works. No page errors. 235 unit tests pass (6 new); `tsc` and `pnpm build` are
    clean; the student entry chunk is 7.6 kB gzipped and Leaflet stays in its own chunk.
  - `pnpm e2e`: failed once on the first run after restarting the dev servers (output not kept), then passed twice
    in a row unchanged.

## F24 – Joined lecturers on Invites, the Google logo, and a front page that starts with the lecture code
- **Depends on:** F17, F22, F23
- **May change:** `src/admin/AdminInvites.tsx`, `src/admin/admin.css`, `src/StudentEntryFlow.tsx`,
  `src/student/Landing.tsx` (new), `src/student/SignIn.tsx`, `src/student/SignInParts.tsx`,
  `src/student/PasskeyStep.tsx`, `src/student-flow.css`, this task's Status/Notes
  (asked for by the user on 7 Dec 2026)
- **Done when:**
  - Admin → Invites lists the lecturers who have joined (name and email, from `GET /admin/lecturers`), reloaded
    with the invites, so a lecturer who signed up with an invite shows up at once.
  - Every student "Continue with Google" button shows the real Google "G" logo.
  - The front page (signed out) shows a lecture-code box. Tapping or typing in it, or pressing Join, opens a sheet
    asking the student to continue with Google (or use their passkey). Signed-in students see check-in as before.
  - After sign-up or sign-in finishes at /student, the student goes straight to check-in instead of a dead-end
    "You're signed in" page (which stays only as a fallback with an "Enter a lecture code" button).
  - `pnpm test`, `tsc` and `pnpm build` are clean; checked in Chrome.
- **Status:** done
- **Notes:**
  - The lecturer picker on the course form already listed invited lecturers once they had signed up (checked:
    an invite → sign-up → the new lecturer appears in the picker and on Invites). What was missing was a place
    to see them; Invites now shows "Lecturers who have joined". If the live site doesn't list them, the backend
    with `GET /admin/lecturers` (B14) isn't deployed yet: push `backend` first.
  - The Google "G" uses Google's own colours on a white chip, as Google's sign-in branding asks; those four
    colours and the white are the only raw colour values added.
  - The front page's code box is read-only: tapping it, typing a character or pressing Enter opens the sign-in
    sheet; Tab and Escape keep their usual jobs. Nothing typed is kept (no storage).
  - /student, once signed in, goes straight to check-in ("/"). The old "You're signed in" card shows only for
    the moment before the redirect, with "Enter a lecture code" and "Not you? Sign out".
  - `src/admin/admin.css` was listed but didn't need a change (the joined list reuses the invite list styles).
  - Checked in Chrome on the dev backend (throwaway MariaDB): sign-up with an invite, the Invites list and the
    course picker, the front page and its sheet at 390 px, the Google logo on /student, and a signed-in student
    sent from /student to check-in. No page errors. 235 unit tests pass; `tsc` and `pnpm build` are clean
    (student entry chunk 7.95 kB gzipped).

## F25 – A Lecturers tab for the admin, and location that students must share and can see on a map
- **Depends on:** F23, F24
- **May change:** `src/components/Foundation.tsx` (one new `location` icon only), `src/admin/AdminLecturers.tsx`
  (new), `src/admin/lecturerList.ts` and `src/admin/lecturerList.test.ts` (new), `src/admin/adminRoutes.ts` and
  its test, `src/admin/AdminApp.tsx`, `src/admin/AdminLectures.tsx` (heading only), `src/admin/admin.css`, `src/student/CheckIn.tsx`, `src/student-flow.css`,
  this task's Status/Notes
  (asked for by the user on 7 Dec 2026; the "Lectures" tab was expected to list lecturers, the staff)
- **Done when:**
  - Admin → **Lecturers** lists every lecturer account with its email and the courses it teaches (from
    `GET /admin/lecturers` and `GET /courses`; no contract change), with a filter and links to each course.
    The old "Lectures" tab is renamed **Lecture history** so the two aren't confused.
  - Check-in asks for the location as soon as it opens. Without a location reading the student can't check in:
    the screen explains how to allow it and offers Try again.
  - The location shows as a pin button with the accuracy. It opens a map sheet with the student's dot, its
    accuracy circle and (once the code is typed) the room outline, and a **Refresh location** button that takes a
    new reading. After "outside the room" the student is offered the map to refresh and try again.
    The screen still never says inside/outside itself.
  - Tests for the new helpers; `pnpm test`, `tsc` and `pnpm build` clean; checked in Chrome.
- **Status:** done
- **Notes:**
  - The Lecturers tab joins `GET /admin/lecturers` with `GET /courses` in the browser (`lecturersWithCourses`,
    tested); each course chip opens that course. Lecturers without a course show "No courses yet".
  - Check-in reads the location once when it opens. While there's no reading, the bottom button says "Allow
    location to check in" and only asks again; nothing is sent to the server without a location.
  - The map sheet uses the same look-only `RoomMap` as F23. Refresh takes a new high-accuracy reading
    (`maximumAge: 0`), never a cached one. A refused ("outside the room") reading is never reused.
  - The F23 map under the form was replaced by this sheet (its styles removed).
  - Checked in Chrome on the dev backend (throwaway MariaDB): Lecturers tab, filter and course chip; a student
    who blocks location can't send a check-in; a student reading just outside the hall is refused, opens the map
    (dot outside the outline), moves in, refreshes (dot moves), and checks in. No page errors.
    238 unit tests pass (3 new); `tsc`, `pnpm build` and `pnpm e2e` pass.

## F26 – A bare code box: front page and check-in without the extra text, index number after the code
- **Depends on:** F24, F25
- **May change:** `src/student/Landing.tsx`, `src/student/CheckIn.tsx`, `src/student-flow.css`,
  this task's Status/Notes (asked for by the user on 7 Dec 2026)
- **Done when:**
  - Front page (signed out): only the code box and the Join button show. The heading, lead, hint and the three
    steps are gone (the heading and label stay for screen readers only). Tapping the box still opens the sign-in
    sheet.
  - Check-in (signed in): no heading, lead, visible "Lecture code" label or index hint. The index-number field
    appears only once a full code is typed, and takes the focus. While the student types it, the lecture is
    looked up ("Finding your lecture…", then the room's name); an unknown or closed code shows on the code box.
  - Location stays required (F25); its card shows with the index field.
  - A signed-in student coming back goes straight to check-in (refresh cookie), as before: checked.
  - `pnpm test`, `tsc`, `pnpm build` and `pnpm e2e` pass; checked in Chrome.
- **Status:** done
- **Notes:**
  - The page headings and the "Lecture code" label are kept for screen readers (`visually-hidden`), so the
    screens still have a heading and labelled fields; nothing of them shows.
  - The index field appears when the code is 6 valid characters and the lookup hasn't refused it, and takes the
    focus (set from an effect: `autoFocus` doesn't work on a field added after load). An unknown or closed code
    shows on the code box and hides the index field until the code is changed.
  - The lookup (`GET /checkin/venue`, B15) runs once per code while the index is typed and shows the room's name.
  - Returning students: the refresh cookie signs them in and they land on the code box (checked in a new tab).
  - Checked in Chrome on the dev backend (throwaway MariaDB): front page shows only the box and Join; check-in
    shows only the box until a code is typed; unknown code; index focus; lecture found while typing; check-in.
    No page errors. 238 unit tests pass; `tsc` and `pnpm build` clean.
  - `pnpm e2e`: failed once waiting for lap 1's first question (on the first run after a fresh start of the dev
    servers; check-in itself had passed), then passed unchanged. The F23 run showed the same first-run failure.
    Not investigated further; a first-time compile of the quiz screen by the dev server is a guess, not proven.

## F27 – Invites and Lecture history under Lecturers; clear AI key and limit messages
- **Depends on:** F25, B16
- **May change:** `src/admin/adminRoutes.ts` and its test, `src/admin/AdminApp.tsx`, `src/admin/admin.css`,
  `src/api/schema.d.ts` (regenerated), `src/api/ai.ts` and its test, `src/admin/AdminLectures.tsx` (remove the
  stray "Add first item" button from its empty state, an F23 slip), this task's Status/Notes
  (asked for by the user on 7 Dec 2026)
- **Done when:**
  - The admin menu is Venues · Lecturers · Courses · Students. Lecturers has sub-tabs: Lecturers · Invites ·
    Lecture history (same addresses as before: /admin/lecturers, /admin/invites, /admin/lectures).
  - The AI dialog explains `ai_not_configured` (the admin must add a valid AI key) and `ai_provider_limit`
    (the AI provider's limit for this server is used up).
  - Tests; `pnpm test`, `tsc` and `pnpm build` clean; checked in Chrome.
- **Status:** done
- **Notes:**
  - The sub-tabs keep the old addresses, so bookmarks still work; the main menu shows Lecturers as active for all
    three.
  - AI: the real cause on the live site is the server's key (see B16). With a refused key the dialog now says the
    admin must add a valid key, instead of "isn't available right now".
  - Checked in Chrome on the dev backend (throwaway MariaDB, a deliberately invalid Gemini key): the menu and
    sub-tabs on all three pages, no sub-tabs elsewhere, and the AI dialog's message. No page errors.
    238 unit tests pass; `tsc` and `pnpm build` clean.

## F28 – The student's profile: courses, quizzes and review; "Enter code to join"; no passkey button
- **Depends on:** F26, B17
- **May change:** `src/api/schema.d.ts` (regenerated), `src/api/types.ts`, `src/api/endpoints.ts`,
  `src/api/history.ts` and `src/api/history.test.ts` (new), `src/StudentEntryFlow.tsx`, `src/student/Profile.tsx`
  (new), `src/student/CheckIn.tsx`, `src/student/Landing.tsx`, `src/student/SignIn.tsx`,
  `src/student/SignInParts.tsx`, `src/student-flow.css`, `e2e/lecture.e2e.ts` (the check-in heading it waits
  for, and a time limit on the "Start lap 1" click), this task's Status/Notes (asked for on 7 Dec 2026)
- **Done when:**
  - "Enter code to join" shows above the code box on the front page and on check-in.
  - A signed-in student has a profile button (their initials) at the top. The profile shows their name and index
    number, **My courses** (lectures attended of held, lecturers) and **My quizzes** (course, quiz, date, score),
    and Sign out. Opening a quiz shows its results; **Review answers** opens once the lecturer releases them
    (the existing result and review screens). Loading, empty and error states.
  - "I already set up a passkey" is gone from the sign-in sheet and from /student (a returning student's phone
    signs in by itself; after Google, a student with a passkey is asked for it anyway).
  - Admin: Invites and Lecture history already sit under Lecturers (F27); nothing to change.
  - Tests for the helpers; `pnpm test`, `tsc`, `pnpm build` clean; checked in Chrome.
- **Status:** done
- **Notes:**
  - The profile button shows the student's initials (top right of check-in) and opens the profile; the bottom
    button there goes back to "Enter code to join". Sign out returns to the front page.
  - Quiz results and review reuse `FinalResultsScreen` and `AnswerReviewScreen` with `GET /quiz-runs/{id}/result`
    and `/review`; Review answers stays off until the lecturer releases them.
  - A returning student without the refresh cookie still gets the passkey step after Google (`afterRestore`),
    so removing "I already set up a passkey" loses no way in.
  - The e2e failures seen in F23 and F26 ("Question 1 of 3" never seen) were the test, not the app: it clicked
    "Start lap 1" just as the app moved on to lap 1 by itself, and the click waited with no time limit. The
    trace showed the question on screen the whole time. The click now gives up after 2 s.
  - Checked in Chrome on the dev backend (throwaway MariaDB): heading on both screens; initials button; courses
    (attended 1 of 1, lecturer); a played quiz with 1 / 2; results with Review off before release and the review
    after; back to the code box; no passkey button in the sheet or on /student. No page errors.
    241 unit tests pass (3 new); `tsc`, `pnpm build` and `pnpm e2e` pass.

## F29 – Bring back the splash screen
- **Depends on:** F17, F28
- **May change:** `src/student/Splash.tsx` (new), `src/StudentEntryFlow.tsx`, `src/student-flow.css`,
  this task's Status/Notes (asked for by the user on 7 Dec 2026: "the splash screen loading at first it works but now
  is not")
- **Done when:**
  - Opening the site shows the branded splash again (the logo with its orbit and pulse, "Class Quiz" letter by
    letter), from the prototype (`103bbb6`), instead of the small "Checking your sign-in" spinner.
  - It stays at least ~1.2 s on the first load of a visit so it doesn't flash, and as long as sign-in takes.
  - Screen readers hear "Loading Class Quiz"; under reduced motion nothing moves.
  - `pnpm test`, `tsc`, `pnpm build` clean; checked in Chrome.
- **Status:** done
- **Notes:**
  - The prototype's `LoadingScreen` and its styles were dropped in `fcc65a0` (the API rewrite of the student
    entry); since then the loading state was a small spinner. Markup and CSS are restored as they were; the name
    is a paragraph (hidden from screen readers) and the region is a status named "Loading Class Quiz".
  - The minimum time applies to the first load only; Try again after an error moves on at once.
  - Before the student entry's code arrives the page is blank for a moment (`main.tsx` has no fallback; not
    changed: the chunk is about 9 kB gzipped).
  - Checked in Chrome (390 px): splash after ~0.2 s, code box after ~1.7 s; no animation under reduced motion;
    no page errors. 241 unit tests pass; `tsc` and `pnpm build` clean.

## F30 – Classes: create CS1, CS2…, add students, assign courses (admin portal and lecturer area)
- **Depends on:** B18, F22
- **May change:** `src/api/schema.d.ts` (regenerated), `src/api/types.ts`, `src/api/endpoints.ts`,
  `src/api/classes.ts` and `src/api/classes.test.ts` (new), `src/classes/ClassesArea.tsx` (new),
  `src/lecturer/RegisterImportDialog.tsx` (optional upload/title/reason props, so classes reuse it),
  `src/admin/adminRoutes.ts` and its test, `src/admin/AdminApp.tsx`, `src/LecturerApp.tsx` (Classes page and menu
  item only), `src/lecturer.css`, this task's Status/Notes (asked for on 7 Dec 2026)
- **Done when:**
  - Admin → **Classes** and the lecturer area's **Classes** list classes (name, students, courses) and create one.
  - A class page: rename and delete (its creator or an admin); its courses with **Assign a course** (courses the
    caller manages, when they manage the class) and unassign; its students (when allowed) with **Import CSV**,
    **Add student**, **Add existing** (search by name or index) and remove. Linked students: removal asks an
    admin for a reason, and a lecturer is told to ask an admin.
  - Results say what happened ("12 added to the register, 1 already there"); every error code has a message.
  - Tests for the API module; `pnpm test`, `tsc`, `pnpm build` clean; checked in Chrome.
- **Status:** done
- **Notes:**
  - One `ClassesArea` serves Admin → Classes (/admin/classes) and the lecturer menu's Classes (/lecturer/classes).
    The buttons follow `canManage` / `canSeeMembers` from the server; a course chip's unassign button shows only for
    courses the caller manages; "Assign a course" only when they manage the class.
  - The CSV import reuses `RegisterImportDialog` (new optional `upload`, `title`, `reasonText` props; a course's
    register import is unchanged).
  - Removing a linked student asks for a reason up front; any other removal that turns out to need one (a course or
    class with linked students) asks after the server says `reason_required`; a lecturer gets the "ask an admin"
    message.
  - Found, not changed (locked, `src/api/ai.ts`): `aiErrorMessage` reads `error.body.details.resetsAt`, but
    `ApiError.body` already is the details, so the cap message never shows the reset date.
  - Checked in Chrome on the dev backend (throwaway MariaDB): created CS1, added one student, imported a CSV
    (2 in, 1 repeated row skipped), assigned DEV101 ("3 students added to DEV101's register"), CS-001 refused in
    CS2 ("already in CS1"), added an existing register student (their own course row kept), removed a student
    (off the register); DEV101's lecturer sees CS1's students without the edit buttons and can unassign DEV101.
    No page errors. 246 unit tests pass (5 new); `tsc` and `pnpm build` clean.

## F31 – Premium glass design system: violet tokens, glass surfaces, spring buttons, toasts, skeleton shimmer
- **Depends on:** F1b (tokens)
- **May change:** `src/index.css`, `index.html` (theme colour only), `AGENTS.md` (the Design system section only),
  `src/components/Toast.tsx`, `src/components/toast.ts` and `src/components/toast.test.ts` (new), `src/main.tsx`
  (mount the toast host only), and in `src/quiz-play.css`, `src/lecturer.css`, `src/student-results.css`,
  `src/student-flow.css`, `src/admin/admin.css` only the hard-coded sky-blue values (to the new tokens),
  this task's Status/Notes
  (asked for on 7 Dec 2026, step 1 of 3. Decisions: violet primary replaces sky blue; all areas; successes as
  toasts, errors inline; a floating glass bar for students in step 2)
- **Done when:**
  - Tokens: deep plum-navy background, violet primary (`#a78bfa` accents, `#7c3aed → #5b5bf0` gradient for primary
    buttons), glass fills/borders/highlights, blur sizes, purple-tinted shadows, spring easing. AA contrast for
    text and buttons.
  - Glass only on top-level surfaces (cards, dialogs, sheets, toasts, floating bars); blur only on the floating
    ones. A still ambient violet/indigo light behind the page (no animation).
  - Buttons: instant press (scale) and a spring-like release; gradient primary, glass secondary.
  - Dialogs and sheets rise in; toasts slide in; skeletons shimmer (transform only).
  - `showToast()` from anywhere, shown by one host; auto-dismiss, dismiss button, errors stay inline.
  - Reduced motion: no motion. Reduced transparency: solid surfaces, no blur. More contrast: solid with borders.
  - `pnpm test`, `tsc`, `pnpm build` clean; checked in Chrome.
- **Status:** done
- **Notes:**
  - Contrast (measured): white on the gradient ends 5.70 and 5.00; accent `#a78bfa` on the background 7.06; muted
    text 8.39.
  - The student palette keeps its names (`--color-student-sky`…) with violet values, so the screens' stylesheets
    didn't need renaming; the student flow's own button and card colours are restyled in F32.
  - `showToast()` is ready; screens switch their success messages to it in F32/F33.
  - The main bundle grew from 11.8 to 15.3 kB gzipped (the toast host brings the shared icons along).
  - Checked in Chrome: front page and sign-in sheet (glass sheet, gradient Google button), lecturer quizzes with
    a toast, admin New course dialog. No page errors. 248 unit tests pass (2 new); `tsc`, `pnpm build` clean.

## F32 – Student pages in the glass design, with a floating bottom bar (Join · My quizzes · Profile)
- **Depends on:** F31, F28
- **May change:** `src/student-flow.css`, `src/quiz-play.css`, `src/student-results.css` (styles only),
  `src/student/StudentTabBar.tsx` (new), `src/student/Profile.tsx`, `src/student/CheckIn.tsx`,
  `src/StudentEntryFlow.tsx`, this task's
  Status/Notes (asked for on 7 Dec 2026, step 2 of 3)
- **Done when:**
  - Signed-in student pages have a floating glass bottom bar: **Join** (code box), **My quizzes** (history,
    results, review), **Profile** (name, index, courses, sign out). The active tab has a sliding highlight and a
    soft glow; 44 px+ targets; `aria-current`. Hidden while checking in, during a quiz and on results.
  - Student surfaces (code box, location card, profile lists, sign-in, quiz and results screens) use the glass
    tokens; primary buttons use the violet gradient; the old blue corner circle and dot grid are gone.
  - Nothing sits under the bar: the sticky action button and toasts move above it.
  - `pnpm test`, `tsc`, `pnpm build`, `pnpm e2e` pass; checked in Chrome at 360 and 390 px.
- **Status:** done
- **Notes:**
  - The bar lives in `StudentTabBar.tsx`; CheckIn and Profile take it as a `tabs` slot, so it never shows over
    results, the answer review, check-in progress or a quiz. `body.with-tabbar` lifts the sticky action and toasts.
  - Profile is split: **Profile** (name, index, courses, sign out) and **My quizzes** (history → results → review).
  - Answer letters are dark on the four bright chips (white on violet/mint/orange/coral was under AA).
  - `CheckIn.tsx`'s diff is mostly re-indentation (wrapped in a fragment with the bar).
  - `e2e/lecture.e2e.ts` needed no change.
  - Checked in Chrome at 360 and 390 px: action button ends above the bar (no overlap), tabs 52 px, no sideways
    scroll, active tab `aria-current`, bar hidden during the quiz. No page errors. 248 unit tests pass; `tsc`,
    `pnpm build` (student entry 9.98 kB gzipped) and `pnpm e2e` pass.

## F33 – Lecturer area and admin portal in the glass design; confirmations as toasts
- **Depends on:** F31, F32
- **May change:** `src/lecturer.css`, `src/admin/admin.css` (styles), `src/LecturerApp.tsx` (the quiz editor's
  success notice only), `src/admin/AdminStudents.tsx` (success notice only), `src/classes/ClassesArea.tsx`
  (success notices only), `src/lecturer/CourseLecturersPanel.tsx` ("Lecturers saved." only), this task's
  Status/Notes (asked for on 7 Dec 2026, step 3 of 3)
- **Done when:**
  - The lecturer phone menu is a floating glass pill: Home · Quizzes · Reports · Sessions (gradient) · Courses ·
    Classes, 44 px+ targets, the active tab highlighted; the page scrolls above it. The top bar, sidebar and
    tablet rail are glass; the active item glows softly.
  - The admin header and menus are glass; the active tab is violet.
  - Confirmations in the quiz editor, Admin → Students, Classes and the course Lecturers panel are toasts; their
    errors stay inline.
  - `pnpm test`, `tsc`, `pnpm build`, `pnpm e2e` pass; checked in Chrome on phone and desktop sizes.
- **Status:** done
- **Notes:**
  - The phone pill replaces the raised Sessions button with a gradient circle inside the row (Classes, added in
    F30, had broken the old fixed column layout). Toasts sit above the pill below 600 px.
  - Successes became `showToast(...)` through a local `notify()`; the inline success lines are gone, errors stay.
    `RegisterPanel` and the quiz library already had their own toasts and keep them.
  - Checked in Chrome: lecturer at 375 px (six 56/52 px tabs, no sideways scroll, active Classes), lecturer
    desktop (glass sidebar, active Courses), admin class page with a toast and no inline notice. No page errors.
    248 unit tests pass; `tsc`, `pnpm build` and `pnpm e2e` pass.

## F34 – AI cap message shows its reset date
- **Depends on:** F27
- **May change:** `src/api/ai.ts` (`aiErrorMessage` only), `src/api/ai.test.ts`, this task's Status/Notes
  (found during F27/F33, picked up on 8 Dec 2026)
- **Done when:**
  - `ai_cap_reached` reads `resetsAt` from the error's details (`ApiError.body` already holds them), so the
    message says the reset date.
  - The test builds the error the way `client.ts` does (details as the body).
  - `pnpm test`, `tsc` pass.
- **Status:** done
- **Notes:**
  - The old test passed `{ details: {...} }` as the body, matching the bug rather than `client.ts`, so it never
    caught it. 248 unit tests and `tsc` pass.

## F35 – Back to the original sky blue (keep the glass design)
- **Depends on:** F31, F32, F33
- **May change:** `src/index.css` (colour tokens, the ambient light and their comments), `src/lecturer.css`,
  `src/admin/admin.css`, `src/student-flow.css` (violet tints and comments only), `index.html` (theme colour),
  `AGENTS.md` (design colour line), this task's Status/Notes (asked for on 8 Dec 2026)
- **Done when:**
  - The palette is the pre-F31 navy and sky blue (`--color-primary #38bdf8`, background `#11162a`, light theme
    `#0369a1`); the primary gradient, glow, glass fill and ambient light are blue; no violet value is left.
  - Glass, motion, toasts and layout are unchanged. White text on the gradient and dark text on the primary
    still meet AA.
  - `pnpm test`, `tsc`, `pnpm build` pass; checked in Chrome.
- **Status:** done
- **Notes:**
  - Glass, gradient, glow and ambient light kept, recoloured: gradient `#0369a1 → #1d4ed8` (white text 5.9–6.7:1),
    sky `#38bdf8` with `#082f49` text (6.5:1). No violet value is left in `src/`, `index.html` or `AGENTS.md`.
  - Checked in Chrome (student join at 390 px, lecturer sign-in at 1280 px), no page errors. 248 unit tests,
    `tsc` and `pnpm build` pass.
  - Found, not changed: the lecturer sign-in footer reads "Use theadmin portal." (missing space).

## F36 – Lecturer sign-in: "Use the admin portal" keeps its space
- **Depends on:** F35 (found there)
- **May change:** `src/LecturerApp.tsx` (the "Admin? Use the admin portal." line only), this task's Status/Notes
  (asked for on 8 Dec 2026)
- **Done when:**
  - The footer reads "Admin? Use the admin portal." with a space before the link (`.account-link` is a flex row,
    which trimmed the space at the end of the text before the link; the sentence is now one inline span).
  - `pnpm test`, `tsc`, `pnpm build` pass; checked in Chrome.
- **Status:** done
- **Notes:**
  - Chrome renders "Admin? Use the admin portal." at 1280 px and 375 px. 248 unit tests, `tsc` and `pnpm build`
    pass. The other `.account-link` uses (sign-up links) hold only link text, so they were unaffected.

## F37 – Quiz editor: the question list scrolls on wide screens (after AI drafts)
- **Depends on:** F33
- **May change:** `src/lecturer.css` (the question list panel's overflow only), this task's Status/Notes (asked
  for on 8 Dec 2026)
- **Done when:**
  - From 1200 px the question list (capped at `100dvh - 220px`) scrolls inside its panel, so every question,
    including a long batch of AI drafts, can be reached, selected and edited. A later `overflow: hidden` on the
    panel (rounded corners) had cancelled the scroll.
  - Phones and tablets keep page scrolling as before.
  - `pnpm test`, `tsc`, `pnpm build` pass; checked in Chrome at 1280, 1100 and 390 px with 24 AI drafts.
- **Status:** done
- **Notes:**
  - Cause was older than the redesign (commit 103bbb6): the 1024 px block caps the list and sets
    `overflow-y: auto`, but a later `.question-list-panel, .question-form-panel { overflow: hidden }` won, so from
    1200 px (1024–1199 px resets the cap) any list taller than the screen was cut off.
  - Checked in Chrome with 24 AI drafts: before, 3547 px of list in a 580 px panel with no scroll at 1280 px; after,
    the list scrolls, question 24 opens in the editor and can be edited, also right after a (mocked) AI
    generation. 1100 px and 390 px were already fine and are unchanged. 248 unit tests, `tsc`, `pnpm build` pass.
  - Found, not changed: on wide screens the "drafts added" toast can sit over the editor's option D for a few
    seconds.

## F38 – Check-in: index after a confirmed code, friendly location messages, one location button; lecturers end a lecture; "Lecturer" label
- **Depends on:** F26, F25, F33
- **May change:** `src/student/CheckIn.tsx`, `src/api/checkin.ts` (location messages only), `src/api/checkin.test.ts`,
  `src/student-flow.css` (check-in location styles), `src/lecturer/LiveLecture.tsx` (End lecture),
  `src/lecturer.css` (live header), `src/LecturerApp.tsx` ("Creator" labels only), `e2e/lecture.e2e.ts` (the
  outside-the-room message only), this task's Status/Notes
  (asked for on 8 Dec 2026)
- **Done when:**
  - The index number field appears only after the server confirms the code (the room lookup answers); a wrong or
    closed code says so on the code box and no index field shows.
  - Location messages give no metres: outside the room reads "Out of class boundaries" with the room's name; a
    rough reading asks for a refresh. The server still decides.
  - The location control is one round button with the location icon (a coloured dot shows the reading's state); it
    opens the map with Refresh. Only a failed reading adds a short line of help.
  - The live lecture has "End lecture": after a confirmation it closes check-in and ends the quiz (whichever are
    still open) and shows "Lecture finished".
  - The lecturer sidebar says "Lecturer", not "Creator".
  - `pnpm test`, `tsc`, `pnpm build` pass; checked in Chrome.
- **Status:** done
- **Notes:**
  - The index field shows when the code's room lookup answers; if the lookup itself fails without refusing the
    code (network, rate limit), the field still shows and check-in decides.
  - Fixed on the way: on phones the floating student tab bar (F32) covered the location map sheet's Done and
    Refresh buttons, because dialogs sit inside the page column's stacking layer. The bar now hides while a dialog
    is open.
  - End lecture closes check-in (if open) and ends the quiz run (if not ended); Release answers stays available.
  - Checked in Chrome against the local backend: wrong code → error and no index field; real code → room name,
    then index; outside → "Out of class boundaries · SF 19. … 4 tries left."; inside → Checked in; End lecture
    with and without a quiz → lecture closed and run ended on the server; sidebar says "Lecturer". No page errors.
    249 unit tests, `tsc`, `pnpm build` and `pnpm e2e` pass (the e2e outside-room assertion now expects the new
    wording).
  - Found, not changed: the old `.checkin-location*` card styles in `student-flow.css` are now unused. The
    project rule "show the accuracy to the student" (AGENTS.md) now holds only through the map's accuracy circle.

## F39 – Geofence: a margin on every map, a touch-friendly outline editor, "test a spot", live student location
- **Depends on:** B19 (contract), F23, F25, F38
- **May change:** `src/api/schema.d.ts` (`pnpm gen:api`), `src/admin/VenueMap.tsx`, `src/admin/AdminVenues.tsx`,
  `src/admin/venueApi.ts`, `src/admin/venueGeo.ts`, `src/admin/venueGeo.test.ts`, `src/admin/admin.css` (venue
  styles), `src/components/RoomMap.tsx`, `src/components/RoomMap.css`, `src/lecturer/LectureRoomCard.tsx` (pass the
  margin), `src/student/CheckIn.tsx`, `src/api/checkin.ts` (location reading only), `src/api/checkin.test.ts`, this
  task's Status/Notes (asked for on 8 Dec 2026. Decisions: margin per room (default 20 m); GPS limit stays 50 m;
  admin tools: corners always draggable, add a corner where I stand, undo/redo, test a spot; students: live
  location that keeps the best reading)
- **Done when:**
  - Admin venue editor: corners are always draggable (no edit mode), "+" handles between corners add one, a
    selected corner can be removed; tapping the empty map adds corners until there are 3; "Start with a box" places
    a small square at the map centre. Undo and redo step through every change. "Add corner where I stand" drops a
    corner at the best of the live readings (after the selected corner, else at the end). "Test a spot" sends the
    tapped point, or the admin's live location, to `POST /venues/check-point` and shows inside / within the margin
    / outside with the distance. Touch targets are 44 px.
  - The admin sets the margin (0–100 m, default 20) per venue; every map draws it as a shaded band round the outline.
  - Students: the check-in screen tracks the location while it's open (watchPosition) and uses the most accurate
    reading of the last 30 s; the map's dot moves live without jumping the view; Refresh restarts tracking; tracking
    stops when the screen closes. A refused location reading isn't reused. No metres are shown to students.
  - `pnpm gen:api`, `pnpm test`, `tsc`, `pnpm build`, `pnpm e2e` pass; checked in Chrome (admin desktop and phone,
    student phone).
- **Status:** done
- **Notes:**
  - The editor is plain Leaflet now (numbered corner handles, "+" handles, a toolbar above the map); Geoman is no
    longer imported. `@geoman-io/leaflet-geoman-free` is still in `package.json` (not in this task's list), and the
    old `.leaflet-pm-toolbar` / `.venue-map-locate` rules in `admin.css` are unused.
  - "Add corner where I stand" goes after the selected corner, else into the edge it lengthens least (so it never
    joins the far side of the room); the new corner is selected, so walking round the room adds corners in order.
    It uses the best reading of the last 5 s.
  - Bugs found and fixed while checking in Chrome: a corner drag was dropped because selecting at drag start
    redrew the layers mid-drag (now selected on release); "Start with a box" zoomed with an animation while the
    layers were redrawn (now instant); a class change on the map element wiped Leaflet's own classes and blanked the
    map ("Test a spot" now marks the wrapper). Live tracking keeps going through brief "unavailable"/"timeout"
    errors once it has a reading; only "blocked" stops it.
  - Checked in Chrome against the local backend: box → drag (moved 42 px) → undo/redo → "+" → remove → margin 25 →
    create; list shows "4 corners · 25 m margin"; test a spot: centre "Inside", far "Outside, 118 m", where I stand
    "Within the margin"; add corner where I stand fits into the nearest edge; phone (390 px, touch): tools ≥ 44 px,
    tapping "+" adds a corner; student 12–15 m outside a 25 m-margin room: map shows the band, the dot moves live,
    check-in accepted and stored as inside. No page errors. 260 unit tests, `tsc`, `pnpm build`, `pnpm e2e` pass.

## F40 – Straight into the lap with no visible loading; near-edge flag; AI style, per-lap, rewrite one draft
- **Depends on:** B20 (contract), F38, F39, F27
- **May change:** `src/api/schema.d.ts` (`pnpm gen:api`), `src/api/lecture.ts` (`FLAG_TEXT`) + `src/api/lecture.test.ts` (its list), `src/StudentEntryFlow.tsx`
  (after check-in), `src/QuizPlay.tsx` (loading, saving and waiting screens), `src/quiz-play.css`,
  `src/api/ai.ts` + `src/api/ai.test.ts`, `src/api/endpoints.ts` (the rewrite path), `src/LecturerApp.tsx` (the AI dialog and the draft editor's rewrite
  buttons), `src/lecturer.css` (those parts), `e2e/lecture.e2e.ts` (the check-in → lap 1 and waiting steps), this
  task's Status/Notes (asked for on 8 Dec 2026. Decisions: straight into lap 1; lap ranking then an automatic
  jump; all four AI improvements)
- **Done when:**
  - Students: after check-in the first question of lap 1 shows at once with a "Checked in" toast (no "Checked in"
    screen, no Start button, no "Loading quiz"); lectures without a quiz keep the "Checked in" screen. The next lap
    is fetched while the current screen stays, so no loading screen shows. Between laps: the lap ranking, then a
    calm "Lap N complete · Lap N+1 starts soon" (no spinner, no "waiting for your lecturer", no connection
    status); it opens on its own. Only answers that can't be sent show a message.
  - Lecturers see the `near_edge` flag as "Near the room's edge".
  - The AI dialog has a question style (mixed, scenario, concept, calculation) and "the same number in every lap";
    each AI draft in the editor has Rewrite, Harder and Easier, which replace just that draft.
  - `pnpm test`, `tsc`, `pnpm build`, `pnpm e2e` pass; checked in Chrome.
- **Status:** done
- **Notes:**
  - Student: the quiz screen no longer shows "Loading quiz" (a blank, screen-reader-only "Opening the quiz" for the
    moment it takes); the next lap is fetched while the current screen stays. The end of a lap shows "Lap N
    complete", then the ranking, then "Lap N+1 starts soon" (after the last lap: "Your results are next"). The
    "Saved/Saving" label over each question is gone; only "Kept, resending" shows when answers can't be sent, and
    a lap's end then says the answers are safe on the device.
  - Already checked in (a second tap) also goes straight into the quiz, with "You're already checked in".
  - Rewrite / Make harder / Make easier show on saved AI drafts and wait until the quiz's changes are saved
    (the quiz is reloaded afterwards, so its version stays current). The AI dialog has Question style and "The same
    number in every lap" (with more than one lap); the summary shows the total.
  - Checked in Chrome against the local backend: check-in 12 m outside a 20 m-margin room → first question in
    under 0.3 s with the "Checked in" toast, no loading words or spinner seen while polling every 50 ms through
    lap 1 to "Lap 2 starts soon"; stored flag `near_edge`, shown to the lecturer as "Near the room's edge (in the
    margin)"; dialog "4 in each of 2 laps (8 in all)"; rewrite without an AI key shows the not-set-up message, a
    (mocked) success shows "Draft rewritten". No page errors. 263 unit tests, `tsc`, `pnpm build`, `pnpm e2e` pass
    (its steps now expect the toast and question, and "Lap 2 starts soon").

## F41 – Lap results and waiting screens in the sky-blue glass style
- **Note:** asked for as "F40" (approved by the user on 8 Dec 2026); F40 was already taken, so this is F41.
- **Depends on:** F35, F32, F19
- **May change:** `src/StudentResults.tsx`, `src/QuizPlay.tsx` (the "waiting" case, and passing data to the lap
  screens only – no change to question, answer, queue, SSE or results logic), `src/student-results.css`,
  `src/quiz-play.css`, `src/index.css` (new tokens only), `AGENTS.md` (Design system section: the new tokens),
  `src/components/ui.ts` and `src/components/ui.test.ts` (initials + celebration + "top %" helpers),
  `src/assets/trophy.svg` (new, ≤ 8 kB), `docs/design/lap-results-reference.png`, this task's entry.
  Everything else locked, incl. `../backend_DB`.
- **Done when:**
  - Colours only from the F35 palette; new tokens `--color-gold`, `--color-gold-soft`, `--shadow-glow-card`
    (hero card only), documented in AGENTS.md. Page-level cards use `--glass-fill`, no backdrop-filter.
  - Lap results: a hero card ("Lap N complete", rank or "Tied 2nd" "of N students", rank-change pill, icon stats
    "x of y correct so far" and total time). Celebrate (gold rank, gold avatar ring, gold trophy) only when rank ≤ 3
    and correct/total ≥ 0.6; otherwise a blue target icon and "Keep going – lap N+1 is a fresh start". No own rank:
    the "Answer a question to get a rank" state. "Top x%" only with 10+ students. Podium only with 3+ rows; rows as
    rounded glowing cards, gold/silver/bronze numbers for 1–3, own row with a "You" badge. One initials helper
    everywhere (full or short names give the same initials). Countdown bar (gradient, soft glow, lightning icon):
    "Lap N+1 starts in X s" when the next lap is unlocked, else "Back to the waiting room in X s"; a "Continue"
    button moves on now.
  - Waiting: "Lap N of M" with a Live / Reconnecting pill and a segmented lap bar; an hourglass with a slow pulse;
    "Your progress so far" (rank, x of y correct) from the ranking held (hidden if none); dots for the lap just
    played, answered vs missed, only when known on this device (hidden after a reload); "Your lecturer opens the
    next lap. Keep this page open."
  - Final results: the same hero card and list styles; buttons and logic unchanged.
  - No sidebar, new pages, routes or confetti. Transform/opacity animation only, off under reduced motion; solid
    under reduced transparency / more contrast. 360 px with no sideways scroll; WCAG AA on all text (gold-on-navy
    and white-on-gradient ratios reported). Lighthouse mobile on the lap screens: performance ≥ 90,
    accessibility ≥ 95 (scores reported).
  - Tests: celebration rule (rank and 60 % edges), podium threshold, top-% threshold, initials (full and short),
    countdown text (unlocked / locked). `pnpm test`, `tsc`, `pnpm build`, `pnpm e2e` pass; checked in Chrome at
    360 and 390 px with 1 and with 3+ students, a good and a poor score.
- **Status:** done
- **Notes:**
  - `docs/design/lap-results-reference.png` was not in the repository, so it isn't added; the screens follow the
    written description. Add the image yourself if you want it kept with the task.
  - Contrast (WCAG AA): gold `#fcd34d` on the navy background 12.4:1, on cards 11.1:1, on the hero gradient
    4.1–4.7:1 (used there only for the large rank number, ≥ 3:1 for large text; icons and rings ≥ 3:1); white on
    the hero gradient 5.9–6.7:1; light-theme gold `#92400e` on white 7.1:1. Silver/bronze reuse
    `--color-text-muted` and `--color-student-orange` (10.7:1 and 7.8:1 on cards).
  - Lighthouse 12.8 mobile on the production build (real lap with three students): lap results (snapshot, in
    place) accessibility 100, best practices 100; waiting room (snapshot) accessibility 100; waiting room (page
    load) performance 99, accessibility 100, best practices 96. The lap-results screen can't be reached by a page
    load (it only follows a lap), so it has no separate performance score; the page-load score covers its bundle.
  - Checked in Chrome at 360 and 390 px: 1 student good (trophy, gold, no podium), 1 student poor (target, "Keep
    going"), 12 students good (podium, Top 17 %, "Up 1", "Lap 2 starts in", Continue → lap 2), 12 students poor
    ("Tied 7th" on one line, "Down 2", Top 59 %), a timed-out question (dots: 1 answered, 2 missed; hidden after a
    reload), the final results (same hero and list, buttons unchanged), and with reduced motion + more contrast
    (inner boxes solid). No sideways scroll, no page errors. The ranking was replaced in the answer responses by the
    test to get each case; the lap itself was played for real.
  - The answered/missed marks are one line in the answer callback (recorded next to the queue add); the queue,
    question and SSE logic are unchanged. `BetweenLaps` (F40) still shows while answers are being saved.
  - Found, not changed: `api/history.ts` has its own `initials` for the profile avatar (locked here; the new
    `components/ui.ts` helper gives the same result for full names). The old `.own-rank-card`, `.ranking-podium`,
    `.next-lap-countdown` and `RankRow` styles are now unused by these screens. "Provisional" shows in the hero only
    on lap screens (the final page already has it in its header).
  - 268 unit tests (5 new), `tsc`, `pnpm build` and `pnpm e2e` pass.

## F42 – Waiting room: keep F40's calm wait
- **Depends on:** F40, F41
- **May change:** `src/StudentResults.tsx` (WaitingScreen only), `src/QuizPlay.tsx` (BetweenLaps only),
  `src/student-results.css`, `src/quiz-play.css` (the styles of those two only), this task's entry
  (approved by the user on 8 Dec 2026). Everything else locked.
- **Done when:**
  - WaitingScreen has no Live/Reconnecting pill and no "Your lecturer opens the next lap" line; the bottom line
    reads "It opens here on its own. Keep this page open." The unused `live` prop and its pill styles are removed.
    Lap N of M, the segments, the hourglass, "Your progress so far" and the answered/missed dots stay.
  - BetweenLaps (only while a lap's answers save) says just "Lap N complete" with the check icon, so "Lap N+1
    starts soon" appears once, on the waiting room.
  - The "Your answers are safe" retry screen is unchanged.
  - Tests updated if any assert the removed text; `pnpm test`, `tsc`, `pnpm build`, `pnpm e2e` pass; checked in
    Chrome at 360 px.
- **Status:** done
- **Notes:**
  - Removing the `live` prop also removed its one line at the call site in QuizPlay's "waiting" case
    (`live={live}`), which the task's own "remove the prop" needs; nothing else there changed. QuizPlay keeps its
    `live` state (still set by the event stream; no longer shown).
  - BetweenLaps now takes only `offline` and `lap`; its unused `.next-lap-note` style and the `.live-pill` styles
    were removed. No tests asserted the removed text.
  - Checked in Chrome at 360 px against the local backend (answers held 2.5 s so the saving screen shows): saving
    screen "Lap 1 complete" with the check icon; waiting room "Lap 1 of 2", two segments, hourglass, progress,
    3 dots, "It opens here on its own. Keep this page open.", no pill, "starts soon" once, no sideways scroll, no
    page errors. 268 unit tests, `tsc`, `pnpm build`, `pnpm e2e` pass.

## F43 – Cleanup: remove unused code and styles, and bring AGENTS.md up to date
- **Depends on:** F39, F41, F42
- **May change:** `package.json` + `pnpm-lock.yaml` (remove `@geoman-io/leaflet-geoman-free` only),
  `src/admin/admin.css`, `src/student-flow.css`, `src/student-results.css`, `src/quiz-play.css`, `src/lecturer.css`
  (unused rules only), `src/components/Foundation.tsx` (RankRow only, if nothing uses it), `src/api/history.ts` + its
  test (use the initials helper from components/ui.ts), `src/api/client.ts` (the legacy PIN participant token and
  session in sessionStorage, only if nothing sets or reads them outside client.ts), `AGENTS.md` (the "Known
  issues" list and the geolocation line), this task's entry (approved by the user on 8 Dec 2026). Everything else
  locked, incl. `../backend_DB`. No visible change for any user.
- **Done when:**
  - Every removal is proven unused (searched in all of `src/` and `e2e/`) and listed with that proof in Notes;
    anything still used is kept and said so.
  - Geoman removed; `.leaflet-pm-*`, `.venue-map-locate`, the old `.own-rank-card`, `.ranking-podium`/`.podium-*`,
    `.next-lap-countdown` and `.checkin-location*` rules gone where unused.
  - One initials helper (components/ui.ts); the profile avatar's initials are unchanged.
  - AGENTS.md "Known issues" says what is still true; the geolocation line matches F38/F39.
  - Gzipped sizes of the student entry and the CSS reported before and after.
  - `pnpm install`, `pnpm test`, `tsc`, `pnpm build`, `pnpm e2e` pass; checked in Chrome at 360 px (front page,
    check-in map, a lap result, the profile) and 1280 px (admin venue editor, lecturer quiz editor): no visual
    change, no page errors.
- **Status:** done
- **Notes:**
  - **How "unused" was proven.** A script (PostCSS) read every rule in the five stylesheets and searched every
    `.ts`/`.tsx` file in `src/` and `e2e/` plus `index.html` for each class as a whole word. A selector was removed
    only if a class it needs had 0 references. Never counted as unused: `is-*`/`has-*` state modifiers, classes
    Leaflet adds at run time (`leaflet-*`, but not Geoman's `leaflet-pm-*`), and classes the code completes at run
    time from a prefix (`button--${variant}` style). Inside `:is()`/`:where()` only the unused alternatives were
    dropped (the glass groups in `student-flow.css`, `student-results.css` and `admin.css` keep their live
    members); classes inside `:not()` don't count. Media queries left empty were removed. A second run of the
    script finds nothing left.
  - **Removed (0 references each):**
    - `src/admin/admin.css`: 7 selectors removed; these 5 classes had 0 references: .admin-notice .button-container .leaflet-pm-toolbar .venue-card .venue-map-locate
    - `src/student-flow.css`: 152 selectors removed; these 37 classes had 0 references: .before-card .card-title-row .checkin-location .checkin-location--button .checkin-location__open .checkin-location__pin .checkin-location__text .checkin-location__value .checkin-room__map .dialog-symbol .download-card .download-symbol .fallback-link .hero-delight-hint .landing-brand .landing-code__hint .landing-content .landing-divider .landing-error .landing-header .landing-profile .landing-steps .leave-button .minimal-ready-screen .sheet-grabber .sheet-position .student-code-input .student-dialog .student-form .student-hero-art .student-pin .student-pin-boxes .student-sheet .success-message .unlock-area .waiting-top .welcome-toast
    - `src/student-results.css`: 103 selectors removed; these 31 classes had 0 references: .answer-review-item .connection-waiting .explanation-loading .filter-chips .last-updated .next-lap-countdown .no-answer-message .own-rank-card .own-rank-number .own-rank-top .pinned-divider .podium-avatar .podium-block .podium-crown .podium-place .provisional-note .rank-change .rank-change-arrow .rank-skeletons .rank-stats .ranking-list .ranking-list-title .ranking-loading-list .ranking-podium .ranking-rows .result-info-banner .review-error-state .review-helper .review-option .skeleton-card .student-total
    - `src/quiz-play.css`: 20 selectors removed; these 8 classes had 0 references: .back-toast .low-time-message .next-lap-sheet .next-lap-status .phase-placeholder .shared-time-hint .student-code-input .sync-icon
    - `src/lecturer.css`: 138 selectors removed; these 33 classes had 0 references: .ai-draft-preview .ai-file-icon .ai-generator-dialog .ai-generator-heading .ai-preview-row .ai-reference-list .automatic-lap-note .class-notice .generate-ready-orb .insight-alert .lecturer-dialog .lecturer-overlay .lecturer-placeholder .live-control-actions .live-control-card .live-control-icon .live-hero-grid .live-state-pill .mobile-tab-decoration .question-source-upload .quiz-notice .recent-sessions .selected-quiz-summary .session-access-card .session-checklist .session-complete .session-field-error .session-overview-grid .session-pin-card .session-qr-wrap .session-row-card .session-row-icon .session-setup-card
  - **Removed keyframes** with no `animation` or code reference: `welcome-in`, `welcome-out`, `pin-caret`,
    `splash-name-in` (student-flow.css), `generate-ready-pulse` (lecturer.css).
  - **Geoman**: `@geoman-io/leaflet-geoman-free` had no import in `src/`, `e2e/`, `vite.config.ts` or `index.html`
    (F39 replaced it); removed with `pnpm remove`. The lockfile lost Geoman and the packages only it needed
    (`@turf/*`, `lodash`, `polyclip-ts`, …); nothing was upgraded (`tslib` is only marked optional now).
  - **Kept, still used:** `RankRow` (used by the design-system page, `App.tsx`). The legacy PIN participant token
    and session in `sessionStorage` (`client.ts`): `auth.ts` clears both on sign-out and `sessions.ts`/`results.ts`
    send "participant" requests that read the token, so they stay.
  - **Initials:** `api/history.ts` now re-exports the helper from `components/ui.ts` (one implementation;
    `StudentEntryFlow.tsx`'s import is unchanged). Its test checks it is the same function; every name the old
    helper handled gives the same initials ("Ama Mensah" → AM, "  kofi  " → K, "Esi Ama Owusu" → EO).
  - **AGENTS.md:** all five known issues were already fixed (escaping, CSV cells and a real QR in F1; no tokens in
    localStorage in F2; SSE instead of polling in F5) and are marked so; the geolocation line now describes live
    `watchPosition` tracking (F39) and the map dot with its accuracy circle, no metres (F38/F39).
  - **Sizes (gzipped):** all CSS 45.90 → 40.25 kB (StudentEntryFlow CSS 6.50 → 4.93, student-flow 7.15 → 4.80,
    lecturer 11.84 → 10.24, admin 2.95 → 2.82). Student entry JS: `index` 15.52 → 15.53 kB, `StudentEntryFlow`
    11.40 → 11.33 kB (Geoman was never in the bundle, so JS is unchanged).
  - **No visual change:** screenshots of the front page, the check-in map, a lap result and the profile (360 px)
    and the admin venue editor and lecturer quiz editor (1280 px) on the production build, before and after,
    compared pixel by pixel: four identical; the map and profile differ only where two runs before the change
    already differed (anti-aliasing in the map text; the profile's "Attended 0 of N lectures" grows by one lecture
    per run). No page errors. `pnpm install`, 268 unit tests, `tsc`, `pnpm build`, `pnpm e2e` pass.

## F44 – Student sign-up: drop "You can have 2 devices." from the passkey step
- **Depends on:** F28
- **May change:** `src/student/PasskeyStep.tsx` (that sentence only), this task's entry (asked for on 8 Dec 2026)
- **Done when:** the passkey step's intro ends at "…you're signed in without Google."; nothing else changes.
  `pnpm test`, `tsc`, `pnpm build` pass.
- **Status:** done
- **Notes:**
  - Kept on purpose: "You already have 2 devices. Lost one? Ask your admin to reset your passkeys." It only shows
    when a student has reached the limit and needs to know what to do.
  - No test or e2e step used the removed sentence. 268 unit tests, `tsc`, `pnpm build` pass. Not checked in
    Chrome: the passkey step needs a real Google sign-in, which the local test setup can't do; the change is
    one sentence of static text.

## F45 – Live lecture: say that laps open on their own
- **Depends on:** B21, F38
- **May change:** `src/lecturer/LiveLecture.tsx` (the quiz card's button label and a note), `e2e/lecture.e2e.ts` (that
  button's name), this task's entry (asked for on 8 Dec 2026, with B21)
- **Done when:** while the quiz runs, the button reads "Open lap N now" and a short note says laps open on their own
  once check-in has closed and the quiz ends after the last lap; `pnpm test`, `tsc`, `pnpm build`, `pnpm e2e` pass;
  checked in Chrome.
- **Status:** done
- **Notes:**
  - Checked in Chrome against the B21 backend: a student finished lap 1 and waited; the lecturer only closed
    check-in; lap 2 opened on its own about 2 s later (next autopilot tick) and the student was moved into it; after
    the last answer the quiz ended on its own about 2 s later (audit: SYSTEM auto_unlock, SYSTEM auto_end); a refresh
    then showed "Enter code to join" instead of the waiting room. The live screen shows "Open lap 2 now" and the
    note. No page errors. 268 unit tests, `tsc`, `pnpm build`, `pnpm e2e` pass (the e2e opens lap 2 while check-in
    is open, so the autopilot stays out of its way).

## F46 – Answer pop-ups and haptics
- **Depends on:** B22, F40, F41, F43
- **May change:** `src/api/schema.d.ts` (`pnpm gen:api`), `src/api/play.ts` + test (read ack results),
  `src/api/student.ts` + test (haptics setting), `src/QuizPlay.tsx` (question screen: tap feedback and the pop-up
  only), `src/quiz-play.css`, `src/components/haptics.ts` + `haptics.test.ts` (new),
  `src/components/AnswerBurst.tsx` (new), `src/student/Profile.tsx` (the haptics switch), `src/student-flow.css`
  (that switch), `src/LecturerApp.tsx` (quiz settings: the instantFeedback switch + warning only),
  `src/lecturer.css` (that switch), this task's entry; and, approved when asked during the task,
  `src/api/endpoints.ts` (the settings path) and `src/api/quizzes.ts` + test (the editor's quiz model carries
  `instantFeedback`). (Approved on 8 Dec 2026. Sent as "F44"; numbered F46 because F44 and F45 were taken.)
- **Done when:**
  - Haptics: a short tap buzz (~15 ms) on choosing any answer; a happy pattern on a correct pop-up; nothing on
    wrong or timeout. `navigator.vibrate` only where it exists (no errors on iPhone); off when the student's
    `haptics` is false. Profile has "Vibration" on/off saved to the server (shows "Not supported on this
    phone" where vibrate is missing).
  - Pop-up (only when the ack has results): after a tap the answer is sent at once; if its result arrives within
    ~800 ms, show for ~900 ms then move on: correct → a burst of fun emojis (🎉🔥😎💯🙌🚀🥳, a random pair) and a
    random short line ("Nailed it!", "Big brain!", "Chale, correct!", "On fire!"); wrong → calm "Not this time"
    with no correct answer shown. If no result in time (slow/offline), move on as today with no pop-up. Never
    block the quiz; the next question's timer starts when it shows.
  - The pop-up is announced (`role="status"`: "Correct" / "Not correct"), CSS-only (transform/opacity), static
    under `prefers-reduced-motion`, no new packages, 360 px safe.
  - Lecturer quiz settings: "Show right/wrong after each answer" switch (off by default) with the note
    "Students may share answers with classmates."
  - Tests: haptics guard and setting, ack results parsing, pop-up decision (correct / wrong / none / late).
    `pnpm test`, `tsc`, `pnpm build`, `pnpm e2e` pass; check in Chrome at 360 px with the switch on and off, and
    offline.
- **Status:** done
- **Notes:**
  - **Pop-up component:** new `components/AnswerBurst.tsx`. `CelebrationLayer.tsx` was not reused: it is a
    page-wide double-tap effect with its own listener, 28 particles and a fixed "Hurray!" message.
  - **How the wait works.** The answer is sent at the tap (before F46 it was sent 400 ms later). The screen then
    waits for that answer's result, at most 800 ms. A result in time shows the pop-up for 900 ms; anything else
    moves on with no pop-up, never sooner than the 400 ms the chosen answer was always shown for. The app can't
    know a quiz has right/wrong on until the first ack, so the first answer waits for its ack; once an ack comes
    without `results`, later answers move on after 400 ms exactly as before. Offline, or while answers are being
    resent, nothing waits for a result. The countdown stops when an answer is chosen (it used to keep ticking
    for the 400 ms). The next question's timer starts when it shows, as before.
  - A right answer tapped in under 300 ms is stored without credit by the server (B22), so its pop-up is
    "Not this time".
  - **Haptics:** `components/haptics.ts` checks for `navigator.vibrate` on every call and never throws. Tap: 15 ms;
    correct: 20-40-20-40-45 ms; nothing on wrong or timeout. The student's setting comes with their profile at
    sign-in (`studentHaptics` in `api/student.ts`, on until the server says otherwise) and Profile → Settings →
    "Vibration" saves it with `PUT /students/me/settings`; the switch follows what the server stored, goes back if
    the save fails, and is disabled offline. Turning it on gives one short buzz. Not tested on a real phone:
    desktop Chrome accepts `vibrate` and does nothing, so the checks used a recording stand-in.
  - **Announced:** the question screen has one always-present `role="status"` line that reads "Correct" or
    "Not correct"; the visible pop-up is `aria-hidden`, so it isn't read twice.
  - **Lecturer:** the switch reuses `.quiz-switch`, so `lecturer.css` did not change. It saves with the quiz like
    Randomise (autosave, same version rule). A copied quiz keeps the setting.
  - `StudentUser` did not gain a required `haptics` field: `studentSignIn.test.ts` (locked) builds one without
    it. `StudentSettings` is read from `schema.d.ts` in `student.ts` because `types.ts` is locked.
  - oxfmt reformats all of `quiz-play.css` and `student-flow.css`; only this task's rules were added, the rest
    of both files is untouched.
  - Checked in Chrome at 360 × 740 against the B22 backend with a scripted lecture (not kept in the repo): switch
    on: correct pop-up (two different emojis, a line from the list, "Correct" announced, tap + happy buzz), wrong
    pop-up under reduced motion (no animation, "Not correct", tap buzz only, nothing marks the right option), a
    1.6 s slow reply (no pop-up, moved on at about 800 ms, the answer still counted), offline (no pop-up, moved on
    at about 400 ms, the answer was sent when back online: 3 of 4 correct); switch off: no pop-up, about 400 ms
    per answer as before; a browser without `vibrate`: no errors, "Not supported on this phone"; Profile switch
    off, reload, still off, on again; lecturer switch at 1280 and 360 px saved both ways. No page errors, no
    sideways scroll. The pop-up sits over the first option for its 900 ms.
  - The dev database had been at schema version 10; starting the B22 backend took it to 15. The checks left a few
    quizzes titled "F46 …" and closed lectures in it, as `pnpm e2e` does.
  - 282 unit tests, `tsc`, `pnpm build`, `pnpm e2e` pass. The e2e plays a quiz with the switch off; no e2e covers
    the switch on (`e2e/` is locked for this task).

## F47 – The "admin portal" link on the sign-in screen is a full touch target
- **Depends on:** F43
- **May change:** `src/lecturer.css`, this task's entry (approved on 9 Dec 2026, from the security and
  responsiveness test of the same day)
- **Done when:**
  - The "admin portal" link on `/login` is at least 44 px tall (`--touch-target`); the line looks the same.
  - Checked at 360 and 1280 px. `pnpm build` passes.
- **Status:** done
- **Notes:**
  - One rule: `.account-link a` is an inline-flex box with `min-height: var(--touch-target)`. The link was 82 × 18 px;
    it is now 82 × 44 px at 360 and 1280 px, the row stays 48 px, nothing scrolls sideways, and it looks as before.
    The same rule covers any other link inside `.account-link`.
  - Pure styling, so no new test. 282 unit tests and `pnpm build` pass.

## F48 – Content-Security-Policy on Railway
- **Depends on:** F43
- **May change:** `deploy/railway/Caddyfile`, this task's entry (approved on 9 Dec 2026)
- **Done when:**
  - The Railway web service sends the same Content-Security-Policy as the backend's `deploy/Caddyfile` (B27).
- **Status:** done
- **Notes:**
  - Same header text as `backend_DB/deploy/Caddyfile` (compared with diff). `caddy adapt` (caddy:2 image) accepts the
    file. The policy was checked in Chrome against `pnpm build` under B27: 0 violations on 19 screens, both map tile
    hosts load.
  - Takes effect on the next Railway deploy of the web service. If a new outside host is ever added (a font, an
    analytics script, another tile server), it must be added to both Caddyfiles or the browser will block it.

## F49 – Scrubbed web error tracking and jittered stream reconnects
- **Agent:** Codex #3 · **Wave:** P1 wave 1 · **Plan:** `docs/superpowers/plans/2026-12-12-p1-production-hardening.md`,
  Task F49
- **Depends on:** none
- **May change:** `src/observability/sentry.ts` (new), `src/observability/sentry.test.ts` (new), `src/main.tsx`,
  `src/api/play.ts`, `src/api/lecture.ts`, `src/api/play.test.ts`, `src/api/lecture.test.ts`, `package.json`,
  `pnpm-lock.yaml`, `deploy/railway/Caddyfile`, `.env.example`, this task's Status/Notes (approved by the owner on
  12 Dec 2026)
- **Done when:**
  - `reconnectDelay(failures, random = Math.random)` in `src/api/play.ts` replaces `RECONNECT_DELAYS_MS` in both
    stream clients: 250–3000 ms after a routine drop (`failures === 0`), then `2^failures` s × (0.5–1), capped at
    30 s. The six values in the plan's Step 1 are tested.
  - `initSentry(dsn = import.meta.env.VITE_SENTRY_DSN)` with `@sentry/browser` (exact version): does nothing and
    returns `false` when the DSN is empty; `sendDefaultPii: false`, no tracing.
  - `scrubEvent` removes the user, request query, cookies, headers, body and extras, turns digit-only path
    segments into `{id}`, drops console breadcrumbs and strips queries from fetch breadcrumbs. Tested.
  - The Railway CSP `connect-src` adds `https://*.ingest.sentry.io https://*.ingest.de.sentry.io`;
    `.env.example` lists `VITE_SENTRY_DSN=` empty.
  - `pnpm test` and `pnpm build` pass.
- **Status:** done
- **Notes:**
  - Added Sentry event scrubbing and conditional initialization, plus jittered reconnect delays for both streams.
  - `pnpm test` passed (285 tests) and `pnpm build` passed.
  - `backend_DB/deploy/Caddyfile` (VPS, unused) carries the same CSP. It is on the other branch, so it is not
    changed here; the lead records it for a later backend task.

## F50 – App-shell service worker and answer resend on reconnect
- **Agent:** Codex #4 · **Wave:** P1 wave 2 · **Plan:** `docs/superpowers/plans/2026-12-12-p1-production-hardening.md`,
  Task F50 (the test approach below replaces the plan's hook-rendering test: Vitest runs in Node with no DOM)
- **Depends on:** F49 (shares `package.json`)
- **May change:** `package.json`, `pnpm-lock.yaml`, `vite.config.ts`, `src/offline/reconnect.ts` (new),
  `src/offline/reconnect.test.ts` (new), `src/QuizPlay.tsx` (only to call the hook with the existing `flush`),
  this task's Status/Notes (approved by the owner on 12 Dec 2026)
- **Done when:**
  - `watchReconnect(win: EventTarget, doc: EventTarget & { visibilityState: string }, flush: () => void): () => void`
    calls `flush` on `online`, and on `visibilitychange` only when `visibilityState === "visible"`; the returned
    function removes both listeners. `useResendOnReconnect(flush)` wraps it in `useEffect` with `window` and
    `document`. Tested in Node with `new EventTarget()` fakes: online → 1 call, visible → 2, hidden → still 2,
    after cleanup no more calls.
  - `QuizPlay.tsx` calls `useResendOnReconnect` with its existing `flush` (failures still go to `showProblem`).
  - `vite-plugin-pwa` (exact version) generates a service worker: `registerType: "autoUpdate"`,
    `manifest: false`, workbox `navigateFallback: "/index.html"`, `navigateFallbackDenylist: [/^\/api\//]`,
    `globPatterns: ["**/*.{js,css,html,svg,png,woff2}"]`, `skipWaiting: false`, `clientsClaim: false`. Nothing under
    `/api/` is ever cached; a new version takes over on the next load, never mid-quiz.
  - `pnpm test` and `pnpm build` pass, and the build output contains `sw.js`.
- **Status:** done
- **Notes:**
  - Codex #4 wrote `watchReconnect` / `useResendOnReconnect` and its Node test; npm kept resetting inside its
    sandbox, so the lead added `vite-plugin-pwa` 1.3.0 (supports Vite 8; 2.0.0 exists, not taken: no upgrades in
    this task) and the config. The lockfile only adds the plugin's own dependencies (Workbox, Babel tooling).
  - `QuizPlay.tsx` passes a `useCallback`-wrapped resend, so the listeners aren't re-added on every render.
  - Changed from the "Done when" list: `registerType: "prompt"` instead of `"autoUpdate"`. The plugin's
    autoUpdate mode always adds `self.skipWaiting()` and `clientsClaim()`, ignoring the workbox options, which would
    let a new version take over mid-quiz. With "prompt" and no prompt UI, a new version waits until every
    ClassQuiz tab (or the installed app) is closed. The built `sw.js` calls `skipWaiting` only on a
    `SKIP_WAITING` message, which nothing sends.
  - Checked in `dist/`: `sw.js` and `registerSW.js` are generated, 44 files precached (812 KiB), navigation falls
    back to `/index.html` except `/^\/api\//`, and no `/api` URL is precached. CSP needs no change
    (`script-src 'self'`, `worker-src 'self'`).
  - `pnpm test`: 25 files, 286 tests pass. `pnpm build` passes.

## F59 – Install ClassQuiz from the browser (phones and laptops)
- **Agent:** Codex #3 · **Design:** `docs/superpowers/specs/2026-12-12-install-and-push-design.md` (approved by the
  owner on 12 Dec 2026)
- **Depends on:** F50 (service worker)
- **May change:** `vite.config.ts` (turn the manifest on), `index.html` (Apple tags), `public/icons/**` (new, generated
  from `public/class-quiz-icon.png`), `src/install/**` (new: platform detection, the invite, tests), `src/main.tsx`
  (one import that captures `beforeinstallprompt` before any screen mounts), `src/student/PasskeyStep.tsx` (show the
  invite once the first passkey is registered), `src/student/Profile.tsx` ("Install the app" entry),
  `src/LecturerApp.tsx` (render the invite once after a lecturer's sign-in; nothing else in that file), this task's
  Status/Notes
- **Done when:**
  - Manifest (via `vite-plugin-pwa`): `id` and `start_url` `/`, `scope` `/`, `name` and `short_name` "ClassQuiz",
    `display` `standalone`, `theme_color` and `background_color` `#11162a`, icons 192 and 512 px (`any`) and 512 px
    `maskable` (logo inside the 80 % safe zone on `#11162a`). `registerType` stays `"prompt"` (see F50 Notes).
  - `index.html`: `apple-touch-icon` 180 px from `public/icons/`, `apple-mobile-web-app-capable`,
    `mobile-web-app-capable`, `apple-mobile-web-app-title` "ClassQuiz". Icons are plain Git files (not LFS: the
    `Frontend/public/**` rule already covers them); the build's LFS check passes.
  - `src/install/platform.ts`: a pure `installMode(env)` returning `"installed" | "prompt" | "ios" | "safari-mac" |
    "firefox" | "unsupported"` from `{ userAgent, maxTouchPoints, standalone, hasPromptEvent }` (iPadOS reporting a
    Mac user agent with touch counts as iOS). Tested for iPhone Safari, iPad (Mac UA + touch), Android Chrome,
    Windows/Linux Chrome and Edge, macOS Safari, Firefox, and an already-installed app.
  - The invite: "prompt" → an "Install ClassQuiz" button that calls the saved `beforeinstallprompt`; "ios" → the
    steps "Tap Share, then Add to Home Screen"; "safari-mac" → "File → Add to Dock"; "firefox" → "To install,
    open ClassQuiz in Chrome or Edge"; "installed"/"unsupported" → nothing. It shows once after the first passkey is
    registered (students) and after a lecturer's sign-in, never during check-in or a quiz; "Not now" hides it
    (a `localStorage` flag holding only `"dismissed"`), and Profile always offers it again.
  - Works at 360 px, keyboard and screen-reader friendly, respects reduced motion; same look as the current screens.
  - `pnpm test` and `pnpm build` pass; `dist/manifest.webmanifest` exists and lists the three icons.
- **Status:** done
- **Notes:**
  - Codex #3 built the manifest, icons, Apple tags, `installMode()` (+ tests), the `beforeinstallprompt` capture and
    the invite (student passkey step, Profile, lecturer sign-in). Its sandbox couldn't commit; the lead reviewed and
    committed.
  - Lead fixes in review: the invite uses the shared `Button` (it had plain unstyled buttons); the passkey step only
    shows its extra "Passkey ready" screen when this device has something to install
    (`canShowInstallInvite()`); the Apple icon is now opaque (made from the maskable icon), because iOS shows a
    transparent corner as black.
  - `pnpm test`: 26 files, 295 tests. `pnpm build` passes; `dist/manifest.webmanifest` lists the 3 icons; the LFS check
    passes (icons are plain Git files).
  - Not checked on real devices yet: install on iPhone Safari, Android Chrome, and desktop Chrome/Edge/Safari.

## F63 – Student removes their own device (Profile)
- **Agent:** Claude session · asked for by the owner on 12 Dec 2026; the admin half moved to F64
- **Depends on:** B43 (merged; `DELETE /students/me/passkeys/{passkeyId}` needs a passkey-verified session, else 403
  `passkey_required`). API types are already regenerated on `frontend`.
- **May change:** `src/student/Profile.tsx`, `src/api/student.ts`, `src/api/student.test.ts`, this task's Status/Notes
- **Done when:**
  - Profile lists the student's devices (label, added, last used) with **Remove** on each. A confirm dialog says
    "This signs you out on every device. Sign in again with your other passkey, or with Google." After removing,
    the app signs out and goes to sign-in.
  - `passkey_required` shows "Sign in with one of your passkeys to remove a device. Lost every device? Ask the
    admin." `passkey_not_found` and `rate_limited` in plain words.
  - 360 px, keyboard and screen-reader friendly; same look as the current screens; `pnpm test` and `pnpm build`
    pass; `tsc --noEmit` stays at 0 errors.
- **Status:** done
- **Notes:**
  - Wording follows B48 (one passkey per student), not the "other passkey" texts written before it. The dialog says
    "This signs you out on every device. To sign in again, continue with Google and set up a passkey on the phone
    you want to use." `passkey_required` → "Sign in with your passkey to remove it. Lost your phone? Ask the
    admin." The section is "My device".
  - The DELETE path is built from `endpoints.myPasskeys` in `student.ts`, so `endpoints.ts` (locked) didn't change.
  - After a removal the app uses Profile's existing sign-out (push off first, at most 2 s, then sign-out and
    reload). The dialog stays open with its button busy until then, so nothing looks stuck.
  - Checked in Chromium at 360 px against `vite preview` with a stand-in API: the device shows with its dates,
    the dialog, DELETE → logout → back to the signed-out start. No sideways scroll.
## F60 – Web push in the app: permission card, switches, service-worker handlers
- **Agent:** Codex #3 · **Design:** `docs/superpowers/specs/2026-12-12-install-and-push-design.md` (approved)
- **Depends on:** B40 (merged on `backend`: `GET /push/public-key`, `POST`/`DELETE /push/subscriptions`), F59.
  Run `pnpm gen:api` first (the contract also already has B43's routes; leave those for F63).
- **May change:** `src/api/schema.d.ts` (generated), `src/api/push.ts` + `src/api/push.test.ts` (new),
  `src/push/**` (new: the permission card and a small push-state module, with tests), `public/push-sw.js` (new),
  `vite.config.ts` (only `workbox.importScripts: ["/push-sw.js"]`), `src/StudentEntryFlow.tsx` (show the card),
  `src/student/Profile.tsx` (a Notifications switch; turn push off on sign-out), `src/LecturerApp.tsx` (the card,
  a Notifications switch in the profile dialog, push off on sign-out; nothing else), `src/student/LinkAccount.tsx`
  and `src/api/student.ts` (the consent sentence and `CONSENT_VERSION` "2026-12-push"), this task's Status/Notes
- **Done when:**
  - `public/push-sw.js`: on `push`, shows `title`/`body` with the app icon, `tag` when present, and `data.url`;
    on `notificationclick`, focuses an open ClassQuiz window and navigates it to `url`, or opens a new one. Ignores
    payloads that aren't JSON with `kind`, `title`, `body`, `url` (a `url` must start with `/`).
  - `src/api/push.ts`: `pushPublicKey()`, `subscribePush()` (Notification permission → `PushManager.subscribe` with
    `userVisibleOnly: true` and the server key → `POST /push/subscriptions`), `unsubscribePush()` (`DELETE` then
    `subscription.unsubscribe()`), `pushState()` → `"unsupported" | "not-configured" | "denied" | "off" | "on"`.
    Pure parts (key decoding, state from inputs, error codes `too_many_subscriptions`, `push_not_configured`,
    `invalid_push_endpoint` in plain words) are tested in Node.
  - The permission card ("Get notified when check-in opens and when results are ready" · Allow / Not now) shows once,
    the first time the **installed** app opens for a signed-in student or lecturer, only when push is configured and
    the permission is still "default", never during check-in or a quiz. "Not now" is remembered on that device.
  - Switches: student Profile and the lecturer profile dialog show Notifications on/off with the current state; on iPhone in
    the browser (not installed) they say "Install ClassQuiz to your home screen to get notifications".
  - Signing out turns push off on that device first (best effort; sign-out never waits more than 2 s for it).
  - The consent notice at linking adds: "If you turn on notifications, ClassQuiz keeps a delivery address for this
    device so it can tell you when check-in opens and results are ready. You can turn them off in Profile."
  - `pnpm test` and `pnpm build` pass; `dist/sw.js` imports `/push-sw.js`.
- **Status:** done
- **Notes:**
  - Codex #3 built it and stopped at its usage limit after a passing build; the lead reviewed, fixed and committed.
  - Lead fixes: `LecturerApp.tsx` had the shared `UserProfileDialog` replaced by an inline copy (that file was
    locked). Reverted; `UserProfileDialog` gained an optional `children` slot (approved by the lead: a 5-line,
    backwards-compatible change) and the lecturer dialog passes the Notifications switch into it. A tap on a
    student notification ("/") now only focuses an open ClassQuiz window instead of reloading it (it could reload
    mid-quiz). If saving the subscription fails, the browser's subscription is dropped too, so the switch tells the
    truth. Two new type errors fixed (`Uint8Array<ArrayBuffer>` for the server key; a typed fetch mock); `tsc`
    is back to the 1 existing error on `frontend`.
  - The card shows on the join screen and in Profile, only the first time the installed app opens, signed in,
    push configured, permission "default"; "Not now" is remembered per device.
  - `vitest`: 28 files, 300 tests. `vite build` passes; `dist/sw.js` imports `/push-sw.js`.
  - Not checked on real devices yet (needs the VAPID keys on Railway and an installed app).
  - Follow-up (security review): turning push off now drops the browser's subscription first and tells the server
    second, so a sign-out with no signal still stops notifications on that device (the push service answers 410
    and the server deletes the row on its next send). The student sign-in screen's "use another account" sign-out
    also turns push off first. Not covered: an expired session that's never signed out keeps its subscription until
    the user turns it off or is unlinked/reset (Reset passkeys deletes them, B43).

## F64 – Admin → Students: directory, detail page, password-confirmed actions
- **Agent:** Claude session · **Design:** `docs/superpowers/specs/2026-12-12-students-attendance-tas-design.md`
  (approved 12 Dec 2026)
- **Depends on:** B44 (merged on `backend`). API types already regenerated on `frontend`.
- **May change:** `src/admin/AdminStudents.tsx`, `src/admin/StudentDetail.tsx` (new), `src/admin/PasswordConfirm.tsx`
  (new), `src/admin/adminRoutes.ts` + `src/admin/adminRoutes.test.ts` (a `/admin/students/:id` route),
  `src/admin/AdminApp.tsx` (only to render the detail route), `src/admin/admin.css`, `src/api/admin.ts` +
  `src/api/admin.test.ts`, this task's Status/Notes
- **Done when:**
  - The list shows every student (no filter needed), with a class filter and a course filter (from the existing
    class and course lists), a search box (name or index), sort by name / index / attendance % with asc/desc, 50
    per page with "Load more" (cursor). Columns: name, index, classes/courses, linked, devices, attendance %, alerts.
  - A row opens `/admin/students/:id`: profile and link status; devices with **Remove** each and **Reset all**;
    notifications on N devices; attendance per course (held, attended, excused, %); last 20 check-ins with flags;
    quiz results; admin history. No ref ID anywhere. Back returns to the list with its filters kept.
  - **Remove**, **Reset all** and **Unlink** open one shared dialog asking for the admin's password (no reason);
    `password_incorrect` → "That password is wrong."; `rate_limited` → "Too many tries. Wait a few minutes."; on
    success the page refreshes and a toast confirms. The password is never stored or logged in the client.
  - Loading, empty, error and offline states like the other admin screens; 360 px; keyboard and screen readers;
    `pnpm test` and `pnpm build` pass; `tsc --noEmit` stays at 0 errors.
- **Status:** done
- **Notes:** With the owner's approval (12 Dec 2026), two locked files got additions only: `src/api/endpoints.ts`
  (`adminStudent`, `adminRemovePasskey`) and `src/api/types.ts` (`StudentDetail`, `AdminPasswordConfirm`).
  Found, not changed: the list's "classes/courses" column shows courses only, because `StudentAccountStatus` has
  no classes (the detail page shows both); adding them needs a contract change. The Unlink/Reset buttons and the
  reason box moved from the list to the detail page. Not checked in a browser against the real backend (no local
  backend running); covered by unit tests, `pnpm build` and `tsc`.

## F65 – Quick manual attendance in the live view and Admin → Lectures
- **Agent:** Claude session · **Design:** as F64
- **Depends on:** B45 (merged on `backend`). API types already regenerated on `frontend`.
- **May change:** `src/attendance/QuickMark.tsx` (new), `src/lecturer/LiveLecture.tsx` (render it),
  `src/admin/AdminLectures.tsx` (render it for an open or recent lecture), `src/api/lecture.ts` +
  `src/api/lecture.test.ts`, this task's Status/Notes
- **Done when:**
  - A "Student index number" field: on submit it calls `GET /lecture-sessions/{id}/register-lookup`; a match pops
    up name, index and current status; **Mark present** calls the existing manual-mark route with reason
    pre-filled "Present in class, couldn't check in" (editable, 5–500 characters); already present → says so, no
    button. `not_enrolled` → "No one with that index is on this course's register."; `rate_limited` in plain words.
  - The live headcount updates from the existing live stream (no extra polling).
  - Works for lecturers in the live view and for the admin in Admin → Lectures; 360 px; keyboard and screen
    readers; `pnpm test` and `pnpm build` pass; `tsc --noEmit` stays at 0 errors.
- **Status:** done
- **Notes:**
  - A student with no record gets the manual-mark route (`POST …/check-ins/manual`). One marked absent or excused
    gets the existing override (`PUT …/check-ins/{studentId}`) with the same reason, since a second record would
    be refused with `already_checked_in`. Already present: "Already marked present. Nothing to do." and no button.
  - Paths are built from `endpoints.lectureSession` in `lecture.ts` and types come from `schema.d.ts` there, so
    the locked `endpoints.ts` and `types.ts` didn't change.
  - No stylesheet is in this task's list: QuickMark uses the design tokens in a few inline layout rules, and the
    existing `live-lecture__message` style for errors.
  - The headcount comes from the existing live stream in both views; QuickMark makes no other requests.
  - Checked in Chromium at 360 px (Admin → Lectures, stand-in API): `not_enrolled` worded, a match shows name,
    index and status, Mark present posts the pre-filled reason and clears the form, a present student gets no
    button. The lecturer's live view renders the same component (unit-tested API; not clicked through in a
    browser).

## F67 – Admin adds a student and gives a one-time link code; the student links with it
- **Agent:** Claude session · **Decided by the owner (12 Dec 2026)**, see B47.
- **Depends on:** B47 (merged on `backend`), then `pnpm gen:api` on `frontend`.
- **May change:** `src/admin/AdminStudents.tsx` (an "Add student" button), `src/admin/AddStudent.tsx` (new),
  `src/admin/StudentDetail.tsx`, `src/admin/admin.css`, `src/api/admin.ts` + `src/api/admin.test.ts`,
  `src/api/endpoints.ts` (one path), `src/api/types.ts` (aliases only), `src/api/schema.d.ts` (generated),
  `src/student/LinkAccount.tsx`, `src/api/studentSignIn.ts` + `src/api/studentSignIn.test.ts`, this task's
  Status/Notes
- **Done when:**
  - **Add student** in Admin → Students: name, index number, ref number, and a course or a class to add them to
    (from the existing lists); it uses the existing register and class-member routes and their errors; on success
    a toast and the list reloads.
  - **Give link code** on the student's page opens the shared password dialog; the code is shown once, large, with
    Copy and its expiry ("Valid until 13 Dec, 14:05. Give it to the student in person."), and is gone after the
    dialog closes. The page shows "A link code is waiting (until …)" while one is pending.
  - **Clear link locks** stays on the student's page whenever the index is locked (B26/F64).
  - The student's link screen has "I have a code from the admin" which swaps the ref field for a code field
    (uppercase, no spaces); `link_code_invalid` → "That code is wrong or has expired. Ask the admin for a new one."
  - Loading, error and offline states; 360 px; keyboard and screen readers; `pnpm test` and `pnpm build` pass;
    `tsc --noEmit` stays at 0 errors.
- **Status:** done
- **Notes:**
  - `schema.d.ts` regenerated from the B47 contract (in a task worktree `pnpm gen:api` can't find `../backend_DB`,
    so it was run with the full path).
  - `link_code_invalid` and the code-mode `validation_failed` text live in `studentSignIn.ts` (`linkMessage`),
    because `linkErrorMessage` is in the locked `student.ts`.
  - Add student lists every course, and only the classes the admin can manage (`canManage`). Errors come from the
    route used: the register's words for a course, the class's for a class.
  - The code is shown once in its own dialog ("ABCD 2345"; the student may type it with or without the space),
    kept only in that component's state, and cleared on Done or Escape. "Give link code" shows while the student
    isn't linked; "Clear link locks" stays whenever the index is locked.
  - The password dialog's confirm button is the red "danger" style for "Make code" too: `PasswordConfirm.tsx` is
    shared and not in this task's list.
  - History names `student.link_code_issued` and B48's `student.passkeys_trimmed`.
  - Checked in Chromium at 360 px against `vite preview` with a stand-in API: form checks, a server error in the
    dialog, issuing and closing the code, the pending note, and the link screen's code mode (typed "abcd 2345" sent
    as `ABCD2345`, `link_code_invalid` worded). No sideways scroll.
  - Found, not changed: at 360 px the admin header's "Change password" and "Sign out" crowd each other (AdminApp).

## F68 – The installed app opens the right area for who is signed in
- **Agent:** Claude session · **Decided by the owner (12 Dec 2026):** route by role at launch.
- **Depends on:** none (uses the existing refresh call; no contract change).
- **May change:** `src/main.tsx`, `src/startRoute.ts` (new) + `src/startRoute.test.ts` (new), this task's
  Status/Notes
- **Done when:**
  - When the app opens at `/` (the installed app's start page), it restores the session once: an ADMIN goes to
    `/admin`, a LECTURER to `/lecturer` (with `history.replaceState`, so Back doesn't loop), anyone else stays on the
    student entry. Typed or linked paths (`/student/...`, `/login`, a check-in link) are never redirected.
  - The check finishes before the area loads, so the area's own session restore runs after it with the rotated
    cookie (two refreshes in a row, never at the same time).
  - While checking, the existing loading skeleton shows (no flash of the student page); offline, it stays on the
    student page with the offline banner.
  - The pure "which area for this role and path" rule is unit-tested; the student entry route stays under 150 kB
    gzipped JS; `pnpm test` and `pnpm build` pass; `tsc --noEmit` stays at 0 errors.
- **Status:** done
- **Notes:**
  - Only the installed app is redirected (display-mode standalone, or iOS home screen), and only at a bare `/`
    with no query or #fragment. A browser tab at `/` stays on the student page, so staff can still open it there.
  - The lecturer's QR code points at a bare `/`. Students normally open it in a browser tab (no redirect); a staff
    member scanning it from inside the installed app would land in their own area.
  - While checking, a skeleton labelled "Opening ClassQuiz" shows. Offline, no session, or a student account: the
    student entry, which then restores its own session (two refreshes in a row, never at the same time).
  - Checked in Chromium against `vite preview` with a mocked refresh and installed display mode: ADMIN → `/admin`,
    LECTURER → `/lecturer`, STUDENT stays on `/`; 2 refresh calls; no extra history entry. A browser tab at `/` makes
    only the student flow's own refresh.
  - The main bundle grew by about 2 kB gzipped (the API client and the skeleton now load with it).

## F69 – "New version ready" bar, and one device per student in the wording
- **Agent:** Claude session · **Decided by the owner (12 Dec 2026).**
- **Depends on:** the wording part needs B48 merged; the bar doesn't.
- **May change:** `vite.config.ts` (register the service worker from the app instead of the injected script; keep
  `registerType: "prompt"`, no skipWaiting/clientsClaim), `src/main.tsx` (mount the bar), `src/components/UpdateBar.tsx`
  (new), `src/components/update.ts` + `src/components/update.test.ts` (new), `src/index.css`, `src/api/student.ts` +
  `src/api/student.test.ts` (the `passkey_limit_reached` text), `src/api/schema.d.ts` (generated after B48), this
  task's Status/Notes
- **Done when:**
  - When a new version is waiting, a small bar says "A new version of ClassQuiz is ready." with **Reload**, which
    activates it and reloads once. It never shows during a quiz lap or an open check-in (it waits until the screen
    leaves them), and it can be closed for this visit.
  - `passkey_limit_reached` → "You already have a passkey on another phone. Remove it there, or ask your admin to
    remove it."
  - Works offline (no bar, nothing breaks); 360 px; keyboard and screen readers (`role="status"`); `pnpm test` and
    `pnpm build` pass; `tsc --noEmit` stays at 0 errors; the student entry route stays under 150 kB gzipped JS.
- **Status:** done
- **Notes:**
  - With the owner's approval (12 Dec 2026), `src/StudentEntryFlow.tsx` got one effect: the quiz screen holds the
    bar back (`holdUpdate`), covering every lap, so `QuizPlay.tsx` didn't need changing. The check-in home screen
    is not held: it is the student's start page, nothing is lost by reloading there, and the bar only reloads on a tap.
  - The app registers the worker itself with the browser API (`components/UpdateBar.tsx`, `injectRegister: false`):
    the plugin's `virtual:pwa-register` needs `workbox-window` as a direct dependency, which would have meant
    changing `package.json` and the lockfile. Reload posts `SKIP_WAITING` (the generated `sw.js` already handles it)
    and reloads once on `controllerchange`. An open app checks for a new version every hour when online. Nothing
    registers in `pnpm dev`, as before.
  - Checked in Chromium against `vite preview` with a changed `sw.js`: the bar appears, the page doesn't reload by
    itself, Reload switches to the new version and reloads once, Close hides it while the new version keeps waiting;
    fits at 360 px. Not checked: the quiz hold in a live quiz (no local backend); it is unit-tested.
  - Found, not changed: after Close, focus falls back to the page body.
  - Wording (after B48): `passkey_limit_reached` now reads "You already have a passkey on another phone. Remove it
    there, or ask your admin to remove it." `schema.d.ts` regenerated: only comments changed. In a task worktree
    `pnpm gen:api` can't find `../backend_DB`, so it was run with the full path to the contract.
  - With the owner's approval (12 Dec 2026), 3 more files: `src/api/studentSignIn.ts` (`PASSKEY_LIMIT` 2 → 1, so a
    student who has a passkey no longer sees "Set up this device instead", which B48 would refuse),
    `src/api/studentSignIn.test.ts` and `src/student/PasskeyStep.tsx` (its "You already have 2 devices" text now
    matches the message above).

## F66 – Teaching assistant screens: lecturer's Assistants page, TA sign-up, admin TA list
- **Agent:** Claude session · **Design:** `docs/superpowers/specs/2026-12-12-students-attendance-tas-design.md`
  (decision 5). Written 12 Dec 2026, **for the owner's review before it is built.**
- **Depends on:** B46 (merged on `backend`), then `pnpm gen:api` on `frontend`.
- **May change:** `src/api/schema.d.ts` (generated), `src/api/types.ts` (aliases only), `src/api/endpoints.ts`
  (the B46 paths), `src/api/assistants.ts` + `src/api/assistants.test.ts` (new), `src/lecturer/Assistants.tsx`
  (new), `src/LecturerApp.tsx` (an "Assistants" item for lecturers; for a TA, hide what B46 refuses: new course,
  course settings and lecturers, classes, venues, Assistants), `src/SignUpScreen.tsx` (a TA invite's wording),
  `src/api/client.ts` (`TA` is a staff role), `src/startRoute.ts` + `src/startRoute.test.ts` (TA → `/lecturer`),
  `src/admin/AdminAssistants.tsx` (new), `src/admin/AdminApp.tsx` + `src/admin/adminRoutes.ts` +
  `src/admin/adminRoutes.test.ts` (an "Assistants" section), `src/admin/admin.css`, `src/lecturer.css`, this task's
  Status/Notes
- **Done when:**
  - **Lecturer → Assistants:** invite by email with a tick list of their own courses (the invite link is shown once
    with Copy, as Admin → Invites does); a list of their TAs and pending invites, each with its courses; change the
    ticks; revoke an invite; **Remove** a TA (confirm: "They are signed out everywhere and lose these courses.").
  - **TA sign-up:** the existing sign-up screen opens from a TA invite and says "You're joining as an assistant to
    {lecturer}"; after sign-up the TA lands in the lecturer area.
  - **A signed-in TA** sees only their ticked courses and everything B46 allows on them (lectures, live view and
    quick marks, quizzes and AI, register, reports); the header says "Assistant to {lecturer}". Controls B46 refuses
    are not shown.
  - **Admin → Assistants:** every TA with lecturer, courses and created date; Remove with a confirm. The installed
    app (F68) opens a TA in `/lecturer`.
  - Every B46 error in plain words; loading, error and offline states; 360 px; keyboard and screen readers;
    `pnpm test` and `pnpm build` pass; `tsc --noEmit` stays at 0 errors.
- **Status:** done
- **Notes:**
  - Lecturer → Assistants (`/lecturer/assistants`): invite by email with course ticks, a link shown once with Copy,
    the assistant list with "Change courses" and Remove (confirm: "They are signed out everywhere and lose these
    courses."), and pending invites with Revoke. On a phone the bottom bar is already full, so Assistants is
    reached from the profile menu ("Teaching assistants"). Tablet and desktop also list it in the navigation.
  - Signed-in TA: the header says "Assistant to {lecturer}" and the sidebar says "Assistant". Classes, Assistants and
    the notification card and settings are hidden (B46 gives TAs no push), and `/lecturer/classes` and
    `/lecturer/assistants` open the quiz library instead.
  - Approved locked files: `src/lecturer/CourseListScreen.tsx` (no "New course" for a TA, heading "Courses you help
    on") and `src/lecturer/CourseScreen.tsx` (no Edit course and Delete for a TA), each through a new `assistant`
    prop.
  - Sign-up: the screen calls B46's `POST /auth/invite-preview`. For a TA invite it says "Teaching assistant
    account" and "You're joining as an assistant to {lecturer}". If the preview fails, it keeps the lecturer wording,
    and sign-up still works. After sign-up a TA lands in `/lecturer/quizzes` like a lecturer.
  - Admin: "Assistants" is a sub-tab of Lecturers (`/admin/assistants`), not a sixth top section, so the menu still
    fits at 360 px.
  - The invite link reuses `inviteLink` from `api/admin.ts` (same `/signup#invite=` form).
  - Checked in Chromium at 360 px against a stand-in API: the invite form's two validation messages, the POST body,
    the link shown once and the remove dialog; the TA's courses list, header line, 3-item bar and hidden
    Edit/Delete; the TA sign-up wording; the admin list and sub-tabs. No sideways scroll. `pnpm test` 331 passing,
    `tsc` 0 errors, build passes.

## F61 – Usage analytics in the app (event batching, Web Vitals, "Share usage data")
- **Agent:** Claude session · **Design:** `docs/superpowers/specs/2026-12-12-usage-analytics-design.md`. Written
  13 Dec 2026, **for the owner's review before it is built.**
- **Depends on:** B41 (merged on `backend`), then `pnpm gen:api`.
- **May change:** `src/api/schema.d.ts`, `src/api/types.ts` (aliases), `src/api/endpoints.ts` (the B41 paths),
  `src/observability/analytics.ts` + `src/observability/analytics.test.ts` (new), `package.json` + `pnpm-lock.yaml`
  (`web-vitals` only), the files that fire the design's funnel and error events (`src/student/**`,
  `src/QuizPlay.tsx`, `src/lecturer/LiveLecture.tsx`, `src/LecturerOperations.tsx`, `src/api/client.ts` for failed
  requests): one-line `track(...)` calls only, `src/student/Profile.tsx` and `src/components/UserProfileDialog.tsx`
  callers in `src/LecturerApp.tsx` / `src/admin/AdminApp.tsx` (the switch), `src/api/student.ts` (consent text and
  `CONSENT_VERSION`), this task's Status/Notes
- **Done when:**
  - Events batch in memory (no `localStorage`), sent with `sendBeacon` at most every 10 s and on page hide; nothing
    is sent when `shareUsage` is false or offline (dropped, not queued).
  - Only the design's fields: OS and browser family + major version from the user-agent, never the string itself;
    no names, index numbers, GPS readings, answers or free text (tests check the payload).
  - LCP, INP and CLS reported once per page; stream reconnects and failed requests counted by `code`.
  - "Share usage data" switch in student Profile and the staff profile dialog, one line of explanation; the consent
    notice gains the design's paragraph.
  - `pnpm test`, `pnpm build` and `tsc --noEmit` pass; 360 px.
- **Status:** done
- **Notes:**
  - New `src/observability/analytics.ts`: an in-memory queue (at most 50 events), sent every 10 s at most and on
    page hide. Nothing is queued while offline or while sharing is off or unknown. OS and browser are reduced to
    family + major version, and screen names have ids replaced by `id`. Codes and screens must match the
    contract's pattern, or they are left out. LCP, INP and CLS (× 1000) come from `web-vitals` (added at 6.2.3; the
    lockfile gains only its 3 importer lines, as `pnpm add` also tried to bump unrelated packages).
  - Sent with `fetch(…, { keepalive: true })`, not `sendBeacon`: the route needs the bearer token, and
    `sendBeacon` can't send headers. Keepalive also finishes after the page closes.
  - Owner's choices (13 Dec 2026): on by default; a **one-time notice** for students who linked under an older
    notice (above check-in, "OK" / "Turn it off"; either answer stores `2026-12-usage` via B41). Until they
    answer, nothing is sent. `CONSENT_VERSION` is now `2026-12-usage` and the linking notice has the new paragraph.
  - Approved locked files: `src/StudentEntryFlow.tsx` (app.open, the notice) and `src/api/student.ts` beyond the
    consent text (sharing follows the signed-in student; forgotten on sign-out).
  - Switches: student Profile → Settings; the staff profile dialog (passed as its children, so
    `UserProfileDialog.tsx` is unchanged); the admin header (the admin portal has no profile dialog).
  - Events fired: app.open, student.linked, student.passkey_added, student.checkin_ok/refused (by code),
    quiz.lap_loaded, quiz.results_seen, lecturer.lecture_opened/lap_unlocked/run_ended/answers_released,
    stream.reconnect (quiz and live lecture), api.error (by code; a 401 isn't counted), vitals.*.
  - Not fired (found, not changed): `student.google_start` (the student isn't signed in yet, and the route needs
    a sign-in); `push.opt_in`/`push.opt_out` and `screen.error` (their files, `src/push/**` and the error
    boundary, aren't in this task's list).
  - Student-side tests are in `analytics.test.ts`, because `src/api/student.test.ts` is locked.
  - `pnpm test` 343 passed, `tsc --noEmit` clean, `pnpm build` passes. 360 px browser check: the notice (no
    overflow; nothing sent before it's answered; the batch held only the contract's fields) and both switches save.

## F62 – Admin → System health dashboard
- **Agent:** Claude session · **Design:** as F61. Written 13 Dec 2026, **for the owner's review before it is built.**
- **Depends on:** B42 (merged), then `pnpm gen:api`.
- **May change:** `src/api/schema.d.ts`, `src/api/types.ts`, `src/api/endpoints.ts`, `src/api/health.ts` + test
  (new), `src/admin/SystemHealth.tsx` and its parts under `src/admin/health/**` (new), `src/admin/AdminApp.tsx` +
  `src/admin/adminRoutes.ts` + test (a "System health" section), `src/admin/admin.css`, this task's Status/Notes
- **Done when:**
  - Overview, Funnels, Difficulties, Speed and Devices views as in the design, with the B42 filters; alerts shown in
    red at the top.
  - Plain accessible charts (a table alternative for each); "fewer than 5" groups shown as such.
  - Loading, error, empty and offline states; 360 px; `pnpm test`, `pnpm build`, `tsc` pass.
- **Status:** done
- **Notes:**
  - `/admin/health` ("System health" in the admin menu; B42's alert push opens it). Views: Overview (tiles, today
    against the usual, "Out of line" badges), Funnels, Difficulties (top codes with a daily sparkline), Speed
    (Web Vitals per device, API p95 per route, slowest screens) and Devices (OS, browser, installed, notifications
    on, weekday × hour heat map). Active alerts are in red at the top, with an icon and label; cleared ones from
    the last 7 days are folded below.
  - Filters (not on Overview, which is always today): dates (at most 90 days back), device, installed/browser,
    course id and lecture id. They are checked before asking. The admin app has no course list, so course and
    lecture are id boxes.
  - Charts are plain HTML (no chart library; none existed in the app). One colour per chart, a heat map in one hue
    with 4 steps, and hidden groups drawn hatched and labelled "fewer than 5". Every chart has "Show as a table".
  - Data is tagged with its view, so switching views never draws the wrong data while loading. Loading, error
    and offline states are handled; Reload and Apply are off while offline.
  - Found at 360 px and fixed here (in this task's files): F61's "Share usage data" switch pushed the admin
    header past the screen; it now wraps, and its hint is hidden on phones.
  - `pnpm test` 351 passed, `tsc --noEmit` clean, `pnpm build` passes. 360 px browser check: every view fits (345
    px), hidden groups and tables show, and a failed view shows its error.

## F70 – Record screen views and button use
- **Agent:** Claude session · asked for by the owner on 19 Dec 2026; design approved the same day
- **Design:** `docs/superpowers/specs/2026-12-19-visits-and-clicks-design.md`
- **Plan:** `docs/superpowers/plans/2026-12-19-visits-and-clicks.md`, Task 2
- **Depends on:** B54 (live before this is released), then `pnpm gen:api`.
- **May change:** `src/api/schema.d.ts`, `src/api/types.ts`, `src/api/health.ts` (the `visits` label),
  `src/api/student.ts` (notice text and version), `src/observability/analytics.ts` + test, `src/StudentEntryFlow.tsx`,
  `src/QuizPlay.tsx`, `src/student/Profile.tsx`, `src/LecturerApp.tsx`, `src/admin/AdminApp.tsx`; only a click mark and
  its import in `src/student/CheckIn.tsx`, `src/student/StudentTabBar.tsx`, `src/StudentResults.tsx`,
  `src/install/InstallInvite.tsx`, `src/push/Notifications.tsx`, `src/lecturer/LiveLecture.tsx`,
  `src/lecturer/RegisterImportDialog.tsx`, `src/lecturer/RegisterPanel.tsx`, `src/lecturer/CourseFormDialog.tsx`,
  `src/LecturerOperations.tsx`, `src/attendance/QuickMark.tsx`, `src/admin/AddStudent.tsx`,
  `src/admin/AdminInvites.tsx`, `src/admin/AdminVenues.tsx`; this task's Status/Notes
- **Done when:**
  - Screen changes and the plan's 21 buttons are recorded; never typed text, button text or an answer.
  - Students who share see the new notice once, and nothing is sent before they answer. Students who opted out aren't
    asked; turning the switch on in Profile shows the wording and stores the new version.
  - Views and clicks stop at 40 waiting events, so funnel and error events still fit.
  - `pnpm test`, `pnpm build` and `tsc --noEmit` pass; 360 px.
- **Status:** done (release only after B54 is live)
- **Notes:**
  - The types come from B54's contract as it stood on 19 Dec 2026, before B54 was committed. Run `pnpm gen:api` again
    once it is, and expect no change.
  - New in `analytics.ts`: `trackScreen` (one view until the screen changes), `clickAttr` (the mark) and one click
    listener that reads only the mark. Both event kinds stop at 40 waiting events.
  - Lecturer and admin screens use a fixed name per page, not the address, so a mistyped id can't be recorded.
  - Signing out now sends what is waiting first; otherwise the sign-out tap would always be lost.
  - Profile reports the saved switch back to the student flow, so the switch and the notice stay right after changing
    tabs (before, the switch showed its old value until a reload).
  - `pnpm test` 357 passed, `tsc --noEmit` clean, `pnpm build` passes. Browser check at 360 px with a made-up API:
    nothing sent before the notice is answered; a tapped answer and the question text are never sent; an opted-out
    student sees no notice, and turning the switch on stores `2026-12-clicks`. Not checked against the real backend.
  - After a fresh review (19 Dec 2026): a click no longer carries the page it was on, and coming back to an app left
    open for 30 minutes or more counts the open screen again (installed apps stay open for days, so visits were missed).
  - Screen names are now the contract's `AnalyticsScreenName`, so a name the server would drop fails the type check. A
    new screen goes into the contract and the backend's list first.

## F71 – Visits tab in System health
- **Agent:** Claude session · **Design and plan:** as F70, Task 3
- **Depends on:** B54, F70.
- **May change:** `src/admin/health/VisitsView.tsx` (new), `src/admin/SystemHealth.tsx`, `src/api/health.ts` + test,
  `src/api/types.ts`, `src/admin/admin.css`, this task's Status/Notes
- **Done when:**
  - Visits tab: tiles, visits per day, top screens, next screens and most used buttons, with plain labels, a table for
    each chart, and the line saying true numbers are higher. No course or lecture filter on this tab.
  - Loading, error, empty and offline states; 360 px; `pnpm test`, `pnpm build` and `tsc --noEmit` pass.
- **Status:** done (release only after B54 and F70)
- **Notes:**
  - The Visits tab follows Overview. Course id and Lecture id are hidden there, and what was typed in them can't stop
    Apply. The Overview tile needed no code of its own (F70 added its label).
  - Found at 360 px and fixed in `admin.css`: with six tabs the labels were drawn over each other. They now keep their
    width and the row scrolls sideways.
  - `src/api/schema.d.ts` was regenerated once more (its own commit): B54's contract renamed `visitsEnded` to
    `endedVisits` and added `views`.
  - `pnpm test` 361 passed, `tsc --noEmit` clean, `pnpm build` passes. Browser check at 360 px with a made-up API: data,
    hidden groups, empty, failed and offline. Not checked against the real backend.

## F72 – Portfolio-style background, glass and cards across the app
- **Agent:** Claude session · **Design:** the visual treatment of the user's portfolio (`NMJ/jaymens_portfolio`):
  deep navy gradient with a faint line grid and royal-blue glows, blurred blue-tinted glass with a light rim, an inner
  cyan glow and a deep shadow, larger card corners. Look only: no content, text or branding is copied.
- **Depends on:** F31, F35.
- **May change:** `src/index.css` (background, glass and card tokens, body backdrop, shared surface rules),
  `src/quiz-play.css`, `src/student-flow.css`, `src/student-results.css`, `src/lecturer.css`, `src/admin/admin.css`,
  the Design system → Glass lines in `AGENTS.md`, this task's Status/Notes
- **Done when:**
  - Every screen shows the new background; page-level cards, the quiz question card and the answer options use the new
    glass; floating layers (dialogs, sheets, toasts, bars) keep their stronger fill. Never glass on glass.
  - Text passes WCAG AA on the new surfaces; nothing moves under `prefers-reduced-motion`; reduced transparency and
    more contrast turn the glass solid; 360 px with no horizontal scroll; the opt-in light theme still reads well.
  - `pnpm test`, `tsc --noEmit` and `pnpm build` pass; before/after screenshots shown.
- **Status:** done
- **Notes:**
  - Done with tokens and the shared surface rule in `index.css` plus the quiz block in `quiz-play.css`. `lecturer.css`,
    `admin.css`, `student-flow.css` and `student-results.css` needed no change: their shells were already transparent.
  - Found and fixed: `body` painted a solid background over `body::before`, so the F31 ambient light never showed.
    `body` is now transparent; the colour stays on `html`.
  - The blur sits on each surface's `::before` (only `::after` was in use on them) so dialogs rendered inside a card
    still cover the screen. The glass tint is 55 % (the portfolio's is 42 %) so primary and error text keep 4.5:1
    over the brightest glow. Card corners grew: `--radius-md` 20 px, `--radius-lg` 28 px.
  - `quiz-play.css` was not run through oxfmt as a whole (it would reformat older rules); only the new block is
    formatted. `index.css` keeps its dense style.
  - Checked in the browser with a made-up API: quiz question, waiting room, join and lecturer sign-in at 390 px and
    1280 px, light theme, 360 px with no horizontal scroll. Not checked: lecturer/admin pages behind sign-in, open
    dialogs inside cards, and low-end phone performance with many blurred cards in long lists.
  - `pnpm test` 363 passed, `tsc --noEmit` clean, `pnpm build` passes.

## F73 – Line-drawing doodles in the backdrop; lecturer and admin pages checked in the new glass
- **Agent:** Claude session · **Design:** as F72; the doodle layer follows the portfolio's faint line-drawing tile
  (laptop, camera, padlock, wifi and classroom objects), drawn fresh for ClassQuiz.
- **Depends on:** F72.
- **May change:** `public/doodles.svg` (new), `src/index.css`, `src/lecturer.css`, `src/admin/admin.css`,
  `src/student-flow.css`, `src/student-results.css`, `src/quiz-play.css`, the Design system → Glass lines in
  `AGENTS.md`, this task's Status/Notes
- **Done when:**
  - A faint, still doodle tile sits in the page backdrop in dark and light; it never competes with text (WCAG AA
    holds) and goes with the backdrop under reduced transparency.
  - Lecturer and admin pages (shell, lists, editor, live view, health) are checked in the browser at 360 px and
    1280 px; anything the F72 glass broke there is fixed.
  - `pnpm test`, `tsc --noEmit` and `pnpm build` pass; before/after screenshots shown.
- **Status:** done
- **Notes:**
  - `public/doodles.svg`: a 640 × 480 tile of 14 line drawings (laptop, padlock, wifi, camera, graduation cap, book,
    lightbulb, phone, location pin, stopwatch, clipboard, question bubble, pencil, calendar), drawn for ClassQuiz in
    the portfolio's style. Its faintness is in the SVG (`stroke-opacity` 0.16), so it is one more layer of
    `--backdrop-grid` in dark and light, and it goes with `body::before` under reduced transparency.
  - Lecturer and admin checked with a made-up API at 1280 px and 360 px: quizzes, courses, sessions, reports, admin
    venues, courses and health. Fixed in `lecturer.css`: the sidebar and tablet rail used a raw purple-grey
    (`rgb(20 15 40 / 82%)`, wrong in light too); they now use the glass tokens. `.course-card` joined the shared
    surface list in `index.css`.
  - Fixed in `admin.css` (not caused by F72, but seen in this check): at 360 px the admin tabs shrank below their
    labels and the words ran together. They keep their width and the row scrolls.
  - A dialog opened from a quiz card (Delete) covers the cards as it should with the frost layer in place.
  - Seen, not changed: on phones the lecturer bottom tab bar stays above a dialog's dim layer (its own z-index).
    Later the same day (after F74), the quiz editor (settings, question list, form; the full-screen form at 360 px)
    and the live lecture (code card, headcount, manual check-in, quiz controls, room counts, flagged list, the End
    lecture dialog) were checked at 1280 px and 360 px with sample data: nothing to fix. The admin students and
    lecturers pages and the live room map were not opened.
  - `pnpm test` 363 passed, `tsc --noEmit` clean, `pnpm build` passes.

## F74 – Dialogs cover the lecturer's bottom tab bar
- **Agent:** Claude session · **Found in:** F73's lecturer check.
- **Depends on:** F73.
- **May change:** `src/index.css` (the dialog layer's z-index and its comment), this task's Status/Notes
- **Done when:**
  - With a dialog or sheet open on a phone, the lecturer bottom tab bar (and the tablet rail) sit under the dim
    layer like the rest of the page; toasts and the update bar still show above dialogs.
  - `pnpm test`, `tsc --noEmit` and `pnpm build` pass; checked in the browser at 360 px.
- **Status:** done
- **Notes:**
  - `.overlay` went from z-index 20 to 40: above the fixed bars (30), below the update bar (55) and toasts (60). The
    student flow keeps F38's rule (its tab bar steps away while a dialog is open), because its dialogs sit inside the
    page column's own stacking layer.
  - Checked at 360 px with a made-up API: the Delete dialog on Quizzes dims the bottom tab bar, and a tap there lands
    on the dim layer. Not checked: the editor's full-screen question form (z-index 45) with a dialog opened from
    outside it.
  - `pnpm test` 363 passed, `tsc --noEmit` clean, `pnpm build` passes.

## F75 – Admin student list rows in the glass
- **Agent:** Claude session · **Found in:** the admin students and lecturers check after F74.
- **Depends on:** F72.
- **May change:** `src/admin/admin.css` (student table rows), this task's Status/Notes
- **Done when:**
  - The admin student list rows (a table at 640 px and up, cards below) use the page glass instead of solid
    `--color-surface`; hover and the focus outline still show; text keeps AA contrast.
  - `pnpm test`, `tsc --noEmit` and `pnpm build` pass; checked at 1280 px and 360 px.
- **Status:** done
- **Notes:**
  - Checked with a made-up API at 1280 px and 360 px: Students (list and filters), a student's detail page, and
    Lecturers with its Lecturers, Assistants and Invites tabs. Only the student rows needed a change; the detail page's
    inner rows stay `--color-surface` on purpose (never glass on glass).
  - The rows have no frost layer (a table row's `::before` isn't free to use); the 55 % tint alone gives the same AA
    contrast as the cards.
  - Seen, not changed: on phones the admin header (logo, Change password, Share usage data, Sign out) stays pinned
    and takes about a quarter of the screen while scrolling. That is layout, not this redesign.
  - `pnpm test` 363 passed, `tsc --noEmit` clean, `pnpm build` passes.

## F76 – A slimmer admin header on phones
- **Agent:** Claude session · **Found in:** F75's admin check at 360 px.
- **Depends on:** F33, F62.
- **May change:** `src/admin/admin.css` (the admin header below 640 px), this task's Status/Notes
- **Done when:**
  - Below 640 px the admin header no longer stays pinned while scrolling and takes less height; the logo, Change
    password, Share usage data and Sign out stay reachable at 44 px; 640 px and up is unchanged.
  - No horizontal scroll at 360 px; `pnpm test`, `tsc --noEmit` and `pnpm build` pass.
- **Status:** done
- **Notes:**
  - Below 640 px the header is `position: static` (it scrolls away with the page) with tighter rows: 181 px → 153 px
    at 360 px. The buttons and the brand link keep their 44 px / 40 px; no horizontal scroll. At 1280 px it is still
    sticky and 73 px tall.
  - Seen, not changed: between 640 px and about 900 px the account controls still wrap onto extra rows and the header
    stays pinned (185 px tall at 703 px wide).
  - `pnpm test` 363 passed, `tsc --noEmit` clean, `pnpm build` passes.

## F77 – The admin header on one row at tablet widths
- **Agent:** Claude session · **Found in:** F76's check at 703 px.
- **Depends on:** F62, F76.
- **May change:** `src/admin/admin.css` (the admin header from 640 to 1279 px), this task's Status/Notes
- **Done when:**
  - From 640 to 1279 px the admin header fits on one row (logo, Change password, Share usage data, Sign out) instead
    of two or three; controls keep 44 px; below 640 px nothing changes.
  - No horizontal scroll; `pnpm test`, `tsc --noEmit` and `pnpm build` pass.
- **Status:** done
- **Notes:**
  - The switch's hint line (already hidden on phones) pushed the row over. It is hidden up to 1279 px; the admin's
    name (also hidden on phones) is hidden from 640 to 1023 px; "Class Quiz" no longer wraps. The hint sits inside
    the switch's label, so at these widths screen readers hear "Share usage data" without it, as on phones.
  - Header height: 73 px on one row at 640, 703, 800, 1024, 1279 and 1280 px (was 185 px at 703 px and 129 px at
    1024 px). 360 px is F76's 153 px, unchanged. No horizontal scroll at any of these widths.
  - `pnpm test` 363 passed, `tsc --noEmit` clean, `pnpm build` passes.

## F78 – Answer review cards in the glass
- **Agent:** Claude session · **Found in:** the student join and results check after F77.
- **Depends on:** F72.
- **May change:** `src/student-results.css` (the answer review card's toggle), this task's Status/Notes
- **Done when:**
  - Each answer review card shows the page glass across the whole card, not a solid `--color-surface` button over
    most of it; the focus outline still shows; text keeps AA contrast.
  - `pnpm test`, `tsc --noEmit` and `pnpm build` pass; checked at 360 px and 1280 px.
- **Status:** done
- **Notes:**
  - Checked with a made-up API at 360 px and 1280 px: the join (check-in) screen with a code, the venue tick, the index
    field and the location message; Final results (rank card, topics, podium, Top 10, own row); Answer review closed
    and open. Only the review cards needed a change: the toggle is now `transparent`, so the card's glass shows.
  - Seen, not changed: an opened review question still clamps its text to two lines (`-webkit-line-clamp: 2` on the
    toggle's `strong`), so the full question can't be read in the review. At 1280 px the student action bar (for
    example "Allow location to check in") spans the full window while the form is 820 px wide.
  - `pnpm test` 363 passed, `tsc --noEmit` clean, `pnpm build` passes.

## F79 – The full question in an opened review card
- **Agent:** Claude session · **Found in:** F78's results check.
- **Depends on:** F78.
- **May change:** `src/student-results.css` (the review card's question text), this task's Status/Notes
- **Done when:**
  - An opened answer review card shows the whole question; a closed card still shows two lines.
  - `pnpm test`, `tsc --noEmit` and `pnpm build` pass; checked at 360 px and 1280 px.
- **Status:** done
- **Notes:**
  - The two-line clamp now applies only while a card is closed (`aria-expanded="true"` lifts it). At 360 px the opened
    question shows all three lines and the closed ones keep their preview; at 1280 px nothing is cut off and nothing
    scrolls sideways.
  - `pnpm test` 363 passed, `tsc --noEmit` clean, `pnpm build` passes.

## F80 – No empty "Install ClassQuiz" heading on Profile
- **Agent:** Claude session · **Found in:** the student Profile and My quizzes check after F79.
- **Depends on:** none.
- **May change:** `src/student-flow.css` (profile sections with nothing under their heading), this task's Status/Notes
- **Done when:**
  - A Profile section whose content renders nothing (the install invite when the app is installed or the browser
    can't install it) is hidden, heading included; it shows again if its content appears later.
  - `pnpm test`, `tsc --noEmit` and `pnpm build` pass; checked at 360 px.
- **Status:** done
- **Notes:**
  - CSS only: `.profile-section:has(> h2:only-child)` is hidden. At 360 px in a browser that can't install, "Install
    ClassQuiz" is gone and the other four sections show; adding content to the section showed it again at once, so a
    later install prompt still appears. Browsers without `:has()` show the heading as before.
  - `pnpm test` 363 passed, `tsc --noEmit` clean, `pnpm build` passes.

## F81 – Student sign-in, link and profile surfaces in the full glass
- **Agent:** Claude session · **Found in:** the student sign-in and link account check after F80.
- **Depends on:** F72.
- **May change:** `src/student-flow.css` (the student heading panel, consent notice, profile rows and settings), this
  task's Status/Notes
- **Done when:**
  - The heading panel on the sign-in, link and passkey screens, the link form's "What ClassQuiz keeps about you"
    notice, and the Profile / My quizzes rows and settings use the full page glass (sheen, rim, edge, shadow, frost)
    instead of the tint alone or solid `--color-surface`; hover, focus and the running-quiz highlight still show;
    the admin header's usage switch is unchanged (never glass on glass); text keeps AA contrast.
  - `pnpm test`, `tsc --noEmit` and `pnpm build` pass; checked at 360 px and 1280 px.
- **Status:** done
- **Notes:**
  - Checked with a made-up API: sign-in ("Sign in for class"), link (form and the consent notice) and passkey ("Make this
    phone yours") at 360 px and a wide pane; Profile and My quizzes at 360 px. The heading panel and Profile rows had
    the F33 tint alone; the consent notice and settings rows were solid `--color-surface`. All now carry the F72 glass
    and frost, in a `body`-prefixed block at the end of `student-flow.css` (a plain class lost to F33's list, whose
    `.signin-ready dl` makes it class + element).
  - A quiz card's hover border (sky blue) still shows; the admin header's usage switch has no glass (checked at
    1280 px, header still 73 px). No horizontal scroll.
  - `pnpm test` 363 passed, `tsc --noEmit` clean, `pnpm build` passes.

<!-- Proposed 25 Dec 2026 from the system review (frontend + backend). None starts until the owner names it. -->

## F82 – Unsent quiz answers survive a reload
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done
- **Problem:** `AnswerQueue` keeps unsent answers in memory only, while the offline screen says they're "kept on this
  device". A reload, a closed tab or Android killing the app loses them.
- **May change:** `src/api/play.ts`, a new `src/api/answerStore.ts` (+ test), `src/QuizPlay.tsx` (queue wiring only),
  `src/api/student.ts` (clear on sign-out only), this task's Status/Notes
- **Done when:** queued answers are kept in IndexedDB per run (never localStorage), removed when acknowledged or
  refused for good, cleared on sign-out and when the run ends; after a reload they are resent first; works when
  IndexedDB is unavailable (falls back to memory and the message no longer promises storage); unit tests.
- **Notes:**
  - `src/api/answerStore.ts`: one IndexedDB record per unsent answer (`classquiz-answers`), removed on acknowledgement,
    cleared when the results show with nothing left to send and on sign-out. Without IndexedDB (or when it refuses)
    nothing is kept and the offline screen says "Keep this page open" instead of promising storage.
  - After a reload the kept answers are resent first and count as answered, so the quiz resumes at the next question
    (checked in the browser: answered q1 while sending failed, reloaded, resumed at question 2, q1 resent).
  - Security review fix: records are keyed by the signed-in student (`student:run:question`); a quiz loads only its
    own student's and deletes everyone else's before it starts, so on a shared phone nobody resends another
    student's answers; sign-out waits for the clear; the database moved to version 2 and dropped version 1's rows.
  - Second security review fix: the tab remembers whose token it holds; a refresh that returns a different student
    never repeats the call (`student_changed`), and queued answers are only sent while their own student is signed
    in. Sign-out tells the server first and gives the clear at most 1.5 s; a blocked database upgrade works without
    storage instead of waiting.
  - Still open (B51's frontend half): the question timer restarts after a reload; the server will stop crediting late
    answers once B51 lands.
  - `pnpm test` 375 passed (12 new), `tsc --noEmit` clean, `pnpm build` passes.

## F83 – A lighter first visit on 3G
- **Agent:** Claude session · **From:** the system review of 25 Dec 2026 · **Status:** done
- **Problem:** the service worker precaches 60 files (about 1.1 MB) including the lecturer and admin areas; Sentry is
  in the first file every student downloads.
- **May change:** `vite.config.ts` (PWA precache and runtime caching), `src/observability/sentry.ts`, `src/main.tsx`
  (Sentry start only), this task's Status/Notes
- **Done when:** precache holds only the student flow (lecturer/admin cached when first opened); Sentry loads after the
  first screen and still reports early errors; the student entry stays under 150 kB gzipped JS; build sizes before and
  after in Notes.
- **Notes:**
  - Precache: 60 entries / 1,144 KiB → 33 entries / 741 KiB. `globIgnores` leaves out the lecturer, admin and sign-up
    chunks by name; they are cached on first use (`CacheFirst`, `classquiz-staff-assets`, 80 entries). A new chunk
    not on the list is still precached, so the list can only cost bytes, never break the student flow.
  - Sentry starts after `load` (idle callback, 4 s cap) as its own chunk; errors before then (up to 20) are kept and
    sent once it starts. Main `index` chunk: 56.15 → 25.25 kB gzipped. Without `VITE_SENTRY_DSN` the build drops it.
  - Student entry JS now about 45 kB gzipped (index 25.3, StudentEntryFlow 14.0, play 2.4, checkin 2.1, SignIn 3.7).
  - `pnpm test` 375 passed, `tsc --noEmit` clean, `pnpm build` passes.

## F84 – Rotating check-in code on screen
- **Agent:** Claude session · **Depends on:** B55 · **Status:** done
- **May change:** `src/lecturer/LiveLecture.tsx`, the lecture-open form, `src/student/CheckIn.tsx` (QR scan fill only),
  `src/api/types.ts` (generated), `src/lecturer.css`, `src/student-flow.css`, this task's Status/Notes
- **Done when:** the lecturer sets the interval when opening a lecture; a full-screen projector view shows the code and
  a QR that change on time with a countdown ring; students type or scan it; reduced motion respected.
- **Notes:**
  - The open form asks how often the code changes (30 s, 1, 2 or 5 minutes, default 1, or one fixed code). The
    live card shows the snapshot's `code` (it changes as the stream sends each new one, no polling), a bar that
    empties until `codeChangesAt` with "New code in N s", and a QR of `/?code=XXXXXX` that changes with the code.
    The student's check-in reads a valid code from the address, fills it in and cleans the address
    (`codeFromAddress`); the student still types their index and the server still checks the room.
  - Checked in the browser with a made-up stream: the code changed on its own and the countdown reset; the QR link
    opened check-in with the code filled in and the room looked up, at 360 px.
  - Student messages for `code_expired` and `session_ended` (B52) added to check-in; `another_phone_signed_in` to
    the passkey sign-in (its "move my account" flow is F89).


## F85 – Ready screen, Start quiz, lap control
- **Agent:** Claude session · **Depends on:** B56 · **Status:** done
- **May change:** `src/QuizPlay.tsx`, `src/StudentResults.tsx` (waiting copy only), `src/lecturer/LiveLecture.tsx`, the
  quiz editor's settings, `src/quiz-play.css`, `src/lecturer.css`, this task's Status/Notes
- **Done when:** checked-in students see a Ready screen with a short warm-up animation; the lecturer's Start quiz
  starts every phone at once; the quiz editor offers "next lap opens automatically / when I open it".
- **Notes:**
  - Students checked in before the start see "You're in. Get ready!" with a breathing hourglass (still under
    reduced motion). The lecturer's quiz card says "Ready · students are waiting for you to start" with a large
    Start quiz button (and End quiz); the playing/finished counts appear once it starts. The quiz editor has a
    "Wait for me to open each lap" switch (`lapMode`). Starting counts under the contract's existing
    `lecturer.lap_unlocked` / `lap.unlock` names (the event list is fixed by the contract).
  - `pnpm test` 379 passed, `tsc --noEmit` clean, `pnpm build` passes.


## F86 – Locked preload on the phone
- **Agent:** Claude session · **Depends on:** B57 · **Status:** done
- **May change:** `src/api/play.ts`, `src/QuizPlay.tsx`, `src/student/CheckIn.tsx`, new `src/api/lapBundle.ts` (+ test),
  `src/api/schema.d.ts`, `src/api/types.ts`, `src/api/endpoints.ts` (the API types, added by the owner on 28 Dec),
  this task's Status/Notes
- **Done when:** bundles download right after a correct lecturer code while the index is typed; keys from the event
  stream open each lap with no further download; bundles and keys are never written to storage and are dropped when
  the quiz ends or the student signs out; unit tests for decrypt and drop.
- **Notes:**
  - API types in their own commit (`8f18195`, B54 and B57): `LapBundles`, `LapBundle`, `LapKey`,
    `endpoints.lapBundles` and `endpoints.runLapKey`.
  - Built to B57's contract: the key comes from `GET /quiz-runs/{runId}/laps/{lap}/key` when the event stream says a
    lap is open, not inside the event itself. That call is tiny (a 32-byte key), and the lap's questions come from the
    bundle, so a lap opens with no question download.
  - `CheckIn.tsx` starts `preloadBundles(code)` next to the room lookup, once per complete code, best effort: any
    failure (no quiz, a changed code, offline) is never shown, and the lap is then fetched as before.
  - `QuizPlay.tsx` loads each lap with `loadServedLap`: the held bundle opened with WebCrypto AES-256-GCM, else
    `getLap`. A key that doesn't open the bundle (a question changed after the download) falls back to `getLap` and
    forgets that bundle. Timing is unchanged: the key call starts the lap's time on the server exactly as `getLap` did.
  - Memory only (`lapBundle.ts`): never storage. Dropped when the run ends, when the quiz screen closes, and when the
    student who downloaded them is no longer signed in: checked on every read and every 5 s while anything is held
    (`student.ts` has no sign-out event, and it isn't in this task). Keys are used once and never kept.
  - `lapBundle.test.ts` (12 tests): opens a bundle locked as the server does (Node's `aes-256-gcm`, tag after the
    ciphertext), refuses a wrong key or a changed bundle; opens a lap with its key and no lap fetch, falls back when the
    key doesn't fit, asks for no key when nothing is held, passes on `lap_locked`; drops one or all, on sign-out and on
    another student signing in, within 5 s with nothing reading; no storage API in the module; preload keeps only for
    the student who asked. `pnpm test`: 404 tests pass; `tsc` and `pnpm build` clean (student entry ~41 kB gzipped).

## F87 – Answer reveal, sounds, haptics, streaks
- **Agent:** Claude session · **Depends on:** B58 · **Status:** done
- **May change:** `src/QuizPlay.tsx`, `src/components/AnswerBurst.tsx`, `src/components/CelebrationLayer.tsx`,
  `src/components/haptics.ts`, new `src/components/sound.ts` (+ test), `src/quiz-play.css`, `src/student/Profile.tsx`
  (a Sound switch next to Vibration), this task's Status/Notes
- **Done when:** right/wrong and the correct option show within one frame of the server's reply, the press animation
  starts at once; right/wrong sounds and haptic patterns with a mute switch (off under reduced motion for motion,
  sounds follow the switch); streak badges at 3/5/10; the whole reveal under 1.2 s; reduced motion respected.
- **Notes:**
  - With instant feedback on, the tapped option and the right one are marked (`is-incorrect` shakes once, `is-correct`
    glows green); a wrong answer's pop-up stays 1.15 s so the right option can be read, a right one 0.9 s. A real
    timeout shows "The answer was C: …" (B58 only sends the letter once the time has really run out).
  - Sounds are made with Web Audio (`components/sound.ts`, no files): a rising pair for right, one soft low note for
    wrong, a three-note "go" when a lap opens. On by default; a Sound switch sits next to Vibration in Profile and is
    saved on the server (`PUT /students/me/settings {sound}`), never in localStorage. Wrong answers get their own
    buzz (`WRONG_PATTERN`). Streak badges at 3, 5, 10 (then every 5) in a row. The timer pulses in its last 5 s.
    Motion stops under reduced motion.
  - Checked in the browser with a made-up ack: B picked, C right → B incorrect, C correct, the wrong pop-up, then the
    next question.


## F88 – Lecturer projector mode: live board and AI coach
- **Agent:** Claude session · **Depends on:** B59, B60 · **Status:** done
- **May change:** `src/lecturer/LiveLecture.tsx`, new `src/lecturer/ProjectorView.tsx`, the quiz editor's AI coach
  setting, `src/lecturer.css`, `src/api/types.ts` (generated), this task's Status/Notes
- **Done when:** a full-screen view shows answer bars filling per option, the leaderboard reshuffling after each lap,
  and AI coach cards per closed question and at the end; TAs get the same view; works on a projector at 1280×720.
- **Notes:**
  - The live quiz card shows each open-lap question as A–D bars filling from the snapshot (right letter green,
    "answered/served", "closed", time-outs) and the AI coach's notes, newest first. "Projector view" opens a
    full-screen layer (Fullscreen API when allowed; Escape or the button closes) with the code while check-in is
    open, the large board, the top ten and the newest coach note. TAs see the same live screen. The quiz editor has
    an "AI coach during the quiz" choice (off, a note after each question, a summary after the quiz, both).
  - Checked at 1280 px with a made-up stream (a 4-way split question and a coach note); one layout bug found and
    fixed (the time-outs line made a second column).
  - Security review fixes: on the projector the room is watching, so a question shows only an "answered so far" bar
    until its lap is over for everyone (in practice the end of the quiz, since a new lap replaces the board): a
    question's own `closed` isn't enough, as a late check-in may not have been served it yet. Coach notes reach the
    projector only after the quiz too, and both wait for the 15 s answer grace after the end (`answersClosed`,
    20 s with a margin). The top ten shows first name + surname initial
    (`shortName`, as in the student app), never the full register name. The lecturer's own card still shows all.
  - `pnpm test` 384 passed, `tsc --noEmit` clean, `pnpm build` passes.


## F89 – Phone-change screens
- **Agent:** Claude session · **Depends on:** B61 · **Status:** done
- **May change:** `src/student/SignIn.tsx`, `src/student/PasskeyStep.tsx`, new `src/student/MovePhone.tsx`,
  `src/admin/StudentDetail.tsx`, the lecturer course screen (requests panel), `src/student-flow.css`, this task's
  Status/Notes
- **Done when:** a refused second phone offers "Move my account to this phone" with a reason; approvers see pending
  requests with the student, course, reason and time, and approve or refuse with a reason; the student is told.
- **Notes:**
  - Student: on the passkey sign-in screen, when the account's passkey is on another phone, a "Move my account to
    this phone" panel (`student/MovePhone.tsx`): a reason and an optional note; then "Request sent" (Check again),
    "Approved → Add my passkey here" (opens the passkey step in this browser), or the last refusal with its reason.
    A refused second-phone sign-in (`another_phone_signed_in`) now explains this too.
  - Staff: `components/PhoneChangeRequests.tsx` on the admin Students page and the lecturer/TA Courses page lists
    pending requests; Approve asks for a reason and the approver's own password (with what approval does), Refuse
    for a reason. Hidden when there is nothing to decide.
    Security review fix: the dialog clears the password (and reason) on every open, close and failure.
  - Checked at 360 px with a made-up API (a student whose passkey is on another phone). The staff panel was not
    seen in the browser (no pending request in the fake API); its calls and messages are unit-tested.
  - `pnpm test` 388 passed, `tsc --noEmit` clean, `pnpm build` passes.


## F90 – Admin activity log, live monitor and settings
- **Agent:** Claude session · **Depends on:** B62, B63 · **Status:** done
- **May change:** `src/admin/**`, `src/api/types.ts` (generated), this task's Status/Notes
- **Done when:** an Activity tab (filters, paging, CSV), a Live tab (open lectures and quizzes, kept current over SSE,
  never polling), and a Settings tab (each change asks for a reason and shows old → new) at 360 px and up.
- **Notes:**
  - System health gains tabs: Usage (as before), Activity log (filters by who, action or prefix, dates; Load more),
    Live now (lectures with check-in open and running quizzes, with counts) and Settings (each limit with its
    default and range; Change asks for a value in range and a reason and shows old → new).
  - Live now reloads on Refresh and when the tab comes back into view, never on a timer: the contract has no admin
    stream yet (B62 notes), so this keeps to "no polling".
  - The lecturer's Assistants page has a "May download attendance exports" switch per assistant (B65).
  - The new tabs are recorded as the `admin/health` screen (the contract's screen list is fixed).
  - Checked at 1280 px with a made-up API (two log rows, one live lecture, three settings).
  - `pnpm test` 392 passed, `tsc --noEmit` clean, `pnpm build` passes.

