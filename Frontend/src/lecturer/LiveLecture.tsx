import { clickAttr, track } from "../observability/analytics";
import { useCallback, useEffect, useMemo, useState, type FormEvent, type ReactNode } from "react";
import QuickMark from "../attendance/QuickMark";
import { Button, Card, Icon } from "../components/Foundation";
import Modal from "../components/Modal";
import { showToast } from "../components/toast";
import LectureRoomCard from "./LectureRoomCard";
import { generate } from "lean-qr";
import { toSvgPath } from "lean-qr/extras/svg";
import { checkInLink } from "../api/checkin";
import ProjectorView, { CoachNotes, LiveBoard } from "./ProjectorView";
import { listCourses } from "../api/courses";
import {
  closeLectureSession,
  CODE_INTERVALS,
  DEFAULT_CODE_INTERVAL,
  DEFAULT_WINDOW_MINUTES,
  endRun,
  FLAG_TEXT,
  headcount,
  lectureErrorMessage,
  lectureFinished,
  listCourseQuizzes,
  listOpenLectureSessions,
  listVenueOptions,
  defaultRoom,
  openLectureLive,
  openLectureSession,
  openRequest,
  quizActions,
  readyQuizzes,
  releaseAnswers,
  startRun,
  timeLeft,
  unlockLap,
  validateOpenForm,
  type OpenForm,
  type OpenFormErrors,
  type QuizAction,
} from "../api/lecture";
import type {
  Course,
  LectureLive,
  LectureSession,
  QuizSummary,
  RunState,
  VenueRecord,
} from "../api/types";

type Phase =
  | { name: "loading" }
  | { name: "error"; message: string }
  | { name: "setup" }
  | { name: "live"; session: LectureSession };

/**
 * The lecturer's screen during a lecture: open a session, project its code, watch check-ins and flags arrive and
 * run the quiz. Opens on the current open lecture, if there is one.
 */
export default function LiveLecture() {
  const [phase, setPhase] = useState<Phase>({ name: "loading" });
  const [open, setOpen] = useState<LectureSession[]>([]);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let alive = true;
    listOpenLectureSessions()
      .then((page) => {
        if (!alive) return;
        setOpen(page.items);
        setPhase(page.items[0] ? { name: "live", session: page.items[0] } : { name: "setup" });
      })
      .catch((error) => alive && setPhase({ name: "error", message: lectureErrorMessage(error) }));
    return () => {
      alive = false;
    };
  }, [attempt]);

  const others = phase.name === "live" ? open.filter((s) => s.id !== phase.session.id) : open;

  if (phase.name === "loading") {
    return (
      <div className="live-lecture" role="status">
        <p className="live-lecture__quiet">Looking for an open lecture…</p>
      </div>
    );
  }
  if (phase.name === "error") {
    return (
      <div className="live-lecture">
        <div className="library-state" role="alert">
          <span>
            <Icon name="warning" />
          </span>
          <h2>Can't load your lectures</h2>
          <p>{phase.message}</p>
          <Button onClick={() => setAttempt((n) => n + 1)}>Try again</Button>
        </div>
      </div>
    );
  }
  return (
    <div className="live-lecture">
      {others.length > 0 && (
        <nav className="live-lecture__others" aria-label="Other open lectures">
          <span>Also open:</span>
          {others.map((s) => (
            <button key={s.id} type="button" onClick={() => setPhase({ name: "live", session: s })}>
              {s.courseCode} · {s.code}
            </button>
          ))}
        </nav>
      )}
      {phase.name === "live" ? (
        <LiveView
          key={phase.session.id}
          session={phase.session}
          onNew={() => {
            setOpen((list) => list.filter((s) => s.id !== phase.session.id));
            setPhase({ name: "setup" });
          }}
        />
      ) : (
        <OpenLecture
          onOpened={(session) => {
            setOpen((list) => [session, ...list]);
            setPhase({ name: "live", session });
          }}
        />
      )}
    </div>
  );
}

// ── opening a lecture ──

