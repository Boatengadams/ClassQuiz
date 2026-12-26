import { afterEach, describe, expect, it, vi } from "vitest";
import {
  AnswerQueue,
  flushAnswers,
  formatDuration,
  lapToPlay,
  letterFor,
  openPlayEvents,
  ordinal,
  percent,
  CELEBRATION_EMOJIS,
  CELEBRATION_LINES,
  pickCelebration,
  playProblem,
  popupFor,
  reconnectDelay,
  RESULT_WAIT_MS,
  resultFor,
  sendsResults,
  resumeIndex,
  sendAnswers,
  type PlayStreamDeps,
} from "./play";
import { ApiError } from "./client";
import type { AnswerAck, PlayEvent, PlayState, ServedLap } from "./types";

afterEach(() => vi.unstubAllGlobals());

const state = (over: Partial<PlayState> = {}): PlayState => ({
  runId: "9",
  lectureSessionId: "4",
  title: "Costing",
  courseCode: "BAC101",
  status: "live",
  laps: 3,
  unlockedLap: 1,
  lapReleasedAt: "2026-12-05T09:00:00Z",
  answeredLaps: [],
  answersReleased: false,
  ...over,
});

const lap = (answered: string[]): ServedLap => ({
  lap: 1,
  servedAt: "2026-12-05T09:00:01Z",
  questions: ["3", "1", "5"].map((id, i) => ({
    id,
    number: i + 1,
    text: `Q${id}`,
    options: ["a", "b", "c", "d"],
    seconds: 20,
  })),
  answeredQuestionIds: answered,
});

const ack = (acknowledged: string[]): AnswerAck => ({
  acknowledged,
  ranking: {
    status: "provisional",
    studentCount: 1,
    own: null,
    topTen: [],
    answersReleased: false,
  },
});

describe("answers", () => {
  it("sends letters A–D and null for a timeout", async () => {
    let body: unknown;
    vi.stubGlobal("fetch", async (_url: string, init: RequestInit) => {
      body = JSON.parse(String(init.body));
      return new Response(JSON.stringify(ack(["3", "1"])), { status: 200 });
    });
    await sendAnswers("9", [
      { questionId: "3", option: letterFor(2), elapsedMs: 4100 },
      { questionId: "1", option: null, elapsedMs: 20000 },
    ]);
    expect(body).toEqual({
      answers: [
        { questionId: "3", option: "C", elapsedMs: 4100 },
        { questionId: "1", option: null, elapsedMs: 20000 },
      ],
    });
    expect(() => letterFor(4)).toThrow(RangeError);
  });

  it("keeps unacknowledged answers and never queues a question twice", async () => {
    const queue = new AnswerQueue();
    queue.add({ questionId: "3", option: "A" });
    queue.add({ questionId: "3", option: "B" });
    queue.add({ questionId: "1", option: null });
    const send = vi
      .fn<typeof sendAnswers>()
      .mockRejectedValueOnce(new ApiError("offline", 0, "NETWORK_ERROR"))
      .mockResolvedValueOnce(ack(["3", "1"]));
    await expect(flushAnswers("9", queue, send)).rejects.toThrow();
    expect(queue.size).toBe(2);
    expect(await flushAnswers("9", queue, send)).not.toBeNull();
    expect(queue.size).toBe(0);
    // the resend repeated the same answers, the first choice kept
    expect(send.mock.calls[1][1]).toEqual([
      { questionId: "3", option: "A" },
      { questionId: "1", option: null },
    ]);
    expect(await flushAnswers("9", queue, send)).toBeNull();
  });

  it("drops answers the server says it never served", async () => {
    const queue = new AnswerQueue();
    queue.add({ questionId: "3", option: "A" });
    queue.add({ questionId: "77", option: "B" });
    const send = vi
      .fn<typeof sendAnswers>()
      .mockRejectedValue(new ApiError("no", 400, "not_served", { questionIds: ["77"] }));
    await expect(flushAnswers("9", queue, send)).rejects.toThrow();
    expect(queue.pending().map((i) => i.questionId)).toEqual(["3"]);
  });
});

