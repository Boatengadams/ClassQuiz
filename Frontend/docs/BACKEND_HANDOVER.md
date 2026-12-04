# Backend integration handover

All routes in `src/api/endpoints.ts` are **proposed; the backend developer may change them**. The API client reads `VITE_API_BASE_URL`, sends JSON except for the multipart AI request, and attaches a bearer token. Student result calls use the participant token; creator reports use the creator token. A non-2xx response becomes `ApiError` with `status`, optional `code`, and parsed response body; network failures use status `0` and code `NETWORK_ERROR`.

## Screen to API map

| Screen | API functions | Request → response | Expected error handling |
| --- | --- | --- | --- |
| Student PIN entry | `getSession(pin)` | GET `/sessions/{pin}` → `SessionDescriptor` (`joinMode`, `title`, `laps`, `secondsPerQuestion`, `status`) | 404 shows PIN not found; ended session shows ended state; network errors show connection state. |
| Student join | `joinSession(pin, body)`, then `getSessionState(pin)` | POST `/sessions/{pin}/join`, `JoinSessionRequest` → `JoinSessionResponse`; GET `/sessions/{pin}/state` → `SessionState` | Name conflict/validation should return 409/400 and a useful message; failed join stays on form. |
| Student waiting / reload rejoin | `getSessionState(pin)` every 4 seconds; `getSession(pin)` on reload | GET session and state → `Session`, `SessionState` | Transient request failures remain visible and polling retries. Ended state should stop the quiz. |
| Student question play | `getLapQuestions(pin, lap)`, `submitAnswers(pin, answers)` | GET `/sessions/{pin}/laps/{n}` → `Question[]`; POST `/sessions/{pin}/answers`, `SubmitAnswersRequest` → 204 | Missing/unreleased lap may return 409; invalid/expired answers should return 400/409. No offline queue exists. Student question DTOs must not contain the correct answer. |
| Lap ranking | `getLiveResults(pin)` | GET `/sessions/{pin}/live` → `RankingSnapshot` (own rank, top ten, student count) | 409/404 when rankings are not ready; the UI can show its empty state. Only own rank and top 10 are rendered. |
| Final results | `getSessionReport(pin)` | GET `/sessions/{pin}/report` → `SessionReport` | 404/409 until report is available; show result unavailable state. HTML summary is generated only from this response. |
| Answer review | `getAnswerReview(pin)` and the final report's `answersReleased` | GET `/sessions/{pin}/review` → `ReviewQuestion[]` | 403/409 while answers are unreleased; show the existing unreleased state. Correct answers are returned only by this review endpoint after release. |
| Creator signup | `signup(body)` | POST `/auth/signup`, `SignupRequest` → `AuthResponse` | 400 validation and 409 email conflict. |
| Creator login | `login(body)` | POST `/auth/login`, `AuthRequest` → `AuthResponse` | 401 invalid credentials; show sign-in error. Google sign-in is a future feature. |
| Creator session restore/profile | `currentUser()`, `updateProfile(body)` | GET `/auth/me` → user; PUT `/auth/profile`, `{ name }` → user | 401 clears the creator token and returns to sign-in. These auth paths and the session end path are additional proposals to support profile/reload and existing live controls. |
| Quiz library | `listQuizzes()`, `createQuiz(body)`, `deleteQuiz(id)` | GET/POST `/quizzes`; DELETE `/quizzes/{id}` → quiz/list/204 | 401 auth expiry; 5xx/network errors show library retry state. Empty array shows the real empty state. |
| Quiz editor | `getQuiz(id)`, `updateQuiz(id, body)` | GET/PUT `/quizzes/{id}` → `Quiz` | 404 missing quiz, 400 validation, 409 concurrent edit; save indicator reports request state. |
| Session setup/live control | `createSession(body)`, `getSessionState(pin)`, `getLiveResults(pin, "creator")`, `unlockLap(pin, body)`, `endSession(pin)`, `removeParticipant(pin, id)`, `getSessionReport(pin)` | POST `/sessions`, `CreateSessionRequest` → `Session`; GET `/sessions/{pin}/state`; GET `/sessions/{pin}/live` → participant list; POST `/sessions/{pin}/unlock`, `UnlockRequest`; POST `/sessions/{pin}/end`; DELETE `/sessions/{pin}/participants/{id}`; GET report | 400 invalid quiz/session settings, 409 invalid status transition, 401 auth expiry. The returned PIN feeds copy feedback and local QR rendering. |
| Reports / CSV export | `getSessionReport(pin)` | GET `/sessions/{pin}/report` → `SessionReport` | 404/409 unavailable report; CSV export stays disabled until real report data loads. |
| AI question dialog | `generateQuestions(body)` | Multipart POST `/ai/questions`, one of subject/notes/PDF plus generation settings → `AiDraft[]` | 400 unsupported/invalid source, 413 upload too large, 429 rate limit, 5xx generation failure. Each returned draft must supply its correct answer; the frontend does not assume A. |
| AI report | `getAiReport(sessionId)` | GET `/ai/reports/{sessionId}` → `AiReport` | 404 until generated; this function is available for a future AI report screen. |
| Participant removal | `removeParticipant(pin, participantId)` | DELETE `/sessions/{pin}/participants/{id}` → 204 | 404 participant absent, 409 if the session has started/ended, 401/403 authorization. The live control screen reads participant rows from the creator-authenticated `/live` response and calls the delete endpoint. |

