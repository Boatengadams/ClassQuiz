import { ApiError, apiBase, request } from "./client";
import { endpoints } from "./endpoints";
import { reconnectDelay } from "./play";
import type { components } from "./schema";
import type {
  FlagReason,
  LectureLive,
  LectureSession,
  LectureSessionPage,
  OpenLectureSessionRequest,
  QuizSummary,
  RunLive,
  RunState,
  StreamTicket,
  VenueRecord,
} from "./types";

/**
 * The lecturer's live lecture: open a session (its code is what students type), follow the headcount, flags and
 * quiz over server-sent events, and drive the quiz (unlock, end, release answers).
 */

export const listVenueOptions = () => request<VenueRecord[]>(endpoints.venues);

/**
 * The room to pre-select when a lecture opens: the course's own room when it still exists, else the one already
 * chosen, else the first venue.
 */
export function defaultRoom(
  course: { venueId: string | null } | undefined,
  venues: { id: string }[],
  current = "",
): string {
  const exists = (id: string | null | undefined) => !!id && venues.some((v) => v.id === id);
  if (exists(course?.venueId)) return course!.venueId!;
  if (exists(current)) return current;
  return venues[0]?.id ?? "";
}

export const listCourseQuizzes = (courseId: string) =>
  request<QuizSummary[]>(`${endpoints.quizzes}?courseId=${encodeURIComponent(courseId)}`);

export const openLectureSession = (body: OpenLectureSessionRequest) =>
  request<LectureSession>(endpoints.lectureSessions, {
    method: "POST",
    body: JSON.stringify(body),
  });

export const listOpenLectureSessions = () =>
  request<LectureSessionPage>(`${endpoints.lectureSessions}?status=open&limit=20`);

export const getLectureSession = (id: string) =>
  request<LectureSession>(endpoints.lectureSession(id));

export const closeLectureSession = (id: string) =>
  request<LectureSession>(endpoints.lectureClose(id), { method: "POST" });

/** B56: starts the quiz for every checked-in student at once (opens lap 1). */
export const startRun = (runId: string) =>
  request<RunState>(endpoints.runStart(runId), { method: "POST" });

export const unlockLap = (runId: string, lap: number) =>
  request<RunState>(endpoints.runUnlock(runId), { method: "POST", body: JSON.stringify({ lap }) });

export const endRun = (runId: string) =>
  request<RunState>(endpoints.runEnd(runId), { method: "POST" });

export const releaseAnswers = (runId: string) =>
  request<RunState>(endpoints.runReleaseAnswers(runId), { method: "POST" });

export const lectureTicket = (id: string) =>
  request<StreamTicket>(endpoints.streamTickets, {
    method: "POST",
    body: JSON.stringify({ stream: "lecture", id }),
  });

// ── the open form ──

export const DEFAULT_WINDOW_MINUTES = 10;

/** B55: how often the check-in code changes; "fixed" keeps one code for the whole window. */
export const CODE_INTERVALS = [
  { value: "30", label: "Every 30 seconds" },
  { value: "60", label: "Every minute" },
  { value: "120", label: "Every 2 minutes" },
  { value: "300", label: "Every 5 minutes" },
  { value: "fixed", label: "Keep one code" },
] as const;
export const DEFAULT_CODE_INTERVAL = "60";

export type OpenForm = {
  courseId: string;
  venueId: string;
  quizId: string;
  windowMinutes: string;
  /** B55: seconds as text (30–300), or "fixed". */
  codeInterval: string;
};
export type OpenFormErrors = Partial<Record<keyof OpenForm, string>>;

export function validateOpenForm(form: OpenForm): OpenFormErrors {
  const errors: OpenFormErrors = {};
  if (!form.courseId) errors.courseId = "Choose the course.";
  if (!form.venueId) errors.venueId = "Choose the room.";
  const minutes = Number(form.windowMinutes);
  if (!Number.isInteger(minutes) || minutes < 2 || minutes > 60)
    errors.windowMinutes = "Use a whole number of minutes from 2 to 60.";
  const seconds = Number(form.codeInterval);
  if (
    form.codeInterval !== "fixed" &&
    (!Number.isInteger(seconds) || seconds < 30 || seconds > 300)
  )
    errors.codeInterval = "Choose how often the code changes.";
  return errors;
}

export function openRequest(form: OpenForm): OpenLectureSessionRequest {
  return {
    courseId: form.courseId,
    venueId: form.venueId,
    quizId: form.quizId || null,
    windowMinutes: Number(form.windowMinutes),
    // B55: the server ignores the interval when the code is fixed
    codeRotateSeconds: form.codeInterval === "fixed" ? 60 : Number(form.codeInterval),
    fixedCode: form.codeInterval === "fixed",
  };
}

/** Only ready quizzes can run in a lecture. */
export const readyQuizzes = (quizzes: QuizSummary[]) => quizzes.filter((q) => q.status === "ready");

// ── what the live screen shows ──

export const getVenueRecord = (id: string) =>
  request<VenueRecord>(`${endpoints.venues}/${encodeURIComponent(id)}`);

