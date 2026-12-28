import { memoryOnlyStore, type AnswerStore, type Owner } from "./answerStore";
import { ApiError, apiBase } from "./client";
import { endpoints } from "./endpoints";
import { STUDENT_CHANGED, studentRequest, studentTokens } from "./student";
import type {
  AnswerAck,
  AnswerItem,
  LapKey,
  OptionLetter,
  PlayEvent,
  PlayReviewQuestion,
  PlayState,
  RunRanking,
  ServedLap,
  StreamTicket,
  StudentResult,
} from "./types";

/**
 * Quiz play on a run (the lecture's quiz). The server decides the questions, their order, the time and the score;
 * this module sends answers until they are acknowledged and follows the run's events.
 */

export const getPlayState = (runId: string) => studentRequest<PlayState>(endpoints.runState(runId));

/** This student's questions for a lap, in the server's order: show them exactly like this. */
export const getLap = (runId: string, lap: number) =>
  studentRequest<ServedLap>(endpoints.runLap(runId, lap));

/** F86 (B57): the key that opens this student's locked bundle for the lap. Starts the lap's time like `getLap`. */
export const getLapKey = (runId: string, lap: number) =>
  studentRequest<LapKey>(endpoints.runLapKey(runId, lap));

export const sendAnswers = (runId: string, answers: AnswerItem[]) =>
  studentRequest<AnswerAck>(endpoints.runAnswers(runId), {
    method: "POST",
    body: JSON.stringify({ answers }),
  });

export const getRanking = (runId: string) =>
  studentRequest<RunRanking>(endpoints.runRanking(runId));
export const getResult = (runId: string) =>
  studentRequest<StudentResult>(endpoints.runResult(runId));
export const getReview = (runId: string) =>
  studentRequest<PlayReviewQuestion[]>(endpoints.runReview(runId));

export const playTicket = (runId: string) =>
  studentRequest<StreamTicket>(endpoints.streamTickets, {
    method: "POST",
    body: JSON.stringify({ stream: "play", id: runId }),
  });

// ── answers ──

export const LETTERS = ["A", "B", "C", "D"] as const satisfies readonly OptionLetter[];

export function letterFor(index: number): OptionLetter {
  const letter = LETTERS[index];
  if (!letter) throw new RangeError(`no option ${index}`);
  return letter;
}

/** Where to pick up a lap: the first question the server has no answer for (the length when all are answered). */
export function resumeIndex(lap: ServedLap): number {
  const answered = new Set(lap.answeredQuestionIds);
  const index = lap.questions.findIndex((q) => !answered.has(q.id));
  return index === -1 ? lap.questions.length : index;
}

/** The lap to play now: the lowest unlocked lap not fully answered, or null when there is none. */
export function lapToPlay(state: PlayState): number | null {
  if (state.status === "ended") return null;
  for (let lap = 1; lap <= state.unlockedLap; lap++) {
    if (!state.answeredLaps.includes(lap)) return lap;
  }
  return null;
}

// ── right/wrong after an answer (only when the lecturer turned it on for the quiz) ──

/** How long a tapped answer waits for its result before the quiz moves on without a pop-up. */
export const RESULT_WAIT_MS = 800;
/** How long the pop-up shows. The server allows for it, so it costs the student no time (B22). */
export const POPUP_MS = 900;
/** How long a chosen answer stays on screen when there is no pop-up (as before F46). */
export const CHOSEN_MS = 400;

/**
 * What an ack says about one answer: true or false when it carries a result for it, null when it doesn't (the
 * setting is off, the answer was a timeout, or the ack is for other answers).
 */
export function resultFor(ack: AnswerAck, questionId: string): boolean | null {
  const result = ack.results?.find((r) => r.questionId === questionId);
  return typeof result?.correct === "boolean" ? result.correct : null;
}

/** F87 (B58): what an ack reveals about one answer: right/wrong and, when sent, the right letter. */
export type Reveal = { correct: boolean; correctOption: OptionLetter | null };

export function revealFor(ack: AnswerAck, questionId: string): Reveal | null {
  const result = ack.results?.find((r) => r.questionId === questionId);
  if (typeof result?.correct !== "boolean") return null;
  return { correct: result.correct, correctOption: result.correctOption ?? null };
}

