# Admin student directory, quick manual attendance, and teaching assistants – design

Date: 12 Dec 2026 · Status: **draft for the owner's approval** · Replaces the admin half of F63 (device screens).

## Why
The admin needs one place to find any student, see everything about them, and fix their devices or account fast.
Lecturers need to mark a student who was in the room but couldn't check in, in seconds. Lecturers need teaching
assistants who can do their work on the courses they choose.

## Decisions (owner, 12 Dec 2026)
1. **Admin → Students lists every student**, with **filter by class and by course, search by name or index, sort by
   name, index or attendance %**, 50 per page.
2. **A click opens the student's detail page** with:
   - **Profile and link status:** name, index number, classes, courses, Google linked or not and when, link lockouts.
   - **Devices:** each passkey (name, added, last used) with **Remove**, plus **Reset all**; notifications on/off and
     on how many devices.
   - **Attendance per course:** lectures held, attended, excused, %, and the last 20 check-ins with flags.
   - **Quiz results and admin history:** their score per quiz run, and every admin action on this student (who,
     what, when).
   The **ref ID is never shown** (it stays write-only).
3. **Remove one device, Reset all devices and Unlink ask for the admin's own password every time, with no reason.**
   The audit log still records who, what and when, with the reason "confirmed with admin password". A wrong
   password is refused (403 `password_incorrect`) and counts toward the admin's sign-in throttle, so it can't be
   guessed through this screen.
4. **Quick manual attendance:** in a lecture's live view (lecturer and TA) and in Admin → Lectures, a field "Student
   index number". Typing an exact index on that course's register pops up the student (name, index, current status);
   **Mark present** saves it with the reason pre-filled "Present in class, couldn't check in" (editable). **Index
   only**: the ref number can't be used to look anyone up. It uses the existing audited manual-mark rules.
5. **Teaching assistants (TAs):**
   - A **lecturer invites a TA by email** (single-use invite, 7 days, like the admin's lecturer invites) and **ticks
     which of their own courses** the TA helps on; they can change the ticks or remove the TA any time.
   - On those courses a TA can do **everything the lecturer can**: run lectures (open/close, live view, unlock laps,
     flags, manual marks), **quizzes and AI** (counted against the inviting lecturer's monthly AI cap), **the
     register** (CSV import, add/edit/remove rows) and **reports and exports**.
   - A TA **can't** create or delete courses, change a course's lecturers, invite TAs, or see other courses.
   - A TA signs in like a lecturer (email + password) at `/login`.
   - If the lecturer stops teaching a course, their TAs lose it too. Removing a TA signs them out everywhere.
   - The admin sees all TAs (and which lecturer and courses) and can remove any.
   - Every TA action is audited as the TA (and which lecturer they work under).

## Approach
One sensible way, building on what exists:
- Students: extend `GET /admin/students` (filters, sort) and add `GET /admin/students/{id}` (the detail page in one
  response). The three account actions take `{password}` instead of `{reason}`.
- Quick marking: one look-up route per lecture session (`index` exact match on that course's register), then the
  existing manual-mark route.
- TAs: a new role `TA` in the existing staff account table, an invite type for TAs, and a TA↔course link table owned
  by the inviting lecturer. The existing per-course access check grants TAs lecturer powers on their courses.
- Rejected: a separate TA login system (more code, two password stores) and giving TAs all the lecturer's courses
  (owner chose per-course ticks).

## Data and security
- No new data about students. New: TA accounts (email, name, BCrypt password, inviting lecturer), TA-course links,
  TA invites. Audit rows for TA actions.
- Password confirmation uses the same BCrypt check and throttle as sign-in. The password is never logged or stored.
- Look-up is rate-limited per lecturer/TA and only matches the course's own register.

## Tasks (written into TASKS.md after approval; contract changes by the lead first)
| Task | Branch | Summary |
| --- | --- | --- |
| **B44** Student directory + detail + password-confirmed actions | backend | Filters/sort, detail route, `{password}` on Remove/Reset/Unlink, tests |
| **B45** Quick manual attendance look-up | backend | Index look-up per lecture session; preset reason handled by the client; tests |
| **B46** Teaching assistants | backend | TA role, invites, course ticks, access rules, admin list/remove, audit, tests |
| **F64** Admin student directory + detail page | frontend | List with filters/sort/search, detail page, password dialog for the 3 actions |
| **F63** (trimmed) Student removes own device | frontend | Profile only: devices with Remove (needs a passkey sign-in) |
| **F65** Quick mark in live view and Admin → Lectures | frontend | Index field, pop-up, Mark present with preset reason |
| **F66** TA screens | frontend | Lecturer "Assistants" page, TA sign-up from invite, admin TA list |

Order: B44 + B45 (parallel) → F64 + F65 + F63 (parallel) → B46 → F66.
