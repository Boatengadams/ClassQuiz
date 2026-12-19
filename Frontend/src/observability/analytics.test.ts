import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  FLUSH_MS,
  LOW_PRIORITY_MAX,
  MAX_QUEUE,
  deviceOf,
  flush,
  peekQueueForTests,
  resetAnalyticsForTests,
  screenOf,
  setUsageSharing,
  clickAttr,
  onAppVisible,
  onTrackedClick,
  token,
  track,
  trackApiError,
  trackScreen,
  usageSharing,
} from "./analytics";
import { CONSENT_VERSION, restoreStudent, signOutStudent } from "../api/student";

let sent: { body: Record<string, unknown>; token: string | null }[];

beforeEach(() => {
  sent = [];
  vi.useFakeTimers();
  resetAnalyticsForTests((body, auth) => sent.push({ body: JSON.parse(body), token: auth }));
  Object.defineProperty(navigator, "onLine", { value: true, configurable: true });
});

afterEach(() => {
  resetAnalyticsForTests();
  vi.useRealTimers();
});

describe("sharing", () => {
  it("sends nothing until the setting is known and on", () => {
    track("app.open");
    expect(peekQueueForTests()).toEqual([]);
    setUsageSharing(false);
    track("app.open");
    expect(peekQueueForTests()).toEqual([]);
    setUsageSharing(true);
    track("app.open");
    expect(peekQueueForTests()).toHaveLength(1);
  });

  it("drops what is waiting when sharing turns off or the user signs out", () => {
    setUsageSharing(true);
    track("app.open");
    setUsageSharing(null);
    vi.advanceTimersByTime(FLUSH_MS);
    expect(sent).toEqual([]);
  });

  it("keeps nothing while offline", () => {
    setUsageSharing(true);
    Object.defineProperty(navigator, "onLine", { value: false, configurable: true });
    track("app.open");
    expect(peekQueueForTests()).toEqual([]);
  });
});

describe("batching", () => {
  it("sends one batch at most every 10 s, with only the contract's fields", () => {
    setUsageSharing(true);
    track("student.checkin_refused", {
      code: "gps_accuracy_too_low",
      lectureSessionId: "42",
      screen: "checkin",
    });
    track("vitals.lcp", { durationMs: 1830.6 });
    expect(sent).toEqual([]);
    vi.advanceTimersByTime(FLUSH_MS);
    expect(sent).toHaveLength(1);
    const body = sent[0].body as { events: Record<string, unknown>[]; sessionId: string };
    expect(Object.keys(body).sort()).toEqual(["appVersion", "device", "events", "sessionId"]);
    expect(body.sessionId).toMatch(/^[0-9a-f]{32}$/);
    expect(body.events[0]).toMatchObject({
      name: "student.checkin_refused",
      code: "gps_accuracy_too_low",
      lectureSessionId: "42",
      screen: "checkin",
    });
    expect(body.events[1]).toMatchObject({ name: "vitals.lcp", durationMs: 1831 });
    for (const event of body.events)
      for (const key of Object.keys(event))
        expect([
          "name",
          "at",
          "screen",
          "code",
          "durationMs",
          "courseId",
          "lectureSessionId",
        ]).toContain(key);
  });

  it("never sends free text, emails or non-numeric ids", () => {
    setUsageSharing(true);
    track("screen.error", {
      code: "Ama Owusu couldn't check in",
      screen: "ama@uni.test",
      courseId: "BS201",
    });
    trackApiError("NETWORK_ERROR");
    flush();
    const events = (sent[0].body as { events: Record<string, unknown>[] }).events;
    expect(events[0].code).toBeUndefined();
    expect(events[0].courseId).toBeUndefined();
    expect(events[0].screen).not.toContain("@");
    expect(events[1]).toMatchObject({ name: "api.error", code: "network_error" });
  });

  it("holds at most 50 events", () => {
    setUsageSharing(true);
    for (let i = 0; i < MAX_QUEUE + 5; i++) track("app.open");
    expect(peekQueueForTests()).toHaveLength(MAX_QUEUE);
  });
});

describe("screens and clicks", () => {
  const button = (name: string | null) => ({
    closest: () => (name === null ? null : { getAttribute: () => name }),
    textContent: "Ama Owusu",
    value: "7012345",
  });

  it("records a screen once until it changes", () => {
    setUsageSharing(true);
    for (const s of ["quiz/question", "quiz/question", "quiz/results", "quiz/question"] as const)
      trackScreen(s);
    expect(peekQueueForTests().map((e) => [e.name, e.screen])).toEqual([
      ["screen.view", "quiz/question"],
      ["screen.view", "quiz/results"],
      ["screen.view", "quiz/question"],
    ]);
  });

  it("records the current screen once sharing turns on", () => {
    trackScreen("check-in");
    expect(peekQueueForTests()).toEqual([]);
    setUsageSharing(true);
    trackScreen("check-in");
    expect(peekQueueForTests()).toHaveLength(1);
  });

  it("starts again after a sign-out", () => {
    setUsageSharing(true);
    trackScreen("check-in");
    setUsageSharing(null);
    setUsageSharing(true);
    trackScreen("check-in");
    expect(peekQueueForTests()).toHaveLength(1);
  });

  it("sends only a marked button's name", () => {
    setUsageSharing(true);
    onTrackedClick({ target: button("checkin.submit") });
    onTrackedClick({ target: button(null) });
    onTrackedClick({ target: null });
    onTrackedClick({ target: {} });
    expect(peekQueueForTests()).toHaveLength(1);
    // the name and the time, and nothing about the page it was on
    expect(peekQueueForTests()[0]).toEqual({
      name: "ui.click",
      code: "checkin.submit",
      at: expect.any(String),
    });
    expect(JSON.stringify(peekQueueForTests())).not.toMatch(/Ama|7012345/);
    expect(clickAttr("checkin.submit")).toEqual({ "data-track": "checkin.submit" });
  });

  it("counts the open screen again when someone comes back after 30 minutes", () => {
    setUsageSharing(true);
    trackScreen("check-in");
    flush();
    vi.advanceTimersByTime(30 * 60_000 - 1);
    onAppVisible();
    expect(peekQueueForTests()).toEqual([]);
    vi.advanceTimersByTime(1);
    onAppVisible();
    onAppVisible();
    expect(peekQueueForTests().map((e) => [e.name, e.screen])).toEqual([
      ["screen.view", "check-in"],
    ]);
  });

  it("counts nothing on return without sharing or a known screen", () => {
    setUsageSharing(true);
    onAppVisible();
    trackScreen("check-in");
    setUsageSharing(false);
    vi.advanceTimersByTime(60 * 60_000);
    onAppVisible();
    expect(peekQueueForTests()).toEqual([]);
  });

  it("leaves room for funnel events", () => {
    setUsageSharing(true);
    for (let i = 0; i < 60; i++) onTrackedClick({ target: button("tab.join") });
    expect(peekQueueForTests()).toHaveLength(LOW_PRIORITY_MAX);
    trackScreen("profile");
    expect(peekQueueForTests()).toHaveLength(40);
    track("student.checkin_ok");
    expect(peekQueueForTests()).toHaveLength(41);
  });
});