/** F87: the streak badge after this many right answers in a row. */
export const STREAKS = [3, 5, 10] as const;

/** The streak to celebrate now, or null: only exactly at 3, 5 and 10 (then every 5 after). */
export function streakToShow(run: number): number | null {
  if ((STREAKS as readonly number[]).includes(run)) return run;
  return run > 10 && run % 5 === 0 ? run : null;
}

/** True when the run's quiz sends results at all (read from the latest ack). */
export const sendsResults = (ack: AnswerAck) => Array.isArray(ack.results);

export type Popup = "correct" | "wrong" | "none";

/** The pop-up for an answer: none without a result, or when the result took longer than the wait. */
export function popupFor(
  result: boolean | null | undefined,
  waitedMs: number,
  waitMs = RESULT_WAIT_MS,
): Popup {
  if (typeof result !== "boolean" || waitedMs > waitMs) return "none";
  return result ? "correct" : "wrong";
}

export const CELEBRATION_EMOJIS = ["🎉", "🔥", "😎", "💯", "🙌", "🚀", "🥳"] as const;
export const CELEBRATION_LINES = [
  "Nailed it!",
  "Big brain!",
  "Chale, correct!",
  "On fire!",
] as const;
export const WRONG_LINE = "Not this time";

export type Celebration = { emojis: [string, string]; line: string };

/** Two different emojis and a short line, picked at random. */
export function pickCelebration(random: () => number = Math.random): Celebration {
  const pick = (count: number) => Math.min(count - 1, Math.floor(random() * count));
  const first = pick(CELEBRATION_EMOJIS.length);
  // the second comes from the others, so the pair never repeats one emoji
  const second = (first + 1 + pick(CELEBRATION_EMOJIS.length - 1)) % CELEBRATION_EMOJIS.length;
  return {
    emojis: [CELEBRATION_EMOJIS[first], CELEBRATION_EMOJIS[second]],
    line: CELEBRATION_LINES[pick(CELEBRATION_LINES.length)],
  };
}

/**
 * Answers not yet acknowledged, in the order given. A failed send keeps them; the next send repeats them (the server
 * stores each answer once, so a repeat never counts twice). F82: with a store, each answer is also kept on the device
 * until it is acknowledged, so a reload can send it (`restore`). Without a signed-in student nothing is kept.
 */
export class AnswerQueue {
  private items: AnswerItem[] = [];
  private readonly store: AnswerStore;

  constructor(
    store: AnswerStore = memoryOnlyStore,
    private readonly owner: Owner = { studentId: "", runId: "" },
  ) {
    this.store = owner.studentId ? store : memoryOnlyStore;
  }

  /** The student these answers belong to ("" when none was given). */
  get studentId(): string {
    return this.owner.studentId;
  }

  /** True when queued answers survive a reload on this device. */
  get persistent(): boolean {
    return this.store.persistent;
  }

  add(item: AnswerItem): void {
    if (this.items.some((i) => i.questionId === item.questionId)) return;
    this.items.push(item);
    void this.store.put(this.owner, item);
  }

  /** F82: puts back the answers a reload left unsent, ahead of anything new. Returns their question IDs. */
  async restore(): Promise<string[]> {
    // anyone else's answers left on this phone are deleted, never sent as this student's
    await this.store.keepOnly(this.owner.studentId);
    const kept = await this.store.load(this.owner);
    const fresh = kept.filter((k) => !this.items.some((i) => i.questionId === k.questionId));
    this.items = [...fresh, ...this.items];
    return fresh.map((i) => i.questionId);
  }

  /** IDs of every queued answer (they count as answered on this device). */
  ids(): string[] {
    return this.items.map((i) => i.questionId);
  }

  pending(): AnswerItem[] {
    return this.items.slice(0, 50);
  }

  get size(): number {
    return this.items.length;
  }

  /** Removes the acknowledged (or refused for good) question IDs. */
  remove(questionIds: readonly string[]): void {
    const done = new Set(questionIds);
    this.items = this.items.filter((i) => !done.has(i.questionId));
    void this.store.remove(this.owner, questionIds);
  }
}

