# Visits, Navigation and Clicks Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or
> superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for
> tracking. Each task's **Files** list is its "May change" list in `TASKS.md`; every other file is locked.

**Goal:** Admin → System health shows visits, navigation and button use, from two new pseudonymous events.

**Architecture:** The app sends `screen.view` and `ui.click` through the existing B41 queue and route. The backend
works visits out from the times of the screen views with one windowed query, so there is no migration. A new
`GET /admin/health/visits` feeds a new Visits tab.

**Tech Stack:** Spring Boot 4.1, `JdbcTemplate`, MariaDB 11 window functions; Preact, TypeScript, vitest (node
environment, `.test.ts` only).

**Spec:** `docs/superpowers/specs/2026-12-19-visits-and-clicks-design.md`

## Global Constraints

- No outside analytics company, no new dependency, no migration.
- Only `screen` (for `screen.view`) or a listed `code` (for `ui.click`) is sent. Never typed text, button text, answer
  choices, names, index numbers or locations. Answer options are never marked.
- A group with 1–4 accounts behind it is returned as `{value: null, fewerThan5: true}`. Analytics IDs never leave
  the query classes.
- A visit: one account's screen views with no gap of 30 minutes or more; it belongs to the UTC day it started.
- `CONSENT_VERSION` = `2026-12-clicks`. Nothing is sent for a student until they have answered that notice.
- Queue: 50 events in all; `screen.view` and `ui.click` stop being queued at 40.
- Contract first. B54 is live before F70 is released. Never push. No AI attribution in commits.
- Commits: in `backend_DB/` they go to `backend`; anywhere else to `frontend`. Check `git branch --show-current`.

**Click names (`AnalyticsClickName`):** `checkin.submit`, `tab.join`, `tab.quizzes`, `tab.profile`, `quiz.review`,
`install.open`, `push.allow`, `profile.signout`, `lecture.open`, `lap.unlock`, `run.end`, `answers.release`,
`quiz.create`, `quiz.ai_generate`, `register.import`, `report.export`, `attendance.manual`, `student.add`,
`lecturer.invite`, `venue.save`, `course.create`

## Review Focus

1. A visit that crosses midnight, or the edge of the chosen dates: counted once, on the day it started (Task 1).
2. A person still on a screen right now: not shown as "visit ended here" until 30 minutes have passed (Task 1).
3. The first 4 weeks after release: "usual" ignores days from before visits were recorded, not counts them as 0 (Task 1).
4. A student who hasn't answered the new notice uses the Profile switch: they see the new wording, and turning it on
   stores the new version (Task 2).
5. A reload on the same screen: never shown as "check-in → check-in" in next screens (Task 1).

---

### Task 1: B54 – Visits and clicks API (`backend_DB/`, branch `backend`)

**Files:**
- Modify: `api/openapi.yaml`, `src/main/java/com/quiz/analytics/EventNames.java`, `AnalyticsService.java`,
  `DailyTotals.java`, `HealthDtos.java`, `HealthQueries.java`, `SystemHealthController.java` (same package)
- Create: `src/main/java/com/quiz/analytics/VisitQueries.java`,
  `src/test/java/com/quiz/analytics/VisitsApiTest.java`
- Test: `src/test/java/com/quiz/analytics/AnalyticsApiTest.java`, `SystemHealthApiTest.java`
- Modify: `TASKS.md` (B54 Status/Notes)

**Interfaces:**
- Produces, in the contract:
  - `AnalyticsEventName` gains `screen.view`, `ui.click`; new string enum `AnalyticsClickName` (the list above).
  - `HealthMetric.key` gains `visits`.
  - `GET /admin/health/visits` (`healthVisits`, ADMIN; parameters HealthFrom, HealthTo, HealthDevice,
    HealthInstalled; responses as `/admin/health/devices`) returns `HealthVisits`:

