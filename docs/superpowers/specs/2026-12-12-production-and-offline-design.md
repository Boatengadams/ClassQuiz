# ClassQuiz v1.0 production hardening and v1.1 offline app – design

Date: 12 Dec 2026 · Status: **draft for the owner's approval** · Next step after approval: a task plan
(`Frontend/TASKS.md`, `backend_DB/TASKS.md`, and a new mobile task list) split for 2 Claude + 4 Codex agents.

---

## 1. Intent and why

ClassQuiz works and is deployed (Railway, one backend, MariaDB). The owner wants it to be **trusted in real
lectures**: one hall of 500 students checking in and answering at the same moment, without slowdowns, lost
answers or silent failures. Lecturers and students also need a stronger product: analytics, a projector view, a
question bank, student self-service, and a full UI redesign.

After that, **v1.1 is an Expo app (iPhone + Android) that works with nobody online**: not the students, not the
lecturer. This matters for halls with no signal, flaky mobile data, and rural or outreach campuses. Everything
recorded offline is uploaded later and checked by the server, so attendance stays as trustworthy as it is today.

## 2. Goals, non-goals, anti-goals

**Goals**
- G1. One hall of 500: check-ins over ~2 min and quiz answers within ~10 s, at **p95 < 500 ms, 0 errors**, with
  all 500 live connections held, on Railway for **≤ $40/month**.
- G2. A redeploy or crash during a lecture loses no data and recovers on its own.
- G3. Problems are seen before students report them (metrics, error tracking, uptime alerts).
- G4. Analytics with at-risk alerts, projector mode, question bank, student self-service.
- G5. A full redesign with a design system, light + dark themes, WCAG 2.2 AA.
- G6. v1.1: an Expo app for iPhone and Android, with offline check-in and quiz verified by the server later.

**Non-goals**
- Several halls at once or campus-wide scale (no Redis, no multiple backend copies in v1.0).
- Email or SMS notifications. Alerts are in the app and through push only.
- A web (PWA) offline mode for the no-internet case. The web gets only a flaky-network retry (§4.6).
- Payments (unchanged).

**Anti-goals (a failure even if it "works")**
- Offline mode that makes faking attendance easier than it is today online.
- Storing more about students than needed: no raw GPS, no client IP, no raw Bluetooth signal logs.
- A redesign that changes the agreed flows (check-in order, lap rules, timing on the server for online play).
- Agents editing the same files at the same time.

## 3. Constraints (already agreed, unchanged unless noted)

- `backend_DB/api/openapi.yaml` is the single source of truth. Contract first, then backend, then clients.
- Task lock: one named task at a time, only the files it lists under "May change".
- Java 21, Spring Boot 4.1, JdbcTemplate, Flyway, MariaDB 11 · Preact + Vite + TS + Tailwind 4 · Expo for mobile.
- Ghana Data Protection Act (Act 843): inside/outside result, accuracy and a 3-decimal location only; consent
  recorded; 400-day retention.
- Commits in the owner's name only, never pushed by agents, branches never merged.
- **Reversed with the owner's approval (12 Dec 2026):** `AGENTS.md` said "Offline mode is dropped: no
  encrypted laps, no unlock/fallback codes". For v1.1, laps are downloaded **locked** before the lecture and
  **unlocked by the lecturer's phone** in the hall (§6). Online play stays as it is. `AGENTS.md` must be updated
  in the first v1.1 task.

## 4. Part 1 – v1.0 production hardening

### 4.1 Load target and test
- Load profile for one hall: 500 check-ins in 120 s; 500 answers per question within 10 s, for 2 laps of
  10 questions; 500 student event streams + 1 lecturer stream + 1 projector stream open for 60 min.
- Run with k6 against a **separate Railway environment** (`staging`, `prod,dev` profiles so test logins work).
  **Never** against production. Extend `backend_DB/load/` with answer-burst and stream scenarios.
- Pass = G1. The report records CPU, memory, DB pool wait and p50/p95/p99 per route.

### 4.2 Sizing and tuning (my call, adjusted by the load test)
- Backend: start at 2 vCPU / 2 GB, JVM set to use container memory; MariaDB: 1 vCPU / 1 GB with
  `innodb_buffer_pool_size` sized to it. Keep **one backend copy** (in-memory state stays valid).
- Hikari pool stays 20 unless the test shows pool waits.
- Leaderboard: today it rebuilds with a `GROUP BY` over `run_answers` at most every 2 s. If the test shows it is
  the bottleneck, keep running totals per run in memory and rebuild from the DB only on start-up or a cache miss.
  The builder decides from the numbers.
