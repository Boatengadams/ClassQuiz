# Usage analytics ("System health") – design

Date: 12 Dec 2026 · Status: **draft for the owner's approval** · Separate from P2's academic analytics (attendance %,
at-risk students): this one is about how the **system** behaves, so it can be kept fast, secure and reliable.

## Why
See where students and lecturers get stuck, how far they get through each flow, which errors and refusals they
hit, and how fast the app really is on their phones, so problems are found before users report them.

## Decisions (owner, 12 Dec 2026)
- **Built into ClassQuiz.** Events go into our own MariaDB; no outside analytics company. Errors keep going to
  Sentry (scrubbed, F49/B29).
- **Measures all four areas:**
  1. **Funnels and drop-off:** Google sign-in → linking → passkey → check-in → lap 1 → results; lecturer: open
     lecture → unlock laps → end → release answers. Where people stop, per step.
  2. **Difficulties and errors:** every refusal and error by its API `code` (e.g. `gps_accuracy_too_low`,
     outside the venue, `link_failed`, `rate_limited`, timeouts), per screen and per lecture.
  3. **Speed and reliability:** real page-load and interaction times on users' devices (Core Web Vitals: LCP, INP,
     CLS), API time per route (server-measured), failed requests, stream reconnects, uptime.
  4. **Devices and usage:** OS and browser family, installed app vs browser, push opt-in rate, busiest hours.
- **Pseudonymous:** each account gets a random analytics ID (not its name, index number, email or database id).
  Paths can be followed for one ID; the dashboard never shows who it is, and nothing in the event data links back
  except a server-side mapping only used to delete a person's events.
- **Admin only.** Raw events kept **90 days**; daily totals kept 400 days (same as attendance retention).
- **Consent:** on by default for keeping the service working, explained in the consent notice at linking, with a
  **"Share usage data" switch** in Profile (students) and the profile dialog (lecturers). Off = no events from that
  user's devices (server-side API timing totals still count, without the ID).
- **Alerts:** red warnings on the System health dashboard, and **web push to the admin's installed app** (uses the
  push work in `2026-12-12-install-and-push-design.md`).

## What an event holds (and never holds)
- Holds: event name (from a fixed list), time, analytics ID, session id (random per visit), screen, result or error
  `code`, duration in ms, course id and lecture id where relevant, device class (phone/tablet/desktop), OS and
  browser **family and major version only**, installed-app flag, app version.
- Never: names, index or ref numbers, emails, tokens, GPS readings or distances, IP addresses, full user-agent
  strings, free text, quiz answers or scores.
- Events are sent in small batches (`navigator.sendBeacon`, at most every 10 s and on page hide), so they don't
  compete with check-ins and answers. The collection route is rate-limited and accepts only names on the list.

## The dashboard (Admin → System health)
- **Overview:** today vs the usual for this weekday: active users, check-ins, refusals, errors, p95 API time,
  uptime; red badges on anything out of line.
- **Funnels:** student and lecturer funnels with the drop-off at each step, filterable by course, lecture, date,
  device and installed/browser.
- **Difficulties:** top refusal and error codes, trend lines, and which screen they happen on; drill into one
  lecture.
- **Speed:** Web Vitals and API p50/p95 per route and per device class; slowest screens.
- **Devices and usage:** OS/browser share, installed share, push opt-in, hourly heat map.
- Built with the P2 design system and the same chart component the academic analytics uses.

## Alerts (rules, checked every 5 minutes)
- Refusals or errors for one lecture or code at **3× the usual rate** (with a minimum count, so 2 vs 6 doesn't
  fire), p95 API time over 500 ms for 5 minutes, health check failures, push send failures over 20 %.
- Each alert shows on the dashboard and is pushed to the admin once per hour at most per rule.

## Data protection (Act 843)
- New tables: analytics events (raw, 90 days), daily totals (400 days), analytics ID mapping (deleted with the
  account). Purged by the existing nightly retention job.
- A student's or lecturer's events are deleted when their account is unlinked or deleted, and stop when the switch
  is off.
- Consent notice: one added paragraph; the Profile switch explains it in one line.

## Tasks (to be written into TASKS.md after approval; they come after the install + push tasks)
| Task | Branch | Summary |
| --- | --- | --- |
| **B41** Analytics collection | backend | Contract (`POST /analytics/events` batch, the fixed event list, the opt-out setting), tables (migration after B40's), server-side API timing, retention purge, deletion on unlink, consent text, tests |
| **F61** Analytics in the app | frontend | Small client that batches events, Web Vitals, the funnel/error/reconnect events at the right places, opt-out switches |
| **B42** System health API + alerts | backend | Aggregation queries (funnels, difficulties, speed, devices), daily totals job, alert rules, admin push |
| **F62** System health dashboard | frontend | The admin dashboard pages (uses the P2 design-system charts if F51 has landed; otherwise plain charts first) |

Order: B41 + F61 together, then B42, then F62.
