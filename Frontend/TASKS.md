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

## F2 – Generated API types and secure client
- **Depends on:** B2 approved, B3
- **May change:** `package.json`, `pnpm-lock.yaml`, `src/api/**`, `src/auth.ts`, `src/LecturerApp.tsx`
  (login only), `src/SignUpScreen.tsx`, `src/**/*.test.ts`
- **Done when:**
  - `pnpm gen:api` generates types from `../backend_DB/api/openapi.yaml`.
  - The client uses an in-memory access token and refreshes through the `HttpOnly` cookie, with
    `credentials: "include"`. There are no tokens in `localStorage`.
  - Lecturer signup, login and logout work against the real backend.
- **Status:** todo
- **Notes:**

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
- **Status:** todo
- **Notes:**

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
- **Status:** todo
- **Notes:**

## F5 – Quiz play on the new contract
- **Depends on:** B8, F4
- **May change:** `src/QuizPlay.tsx`, `src/StudentResults.tsx`, `src/api/**`, `src/quiz-play.css`,
  `src/student-results.css`, `src/**/*.test.ts`
- **Done when:**
  - Questions show in the order the server sends (the server handles randomisation and the pool).
  - Answers are sent as `"A"`–`"D"` or `null`.
  - Lap and state updates use `EventSource`, with no 4-second polling.
- **Status:** todo
- **Notes:**

## F6 – Courses and register
- **Depends on:** B4, F2
- **May change:** new `src/lecturer/Course*.tsx`, `src/lecturer/Register*.tsx`, `src/LecturerApp.tsx`
  (navigation and routes only), `src/api/**`, `src/lecturer.css`, `src/**/*.test.ts`
- **Done when:**
  - The lecturer can create courses.
  - Register CSV import (name, ref ID, index) shows a row-by-row error report.
  - Students can be added, edited and removed manually.
- **Status:** todo
- **Notes:**

## F7 – Quiz settings and AI scope
- **Depends on:** B8, B9, F2
- **May change:** `src/LecturerApp.tsx` (quiz editor and AI dialog only), `src/api/**`, `src/lecturer.css`,
  `src/**/*.test.ts`
- **Done when:**
  - The quiz editor has a **Randomise questions** on/off switch and an optional **questions per student**
    number for each lap (x of n).
  - The AI dialog requires a course offering and has a real-world business framing option.
  - Generated questions stay drafts until the lecturer approves them.
- **Status:** todo
- **Notes:**

## F8 – Live lecture control
- **Depends on:** B7, B8, F2
- **May change:** `src/LecturerOperations.tsx` (`SessionsScreen` only), new `src/lecturer/Live*.tsx`,
  `src/api/**`, `src/lecturer.css`, `src/**/*.test.ts`
- **Done when:**
  - The lecturer opens a lecture session (course, venue, window) and sees the code.
  - Live headcount and the flag list arrive over SSE.
  - The lecturer can unlock laps and end the session.
- **Status:** todo
- **Notes:**

## F9 – Venue map editor (admin)
- **Depends on:** B6, F2
- **May change:** new `src/admin/**`, `src/main.tsx` (routes only), `package.json`, `pnpm-lock.yaml`
  (Leaflet, Leaflet-Geoman), `src/**/*.test.ts`
- **Done when:**
  - Admins can draw, edit and delete campus or building outlines on a map.
  - Outlines are saved as GeoJSON.
- **Status:** todo
- **Notes:**

## F10 – Reports and exports
- **Depends on:** B10, F2
- **May change:** `src/LecturerOperations.tsx` (`ReportsScreen` only), `src/api/**`, `src/lecturer.css`,
  `src/**/*.test.ts`
- **Done when:**
  - The lecturer can download the attendance export (CSV/XLSX) per course and period.
  - The quiz report loads from the API.
- **Status:** todo
- **Notes:**

## F11 – End-to-end tests
- **Depends on:** F4, F5, F8
- **May change:** `package.json`, `pnpm-lock.yaml`, `playwright.config.ts`, `e2e/**`
- **Done when:**
  - Playwright covers sign-in → check-in → lap 1 → answers → results, and the lecturer's live view, against
    the real backend.
- **Status:** todo
- **Notes:**

## F12 – Frontend CI
- **Depends on:** F11
- **May change:** `../.github/workflows/frontend.yml` (the top level of this branch), this task's Status/Notes
- **Done when:**
  - On every push and pull request to `frontend`: Node 22 + pnpm 10, `pnpm install --frozen-lockfile`,
    `pnpm test`, `pnpm build`, and Gitleaks.
  - `dist/` is uploaded as an artifact.
  - Playwright end-to-end tests run as a separate, manually started job.
- **Status:** todo
- **Notes:**
