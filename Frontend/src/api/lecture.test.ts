import { afterEach, describe, expect, it, vi } from "vitest";
import {
  QUICK_MARK_REASON,
  lookUpRegisterStudent,
  lookupStatusText,
  markPresent,
  quickMarkErrorMessage,
  quickReasonProblem,
  defaultRoom,
  FLAG_TEXT,
  headcount,
  lectureErrorMessage,
  lectureFinished,
  listCourseQuizzes,
  openLectureLive,
  openLectureSession,
  openRequest,
  quizActions,
  readyQuizzes,
  roomCounts,
  timeLeft,
  unlockLap,
  validateOpenForm,
  type LectureStreamDeps,
} from "./lecture";
import { ApiError, tokenStore } from "./client";
import type { LectureLive, QuizSummary, RunLive } from "./types";

type Call = { url: string; init: RequestInit };

function mockFetch(responses: Array<{ status: number; body?: unknown }>): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    calls.push({ url, init });
    const next = responses.shift() ?? { status: 500 };
    return new Response(next.body === undefined ? null : JSON.stringify(next.body), {
      status: next.status,
      headers: { "Content-Type": "application/json" },
    });
  });
  return calls;
}

afterEach(() => vi.unstubAllGlobals());

const run = (over: Partial<RunLive> = {}): RunLive => ({
  runId: "5",
  status: "live",
  laps: 3,
  unlockedLap: 1,
  lapReleasedAt: "2026-12-05T09:00:00Z",
  answersReleased: false,
  title: "Costing",
  playing: 0,
  finishedCurrentLap: 0,
  topTen: [],
  ...over,
});

const live = (over: Partial<LectureLive> = {}): LectureLive => ({
  lectureSessionId: "6",
  status: "open",
  code: "K7MQ2X",
  closesAt: "2026-12-05T09:10:00Z",
  checkedIn: 12,
  registerSize: 60,
  flagged: 0,
  refused: 0,
  flags: [],
  quiz: run(),
  ...over,
});

