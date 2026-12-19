# Visits, navigation and clicks in System health – design

Date: 19 Dec 2026 · Status: **approved by the owner, 19 Dec 2026** · Extends `2026-12-12-usage-analytics-design.md`
(B41, B42, F61, F62).

## Why
The owner wants to see how many visits ClassQuiz gets, how far people get, what they tap and how they move through
the app, next to the alerts. System health already has active accounts, funnels and alerts. It has no visits, no
screen-to-screen navigation and no clicks.

## Goals
- Admin → System health gets a **Visits** view: visits, people, screens per visit, top screens, common next
  screens, where visits end, and the most used buttons.
- Same privacy rules as the rest of System health.

## Not in scope
- PostHog or any other outside analytics company; session replay; heat maps; feature flags and experiments.
- City, country or IP address. "Where they reach" means how far people get **in the app**.
- Signed-out visitors: the route needs a sign-in. Visits are people who are signed in and share usage data, so
  they are lower than true traffic. The view says so.
- New alert rules. Today's alerts stay as they are.

**It has failed if** it slows check-in or a quiz, records something a person typed or answered, or lets an admin
pick out one person.

## Approaches
| | What | Trade-off |
| --- | --- | --- |
| **A (chosen by the owner, 19 Dec 2026)** | Two new events in our own analytics, one new dashboard view | Data stays on our server; each new kind of chart is a small build |
| B | The same events, also forwarded by the backend to PostHog | Flexible charts, but student data goes to an outside company, with new consent wording and opt-outs and deletions to pass on |

PostHog's browser library inside the app was dropped early: it needs a looser Content-Security-Policy, and its
automatic capture could pick up names, index numbers or answers.

## What is recorded
Two names join the contract's `AnalyticsEventName`. They use the existing event fields, so there is **no migration**.

### `screen.view`: one when a signed-in person's screen changes
- `screen` holds a fixed screen name. No `code`, course id or lecture id.
- **Lecturer and admin:** from the path, as `screenOf` does today (`lecturer/courses/id`).
- **Student:** the address doesn't change between student screens, so the screens name themselves: `check-in`,
  `checked-in`, `quiz/question`, `quiz/ranking`, `quiz/waiting`, `quiz/results`, `quiz/review`, `profile`,
  `my-quizzes`.
- The same screen twice in a row is one view: moving from question 1 to question 2 isn't a new view. Splash,
  loading and saving screens aren't recorded.

### `ui.click`: one when a listed button is used
- `code` holds a name from a fixed list in the contract (`AnalyticsClickName`). The backend drops any other.
- Buttons are marked `data-track="checkin.submit"`, and one listener on the page reads only that attribute: never
  the button's text, an input's value or the position of the tap.
- **Never marked:** answer options, or anything whose name would show what a person typed, chose or was marked.
- First list (each button was found in the code on 19 Dec 2026; "allow location" is the same button as check-in, so
  it has no name of its own):
  - Student: `checkin.submit`, `tab.join`, `tab.quizzes`, `tab.profile`, `quiz.review`,
    `install.open`, `push.allow`, `profile.signout`
  - Lecturer: `lecture.open`, `lap.unlock`, `run.end`, `answers.release`, `quiz.create`, `quiz.ai_generate`,
    `register.import`, `report.export`, `attendance.manual`
  - Admin: `student.add`, `lecturer.invite`, `venue.save`, `course.create`

Both use today's queue: batches at most every 10 s, at most 50 waiting, dropped while offline, nothing sent when
sharing is off. Clicks and views must not push out funnel and error events, so they stop being queued at 40.

## How the numbers are worked out
- **Visit:** a run of one account's screen views with no gap of 30 minutes or more. Worked out on the server from the
  times, so a reload isn't a new visit. Someone who stays on one screen for over 30 minutes and then moves on counts
  as a second visit. A visit belongs to the day it started (UTC).
