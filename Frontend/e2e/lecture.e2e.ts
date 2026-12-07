import { expect, test, type Browser, type BrowserContext, type Page } from "@playwright/test";
import { Api, devLogin, env, points, quizInput, type Course, type Venue } from "./api";

/**
 * A whole lecture against the real backend (F11):
 * the lecturer opens a lecture with a two-lap quiz; one student checks in inside the room (with a rough GPS fix,
 * so it is flagged), another outside (refused); the inside student plays lap 1 in their own order; the lecturer
 * sees the headcount and the flag, unlocks lap 2 and ends the quiz; the student sees the final results.
 *
 * It also drops the student's live stream twice, as Railway does after 15 minutes (B12/F13): the app must come back
 * within 3 s with a new ticket, and a lap unlocked while the stream was down must still arrive.
 *
 * Side effects on the dev database: the dev lecturer's open lectures are closed first (the live screen always shows
 * an open lecture), and each run leaves one lecture and one quiz titled "E2E …".
 */

type Session = { id: string; code: string; runId: string | null };

let api: Api;
let course: Course;
let venue: Venue;
let quizTitle: string;
let session: Session | null = null;

test.beforeAll(async ({ playwright, baseURL }) => {
  const request = await playwright.request.newContext({ baseURL });
  api = new Api(request, await devLogin(request, { role: "LECTURER", email: env.lecturer }));

  const courses = await api.get<Course[]>("/courses");
  const found = courses.find((c) => c.code === env.course);
  expect(found, `course ${env.course} (set E2E_COURSE_CODE)`).toBeTruthy();
  course = found!;

  const venues = await api.get<Venue[]>("/venues");
  const room = env.venue ? venues.find((v) => v.name === env.venue) : venues[0];
  expect(room, `venue ${env.venue || "(any)"} (set E2E_VENUE_NAME)`).toBeTruthy();
  venue = room!;

  const open = await api.get<{ items: Session[] }>("/lecture-sessions?status=open&limit=200");
  for (const s of open.items) await api.post(`/lecture-sessions/${s.id}/close`);

  quizTitle = `E2E ${new Date().toISOString().slice(0, 19).replace("T", " ")}`;
  await api.post("/quizzes", quizInput(course.id, quizTitle));
});

test.afterAll(async () => {
  if (!session) return;
  // leave nothing open, whatever happened above
  if (session.runId) await api.post(`/quiz-runs/${session.runId}/end`, undefined, [200, 409]);
  await api.post(`/lecture-sessions/${session.id}/close`, undefined, [200, 409]);
});

/**
 * Lets the test drop the page's live streams the way the browser sees Railway closing a response: the EventSource
 * closes and fires `error`. Only in the test browser; the app is unchanged.
 */
async function trackStreams(context: BrowserContext) {
  await context.addInitScript(() => {
    const Native = window.EventSource;
    const open = new Set<EventSource>();
    class Tracked extends Native {
      constructor(url: string | URL, init?: EventSourceInit) {
        super(url, init);
        open.add(this);
      }
      close() {
        open.delete(this);
        super.close();
      }
    }
    window.EventSource = Tracked;
    (window as unknown as { __dropStreams: () => number }).__dropStreams = () => {
      const all = [...open];
      for (const es of all) {
        es.close();
        es.dispatchEvent(new Event("error"));
      }
      return all.length;
    };
  });
}

/** Drops every open live stream of the page; returns how many there were. */
const dropStreams = (page: Page) =>
  page.evaluate(() => (window as unknown as { __dropStreams: () => number }).__dropStreams());

/** Every quiz event stream the page opens: when, and with which ticket. */
function playStreams(page: Page): Array<{ at: number; ticket: string }> {
  const opened: Array<{ at: number; ticket: string }> = [];
  page.on("request", (r) => {
    const url = new URL(r.url());
    if (/\/quiz-runs\/[^/]+\/events$/.test(url.pathname)) {
      opened.push({ at: Date.now(), ticket: url.searchParams.get("ticket") ?? "" });
    }
  });
  return opened;
}