- Check every query on the hot paths (check-in, answer, served questions, ranking) has a matching index.

### 4.3 Surviving restarts
- Graceful shutdown (finish in-flight requests, close streams cleanly).
- The web client reconnects streams with jittered back-off (random 0–10 s, then growing), so 500 phones don't
  return in the same second. Students already keep their place (served questions are stored).
- Answer and check-in requests carry an **idempotency key**, so a retry after a dropped response is not counted
  twice or refused as a duplicate attempt.
- A "lecture in progress" guard: the admin portal shows live sessions, and the deploy guide says not to
  deploy while any session is open.

### 4.4 Monitoring (my call)
- Spring Boot Actuator: health for Railway's health check, metrics in Prometheus format, reachable only on the
  private network.
- Error tracking: Sentry free tier for backend and web, with **all personal data scrubbed** (no names, index
  numbers, tokens, locations). Owner to confirm (§9).
- Uptime check (UptimeRobot or Better Stack free tier) on `/api/actuator/health`, alert to the owner.
- Logs as JSON lines, no personal data.

### 4.5 Data safety and remaining rollout
- Railway volume backups on, plus a nightly logical dump to off-site storage (Cloudflare R2 or Backblaze B2),
  14 kept. One restore drill into staging, written up.
- Google sign-in published (out of Testing). AI on a paid key (Gemini paid or Claude) before real notes.
- Railway spending limits: soft $30, hard $40.

### 4.6 Web resilience on flaky networks
- Cache the app shell (service worker via `vite-plugin-pwa`), so a dropped signal doesn't blank the screen.
- Answers and check-ins that fail on network errors wait in a small in-memory/IndexedDB outbox and retry on
  `online` / `visibilitychange`, with the idempotency key from §4.3. Online timing rules still apply: an answer
  that arrives after its time is a timeout. This is **not** offline mode.

## 5. Part 2 – features and UI

### 5.1 Analytics and at-risk alerts
- Lecturer: attendance % per student per course over time (excused sessions excluded, as today), trends per
  session, quiz topic strengths and weaknesses per course and per run.
- Admin: the same across courses, plus check-in refusals and flags over time.
- At-risk: a student whose attendance in a course falls below a **per-course threshold (default 75 %)**, or who
  misses N sessions in a row (default 3). Shown as a list to lecturers and as a banner to the student.
- Built from existing tables. No new personal data. Push alerts arrive with the app (§6.9).