function OpenLecture({ onOpened }: { onOpened: (session: LectureSession) => void }) {
  const [courses, setCourses] = useState<Course[] | null>(null);
  const [venues, setVenues] = useState<VenueRecord[] | null>(null);
  const [quizzes, setQuizzes] = useState<QuizSummary[]>([]);
  const [form, setForm] = useState<OpenForm>({
    courseId: "",
    venueId: "",
    quizId: "",
    windowMinutes: String(DEFAULT_WINDOW_MINUTES),
    codeInterval: DEFAULT_CODE_INTERVAL,
  });
  const [errors, setErrors] = useState<OpenFormErrors>({});
  const [message, setMessage] = useState("");
  const [sending, setSending] = useState(false);

  useEffect(() => {
    let alive = true;
    Promise.all([listCourses(), listVenueOptions()])
      .then(([c, v]) => {
        if (!alive) return;
        setCourses(c);
        setVenues(v);
        setForm((f) => ({
          ...f,
          courseId: f.courseId || c[0]?.id || "",
          venueId: defaultRoom(
            c.find((x) => x.id === (f.courseId || c[0]?.id)),
            v,
            f.venueId,
          ),
        }));
      })
      .catch((error) => alive && setMessage(lectureErrorMessage(error)));
    return () => {
      alive = false;
    };
  }, []);

  useEffect(() => {
    if (!form.courseId) return;
    let alive = true;
    setQuizzes([]);
    listCourseQuizzes(form.courseId)
      .then((list) => alive && setQuizzes(readyQuizzes(list)))
      .catch(() => alive && setQuizzes([]));
    return () => {
      alive = false;
    };
  }, [form.courseId]);

  // A new course clears the quiz and pre-selects its usual room; the lecturer can still pick another room.
  const set = (key: keyof OpenForm) => (value: string) =>
    setForm((f) => ({
      ...f,
      [key]: value,
      ...(key === "courseId"
        ? {
            quizId: "",
            venueId: defaultRoom(
              courses?.find((c) => c.id === value),
              venues ?? [],
              f.venueId,
            ),
          }
        : {}),
    }));
  const usualRoom = courses?.find((c) => c.id === form.courseId)?.venueId ?? null;

  async function submit(event: FormEvent) {
    event.preventDefault();
    const found = validateOpenForm(form);
    setErrors(found);
    setMessage("");
    if (Object.keys(found).length) return;
    setSending(true);
    try {
      const opened = await openLectureSession(openRequest(form));
      track("lecturer.lecture_opened", { lectureSessionId: opened.id });
      onOpened(opened);
    } catch (error) {
      setMessage(lectureErrorMessage(error));
    } finally {
      setSending(false);
    }
  }

  if (!courses || !venues) {
    return message ? (
      <p role="alert" className="live-lecture__message">
        {message}
      </p>
    ) : (
      <p className="live-lecture__quiet" role="status">
        Loading your courses and rooms…
      </p>
    );
  }
  if (!courses.length || !venues.length) {
    return (
      <div className="library-state">
        <span>
          <Icon name="inbox" />
        </span>
        <h2>{!courses.length ? "Add a course first" : "No rooms yet"}</h2>
        <p>
          {!courses.length
            ? "A lecture belongs to a course with a student register."
            : "An admin draws each lecture room on the map before check-in can use it."}
        </p>
        {!courses.length && (
          <Button onClick={() => window.location.assign("/lecturer/courses")}>Go to courses</Button>
        )}
      </div>
    );
  }

  return (
    <section className="live-open">
      <header className="lecturer-page-heading">
        <div>
          <h1>Start a lecture</h1>
          <p>
            Students check in with the code you get, from inside the room, while check-in is open.
          </p>
        </div>
      </header>
      <Card className="live-open__card">
        <form className="live-open__form" onSubmit={submit} noValidate>
          <Choice
            label="Course"
            value={form.courseId}
            onChange={set("courseId")}
            error={errors.courseId}
          >
            {courses.map((c) => (
              <option key={c.id} value={c.id}>
                {c.code} · {c.title}
              </option>
            ))}
          </Choice>
          <Choice
            label="Room"
            value={form.venueId}
            onChange={set("venueId")}
            error={errors.venueId}
            hint={
              usualRoom && usualRoom === form.venueId
                ? "This course's usual room. Pick another if the class moved today."
                : undefined
            }
          >
            {venues.map((v) => (
              <option key={v.id} value={v.id}>
                {v.name}
              </option>
            ))}
          </Choice>
          <Choice
            label="Quiz"
            value={form.quizId}
            onChange={set("quizId")}
            hint={
              quizzes.length
                ? "Students wait on a Ready screen until you start the quiz."
                : "No ready quiz for this course."
            }
          >
            <option value="">No quiz</option>
            {quizzes.map((q) => (
              <option key={q.id} value={q.id}>
                {q.title} · {q.laps.length} {q.laps.length === 1 ? "lap" : "laps"}
              </option>
            ))}
          </Choice>
          <label className={`field ${errors.windowMinutes ? "is-error" : ""}`}>
            <span>Check-in open for (minutes)</span>
            <input
              type="number"
              inputMode="numeric"
              min={2}
              max={60}
              value={form.windowMinutes}
              onInput={(e) => set("windowMinutes")(e.currentTarget.value)}
              aria-invalid={errors.windowMinutes ? true : undefined}
            />
            {errors.windowMinutes && (
              <small>
                <Icon name="warning" size={16} /> {errors.windowMinutes}
              </small>
            )}
          </label>
          <Choice
            label="Check-in code changes"
            value={form.codeInterval}
            onChange={set("codeInterval")}
            error={errors.codeInterval}
            hint={
              form.codeInterval === "fixed"
                ? "One code for the whole window. A forwarded code keeps working."
                : "A forwarded code stops working soon. The code just before still works, for anyone typing it."
            }
          >
            {CODE_INTERVALS.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </Choice>
          {message && (
            <p role="alert" className="live-lecture__message">
              {message}
            </p>
          )}
          <Button type="submit" loading={sending} {...clickAttr("lecture.open")}>
            Open check-in
          </Button>
        </form>
      </Card>
    </section>
  );
}

function Choice({
  label,
  value,
  onChange,
  error,
  hint,
  children,
}: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  error?: string;
  hint?: string;
  children: ReactNode;
}) {
  return (
    <label className={`field ${error ? "is-error" : ""}`}>
      <span>{label}</span>
      <select
        value={value}
        onChange={(e) => onChange(e.currentTarget.value)}
        aria-invalid={error ? true : undefined}
      >
        {children}
      </select>
      {error ? (
        <small>
          <Icon name="warning" size={16} /> {error}
        </small>
      ) : (
        hint && <small className="field-hint">{hint}</small>
      )}
    </label>
  );
}