```yaml
HealthVisits:
  required: [from, to, visits, people, views, viewsPerVisit, days, screens, nextScreens, clicks]
  properties:
    from, to: date
    visits, people, views: HealthCount
    viewsPerVisit: number | null      # one decimal; null when visits is 0 or hidden
    days: HealthDay[]                 # visits per day, every day in the range
    screens: HealthVisitScreen[]      # top 20 by views
    nextScreens: HealthNextScreen[]   # top 20 by count
    clicks: HealthClick[]             # by count
HealthVisitScreen: { screen: string, views: HealthCount, accounts: HealthCount, medianMs: integer|null, endedVisits: HealthCount }
HealthNextScreen:  { from: string, to: string, count: HealthCount }
HealthClick:       { name: AnalyticsClickName, count: HealthCount, accounts: HealthCount }
```

  (Shorthand: write it in the file's normal OpenAPI style, every property required.)
  - `VisitQueries.visits(HealthFilter f, Instant now): HealthDtos.Visits`
  - `VisitQueries.started(Instant from, Instant to): long[]` = {visits, distinct accounts}

- [ ] **Step 1: Contract.** Make the changes above; in `sendAnalyticsEvents` say that a `ui.click` whose `code` isn't an
  `AnalyticsClickName`, and a `screen.view` without `screen`, are dropped. Commit:
  `contract: visits, screen views and clicks in System health (B54)`.

- [ ] **Step 2: Failing tests for what is stored**, in `AnalyticsApiTest`, in its existing style:
  - `storesScreenViewsAndListedClicksOnly`: a batch of `screen.view` with screen `check-in`; `screen.view` without a
    screen; `ui.click` with code `checkin.submit`; `ui.click` with code `answer.b`; `ui.click` without a code. Returns
    204; exactly 2 rows are stored, `screen.view`/`check-in` and `ui.click`/`checkin.submit`.

- [ ] **Step 3:** Run `./mvnw -q test -Dtest=AnalyticsApiTest`. Expected: the new test fails with 0 rows.

- [ ] **Step 4: Implement.** `EventNames`: add both names to `ALLOWED`, add `CLICKS` (`Set<String>`) and
  `static boolean accepts(String name, String screen, String code)`; `AnalyticsService.accept` calls it in place of
  `ALLOWED.contains`. Run Step 3's command again: passes.

- [ ] **Step 5: Failing tests in `VisitsApiTest`** (extends `MariaDbTestBase`; each test on its own past day; copy the
  `event`, `newId`, `noon` and `range` helpers from `SystemHealthApiTest`). Times are from 12:00 unless stated:

| Test | Data | Assertions |
| --- | --- | --- |
| `aGapOf30MinutesStartsANewVisit` | 5 accounts, views at 0, 29 and 59 min | `visits.value` 10, `people.value` 5, `views.value` 15, `viewsPerVisit` 1.5 |
| `aVisitAcrossMidnightCountsOnceOnItsFirstDay` | 5 accounts, views at 23:50 and 00:10 | first day: visits 5; next day: visits 0, views 5; both days: `days` is 5 then 0 |
| `screensShowTypicalTimeAndWhereVisitsEnd` | 5 accounts: `check-in` at 0 s, `quiz/question` at 24 s | `check-in` medianMs 24000, endedVisits 0; `quiz/question` medianMs null, endedVisits 5; `nextScreens[0]` is check-in → quiz/question, 5 |
| `aReloadIsNotANextScreen` | 5 accounts: `check-in` twice, 10 s apart | `nextScreens` empty, visits 5 |
| `someoneStillThereHasNotLeft` | call `VisitQueries.visits` with `now` 10 min after the views, then 31 min after | endedVisits 0, then 5 |
| `twoDevicesAtOnceAreOneVisit` | 5 accounts, phone at 0 and desktop at 5 min | visits 5; with `&device=phone` visits 5, views 5 |
| `smallGroupsAreHiddenAndIdsNeverReturned` | 4 accounts with one view and one `checkin.submit` | visits, people, views, the screen and the click are all `fewerThan5`; `viewsPerVisit` null; the body holds none of the IDs |
| `clicksAreCountedByName` | 5 accounts, `checkin.submit` twice each | `clicks[0]`: name `checkin.submit`, count 10, accounts 5 |
| `anEmptyRangeIsZeros` | nothing | visits 0, `viewsPerVisit` null, lists empty, one `days` entry of 0 |

  Also in `SystemHealthApiTest`: add `visits` to the paths in `onlyAdminsSeeSystemHealth`; add to
  `devicesShowFamiliesInstalledShareAndUtcHours` 6 `screen.view` and 6 `ui.click` events at 09:30, with
  `hourly[0].events.value` still 6; change the overview's `metrics.length()` from 6 to 7; and add
  `usualVisitsIgnoreDaysBeforeTheyWereRecorded`: 7 days ago has a `_visits` row of 20, 14 days ago has only an
  `app.open` row → `visits` usual is 20.0. (Delete those two days' `analytics_daily` rows first.)

- [ ] **Step 6:** Run `./mvnw -q test -Dtest='VisitsApiTest,SystemHealthApiTest'`. Expected: FAIL (404 for `/visits`,
  6 metrics).

- [ ] **Step 7: Implement `VisitQueries`** (`@Component`). Every number comes from this one query. It reads 30 minutes
  either side of the range, so visits at the edges are judged correctly:

```sql
WITH v AS (
  SELECT e.analytics_id AS id, e.screen, UNIX_TIMESTAMP(e.at) AS t,
         UNIX_TIMESTAMP(LAG(e.at)  OVER w) AS prev_t,
         UNIX_TIMESTAMP(LEAD(e.at) OVER w) AS next_t,
         LEAD(e.screen) OVER w AS next_screen
  FROM analytics_events e
  WHERE e.name = 'screen.view' AND e.screen IS NOT NULL
    AND e.at >= :from - 30 min AND e.at < :to + 30 min   -- plus device and installed, when set
  WINDOW w AS (PARTITION BY e.analytics_id ORDER BY e.at, e.id))
```

  | Number | Rows of `v` with `t` inside the range, and |
  | --- | --- |
  | visit starts | `prev_t IS NULL OR t - prev_t >= 1800` |
  | visit ended | `(next_t IS NULL OR next_t - t >= 1800) AND t <= now - 1800` |
  | next screens | `next_t - t < 1800 AND next_screen <> screen` |
  | medianMs | `next_t - t < 1800`, per screen; null when fewer than 5 accounts are behind it |

  Days come from `FLOOR(t / 86400)`, as `HealthQueries.DAY`. `people` is the distinct accounts with a view in the
  range. Each `Count` uses the accounts behind that very number (`endedVisits` uses the accounts whose visit ended
  there). Clicks are a plain `GROUP BY e.code` using `HealthFilter.where`.

- [ ] **Step 8: Wire it up.**
  - `HealthDtos`: records `Visits`, `VisitScreen`, `NextScreen`, `Click`, fields in the contract's order.
  - `SystemHealthController`: `GET /visits` with only `from`, `to`, `device`, `installed`.
  - `DailyTotals.write`: always insert a `_visits` row (`code ''`, `device_class 'all'`) from
    `VisitQueries.started`, also when it is 0.
  - `HealthQueries.overview`: metric `visits` after `activeAccounts`. Its usual uses only days that have a `_visits`
    row.
  - `HealthQueries.devices`: `hourly` adds `AND e.name NOT IN ('screen.view', 'ui.click')`.

- [ ] **Step 9:** Run Step 6's command. Expected: PASS.

- [ ] **Step 10: Speed.** In a throwaway MariaDB container, fill `analytics_events` with 500,000 `screen.view` rows over
  90 days and 2,000 accounts, and time the queries of one 90-day `visits` call. Target: 500 ms in total. If it is
  slower, **stop and report the figure and the `EXPLAIN`**: an index needs a migration, which isn't approved.

- [ ] **Step 11:** Run `./mvnw clean verify`. Expected: BUILD SUCCESS, 0 failures. Update B54's Status and Notes with the
  test count and the timing. Commit: `analytics: visits, navigation and clicks for System health (B54)`.

---

### Task 2: F70 – Record screens and clicks (`Frontend/`, branch `frontend`)

**Files:**
- Modify: `src/api/schema.d.ts` (generated), `src/api/types.ts`, `src/api/health.ts` (one label),
  `src/api/student.ts`, `src/observability/analytics.ts`, `src/StudentEntryFlow.tsx`, `src/QuizPlay.tsx`,
  `src/student/Profile.tsx`, `src/LecturerApp.tsx`, `src/admin/AdminApp.tsx`
- Modify, adding `{...clickAttr(...)}` and its import only: the other files in Step 7's table
- Test: `src/observability/analytics.test.ts`
- Modify: `TASKS.md` (F70 Status/Notes)

**Interfaces:**
- Consumes: B54's contract.
- Produces, in `src/observability/analytics.ts`:
  - `trackScreen(screen: string): void`
  - `clickAttr(name: AnalyticsClickName): { "data-track": AnalyticsClickName }`
  - `onTrackedClick(event: { target: unknown }): void`
  - `LOW_PRIORITY_MAX = 40`

- [ ] **Step 1:** Run `pnpm gen:api`; export `AnalyticsClickName` from `types.ts`. The new metric key breaks
  `METRIC_LABELS` in `health.ts`: add `visits: "Visits"`. Run `pnpm exec tsc --noEmit`: clean.

- [ ] **Step 2: Failing tests**, in `analytics.test.ts`:

```ts
describe("screens and clicks", () => {
  const button = (name: string | null) => ({
    closest: () => (name === null ? null : { getAttribute: () => name }),
    textContent: "Ama Owusu",
    value: "7012345",
  });

  it("records a screen once until it changes", () => {
    setUsageSharing(true);
    for (const s of ["quiz/question", "quiz/question", "quiz/results", "quiz/question"]) trackScreen(s);
    expect(peekQueueForTests().map((e) => e.screen)).toEqual([
      "quiz/question", "quiz/results", "quiz/question",
    ]);
  });

  it("records the current screen once sharing turns on", () => {
    trackScreen("check-in");
    expect(peekQueueForTests()).toEqual([]);
    setUsageSharing(true);
    trackScreen("check-in");
    expect(peekQueueForTests()).toHaveLength(1);
  });

  it("sends only a marked button's name", () => {
    setUsageSharing(true);
    onTrackedClick({ target: button("checkin.submit") });
    onTrackedClick({ target: button(null) });
    onTrackedClick({ target: null });
    expect(peekQueueForTests()).toHaveLength(1);
    expect(peekQueueForTests()[0]).toMatchObject({ name: "ui.click", code: "checkin.submit" });
    expect(JSON.stringify(peekQueueForTests())).not.toMatch(/Ama|7012345/);
  });

  it("leaves room for funnel events", () => {
    setUsageSharing(true);
    for (let i = 0; i < 60; i++) onTrackedClick({ target: button("tab.join") });
    expect(peekQueueForTests()).toHaveLength(40);
    track("student.checkin_ok");
    expect(peekQueueForTests()).toHaveLength(41);
  });
});
```

  and in "student sign-in": `it("asks again after the clicks notice")`: a student with `consentVersion`
  `2026-12-usage` and sharing on restores with `usageSharing()` null, and `CONSENT_VERSION` is `2026-12-clicks`.

- [ ] **Step 3:** Run `pnpm test src/observability/analytics.test.ts`. Expected: FAIL, `trackScreen` isn't exported.

- [ ] **Step 4: Implement in `analytics.ts`.** `trackScreen` remembers the last screen only when the event was really
  queued; `setUsageSharing(null | false)` and `resetAnalyticsForTests` forget it. `onTrackedClick` uses
  `target.closest("[data-track]")`, guarded for targets without `closest`, and reads only that attribute.
  `startAnalytics` adds `onTrackedClick` as a capturing `click` listener on `document`. Hint copy:
  `SHARE_USAGE_HINT = "Anonymous records of screens, buttons, speed and errors, kept 90 days."`

- [ ] **Step 5: Notice**, in `student.ts`: `CONSENT_VERSION = "2026-12-clicks"` and the spec's exact paragraph as
  `USAGE_PARAGRAPH`. Run Step 3's command: PASS.
  - `StudentEntryFlow`: show `UsageNotice` only when the version is old **and** `user.shareUsage !== false`.
  - `Profile`: while `user.consentVersion !== CONSENT_VERSION`, show `USAGE_PARAGRAPH` under the switch, and turning the
    switch **on** calls `saveUsageSharing(studentRequest, true, CONSENT_VERSION)`. Turning it off is unchanged.

- [ ] **Step 6: Screens.** An effect in each place calls `trackScreen`; its dependencies include the sharing state, so
  the current screen is recorded once sharing is known. It runs after the effect that calls `setUsageSharing`.

| Where | Screen state → name |
| --- | --- |
| `StudentEntryFlow` | check-in → `check-in`, checked-in → `checked-in`, profile → `profile` or `my-quizzes` by section |
| `QuizPlay` | question → `quiz/question`, lap-ranking → `quiz/ranking`, waiting → `quiz/waiting`, results → `quiz/results`, review → `quiz/review`; loading, saving and problem → nothing |
| `Profile` | its result and review views → `quiz/results`, `quiz/review`; back to its list → `my-quizzes` |
| `LecturerApp`, `AdminApp` | `screenOf(window.location.pathname)` when the route changes, only when signed in |

- [ ] **Step 7: Marks.** Spread `clickAttr(name)` on exactly these buttons (line numbers from 19 Dec 2026):

| Name | Button |
| --- | --- |
| `checkin.submit` | `student/CheckIn.tsx:278`, the submit button |
| `tab.join`, `tab.quizzes`, `tab.profile` | `student/StudentTabBar.tsx`, the tab buttons |
| `quiz.review` | `StudentResults.tsx:413` |
| `install.open` | `install/InstallInvite.tsx:62` |
| `push.allow` | `push/Notifications.tsx:62` |
| `profile.signout` | `student/Profile.tsx:217` |
| `lecture.open` | `lecturer/LiveLecture.tsx`, submit of "Start a lecture" |
| `lap.unlock`, `answers.release` | `lecturer/LiveLecture.tsx:594`, by `action.kind`; `end` gets no mark here |
| `run.end` | `lecturer/LiveLecture.tsx:746`, the dialog's "End quiz" |
| `quiz.create`, `quiz.ai_generate` | `LecturerApp.tsx:751` and `:1100` |
| `register.import` | `lecturer/RegisterImportDialog.tsx:158` |
| `report.export` | `LecturerOperations.tsx:198` |
| `attendance.manual` | `attendance/QuickMark.tsx:154` |
| `student.add` | `admin/AddStudent.tsx:99`; `lecturer/RegisterPanel.tsx:420` when adding |
| `lecturer.invite` | `admin/AdminInvites.tsx:163` |
| `venue.save` | `admin/AdminVenues.tsx:295` |
| `course.create` | `lecturer/CourseFormDialog.tsx:213` when creating |

- [ ] **Step 8: Check.** `pnpm test`, `pnpm exec tsc --noEmit` and `pnpm build` pass. `grep -rn clickAttr src` shows no mark
  on an answer option. In a browser at 360 px against the local backend: the notice shows once and nothing is sent
  before it is answered; check-in → quiz → results sends those screens; tapping an answer sends nothing; a student
  with sharing off sees no notice, and turning the switch on stores `2026-12-clicks`.

- [ ] **Step 9:** Update F70's Status and Notes. Commit: `web: record screen views and button use (F70)`.

---

### Task 3: F71 – Visits tab (`Frontend/`, branch `frontend`)

**Files:**
- Create: `src/admin/health/VisitsView.tsx`
- Modify: `src/admin/SystemHealth.tsx`, `src/api/health.ts`, `src/api/types.ts`, `src/admin/admin.css`
- Test: `src/api/health.test.ts`
- Modify: `TASKS.md` (F71 Status/Notes)

**Interfaces:**
- Consumes: `HealthVisits` from Task 1; `BarList`, `Sparkline` and `TableView` from `admin/health/Charts.tsx`.
- Produces, in `src/api/health.ts`: `healthVisits(f: HealthFilters): Promise<HealthVisits>`,
  `screenLabel(screen: string): string`, `clickLabel(name: string): string`,
  `durationText(ms: number | null): string`, `sharePercent(part: HealthCount, whole: HealthCount): string`.

- [ ] **Step 1: Failing tests**, in `health.test.ts`:
  - `healthVisits({...defaultFilters(today), device: "phone", courseId: "12", lectureSessionId: "4"})` asks for
    `/admin/health/visits?from=2026-12-07&to=2026-12-13&device=phone`: no course or lecture.
  - `durationText`: 24000 → `"0:24"`, 190000 → `"3:10"`, 0 → `"0:00"`, null → `"—"`.
  - `screenLabel`: `"check-in"` → `"Check-in"`, `"quiz/question"` → `"Quiz: question"`, `"lecturer/courses/id"` →
    `"Lecturer: one course"`; unknown `"x/y"` → `"x/y"`.
  - `clickLabel`: `"checkin.submit"` → `"Submit check-in"`; unknown names come back unchanged.
  - `sharePercent`: 12 of 100 → `"12 %"`; a hidden part or whole → `"fewer than 5"`; a whole of 0 → `"—"`.

- [ ] **Step 2:** Run `pnpm test src/api/health.test.ts`. Expected: FAIL, missing exports.

- [ ] **Step 3: Implement the helpers.** `clickLabel` has a label for all 21 names (type it
  `Record<AnalyticsClickName, string>`). `screenLabel` covers the 9 student screens and the paths in
  `parseLecturerRoute` and `parseAdminRoute`. Run Step 2's command: PASS.

- [ ] **Step 4: `VisitsView({ data }: { data: HealthVisits })`**, in this order: tiles (Visits, People, Screens per
  visit); the line "Signed-in people who share usage data. True numbers are higher."; Visits per day (`Sparkline` with
  a `TableView`); Top screens (`BarList` by views, note "Typical time 0:24 · visits end here 12 %"); What people do
  next (`BarList`, "Check-in → Quiz: question"); Most used buttons (`BarList`). `sharePercent(endedVisits, visits)`
  gives the "end here" share. With 0 visits, the lists show `BarList`'s empty text.

- [ ] **Step 5: `SystemHealth.tsx`:** the tab `{ id: "visits", label: "Visits" }` after Overview; load with
  `healthVisits`; hide the Course id and Lecture id filters on this tab only. CSS only if 360 px needs it.

- [ ] **Step 6: Check.** `pnpm test`, `pnpm exec tsc --noEmit` and `pnpm build` pass. In a browser at 360 px: the tab with
  data, with hidden groups, empty, failing and offline; every chart has its table; nothing scrolls sideways; the
  Overview shows the Visits tile.

- [ ] **Step 7:** Update F71's Status and Notes. Commit: `web: Visits tab in System health (F71)`.

---

## Release order

Deploy B54, then F70, then F71 (the owner pushes). Student numbers stay low until students answer the new notice.