describe("right/wrong after an answer", () => {
  const withResults = (results?: AnswerAck["results"]): AnswerAck => ({
    ...ack(["3", "1"]),
    ...(results ? { results } : {}),
  });

  it("reads an answer's result from the ack", () => {
    const on = withResults([
      { questionId: "3", correct: true },
      { questionId: "1", correct: false },
    ]);
    expect(resultFor(on, "3")).toBe(true);
    expect(resultFor(on, "1")).toBe(false);
    expect(sendsResults(on)).toBe(true);
  });

  it("has no result for a timeout, another question, or a quiz with the setting off", () => {
    // on, but question 1 timed out: acknowledged without a result
    const timeout = withResults([{ questionId: "3", correct: true }]);
    expect(resultFor(timeout, "1")).toBeNull();
    expect(resultFor(timeout, "99")).toBeNull();
    expect(sendsResults(withResults([]))).toBe(true);
    // off: the field is absent
    expect(resultFor(withResults(), "3")).toBeNull();
    expect(sendsResults(withResults())).toBe(false);
  });

  it("ignores a result that isn't a plain true or false", () => {
    const odd = withResults([{ questionId: "3", correct: "A" as unknown as boolean }]);
    expect(resultFor(odd, "3")).toBeNull();
  });

  it("decides the pop-up: correct, wrong, none, or none when the result is late", () => {
    expect(popupFor(true, 120)).toBe("correct");
    expect(popupFor(false, 120)).toBe("wrong");
    expect(popupFor(null, 120)).toBe("none");
    expect(popupFor(undefined, 120)).toBe("none");
    expect(popupFor(true, RESULT_WAIT_MS)).toBe("correct");
    expect(popupFor(true, RESULT_WAIT_MS + 1)).toBe("none");
    expect(popupFor(false, 5_000)).toBe("none");
  });

  it("picks two different emojis and a line from the lists", () => {
    for (const r of [0, 0.2, 0.5, 0.85, 0.999999, 1]) {
      const { emojis, line } = pickCelebration(() => r);
      expect(CELEBRATION_EMOJIS).toContain(emojis[0]);
      expect(CELEBRATION_EMOJIS).toContain(emojis[1]);
      expect(emojis[0]).not.toBe(emojis[1]);
      expect(CELEBRATION_LINES).toContain(line);
    }
    expect([...CELEBRATION_EMOJIS]).toEqual(["🎉", "🔥", "😎", "💯", "🙌", "🚀", "🥳"]);
    expect([...CELEBRATION_LINES]).toEqual([
      "Nailed it!",
      "Big brain!",
      "Chale, correct!",
      "On fire!",
    ]);
  });
});

describe("where to play", () => {
  it("resumes at the first question without an answer, in the server's order", () => {
    expect(resumeIndex(lap([]))).toBe(0);
    expect(resumeIndex(lap(["3"]))).toBe(1);
    expect(resumeIndex(lap(["3", "5"]))).toBe(1);
    expect(resumeIndex(lap(["3", "1", "5"]))).toBe(3);
  });

  it("picks the lowest unlocked lap not answered yet", () => {
    expect(lapToPlay(state())).toBe(1);
    expect(lapToPlay(state({ answeredLaps: [1] }))).toBeNull();
    expect(lapToPlay(state({ unlockedLap: 2, answeredLaps: [1] }))).toBe(2);
    expect(lapToPlay(state({ unlockedLap: 3, answeredLaps: [2] }))).toBe(1);
    expect(lapToPlay(state({ status: "ended" }))).toBeNull();
  });
});