// ── the live lecture ──

type Connection = "connecting" | "live" | "reconnecting" | "finished" | "error";
type Confirm = "close" | "end" | "finish" | null;

function LiveView({ session, onNew }: { session: LectureSession; onNew: () => void }) {
  const [live, setLive] = useState<LectureLive | null>(null);
  const [connection, setConnection] = useState<Connection>("connecting");
  const [problem, setProblem] = useState("");
  const [busy, setBusy] = useState<string | null>(null);
  const [confirm, setConfirm] = useState<Confirm>(null);
  // F88: the full-screen projector view
  const [projecting, setProjecting] = useState(false);
  const [now, setNow] = useState(() => Date.now());

  useEffect(() => {
    const stream = openLectureLive(session.id, {
      onSnapshot: setLive,
      onConnection: (state) => {
        setConnection(state);
        if (state === "reconnecting") track("stream.reconnect", { code: "lecture" });
      },
      onFatal: (error) => {
        setConnection("error");
        setProblem(lectureErrorMessage(error));
      },
    });
    return () => stream.close();
  }, [session.id]);

  // the countdown is local: no request per second
  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, []);

  const status = live?.status ?? session.status;
  const closesAt = live?.closesAt ?? session.closesAt;
  // B55: the code rotates; each snapshot carries the code to show now and when it changes
  const code = live?.code ?? session.code;
  const codeChangesAt =
    status === "open" ? (live?.codeChangesAt ?? session.codeChangesAt ?? null) : null;
  const rotateSeconds = session.codeRotateSeconds ?? null;
  const changeIn = codeChangesAt
    ? Math.max(0, Math.ceil((Date.parse(codeChangesAt) - now) / 1000))
    : null;
  const left = status === "open" ? timeLeft(closesAt, now) : null;
  const counts = headcount(live ?? session);
  const quiz = live?.quiz ?? null;
  // the stream reports it too; ending the lecture here shows it at once
  const finished = connection === "finished" || (live !== null && lectureFinished(live));

  /** A control's answer shows at once; the next snapshot confirms it. */
  const applyRun = (run: RunState) =>
    setLive((l) => (l && l.quiz ? { ...l, quiz: { ...l.quiz, ...run } } : l));

  const act = useCallback(async (label: string, call: () => Promise<void>) => {
    setBusy(label);
    setProblem("");
    try {
      await call();
    } catch (error) {
      setProblem(lectureErrorMessage(error));
    } finally {
      setBusy(null);
      setConfirm(null);
    }
  }, []);

  const runId = session.runId ?? quiz?.runId ?? null;
  const doAction = (action: QuizAction) => {
    if (!runId) return;
    if (action.kind === "start")
      void act("start", async () => {
        applyRun(await startRun(runId));
        // starting is opening lap 1: counted under the contract's existing event names
        track("lecturer.lap_unlocked", { code: "lap1" });
      });
    else if (action.kind === "unlock")
      void act("unlock", async () => {
        applyRun(await unlockLap(runId, action.lap));
        track("lecturer.lap_unlocked", { code: `lap${action.lap}` });
      });
    else if (action.kind === "end") setConfirm("end");
    else if (action.kind === "release")
      void act("release", async () => {
        applyRun(await releaseAnswers(runId));
        track("lecturer.answers_released");
      });
  };

  const pill = useMemo(() => {
    if (connection === "error") return { tone: "error", text: "Not connected" };
    if (connection === "connecting") return { tone: "muted", text: "Connecting…" };
    if (connection === "reconnecting") return { tone: "warning", text: "Reconnecting…" };
    if (finished) return { tone: "muted", text: "Lecture finished" };
    return status === "open"
      ? { tone: "live", text: "Check-in open" }
      : { tone: "muted", text: "Check-in closed" };
  }, [connection, finished, status]);

  return (
    <section className="live-view" aria-labelledby="live-title">
      <header className="live-view__head">
        <div>
          <h1 id="live-title">
            {session.courseCode} · {session.courseTitle}
          </h1>
          <p>{session.venueName}</p>
        </div>
        <div className="live-view__head-actions">
          <Button variant="secondary" size="sm" onClick={() => setProjecting(true)}>
            Projector view
          </Button>
          <span className={`live-view__pill is-${pill.tone}`} role="status">
            <span aria-hidden="true" />
            {pill.text}
          </span>
          {!finished && (
            <Button
              variant="danger"
              size="sm"
              onClick={() => setConfirm("finish")}
              disabled={busy !== null}
            >
              End lecture
            </Button>
          )}
        </div>
      </header>

      {problem && (
        <p className="live-lecture__message" role="alert">
          {problem}
        </p>
      )}

      <div className="live-view__grid">
        <Card className={`live-code ${status === "open" ? "" : "is-closed"}`}>
          <p className="live-code__lead">
            {status === "open" ? (
              <>
                Go to <strong>{window.location.host}</strong> and enter
              </>
            ) : (
              "Check-in is closed"
            )}
          </p>
          <p
            key={code}
            className="live-code__value"
            aria-label={`Lecture code ${code.split("").join(" ")}`}
            aria-live="polite"
          >
            {code.split("").map((ch, i) => (
              <span key={i} aria-hidden="true">
                {ch}
              </span>
            ))}
          </p>
          {status === "open" && <CodeQr code={code} />}
          {changeIn !== null && rotateSeconds !== null && (
            <div className="live-code__rotate" aria-hidden="true">
              <span
                className="live-code__rotate-bar"
                style={{ transform: `scaleX(${Math.min(1, changeIn / rotateSeconds)})` }}
              />
              <small>New code in {changeIn} s</small>
            </div>
          )}
          <div className="live-code__foot">
            {left ? (
              <span>
                Closes in <strong className="live-code__timer">{left}</strong>
              </span>
            ) : (
              <span>{status === "open" ? "Closing…" : "Students can't check in any more."}</span>
            )}
            {status === "open" && (
              <Button
                variant="secondary"
                size="sm"
                onClick={() => setConfirm("close")}
                disabled={busy !== null}
              >
                Close check-in now
              </Button>
            )}
          </div>
        </Card>

        <Card className="live-count">
          <p className="live-count__value">
            <strong key={live ? counts.text : "none"} className="live-count__number">
              {live ? counts.text : "–"}
            </strong>
            <span>checked in</span>
          </p>
          <div
            className="live-count__bar"
            role="progressbar"
            aria-label="Share of the register checked in"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={counts.share}
          >
            <span style={{ transform: `scaleX(${counts.share / 100})` }} />
          </div>
          <p className="live-count__flags">
            {live ? (
              live.flagged === 0 ? (
                "No flagged check-ins"
              ) : (
                <>
                  <Icon name="warning" size={16} />
                  {live.flagged} flagged
                </>
              )
            ) : (
              "Waiting for the first update"
            )}
          </p>
        </Card>

        <QuickMark lectureSessionId={session.id} />

        <Card className="live-quiz">
          {quiz ? (
            <>
              <h2>{quiz.title}</h2>
              <p className="live-quiz__lap">
                {quiz.status === "ended"
                  ? quiz.answersReleased
                    ? "Ended · answers released"
                    : "Ended"
                  : quiz.unlockedLap === 0
                    ? "Ready · students are waiting for you to start"
                    : `Lap ${quiz.unlockedLap} of ${quiz.laps} open`}
              </p>
              {quiz.unlockedLap > 0 && (
                <dl className="live-quiz__stats">
                  <div>
                    <dt>Playing</dt>
                    <dd>{quiz.playing}</dd>
                  </div>
                  <div>
                    <dt>Finished lap {quiz.unlockedLap}</dt>
                    <dd>{quiz.finishedCurrentLap}</dd>
                  </div>
                </dl>
              )}
              <div className="live-quiz__actions">
                {quizActions(quiz).map((action) =>
                  action.kind === "done" ? (
                    <p key="done" className="live-lecture__quiet">
                      Students can review their answers.
                    </p>
                  ) : (
                    <Button
                      key={action.kind}
                      variant={action.kind === "end" ? "secondary" : "primary"}
                      size={action.kind === "start" ? "lg" : undefined}
                      loading={busy === action.kind}
                      disabled={busy !== null || connection === "error"}
                      onClick={() => doAction(action)}
                      {...(action.kind === "start" || action.kind === "unlock"
                        ? clickAttr("lap.unlock")
                        : action.kind === "release"
                          ? clickAttr("answers.release")
                          : {})}
                    >
                      {action.kind === "start"
                        ? "Start quiz"
                        : action.kind === "unlock"
                          ? `Open lap ${action.lap} now`
                          : action.kind === "end"
                            ? "End quiz"
                            : "Release answers"}
                    </Button>
                  ),
                )}
              </div>
              <LiveBoard questions={quiz.questions ?? []} />
              <CoachNotes notes={quiz.coach ?? []} questions={quiz.questions ?? []} />
              {quiz.status !== "ended" && (
                <p className="live-lecture__quiet">
                  {quiz.unlockedLap === 0
                    ? "Start the quiz when the class is ready: every checked-in phone begins lap 1 at the same moment."
                    : "Unless the quiz is set to wait for you, laps open on their own once check-in has closed: when everyone has finished, or a minute after the lap's time. The quiz ends after the last lap."}
                </p>
              )}
            </>
          ) : (
            <>
              <h2>No quiz</h2>
              <p className="live-lecture__quiet">
                {session.runId
                  ? "Waiting for the first update."
                  : "This lecture records attendance only."}
              </p>
            </>
          )}
        </Card>
      </div>

      <LectureRoomCard venueId={session.venueId} venueName={session.venueName} live={live} />

      <section className="live-flags" aria-labelledby="live-flags-title">
        <h2 id="live-flags-title">Flagged check-ins</h2>
        <p className="live-lecture__quiet">
          Flags don't stop a check-in. Look at them before you export attendance.
        </p>
        {live && live.flags.length > 0 ? (
          <ul>
            {live.flags.map((f) => (
              <li key={f.studentId}>
                <div>
                  <strong>{f.name}</strong>
                  <span className="live-flags__index">{f.indexNumber}</span>
                </div>
                <div className="live-flags__reasons">
                  {f.flags.map((reason) => (
                    <span key={reason}>{FLAG_TEXT[reason]}</span>
                  ))}
                </div>
                <small>
                  {new Date(f.checkedInAt).toLocaleTimeString([], {
                    hour: "2-digit",
                    minute: "2-digit",
                  })}
                  {f.accuracyM !== null && ` · ±${Math.ceil(f.accuracyM)} m`}
                </small>
              </li>
            ))}
          </ul>
        ) : (
          <p className="live-flags__empty">
            {live ? "Nothing flagged so far." : "Waiting for the first update."}
          </p>
        )}
      </section>

      {finished && (
        <Card className="live-done">
          <div>
            <h2>Lecture finished</h2>
            <p>
              {counts.text} checked in{live && live.flagged > 0 ? `, ${live.flagged} flagged` : ""}.
            </p>
          </div>
          <Button onClick={onNew}>Start another lecture</Button>
        </Card>
      )}

      <Modal
        open={confirm === "close"}
        onClose={() => setConfirm(null)}
        title="Close check-in now?"
        description="Students who haven't checked in can't any more; you can still mark them by hand. The quiz carries on."
        actions={
          <>
            <Button variant="secondary" onClick={() => setConfirm(null)}>
              Keep open
            </Button>
            <Button
              variant="danger"
              loading={busy === "close"}
              onClick={() =>
                void act("close", async () => {
                  const closed = await closeLectureSession(session.id);
                  setLive((l) =>
                    l ? { ...l, status: closed.status, closesAt: closed.closesAt } : l,
                  );
                })
              }
            >
              Close check-in
            </Button>
          </>
        }
      />
      <Modal
        open={confirm === "finish"}
        onClose={() => setConfirm(null)}
        title="End this lecture?"
        description="Check-in closes and the quiz ends, so students can't check in or answer any more. Attendance is saved, and you can still mark students by hand and release the answers."
        actions={
          <>
            <Button variant="secondary" onClick={() => setConfirm(null)}>
              Keep going
            </Button>
            <Button
              variant="danger"
              loading={busy === "finish"}
              onClick={() =>
                void act("finish", async () => {
                  if (status === "open") {
                    const closed = await closeLectureSession(session.id);
                    setLive((l) =>
                      l ? { ...l, status: closed.status, closesAt: closed.closesAt } : l,
                    );
                  }
                  if (runId && quiz?.status !== "ended") applyRun(await endRun(runId));
                  showToast("Lecture ended. Attendance is saved.");
                })
              }
            >
              End lecture
            </Button>
          </>
        }
      />
      <Modal
        open={confirm === "end"}
        onClose={() => setConfirm(null)}
        title="End the quiz?"
        description="Students can't answer any more (answers already sent in the next 15 seconds still count). This can't be undone."
        actions={
          <>
            <Button variant="secondary" onClick={() => setConfirm(null)}>
              Keep going
            </Button>
            <Button
              variant="danger"
              loading={busy === "end"}
              {...clickAttr("run.end")}
              onClick={() =>
                runId &&
                void act("end", async () => {
                  applyRun(await endRun(runId));
                  track("lecturer.run_ended");
                })
              }
            >
              End quiz
            </Button>
          </>
        }
      />
      {projecting && (
        <ProjectorView
          code={code}
          checkInOpen={status === "open"}
          quiz={quiz}
          onClose={() => setProjecting(false)}
        />
      )}
    </section>
  );
}

/**
 * F84: a QR of the check-in address with this code typed in. Scanning it opens ClassQuiz ready to check in; the
 * student still types their index number and the server still checks the room. It changes with the code.
 */
function CodeQr({ code }: { code: string }) {
  const qr = useMemo(() => generate(checkInLink(window.location.origin, code)), [code]);
  return (
    <svg
      className="live-code__qr"
      viewBox={`-4 -4 ${qr.size + 8} ${qr.size + 8}`}
      role="img"
      aria-label={`QR code to check in with code ${code.split("").join(" ")}`}
      shapeRendering="crispEdges"
    >
      {/* dark modules on a white quiet zone: inverted codes fail on some scanners */}
      <rect x={-4} y={-4} width={qr.size + 8} height={qr.size + 8} fill="#ffffff" />
      <path d={toSvgPath(qr)} fill="#000000" />
    </svg>
  );
}