/** The admin's list of recent lectures, newest first. */
export const listRecentLectureSessions = (limit = 50) =>
  request<LectureSessionPage>(`${endpoints.lectureSessions}?limit=${limit}`);

/** The room card's counts. Counts only: no student positions are kept or shown. */
export function roomCounts(live: Pick<LectureLive, "checkedIn" | "refused" | "flagged"> | null) {
  if (!live) return null;
  const people = (n: number) => (n === 1 ? "1 student" : `${n} students`);
  return [
    {
      key: "in",
      value: live.checkedIn,
      label: "Checked in",
      detail: `${people(live.checkedIn)} in`,
    },
    {
      key: "refused",
      value: live.refused,
      label: "Turned away",
      detail:
        live.refused === 0
          ? "Nobody turned away"
          : `${people(live.refused)} tried and couldn't check in (outside the room, GPS too rough, wrong index)`,
    },
    {
      key: "flagged",
      value: live.flagged,
      label: "Flagged",
      detail: live.flagged === 0 ? "Nothing flagged" : `${people(live.flagged)} to look at`,
    },
  ] as const;
}

/** "6 / 60" and a 0–100 share for the bar (0 when the register is empty). */
export function headcount(live: Pick<LectureLive, "checkedIn" | "registerSize">) {
  const share =
    live.registerSize > 0
      ? Math.min(100, Math.round((live.checkedIn / live.registerSize) * 100))
      : 0;
  return { text: `${live.checkedIn} / ${live.registerSize}`, share };
}

/** "8:05" left, or null once the window has closed. */
export function timeLeft(closesAt: string, now: number): string | null {
  const ms = Date.parse(closesAt) - now;
  if (!(ms > 0)) return null;
  const seconds = Math.ceil(ms / 1000);
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
}

export const FLAG_TEXT: Record<FlagReason, string> = {
  off_campus_ip: "Not on the campus network",
  low_accuracy: "Rough location (over 30 m)",
  last_minute: "In the last minute",
  same_coordinates: "Same exact spot as another student",
  suspicious_accuracy: "Accuracy looks made up",
  near_edge: "Near the room's edge (in the margin)",
};

/** The next thing the lecturer can do with the quiz. */
export type QuizAction =
  | { kind: "start" }
  | { kind: "unlock"; lap: number }
  | { kind: "end" }
  | { kind: "release" }
  | { kind: "done" };

export function quizActions(
  run: Pick<RunLive, "status" | "laps" | "unlockedLap" | "answersReleased">,
): QuizAction[] {
  if (run.status === "ended") return [run.answersReleased ? { kind: "done" } : { kind: "release" }];
  // B56: a quiz waits at lap 0 until the lecturer starts it for everyone
  if (run.unlockedLap === 0) return [{ kind: "start" }, { kind: "end" }];
  const actions: QuizAction[] = [];
  if (run.unlockedLap < run.laps) actions.push({ kind: "unlock", lap: run.unlockedLap + 1 });
  actions.push({ kind: "end" });
  return actions;
}

/** The stream's last snapshot: check-in closed and the quiz, if any, ended. */
export const lectureFinished = (live: Pick<LectureLive, "status" | "quiz">) =>
  live.status === "closed" && (live.quiz === null || live.quiz.status === "ended");

/** A clear message for every error code the live lecture routes can return. */
export function lectureErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "session_already_open":
      return "This course already has an open lecture. Close it first, or carry on with it.";
    case "quiz_not_ready":
      return "That quiz isn't ready: mark it ready and make sure every lap has approved questions.";
    case "quiz_course_mismatch":
      return "That quiz belongs to another course.";
    case "course_not_found":
      return "That course no longer exists, or isn't yours.";
    case "venue_not_found":
      return "That room no longer exists. Choose another.";
    case "quiz_not_found":
      return "That quiz no longer exists. Choose another, or none.";
    case "lecture_session_not_found":
      return "This lecture no longer exists.";
    case "invalid_lap":
      return "That lap can't be unlocked now: laps open one at a time, in order.";
    case "run_ended":
      return "The quiz has already ended.";
    case "already_started":
      return "The quiz has already started.";
    case "run_not_ended":
      return "End the quiz before releasing the answers.";
    case "validation_failed":
      return "Check the course, room and minutes.";
    case "forbidden":
      return "Only this course's lecturer or an admin can do that.";
    case "NETWORK_ERROR":
      return "Can't reach ClassQuiz. Check your connection and try again.";
    default:
      return error.message || "Something went wrong. Try again.";
  }
}

// ── quick manual marking (F65, B45) ──

type Schemas = components["schemas"];
export type RegisterLookup = Schemas["RegisterLookup"];
export type AttendanceStatus = Schemas["AttendanceStatus"];

export const QUICK_MARK_REASON = "Present in class, couldn't check in";

/** The one student on this lecture's register with exactly this index, and their status in it. */
export const lookUpRegisterStudent = (lectureSessionId: string, indexNumber: string) =>
  request<RegisterLookup>(
    `${endpoints.lectureSession(lectureSessionId)}/register-lookup?indexNumber=${encodeURIComponent(
      indexNumber.trim(),
    )}`,
  );