describe("display", () => {
  it("formats times, percents and ranks", () => {
    expect(formatDuration(8_440)).toBe("8.4 s");
    expect(formatDuration(125_000)).toBe("2:05");
    expect(percent(0.666)).toBe(67);
    expect(["1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd"]).toEqual(
      [1, 2, 3, 4, 11, 12, 13, 21, 22].map(ordinal),
    );
  });

  it.each([
    ["not_checked_in", "check-in"],
    ["run_not_found", "check-in"],
    ["no_such_lap", "results"],
    ["lap_locked", "wait"],
    ["run_ended", "results"],
    ["answers_not_released", "wait"],
    ["rate_limited", "retry"],
    ["unauthenticated", "check-in"],
    ["NETWORK_ERROR", "retry"],
  ])("%s has its own message and next step", (code, next) => {
    const p = playProblem(new ApiError("server text", 409, code));
    expect(p.next).toBe(next);
    expect(p.message).not.toBe("server text");
  });
});

// ── the event stream ──

class FakeSource {
  static all: FakeSource[] = [];
  listeners = new Map<string, (e: MessageEvent<string>) => void>();
  onopen: ((ev: Event) => unknown) | null = null;
  onerror: ((ev: Event) => unknown) | null = null;
  closed = false;
  constructor(public url: string) {
    FakeSource.all.push(this);
  }
  addEventListener(type: string, fn: (e: MessageEvent<string>) => void) {
    this.listeners.set(type, fn);
  }
  close() {
    this.closed = true;
  }
  emit(event: PlayEvent) {
    this.listeners.get(event.type)?.({ data: JSON.stringify(event) } as MessageEvent<string>);
  }
}

function harness(ticket: PlayStreamDeps["ticket"]) {
  FakeSource.all = [];
  const timers: Array<{ fn: () => void; ms: number }> = [];
  const deps = {
    ticket,
    open: (url: string) => new FakeSource(url),
    setTimer: (fn: () => void, ms: number) => timers.push({ fn, ms }),
    clearTimer: () => undefined,
    random: () => 0,
  } as unknown as PlayStreamDeps;
  return { deps, timers };
}

const tick = () => new Promise((r) => setTimeout(r, 0));