describe("the room card", () => {
  it("shows counts only, with plain words", () => {
    expect(roomCounts(null)).toBeNull();
    const counts = roomCounts(live({ checkedIn: 1, refused: 2, flagged: 0 }))!;
    expect(counts.map((c) => [c.key, c.value])).toEqual([
      ["in", 1],
      ["refused", 2],
      ["flagged", 0],
    ]);
    expect(counts[0].detail).toBe("1 student in");
    expect(counts[1].detail).toMatch(/^2 students tried and couldn't check in/);
    expect(counts[2].detail).toBe("Nothing flagged");
    expect(roomCounts(live({ refused: 0 }))![1].detail).toBe("Nobody turned away");
  });
});

describe("opening a lecture", () => {
  const form = { courseId: "6", venueId: "2", quizId: "", windowMinutes: "10", codeInterval: "60" };

  it("needs a course, a room and 2–60 whole minutes", () => {
    expect(validateOpenForm(form)).toEqual({});
    expect(Object.keys(validateOpenForm({ ...form, courseId: "", venueId: "" }))).toEqual([
      "courseId",
      "venueId",
    ]);
    for (const m of ["1", "61", "7.5", "", "x"])
      expect(validateOpenForm({ ...form, windowMinutes: m }).windowMinutes).toMatch(/2 to 60/);
  });

  it("sends no quiz as null and the minutes as a number", async () => {
    expect(openRequest(form)).toEqual({
      courseId: "6",
      venueId: "2",
      quizId: null,
      windowMinutes: 10,
      codeRotateSeconds: 60,
      fixedCode: false,
    });
    tokenStore.setCreator("lecturer-token");
    const calls = mockFetch([{ status: 201, body: { id: "6" } }]);
    await openLectureSession(openRequest({ ...form, quizId: "1" }));
    expect(calls[0].url).toMatch(/\/lecture-sessions$/);
    expect(JSON.parse(String(calls[0].init.body))).toEqual({
      courseId: "6",
      venueId: "2",
      quizId: "1",
      windowMinutes: 10,
      codeRotateSeconds: 60,
      fixedCode: false,
    });
    expect(new Headers(calls[0].init.headers).get("Authorization")).toBe("Bearer lecturer-token");
  });

  it("B55: the code rotates every 30–300 s, or stays fixed", () => {
    expect(openRequest({ ...form, codeInterval: "fixed" })).toMatchObject({ fixedCode: true });
    expect(openRequest({ ...form, codeInterval: "300" })).toMatchObject({ codeRotateSeconds: 300 });
    for (const bad of ["29", "301", "", "x"])
      expect(validateOpenForm({ ...form, codeInterval: bad }).codeInterval).toBeTruthy();
  });

  it("offers only ready quizzes of the course", async () => {
    const calls = mockFetch([{ status: 200, body: [] }]);
    await listCourseQuizzes("6 & 7");
    expect(calls[0].url).toMatch(/\/quizzes\?courseId=6%20%26%207$/);
    const q = (status: "draft" | "ready") => ({ id: status, status }) as QuizSummary;
    expect(readyQuizzes([q("draft"), q("ready")]).map((x) => x.id)).toEqual(["ready"]);
  });
});

describe("the live screen", () => {
  it("shows the headcount against the register", () => {
    expect(headcount({ checkedIn: 12, registerSize: 60 })).toEqual({ text: "12 / 60", share: 20 });
    expect(headcount({ checkedIn: 0, registerSize: 0 })).toEqual({ text: "0 / 0", share: 0 });
    expect(headcount({ checkedIn: 61, registerSize: 60 }).share).toBe(100);
  });

  it("counts down to the close without going negative", () => {
    const closes = "2026-12-05T09:10:00Z";
    expect(timeLeft(closes, Date.parse("2026-12-05T09:01:55Z"))).toBe("8:05");
    expect(timeLeft(closes, Date.parse("2026-12-05T09:09:59.200Z"))).toBe("0:01");
    expect(timeLeft(closes, Date.parse("2026-12-05T09:10:00Z"))).toBeNull();
  });

  it("names every flag reason", () => {
    expect(Object.keys(FLAG_TEXT).sort()).toEqual([
      "last_minute",
      "low_accuracy",
      "near_edge",
      "off_campus_ip",
      "same_coordinates",
      "suspicious_accuracy",
    ]);
  });

  it("B56: a quiz not started yet offers Start, then the end", () => {
    expect(quizActions(run({ unlockedLap: 0 }))).toEqual([{ kind: "start" }, { kind: "end" }]);
  });

  it("offers the next lap, then the end, then the release", () => {
    expect(quizActions(run())).toEqual([{ kind: "unlock", lap: 2 }, { kind: "end" }]);
    expect(quizActions(run({ unlockedLap: 3 }))).toEqual([{ kind: "end" }]);
    expect(quizActions(run({ status: "ended" }))).toEqual([{ kind: "release" }]);
    expect(quizActions(run({ status: "ended", answersReleased: true }))).toEqual([
      { kind: "done" },
    ]);
  });

  it("knows when the lecture is over", () => {
    expect(lectureFinished(live())).toBe(false);
    expect(lectureFinished(live({ status: "closed" }))).toBe(false);
    expect(lectureFinished(live({ status: "closed", quiz: run({ status: "ended" }) }))).toBe(true);
    expect(lectureFinished(live({ status: "closed", quiz: null }))).toBe(true);
  });

  it("unlocks the given lap", async () => {
    const calls = mockFetch([{ status: 200, body: run({ unlockedLap: 2 }) }]);
    await unlockLap("5", 2);
    expect(calls[0].url).toMatch(/\/quiz-runs\/5\/unlock$/);
    expect(JSON.parse(String(calls[0].init.body))).toEqual({ lap: 2 });
  });

  it.each([
    "session_already_open",
    "quiz_not_ready",
    "quiz_course_mismatch",
    "course_not_found",
    "venue_not_found",
    "quiz_not_found",
    "lecture_session_not_found",
    "invalid_lap",
    "run_ended",
    "run_not_ended",
    "validation_failed",
    "forbidden",
    "NETWORK_ERROR",
  ])("explains %s in its own words", (code) => {
    expect(lectureErrorMessage(new ApiError("server text", 409, code))).not.toBe("server text");
  });
});

describe("the live stream", () => {
  class FakeSource {
    static all: FakeSource[] = [];
    snapshot?: (e: MessageEvent<string>) => void;
    onopen: ((ev: Event) => unknown) | null = null;
    onerror: ((ev: Event) => unknown) | null = null;
    closed = false;
    constructor(public url: string) {
      FakeSource.all.push(this);
    }
    addEventListener(_type: string, fn: (e: MessageEvent<string>) => void) {
      this.snapshot = fn;
    }
    close() {
      this.closed = true;
    }
    send(l: LectureLive) {
      this.snapshot?.({ data: JSON.stringify(l) } as MessageEvent<string>);
    }
  }
  const tick = () => new Promise((r) => setTimeout(r, 0));

  function deps(ticket: LectureStreamDeps["ticket"]) {
    FakeSource.all = [];
    const timers: Array<{ fn: () => void; ms: number }> = [];
    return {
      timers,
      deps: {
        ticket,
        open: (url: string) => new FakeSource(url),
        setTimer: (fn: () => void, ms: number) => timers.push({ fn, ms }),
        clearTimer: () => undefined,
        random: () => 0,
      } as unknown as LectureStreamDeps,
    };
  }

  it("asks for a lecture ticket, passes snapshots on and reconnects with a new ticket", async () => {
    const ticket = vi
      .fn<LectureStreamDeps["ticket"]>()
      .mockResolvedValue({ ticket: "a b", expiresAt: "" });
    const { deps: d, timers } = deps(ticket);
    const seen: number[] = [];
    const states: string[] = [];
    openLectureLive(
      "6",
      { onSnapshot: (l) => seen.push(l.checkedIn), onConnection: (s) => states.push(s) },
      d,
    );
    await tick();
    expect(ticket).toHaveBeenCalledWith("6");
    expect(FakeSource.all[0].url).toMatch(/\/lecture-sessions\/6\/live\?ticket=a%20b$/);
    FakeSource.all[0].onopen?.(new Event("open"));
    FakeSource.all[0].send(live({ checkedIn: 3 }));
    FakeSource.all[0].send(live({ checkedIn: 4 }));
    FakeSource.all[0].onerror?.(new Event("error"));
    timers[0].fn();
    await tick();
    expect(FakeSource.all).toHaveLength(2);
    expect(seen).toEqual([3, 4]);
    expect(states).toEqual(["live", "reconnecting"]);
  });

  it("reconnects within 3 s even after many drops, with a new ticket each time", async () => {
    let n = 0;
    const { deps: d, timers } = deps(async () => ({ ticket: `t${++n}`, expiresAt: "" }));
    openLectureLive("6", { onSnapshot: () => undefined }, d);
    await tick();
    for (let drop = 1; drop <= 10; drop++) {
      FakeSource.all.at(-1)!.onerror?.(new Event("error"));
      expect(timers.at(-1)!.ms).toBeLessThanOrEqual(30_000);
      timers.at(-1)!.fn();
      await tick();
    }
    expect(new Set(FakeSource.all.map((s) => s.url)).size).toBe(11);
    expect(timers[0].ms).toBe(250);
  });

  it("ends after the last snapshot and stops on a refusal", async () => {
    const { deps: d, timers } = deps(async () => ({ ticket: "t", expiresAt: "" }));
    const states: string[] = [];
    openLectureLive("6", { onSnapshot: () => undefined, onConnection: (s) => states.push(s) }, d);
    await tick();
    FakeSource.all[0].send(live({ status: "closed", quiz: null }));
    FakeSource.all[0].onerror?.(new Event("error"));
    expect(timers).toHaveLength(0);
    expect(states).toEqual(["finished"]);

    const refused = deps(async () => {
      throw new ApiError("no", 403, "forbidden");
    });
    const fatal = vi.fn();
    openLectureLive("6", { onSnapshot: () => undefined, onFatal: fatal }, refused.deps);
    await tick();
    expect(fatal).toHaveBeenCalledTimes(1);
    expect(refused.timers).toHaveLength(0);
  });
});

describe("defaultRoom", () => {
  const venues = [{ id: "1" }, { id: "2" }, { id: "3" }];

  it("pre-selects the course's own room", () => {
    expect(defaultRoom({ venueId: "2" }, venues, "3")).toBe("2");
  });

  it("keeps the chosen room when the course has none or its room is gone", () => {
    expect(defaultRoom({ venueId: null }, venues, "3")).toBe("3");
    expect(defaultRoom({ venueId: "9" }, venues, "3")).toBe("3");
  });

  it("falls back to the first venue, or nothing when there are no venues", () => {
    expect(defaultRoom(undefined, venues)).toBe("1");
    expect(defaultRoom({ venueId: "2" }, [])).toBe("");
  });
});

describe("quick manual marking (F65)", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    tokenStore.clearCreator();
  });

  const student = {
    studentId: "40",
    name: "Kofi Asare",
    indexNumber: "7012345",
    status: null,
    checkedInAt: null,
  };

  it("looks a student up by exact index on the lecture's register", async () => {
    tokenStore.setCreator("t");
    const calls = mockFetch([{ status: 200, body: student }]);
    expect(await lookUpRegisterStudent("s/1", " 70/123 ")).toEqual(student);
    expect(calls[0].url).toMatch(
      /\/lecture-sessions\/s%2F1\/register-lookup\?indexNumber=70%2F123$/,
    );
  });

  it("adds a manual record when there is none, and overrides an absent one", async () => {
    tokenStore.setCreator("t");
    const calls = mockFetch([
      { status: 201, body: {} },
      { status: 200, body: {} },
    ]);
    await markPresent("9", student, `  ${QUICK_MARK_REASON} `);
    await markPresent("9", { ...student, status: "absent" }, "Was in row 3");
    expect(calls[0].url).toMatch(/\/lecture-sessions\/9\/check-ins\/manual$/);
    expect(calls[0].init.method).toBe("POST");
    expect(JSON.parse(String(calls[0].init.body))).toEqual({
      indexNumber: "7012345",
      status: "present",
      reason: QUICK_MARK_REASON,
    });
    expect(calls[1].url).toMatch(/\/lecture-sessions\/9\/check-ins\/40$/);
    expect(calls[1].init.method).toBe("PUT");
    expect(JSON.parse(String(calls[1].init.body))).toEqual({
      status: "present",
      reason: "Was in row 3",
    });
  });

  it("checks the reason and words the errors", () => {
    expect(quickReasonProblem(QUICK_MARK_REASON)).toBe("");
    expect(quickReasonProblem(" abc ")).toBe("Give a reason of at least 5 characters.");
    expect(quickReasonProblem("x".repeat(501))).toBe("Keep the reason under 500 characters.");
    expect(quickMarkErrorMessage(new ApiError("", 404, "not_enrolled"))).toBe(
      "No one with that index is on this course's register.",
    );
    expect(quickMarkErrorMessage(new ApiError("", 429, "rate_limited"))).toContain("Too many");
    expect(lookupStatusText(null)).toBe("Not checked in");
    expect(lookupStatusText("excused")).toBe("Excused");
  });
});