describe("helpers", () => {
  it("keeps only safe tokens and replaces ids in screen names", () => {
    expect(token("gps_accuracy_too_low")).toBe("gps_accuracy_too_low");
    expect(token("has space")).toBeUndefined();
    expect(token(null)).toBeUndefined();
    expect(screenOf("/lecturer/courses/12")).toBe("lecturer/courses/id");
    expect(screenOf("/admin/students/7012345")).toBe("admin/students/id");
    expect(screenOf("/")).toBe("home");
  });

  it("reduces the user-agent to families and major versions", () => {
    const android =
      "Mozilla/5.0 (Linux; Android 14; SM-A145F) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.39 Mobile Safari/537.36";
    expect(deviceOf(android, true, 5, 360)).toEqual({
      class: "phone",
      os: "android",
      osMajor: 14,
      browser: "chrome",
      browserMajor: 131,
      installed: true,
    });
    const iphone =
      "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1";
    expect(deviceOf(iphone, false, 5, 390)).toMatchObject({
      class: "phone",
      os: "ios",
      osMajor: 18,
      browser: "safari",
      browserMajor: 18,
    });
    const samsung =
      "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/26.0 Chrome/122.0.0.0 Mobile Safari/537.36";
    expect(deviceOf(samsung, false, 5, 360)).toMatchObject({
      browser: "samsung",
      browserMajor: 26,
    });
    const windows =
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0";
    expect(deviceOf(windows, false, 0, 1440)).toMatchObject({
      class: "desktop",
      os: "windows",
      browser: "edge",
      browserMajor: 131,
    });
    const device = deviceOf(android, false);
    expect(JSON.stringify(device)).not.toContain("SM-A145F");
  });
});

describe("student sign-in", () => {
  const signIn = (user: Record<string, unknown>) =>
    vi.stubGlobal(
      "fetch",
      vi.fn(async () =>
        Response.json({
          token: "t",
          user: { id: "1", name: "A", role: "STUDENT", indexNumber: "7012345", ...user },
        }),
      ),
    );
  afterEach(() => vi.unstubAllGlobals());

  it("follows the saved setting once the current notice is accepted", async () => {
    signIn({ shareUsage: true, consentVersion: CONSENT_VERSION });
    await restoreStudent();
    expect(usageSharing()).toBe(true);
    signIn({ shareUsage: false, consentVersion: CONSENT_VERSION });
    await restoreStudent();
    expect(usageSharing()).toBe(false);
  });

  it("sends nothing before a student who linked earlier has seen the new notice", async () => {
    signIn({ shareUsage: true, consentVersion: "2026-12-push" });
    await restoreStudent();
    expect(usageSharing()).toBeNull();
    track("app.open");
    expect(peekQueueForTests()).toEqual([]);
  });

  it("asks again after the clicks notice", async () => {
    expect(CONSENT_VERSION).toBe("2026-12-clicks");
    signIn({ shareUsage: true, consentVersion: "2026-12-usage" });
    await restoreStudent();
    expect(usageSharing()).toBeNull();
  });

  it("forgets the setting on sign-out", async () => {
    signIn({ shareUsage: true, consentVersion: CONSENT_VERSION });
    await restoreStudent();
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response(null, { status: 204 })),
    );
    await signOutStudent();
    expect(usageSharing()).toBeNull();
  });
});

describe("failed requests", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("are counted by code, never by message, and an expired token isn't counted", async () => {
    const { request } = await import("../api/client");
    setUsageSharing(true);
    vi.stubGlobal(
      "fetch",
      vi.fn(async () =>
        Response.json({ message: "Ama is outside", code: "outside_venue" }, { status: 422 }),
      ),
    );
    await expect(request("/x", {}, "none")).rejects.toThrow();
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => Response.json({ code: "unauthenticated" }, { status: 401 })),
    );
    await expect(request("/x", {}, "none")).rejects.toThrow();
    expect(peekQueueForTests().map((e) => [e.name, e.code])).toEqual([
      ["api.error", "outside_venue"],
    ]);
    expect(JSON.stringify(peekQueueForTests())).not.toContain("Ama");
  });
});