## Proposed payload types

See `src/api/types.ts` for the exact frontend request/response contracts. The important requests are:

- `JoinSessionRequest`: `{ joinMode, nickname? }` or `{ joinMode, indexAndName? }`. Current join UI accepts one combined field for `index_and_name`; confirm the backend's expected parsing.
- `SubmitAnswersRequest`: `{ answers: [{ questionId, option, elapsedMs? }] }`; `option: null` means timed out.
- `AiQuestionsRequest`: one source (`subject`, `notes`, or `file`) plus `count`, `difficulty`, `laps`, and `seconds`.
- `SessionState`: `{ status: "waiting" | "live" | "ended", unlocked, currentLap }`. Confirm whether `currentLap` means the active lap or the next lap awaiting unlock.

## Decisions and open questions

1. Decide bearer-token storage policy: secure HttpOnly cookies or localStorage. Current implementation temporarily uses localStorage keys `class-quiz-creator-token`, `class-quiz-participant-token`, and `class-quiz-participant-session` to support reload rejoin. Prefer cookies if the backend and deployment can use them safely, with CSRF/CORS configured.
2. Confirm auth response fields, token expiry/refresh, and whether `/auth/me` plus `PUT /auth/profile` are supported.
3. Confirm the exact combined index-and-name format and the participant identity returned by join.
4. Confirm answer timing/score rules, idempotency for answer retries, and whether a timed-out answer should be submitted as `null`.
5. Define pagination/history for quizzes and session reports. There is currently no session-list/history endpoint, so the previous local history panel was removed.
6. Define how the creator obtains session participants for the remove-player action. The proposed DELETE endpoint exists in the API module, but no participant-list response is currently available.
7. Confirm report field names and whether `GET /sessions/{pin}/report` is intended for both creator reports and a student's final result.
8. AI input supports one subject, pasted notes, or one PDF. Images and presentation files are not sent.
9. Configure CORS and Vite/Vercel environment variables for local, staging, and production API origins.

## Removed local-only behavior

The local history UI/storage was removed because there is no API history endpoint. Result HTML and CSV downloads remain, and are generated only after a real report response. Creator/participant identity is no longer stored as local user profile data. Fake credentials, PIN cases, template AI drafts, fake progress, fixed session data, and scenario switches were removed. The Design System remains available only with `VITE_PROTOTYPE=true`; it is not in the normal production build. Google sign-in is a future feature.

## Next tasks (out of scope here)

- Offline answer queue and safe replay/idempotency.
- Service worker and offline asset strategy.
- Lap encryption and key lifecycle.