/**
 * Sends what is queued once. Returns the ack, or null when there was nothing to send. `not_served` answers are
 * dropped (they can never be stored); other errors leave the queue as it was and are thrown.
 */
export async function flushAnswers(
  runId: string,
  queue: AnswerQueue,
  send: typeof sendAnswers = sendAnswers,
): Promise<AnswerAck | null> {
  const batch = queue.pending();
  if (!batch.length) return null;
  // F82: answers are only ever sent as the student who gave them
  const owner = queue.studentId;
  if (owner && studentTokens.studentId() !== null && studentTokens.studentId() !== owner) {
    throw new ApiError("Someone else signed in on this phone.", 401, STUDENT_CHANGED);
  }
  try {
    const ack = await send(runId, batch);
    queue.remove(ack.acknowledged);
    return ack;
  } catch (error) {
    if (error instanceof ApiError && error.code === "not_served") {
      const ids = (error.body as { questionIds?: unknown } | undefined)?.questionIds;
      queue.remove(Array.isArray(ids) ? ids.map(String) : batch.map((i) => i.questionId));
    }
    throw error;
  }
}

// ── display ──

/** "8.4 s" under a minute, "2:05" from a minute on. */
export function formatDuration(ms: number): string {
  if (ms < 60_000) return `${(Math.max(0, ms) / 1000).toFixed(1)} s`;
  const seconds = Math.round(ms / 1000);
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
}

/** 0–1 → whole percent. */
export const percent = (accuracy: number) => Math.round(accuracy * 100);

export function ordinal(n: number): string {
  const tens = n % 100;
  if (tens >= 11 && tens <= 13) return `${n}th`;
  return `${n}${["th", "st", "nd", "rd"][n % 10] ?? "th"}`;
}

export type PlayProblem = {
  title: string;
  message: string;
  /** What the screen offers. */
  next: "retry" | "results" | "check-in" | "wait";
};

/** A clear message for every play error code in the contract. */
export function playProblem(error: unknown): PlayProblem {
  const code = error instanceof ApiError ? error.code : undefined;
  switch (code) {
    case STUDENT_CHANGED:
      return {
        title: "Someone else signed in",
        message:
          "Another student signed in on this phone, so this quiz stopped. Your sent answers are counted. Sign in again to carry on.",
        next: "check-in",
      };
    case "not_checked_in":
      return {
        title: "You're not checked in",
        message:
          "Only students checked in to this lecture can play its quiz. Check in with the lecture code first.",
        next: "check-in",
      };
    case "run_not_found":
      return {
        title: "Quiz not found",
        message: "This quiz isn't available any more. Check in again with your lecturer's code.",
        next: "check-in",
      };
    case "no_such_lap":
      return { title: "No such lap", message: "This quiz doesn't have that lap.", next: "results" };
    case "lap_locked":
      return {
        title: "Lap not open yet",
        message: "Your lecturer hasn't opened this lap yet. It starts here as soon as they do.",
        next: "wait",
      };
    case "run_ended":
      return {
        title: "The quiz has ended",
        message: "Your lecturer ended the quiz. Answers sent before the end are counted.",
        next: "results",
      };
    case "answers_not_released":
      return {
        title: "Answers aren't out yet",
        message: "Your lecturer hasn't released the answers. They appear here when they do.",
        next: "wait",
      };
    case "rate_limited":
      return {
        title: "Too many requests",
        message: "Wait a few seconds, then try again.",
        next: "retry",
      };
    case "unauthenticated":
      return {
        title: "Signed out",
        message: "Your sign-in has expired. Sign in again to carry on; your answers are kept.",
        next: "check-in",
      };
    case "NETWORK_ERROR":
      return {
        title: "Can't reach ClassQuiz",
        message: "Check your connection. Your answers are kept and sent when you're back online.",
        next: "retry",
      };
    default:
      return {
        title: "Something went wrong",
        message: error instanceof Error && error.message ? error.message : "Try again.",
        next: "retry",
      };
  }
}

// ── events ──