/**
 * Marks the student present: a new manual record when they have none, else an override of their absent or
 * excused record (a record can't be added twice). Present already: nothing to do.
 */
export function markPresent(lectureSessionId: string, student: RegisterLookup, reason: string) {
  const body = { status: "present" as const, reason: reason.trim() };
  if (student.status === null || student.status === undefined) {
    return request<unknown>(`${endpoints.lectureSession(lectureSessionId)}/check-ins/manual`, {
      method: "POST",
      body: JSON.stringify({ indexNumber: student.indexNumber, ...body }),
    });
  }
  if (!student.studentId) return Promise.reject(new ApiError("", 409, "already_checked_in"));
  return request<unknown>(
    `${endpoints.lectureSession(lectureSessionId)}/check-ins/${encodeURIComponent(student.studentId)}`,
    { method: "PUT", body: JSON.stringify(body) },
  );
}

/** Empty when the reason is fine (the contract: 5 to 500 characters). */
export function quickReasonProblem(reason: string): string {
  const length = reason.trim().length;
  if (length < 5) return "Give a reason of at least 5 characters.";
  if (length > 500) return "Keep the reason under 500 characters.";
  return "";
}

const STATUS_WORDS: Record<AttendanceStatus, string> = {
  present: "Present",
  absent: "Absent",
  excused: "Excused",
};

export const lookupStatusText = (status: AttendanceStatus | null | undefined): string =>
  status ? STATUS_WORDS[status] : "Not checked in";

export function quickMarkErrorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    switch (error.code) {
      case "not_enrolled":
        return "No one with that index is on this course's register.";
      case "rate_limited":
        return "Too many look-ups. Wait a minute and try again.";
      case "already_checked_in":
        return "This student already has a record. Look them up again to see it.";
      case "validation_failed":
        return "Check the index number and the reason (at least 5 characters).";
    }
  }
  return lectureErrorMessage(error);
}

// ── the live stream ──

type EventSourceLike = Pick<EventSource, "addEventListener" | "close"> & {
  onopen: ((this: EventSource, ev: Event) => unknown) | null;
  onerror: ((this: EventSource, ev: Event) => unknown) | null;
};

export type LectureStreamDeps = {
  ticket: (id: string) => Promise<StreamTicket>;
  open: (url: string) => EventSourceLike;
  setTimer: (fn: () => void, ms: number) => unknown;
  clearTimer: (id: unknown) => void;
  random?: () => number;
};

const browserDeps: LectureStreamDeps = {
  ticket: lectureTicket,
  open: (url) => new EventSource(url) as EventSourceLike,
  setTimer: (fn, ms) => window.setTimeout(fn, ms),
  clearTimer: (id) => window.clearTimeout(id as number),
};

export type LectureStreamHandlers = {
  onSnapshot: (live: LectureLive) => void;
  onConnection?: (state: "live" | "reconnecting" | "finished") => void;
  onFatal?: (error: unknown) => void;
};

/**
 * Follows `/lecture-sessions/{id}/live`: a `snapshot` every few seconds. Each connection takes a fresh one-time
 * ticket; on an error the source is closed and reopened after a growing wait. Stops after the last snapshot
 * (check-in closed and quiz ended), on a refusal, or on `close()`.
 */
export function openLectureLive(
  id: string,
  handlers: LectureStreamHandlers,
  deps: LectureStreamDeps = browserDeps,
): { close: () => void } {
  let source: EventSourceLike | null = null;
  let timer: unknown = null;
  let failures = 0;
  let stopped = false;
  let finished = false;

  const stop = () => {
    stopped = true;
    if (timer !== null) deps.clearTimer(timer);
    timer = null;
    source?.close();
    source = null;
  };

  const retry = () => {
    if (stopped) return;
    handlers.onConnection?.("reconnecting");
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
      ticket = await deps.ticket(id);
    } catch (error) {
      if (stopped) return;
      const code = error instanceof ApiError ? error.code : undefined;
      if (code === "forbidden" || code === "lecture_session_not_found") {
        stop();
        handlers.onFatal?.(error);
        return;
      }
      retry();
      return;
    }
    if (stopped) return;
    const es = deps.open(
      `${apiBase()}${endpoints.lectureLive(id)}?ticket=${encodeURIComponent(ticket.ticket)}`,
    );
    source = es;
    es.onopen = () => {
      failures = 0;
      handlers.onConnection?.("live");
    };
    es.onerror = () => {
      es.close();
      if (source === es) source = null;
      if (finished) {
        stop();
        handlers.onConnection?.("finished");
        return;
      }
      retry();
    };
    es.addEventListener("snapshot", (message) => {
      let live: LectureLive;
      try {
        live = JSON.parse((message as MessageEvent<string>).data) as LectureLive;
      } catch {
        return;
      }
      finished = lectureFinished(live);
      handlers.onSnapshot(live);
    });
  };

  void connect();
  return { close: stop };
}
