# End-to-end tests

`pnpm e2e` runs a whole lecture in headless Chrome against the real backend (about a minute):

1. The lecturer opens check-in for a course with a two-lap quiz the test creates.
2. One student checks in from inside the room with a rough GPS fix (40 m, so `low_accuracy` is flagged). Another
   checks in from about 5 km away and is refused.
3. The lecturer's live screen shows a headcount of one and the flag.
4. The student plays lap 1 (randomised order) and still sees the wait after a reload.
5. The student's live stream is dropped, as Railway does after 15 minutes. It must be back within 3 s with a new
   ticket.
6. The stream is dropped again with the student offline for about 9 s, and the lecturer unlocks lap 2 meanwhile.
   Back online, the app reconnects within 3 s and lap 2 appears from the snapshot. The student plays it.
7. The lecturer ends the quiz, and the student sees the final results.

## Before you run it

- Start the backend with the dev profile on :8080 (`./mvnw spring-boot:run -Dspring-boot.run.profiles=dev` in
  `backend_DB`). The tests sign in through its dev-only `POST /dev/test-login`.
- `pnpm e2e` starts Vite on :5173 if it isn't already running.
- Google Chrome must be installed. To use Playwright's own Chromium instead, run
  `pnpm exec playwright install chromium` and set `E2E_CHANNEL=chromium`.

## Data it needs

Set these with environment variables. The defaults match the local dev database.

| Variable | Default | What it is |
| --- | --- | --- |
| `E2E_LECTURER_EMAIL` | `lecturer@classquiz.local` | A seeded lecturer |
| `E2E_COURSE_CODE` | `DEV101` | A course of that lecturer |
| `E2E_STUDENTS` | `F3-TEST-1,B8-TEST-2` | Two **linked** students on that course's register |
| `E2E_VENUE_NAME` | the first venue | A venue whose polygon contains its vertex average |

## Side effects on the dev database

- First, the test closes the lecturer's open lectures, because the live screen always shows an open lecture.
- Each run leaves one closed lecture and one quiz titled "E2E <time>".
- Failure traces go to `e2e/.results/`, which is git-ignored.