export const PLAY_EVENT_TYPES = [
  "snapshot",
  "lap_unlocked",
  "run_ended",
  "answers_released",
] as const;

/** Jittered reconnect wait: routine stream drops retry quickly; repeated failures back off to 30 seconds. */
export function reconnectDelay(failures: number, random: () => number = Math.random): number {
  const jitter = random();
  if (failures === 0) return Math.round(250 + jitter * 2_750);
  return Math.round(Math.min(30_000, 1_000 * 2 ** failures) * (0.5 + jitter / 2));
}

type EventSourceLike = Pick<EventSource, "addEventListener" | "close"> & {
  onopen: ((this: EventSource, ev: Event) => unknown) | null;
  onerror: ((this: EventSource, ev: Event) => unknown) | null;
};

export type PlayStreamDeps = {
  ticket: (runId: string) => Promise<StreamTicket>;
  open: (url: string) => EventSourceLike;
  setTimer: (fn: () => void, ms: number) => unknown;
  clearTimer: (id: unknown) => void;
  random?: () => number;
};

const browserDeps: PlayStreamDeps = {
  ticket: playTicket,
  open: (url) => new EventSource(url) as EventSourceLike,
  setTimer: (fn, ms) => window.setTimeout(fn, ms),
  clearTimer: (id) => window.clearTimeout(id as number),
};

export type PlayStreamHandlers = {
  onEvent: (event: PlayEvent) => void;
  /** True while connected; false while reconnecting. */
  onConnection?: (connected: boolean) => void;
  /** The stream can't be opened for this student (not checked in, run gone): it stops. */
  onFatal?: (error: unknown) => void;
};

/**
 * Follows the run's events with `EventSource`. Each connection needs a fresh one-time ticket, so on any error the
 * source is closed and reopened with a new ticket after a growing delay. The `snapshot` sent on every connect
 * brings the state up to date. Stops after `answers_released`, when the stream closes after the run ended, or on
 * `close()`.
 */
export function openPlayEvents(
  runId: string,
  handlers: PlayStreamHandlers,
  deps: PlayStreamDeps = browserDeps,
): { close: () => void } {
  let source: EventSourceLike | null = null;
  let timer: unknown = null;
  let failures = 0;
  let stopped = false;
  let ended = false;

  const stop = () => {
    stopped = true;
    if (timer !== null) deps.clearTimer(timer);
    timer = null;
    source?.close();
    source = null;
  };

  const retry = () => {
    if (stopped) return;
    handlers.onConnection?.(false);
    const delay = reconnectDelay(failures, deps.random);
    failures++;
    timer = deps.setTimer(() => {
      timer = null;
      void connect();
    }, delay);
  };

  const connect = async () => {
    if (stopped) return;
    let ticket: StreamTicket;
    try {
      ticket = await deps.ticket(runId);
    } catch (error) {
      if (stopped) return;
      const code = error instanceof ApiError ? error.code : undefined;
      if (code === "not_checked_in" || code === "run_not_found" || code === "forbidden") {
        stop();
        handlers.onFatal?.(error);
        return;
      }
      retry();
      return;
    }
    if (stopped) return;
    const url = `${apiBase()}${endpoints.runEvents(runId)}?ticket=${encodeURIComponent(ticket.ticket)}`;
    const es = deps.open(url);
    source = es;
    es.onopen = () => {
      failures = 0;
      handlers.onConnection?.(true);
    };
    es.onerror = () => {
      es.close();
      if (source === es) source = null;
      // the server closes the stream for good once the run has ended: don't reopen it then
      if (ended) {
        stop();
        handlers.onConnection?.(false);
        return;
      }
      retry();
    };
    for (const type of PLAY_EVENT_TYPES) {
      es.addEventListener(type, (message) => {
        let event: PlayEvent;
        try {
          event = JSON.parse((message as MessageEvent<string>).data) as PlayEvent;
        } catch {
          return;
        }
        ended = event.state.status === "ended";
        handlers.onEvent(event);
        if (event.type === "answers_released" || event.state.answersReleased) stop();
      });
    }
  };

  void connect();
  return { close: stop };
}