### 5.2 Projector / presenter mode
- A read-only full-screen route for the hall screen, opened by the lecturer (own short-lived stream ticket scope).
- Shows the code and QR during check-in, the live headcount, the current lap, the answer distribution **only
  after a lap closes** (never before, so it can't leak answers), and the podium at the end.
- Large type, readable from the back of a hall, high-contrast in both themes.

### 5.3 Question bank
- Per-course bank: questions with topic tags and difficulty, reusable across quizzes and terms.
- Import from CSV/XLSX and Aiken text format; export to CSV. AI drafts land in the bank as drafts to approve.
- Adding a bank question to a quiz copies it, so editing the bank never changes a finished run.

### 5.4 Student self-service
- Each course: attendance %, session history (present / absent / excused / flagged-and-accepted), at-risk banner.
- Excuse request: the student submits a reason for a missed session; the lecturer accepts or rejects; the
  decision is audited like today's manual marks.
- **Attachments are not built.** The excuse form shows a locked "Attach a file – coming soon" button. Each tap
  adds 1 to an anonymous counter per course (no student id stored), and the admin sees the total, so the owner
  can judge interest before deciding on storing medical notes.

### 5.5 UI redesign
- A design system in Tailwind 4 `@theme` tokens: colour, type scale, spacing, radius, elevation, motion.
  Light and dark themes both complete (today's hard-coded dark colours removed). Tokens also exported as JSON
  so the Expo app uses the same values.
- Component library in `Frontend/src/components/` (buttons, fields, cards, tables, dialogs, toasts, empty and
  loading states, charts).
- Split `LecturerApp.tsx` (2,170 lines) into route-level screens; no behaviour change in that split.
- WCAG 2.2 AA, 360 px without horizontal scroll, 44 px touch targets, reduced motion respected.
  Atkinson Hyperlegible stays.
- Process: mockups for the main screens (student check-in and play, lecturer live lecture, projector, admin
  dashboard) are approved by the owner before building.

## 6. Part 3 – v1.1 offline Expo app (approach A: Bluetooth broadcast)

### 6.1 Approaches considered

| | Approach | Trade-off | Decision |
| --- | --- | --- | --- |
| **A** | Lecturer's phone **broadcasts** a rotating signed code and lap unlock keys over Bluetooth; students' phones only listen, sign proofs and answers, store them, and upload later | No hardware, no licence, scales to 500 because nobody connects. Headcount in the hall is approximate; answer timing is measured on the phone | **Chosen** by the owner |
| B | Commercial mesh sync SDK (Ditto) | Live leaderboard offline, but sales-quoted price, a React Native SDK listed as alpha, 500 devices in one hall unproven | Rejected |
| C | A Raspberry Pi or router in each hall running a local server | Real live quiz, but hardware and power per hall, consumer Wi-Fi can't take 500 phones, HTTPS certificate problem | Rejected |

Research facts behind A:
- Phones hold only about 6–15 Bluetooth connections, so connections can't scale; broadcasts can.
- Android Nearby Connections and Apple Multipeer don't talk to each other; a plain BLE broadcast does.
- An iPhone can broadcast only a name and service UUIDs, only while the app is in the foreground. A 128-bit
  rotating code fits in one service UUID. **An Android phone is the recommended lecturer hub**; an iPhone hub
  works with the app kept open and the screen on.
- GPS works without internet; venue outlines are downloaded in advance.

### 6.2 Roles
- One app, two modes: **student** and **lecturer hub** (lecturer signs in). Admin stays on the web.

### 6.3 Device key (replaces the passkey check when offline)
- At account linking (online), the app creates a **non-exportable, hardware-backed key pair** (Android Keystore
  / iOS Secure Enclave) and registers the public key with the server, with a **Play Integrity / App Attest**
  token. Max 2 devices per student, as today. Removing a device needs the existing admin process.
- Online, the app signs in with Google and this device key (or the passkey on web). Offline, every proof and
  answer is signed with it.

### 6.4 Before the lecture (online, "download window")
- **Student bundle:** enrolled courses, venue outlines, upcoming lecture sessions (id, venue, time window),
  and for each quiz the student's **own served questions** (order and nCx pool chosen by the server with today's
  seed rule) in laps **encrypted with per-lap keys** (AES-256-GCM). The student can't read a lap without its key.
- **Hub grant (lecturer):** for each lecture session, the server issues a grant signed by the server holding
  the session's beacon secret and the lap keys, bound to the lecturer's registered hub device.
- Bundles stay valid for a set number of days (for rural campuses); the app shows when it last synced.

### 6.5 In the hall (offline)
1. The lecturer opens the session in hub mode. The hub broadcasts a 128-bit token in a service UUID:
   `HMAC-SHA256(beaconSecret, sessionId ‖ epoch)` truncated, with `epoch` changing every 10 s.
2. **Student check-in:** the student types the code and their index number (same as online). The app:
   - hears **at least 2 different tokens** from the hub (so ≥ 10 s in range);
   - takes a GPS fix with accuracy ≤ 50 m and checks it against the downloaded venue outline;
   - creates a check-in proof `{proofId, sessionId, studentId, deviceKeyId, tokens[], inside, accuracy,
     location rounded to 3 dp, device time, monotonic elapsed time}` and signs it with the device key;
   - stores it in a local SQLite outbox. Attempt limits apply locally and again on the server.
3. **Laps:** when the lecturer unlocks a lap, the hub adds that lap's key to its broadcast. A checked-in phone
   decrypts the lap and plays it. Each answer (`"A"`–`"D"` or `null`) is recorded with monotonic time, signed,
   and **hash-chained** to the previous answer, so answers can't be reordered or dropped unseen.
4. **Instant right/wrong**, if the quiz has it on, is shown from the decrypted lap.
5. **Headcount (approximate):** after check-in, a student's phone broadcasts its own short rotating token; the
   hub counts the distinct ones it hears. Shown as "about N". The exact count comes after upload.
6. The hub keeps a signed log: session open/close, each lap unlock time, and the token epochs it broadcast.
7. **Mixed signal:** a session opened in hub mode is an offline session for everyone. Students who do have a
   signal still use the offline path (hear the beacon, sign the proof) and simply upload at once. The code the
   students type is shown on the hub's screen, as today.

### 6.6 After the lecture (sync)
- Whenever any phone has a signal, its outbox uploads (students' proofs and answers, the hub's log).
  Uploads are idempotent by `proofId` / answer id.
- The server checks, in order: device key registered and not revoked → signature → tokens valid for that session
  and within its window → device time vs token epochs within a skew tolerance → index matches the link →
  attempt limit → accuracy ≤ 50 m → inside the polygon. Then it records attendance exactly like an online check-in.
- Answers: hash chain intact → each answer after its lap's unlock time in the hub log → time limit applied using
  monotonic time. Scores and rankings are computed on the server; the leaderboard appears after enough uploads.
- New flags (never rejections, like today): `offline_clock_skew`, `few_beacon_samples`, `late_upload`.
  Uploads after a **deadline** (default 7 days, configurable) are refused.
- The lecturer's live view shows "offline session – N of M expected uploads received".

### 6.7 What is stored (Act 843)
- New: device public keys, attestation result (pass/fail and date), push tokens, offline proof records with the
  same fields as online check-ins. **Not stored:** raw Bluetooth signal strengths, raw GPS, client IP.
- The consent notice at linking is updated to mention device keys, offline records and push notifications.

### 6.8 Contract and schema (to design in the first v1.1 task)
- Routes (names indicative): register a device with attestation; download the student bundle; issue a hub
  grant; upload offline proofs and answers; upload a hub log; register a push token.
- Tables: devices, hub grants / lap keys (encrypted at rest), offline proofs, push tokens.

### 6.9 App stack
- Expo (current SDK) + TypeScript, generated API types from `openapi.yaml`, `expo-sqlite`, `expo-secure-store`,
  `expo-location`, `expo-notifications` (push), BLE scanning with `react-native-ble-plx`, BLE broadcasting with a
  maintained library or a small custom Expo module (the builder evaluates `munim-bluetooth-peripheral` first),
  Play Integrity and App Attest through native modules. Uses the shared design tokens from §5.5.
- Android and iPhone both on day 1. A device-testing matrix (at least: a low-end Android, a recent Android,
  an older iPhone, a recent iPhone) for both hub and student roles.

## 7. Phases and team

| Phase | Content | Gate (owner) |
| --- | --- | --- |
| P0 | Design approved; task lists written with file locks | This document |
| P1 | v1.0 hardening (§4): contract for idempotency keys, monitoring, backups, sizing, load test on staging | Load test report passes G1 |
| P2 | Features (§5.1–5.4) and UI redesign (§5.5), in parallel lanes | Mockups approved, then each feature |
| P3 | Expo app at online parity (sign-in, linking, device key, check-in, play, results, push) | Real-phone rehearsal |
| P4 | Offline mode (§6.4–6.6) | Offline rehearsal in a hall with phones in airplane mode |
| P5 | Pilot with one course, then rollout | Pilot report |

**Team (owner's choice: Claude leads, Codex builds)**
- **Claude #1 (lead):** contract changes, task lists with "May change" file locks, reviews every task against
  the contract and tests, runs gates, keeps `PROGRESS.md`.
- **Claude #2:** the hard parts: load testing and tuning, offline verification on the server, cryptography and
  device keys.
- **Codex #1–#4:** one locked task each, each in its own Git worktree. No two tasks running at once share a file.
  Contract changes are made only by Claude #1, before the tasks that need them start.

## 8. Calls I made (the owner can change any)
- One bigger backend instead of several copies plus Redis (fits one hall; less cost and moving parts).
- Actuator + Sentry (scrubbed) + a free uptime monitor; R2 or B2 for off-site dumps.
- At-risk defaults: 75 % per course, or 3 missed sessions in a row.
- Lap answer distribution on the projector only after the lap closes.
- 10 s beacon epochs, ≥ 2 tokens heard, 7-day upload deadline.
- Android recommended as the lecturer hub; iPhone hub supported in the foreground.
- Question import formats: CSV/XLSX and Aiken (no Word import in this round).

## 9. Owner's answers (12 Dec 2026)
1. **Excuse attachments:** not now. A locked "coming soon" button counts interest anonymously (§5.4).
2. **Error tracking:** Sentry with personal data scrubbed is approved.
3. **Expo app location:** a third long-lived branch `mobile` in a `mobile/` worktree, like `backend_DB/`, never
   merged with the others. `AGENTS.md` gets a new row in the first P3 task.
4. **Offline upload deadline:** 7 days (configurable).

## 10. Left to the builder
- Exact JVM flags, pool size and container size after the load test.
- Whether the leaderboard needs running totals (§4.2).
- Library choices inside the stated stack (chart library, BLE broadcast module, attestation modules).
- Exact token truncation, skew tolerance and route names, within the rules above and through the contract.