describe("play events", () => {
  it("calculates jittered reconnect delays", () => {
    expect(reconnectDelay(0, () => 0)).toBe(250);
    expect(reconnectDelay(0, () => 1)).toBe(3000);
    expect(reconnectDelay(1, () => 0)).toBe(1000);
    expect(reconnectDelay(1, () => 1)).toBe(2000);
    expect(reconnectDelay(5, () => 1)).toBe(30000);
    expect(reconnectDelay(10, () => 0)).toBe(15000);
  });

  it("opens with a fresh ticket per connection and reconnects with growing waits", async () => {
    let n = 0;
    const { deps, timers } = harness(async () => ({ ticket: `t${++n}`, expiresAt: "" }));
    const events: PlayEvent[] = [];
    const connection: boolean[] = [];
    openPlayEvents(
      "9",
      { onEvent: (e) => events.push(e), onConnection: (c) => connection.push(c) },
      deps,
    );
    await tick();
    const first = FakeSource.all[0];
    expect(first.url).toMatch(/\/quiz-runs\/9\/events\?ticket=t1$/);
    first.onopen?.(new Event("open"));
    first.emit({ type: "snapshot", state: state() });
    first.emit({ type: "lap_unlocked", state: state({ unlockedLap: 2 }) });
    expect(events.map((e) => e.type)).toEqual(["snapshot", "lap_unlocked"]);

    first.onerror?.(new Event("error"));
    expect(first.closed).toBe(true);
    expect(timers.at(-1)?.ms).toBe(250);
    timers.at(-1)?.fn();
    await tick();
    expect(FakeSource.all[1].url).toMatch(/ticket=t2$/);
    FakeSource.all[1].onerror?.(new Event("error"));
    expect(timers.at(-1)?.ms).toBe(1_000);
    expect(connection).toEqual([true, false, false]);
  });

  it("reconnects within 3 s with a new ticket each time, however often the stream drops (Railway: 15 min)", async () => {
    let n = 0;
    const { deps, timers } = harness(async () => ({ ticket: `t${++n}`, expiresAt: "" }));
    openPlayEvents("9", { onEvent: () => undefined }, deps);
    await tick();
    for (let drop = 1; drop <= 10; drop++) {
      const current = FakeSource.all.at(-1)!;
      current.onerror?.(new Event("error"));
      expect(current.closed).toBe(true);
      expect(timers.at(-1)!.ms).toBeLessThanOrEqual(30_000);
      timers.at(-1)!.fn();
      await tick();
    }
    expect(FakeSource.all.map((s) => s.url.split("ticket=")[1])).toEqual(
      Array.from({ length: 11 }, (_, i) => `t${i + 1}`),
    );
    expect(timers[0].ms).toBe(250);
  });

  it("retries when a ticket can't be had for now, and stops for good when the student may not watch", async () => {
    const ticket = vi
      .fn<PlayStreamDeps["ticket"]>()
      .mockRejectedValueOnce(new ApiError("offline", 0, "NETWORK_ERROR"))
      .mockRejectedValueOnce(new ApiError("no", 403, "not_checked_in"));
    const { deps, timers } = harness(ticket);
    const fatal = vi.fn();
    openPlayEvents("9", { onEvent: () => undefined, onFatal: fatal }, deps);
    await tick();
    expect(timers).toHaveLength(1);
    timers[0].fn();
    await tick();
    expect(fatal).toHaveBeenCalledTimes(1);
    expect(timers).toHaveLength(1);
    expect(FakeSource.all).toHaveLength(0);
  });

  it("stops after the answers are released, and doesn't reopen a stream closed after the run ended", async () => {
    const { deps, timers } = harness(async () => ({ ticket: "t", expiresAt: "" }));
    openPlayEvents("9", { onEvent: () => undefined }, deps);
    await tick();
    FakeSource.all[0].emit({ type: "run_ended", state: state({ status: "ended" }) });
    FakeSource.all[0].onerror?.(new Event("error"));
    expect(timers).toHaveLength(0);

    const second = harness(async () => ({ ticket: "t", expiresAt: "" }));
    openPlayEvents("9", { onEvent: () => undefined }, second.deps);
    await tick();
    FakeSource.all[0].emit({
      type: "answers_released",
      state: state({ status: "ended", answersReleased: true }),
    });
    expect(FakeSource.all[0].closed).toBe(true);
  });

  it("close() stops everything", async () => {
    const { deps, timers } = harness(async () => ({ ticket: "t", expiresAt: "" }));
    const stream = openPlayEvents("9", { onEvent: () => undefined }, deps);
    await tick();
    stream.close();
    expect(FakeSource.all[0].closed).toBe(true);
    FakeSource.all[0].onerror?.(new Event("error"));
    expect(timers).toHaveLength(0);
  });
});

describe("F87: what an answer reveals", () => {
  it("reads right/wrong and the right letter from the ack", async () => {
    const { revealFor, streakToShow } = await import("./play");
    const ack = {
      acknowledged: ["1", "2"],
      results: [
        { questionId: "1", correct: false, correctOption: "C" as const },
        { questionId: "2", correct: false },
      ],
      ranking: { status: "provisional" as const, studentCount: 1, own: null, topTen: [], answersReleased: false },
    };
    expect(revealFor(ack, "1")).toEqual({ correct: false, correctOption: "C" });
    // an early timeout: no letter
    expect(revealFor(ack, "2")).toEqual({ correct: false, correctOption: null });
    expect(revealFor(ack, "9")).toBeNull();
    expect([1, 2, 3, 4, 5, 9, 10, 11, 15].map(streakToShow)).toEqual([null, null, 3, null, 5, null, 10, null, 15]);
  });
});