- **People:** distinct accounts with a screen view.
- **Time on a screen:** the gap to the next view in the same visit (median). The last screen of a visit has none.
- **Next screens:** counts of "screen A, then screen B" within a visit; the top 20 pairs.
- **Visits end here:** how often a screen was the last one of a visit.
- **Hidden groups:** any screen, pair or button with 1–4 accounts behind it shows "fewer than 5", as today.
  Analytics IDs never leave `HealthQueries`.
- The busiest-hours map counts every event today. It leaves out the two new names, so old and new weeks compare.

## The API
`GET /admin/health/visits` (ADMIN only). Filters `from`, `to`, `device`, `installed`, at most 90 days back. No course
or lecture filter, because screen views carry neither. It returns totals (visits, people, views per visit), visits
per day, `screens` (views, accounts, median time, visits ended), `nextScreens` (from, to, count) and `clicks`
(name, count, accounts).

The nightly job also writes a `_visits` row to `analytics_daily` (kept 400 days). The Overview gains a **Visits**
tile compared with the same weekday's usual.

## The screen
```
System health
Overview  [Visits]  Funnels  Difficulties  Speed  Devices
Dates · Device · Installed/browser

Visits 412        People 188        Screens per visit 5.2
Signed-in people who share usage data. True numbers are higher.

Visits per day    ▂▅▇▃▁▁▆

Top screens                 Views   Typical time   Visits end here
check-in                      390          0:24               12 %
quiz/question                 301          3:10                4 %

What people do next         check-in → quiz/question     288
Most used buttons           checkin.submit               402
```
Screens and buttons show plain labels ("Check-in", "Submit check-in"). It reuses F62's charts, each with "Show as a
table", and works at 360 px.

## Data protection (Act 843)
- Raw events 90 days, daily totals 400 days, deleted with the account: all as today.
- The notice already covers "which screens load". Clicks are new, so the paragraph becomes:
  > To keep ClassQuiz working well, it records how the app is used: which screens you open, which main buttons you
  > tap, how long things take and which errors happen. It never records what you type or your quiz answers here.
  > These records carry a random ID, not your name, index number or location, and are deleted after 90 days. You can
  > turn this off in Profile under Share usage data.
- `CONSENT_VERSION` becomes `2026-12-clicks`. Students who are sharing see the one-time notice again, and **nothing
  is sent for them until they answer**, so student numbers dip for some days after release.
- Students who turned sharing off aren't asked again and stay off. If they turn it on in Profile, where the new
  paragraph is shown, the new version is stored with it.
- Lecturers, TAs and admins have no consent notice. Their switch's hint becomes "Anonymous records of screens,
  buttons, speed and errors, kept 90 days."

## Tasks (written into TASKS.md after approval)
| Task | Branch | Summary |
| --- | --- | --- |
| **B54** Visits and clicks API | backend | Contract first; the two event names and the click list; visit queries; `_visits` totals and Overview metric; tests |
| **F70** Record screens and clicks | frontend | Screen views in the three areas, the `data-track` listener and marks, the notice and hint wording; tests that nothing typed or answered is sent |
| **F71** Visits view | frontend | The new tab and the Overview tile |

Order: B54, F70, F71. B54 must be live before F70, because an older backend drops the new names.

## Tests that matter most
- **Backend:** visit edges (gap of 29 and 30 minutes, midnight, two devices at once), fewer than 5 hidden in every
  list, unlisted click names dropped, ADMIN only, no analytics ID in the body, sharing off stores nothing.
- **Frontend:** no events before consent or with sharing off; a tap on an answer sends nothing; a click event holds
  only its listed name; question to question is one view; funnel events still fit when the queue has 40 clicks.
- **Speed:** the Visits query over 90 days of realistic data answers within 500 ms, or the task stops and reports.

## My calls, for the owner to check
The 30-minute visit gap, the first button list, the screen names, the 40-event limit, the 500 ms target, and asking
only the students who are sharing to read the notice again.

## Left to the builder
SQL shape, component split, plain labels and chart choice within F62's set.