async function studentPage(
  browser: Browser,
  baseURL: string | undefined,
  indexNumber: string,
  at: { latitude: number; longitude: number },
  accuracy: number,
): Promise<{ context: BrowserContext; page: Page }> {
  const context = await browser.newContext({
    baseURL,
    geolocation: { ...at, accuracy },
    permissions: ["geolocation"],
    viewport: { width: 390, height: 844 },
  });
  await devLogin(context.request, { role: "STUDENT", indexNumber });
  await trackStreams(context);
  const page = await context.newPage();
  await page.goto("/");
  await expect(page.getByRole("heading", { name: "Enter code to join" })).toBeVisible();
  return { context, page };
}

/** The select inside the form label whose own text is exactly `name`. */
const choice = (page: Page, name: string) =>
  page
    .locator("form label")
    .filter({ has: page.getByText(name, { exact: true }) })
    .locator("select");

async function checkIn(page: Page, code: string, indexNumber: string) {
  await page.getByLabel("Lecture code").fill(code);
  await page.getByLabel("Index number").fill(indexNumber);
  await page.getByRole("button", { name: "Check in", exact: true }).click();
}

/** Answers every question of the lap with the right option; returns the question texts in the order shown. */
async function playLap(page: Page, lap: number, count: number): Promise<string[]> {
  const shown: string[] = [];
  for (let i = 1; i <= count; i++) {
    await expect(page.getByText(`Question ${i} of ${count}`, { exact: false })).toBeVisible();
    const text = (await page.locator(".question-card p").innerText()).trim();
    expect(text).toContain(`E2E lap ${lap} question`);
    shown.push(text);
    await page
      .locator(".answer-options")
      .getByRole("button", { name: new RegExp(`Right ${lap}\\.\\d`) })
      .click();
    if (i < count) await expect(page.locator(".question-card p")).not.toHaveText(text);
  }
  return shown;
}

test("a whole lecture: check-in, flags, two laps and the results", async ({ browser, baseURL }) => {
  const [inside, outside] = env.students;
  const where = points(venue);

  // ── the lecturer opens the lecture ──
  const lecturer = await browser.newContext({ baseURL, viewport: { width: 1280, height: 900 } });
  await devLogin(lecturer.request, { role: "LECTURER", email: env.lecturer });
  const desk = await lecturer.newPage();

  await test.step("lecturer opens check-in with the quiz", async () => {
    await desk.goto("/lecturer/sessions");
    await expect(desk.getByRole("heading", { name: "Start a lecture" })).toBeVisible();
    await choice(desk, "Course").selectOption(course.id);
    await choice(desk, "Room").selectOption(venue.id);
    await expect(choice(desk, "Quiz").locator("option", { hasText: quizTitle })).toHaveCount(1);
    await choice(desk, "Quiz").selectOption({ label: `${quizTitle} · 2 laps` });
    await desk.getByRole("button", { name: "Open check-in" }).click();
    const codeLabel = await desk.locator(".live-code__value").getAttribute("aria-label");
    const code = (codeLabel ?? "").replace("Lecture code", "").replace(/\s/g, "");
    expect(code).toMatch(/^[A-HJKMNP-Z2-9]{6}$/);
    const open = await api.get<{ items: Session[] }>("/lecture-sessions?status=open&limit=200");
    session = open.items.find((s) => s.code === code) ?? null;
    expect(session?.runId).toBeTruthy();
  });

  // ── students ──
  const a = await studentPage(browser, baseURL, inside, where.inside, 40);
  const b = await studentPage(browser, baseURL, outside, where.outside, 12);
  const streams = playStreams(a.page);

  await test.step("the student outside the room is refused", async () => {
    await checkIn(b.page, session!.code, outside);
    await expect(b.page.getByText("You don't seem to be in the lecture room")).toBeVisible();
  });

  await test.step("the student inside checks in (rough fix, so flagged)", async () => {
    await checkIn(a.page, session!.code, inside);
    await expect(a.page.getByRole("heading", { name: "Checked in" })).toBeVisible();
  });

  await test.step("lecturer sees a headcount of one and the flag", async () => {
    await expect(desk.locator(".live-count__value strong")).toHaveText(/^1 \/ \d+$/);
    await expect(desk.locator(".live-count__flags")).toContainText("1 flagged");
    await expect(desk.locator(".live-flags")).toContainText(inside);
    await expect(desk.locator(".live-flags")).not.toContainText(outside);
  });

  await test.step("the student plays lap 1 in their own order", async () => {
    // the app may move on to lap 1 by itself; press Start only if it is still offered
    const start = a.page.getByRole("button", { name: "Start lap 1" });
    await expect(start.or(a.page.locator(".question-card p"))).toBeVisible();
    // the app may move on in the same moment: a short click timeout, never an endless wait
    if (await start.isVisible()) await start.click({ timeout: 2_000 }).catch(() => undefined);
    const order = await playLap(a.page, 1, 3);
    expect([...order].sort()).toEqual(
      [1, 2, 3].map((n) => `E2E lap 1 question ${n}: which option is right?`),
    );
    await expect(a.page.getByRole("heading", { name: "Lap 1 complete" })).toBeVisible();
    await expect(a.page.getByRole("heading", { name: "Waiting for the next lap" })).toBeVisible({
      timeout: 30_000,
    });
    // the order is the server's and survives a reload: the student comes back to the wait, not to a new lap 1
    await a.page.reload();
    await expect(a.page.getByRole("heading", { name: "Waiting for the next lap" })).toBeVisible({
      timeout: 30_000,
    });
  });

  await test.step("the stream drops (Railway: 15 min) and is back within 3 s with a new ticket", async () => {
    await expect.poll(() => streams.length).toBeGreaterThan(0);
    const before = streams.length;
    const used = new Set(streams.map((s) => s.ticket));
    const droppedAt = Date.now();
    expect(await dropStreams(a.page)).toBeGreaterThan(0);
    await expect.poll(() => streams.length, { timeout: 5_000 }).toBeGreaterThan(before);
    expect(streams[before].at - droppedAt).toBeLessThanOrEqual(3_000);
    expect(used.has(streams[before].ticket)).toBe(false);
  });

  await test.step("lap 2 unlocked while the stream is down arrives with the snapshot on reconnect", async () => {
    // offline keeps the student disconnected (ticket requests fail) while the lecturer unlocks
    let failedTickets = 0;
    a.page.on("requestfailed", (r) => {
      if (r.url().endsWith("/stream-tickets")) failedTickets++;
    });
    await a.context.setOffline(true);
    const droppedAt = Date.now();
    expect(await dropStreams(a.page)).toBeGreaterThan(0);
    await expect(desk.locator(".live-quiz__stats")).toContainText("1");
    await desk.getByRole("button", { name: "Unlock lap 2" }).click();
    await expect(desk.locator(".live-quiz__lap")).toHaveText("Lap 2 of 2 open");
    // stay down ~9 s, long enough for any growing wait to pass 3 s; the student can't see lap 2 meanwhile
    await a.page.waitForTimeout(Math.max(0, 9_000 - (Date.now() - droppedAt)));
    await expect(a.page.getByText("Question 1 of 2", { exact: false })).toHaveCount(0);
    expect(failedTickets).toBeGreaterThan(1);

    const before = streams.length;
    const backAt = Date.now();
    await a.context.setOffline(false);
    await expect.poll(() => streams.length, { timeout: 5_000 }).toBeGreaterThan(before);
    // at most the 3 s wait, plus the ticket request
    expect(streams[before].at - backAt).toBeLessThanOrEqual(3_500);
    await expect(a.page.getByText("Question 1 of 2", { exact: false })).toBeVisible({
      timeout: 5_000,
    });
  });

  await test.step("the student plays lap 2", async () => {
    await playLap(a.page, 2, 2);
    await expect(
      a.page.getByRole("heading", { name: /Your results so far|Final results/ }),
    ).toBeVisible({
      timeout: 30_000,
    });
  });

  await test.step("lecturer ends the quiz; the student sees the final results", async () => {
    await desk.getByRole("button", { name: "End quiz" }).click();
    await desk.getByRole("dialog").getByRole("button", { name: "End quiz" }).click();
    await expect(desk.locator(".live-quiz__lap")).toHaveText(/^Ended/);
    await expect(a.page.getByRole("heading", { name: "Final results" })).toBeVisible({
      timeout: 30_000,
    });
    await expect(a.page.locator(".results-screen")).toContainText("5");
  });

  await Promise.all([a.context.close(), b.context.close(), lecturer.close()]);
});
