import { track, trackScreen } from "./observability/analytics";
import { useCallback, useEffect, useRef, useState } from "react";
import {
  Button,
  Card,
  CountdownRing,
  Icon,
  OptionButton,
  StepProgress,
} from "./components/Foundation";
import { StudentLayout } from "./StudentEntryFlow";
import AnswerBurst from "./components/AnswerBurst";
import { happyBuzz, tapBuzz, wrongBuzz } from "./components/haptics";
import { studentHaptics, studentSound } from "./api/student";
import { play } from "./components/sound";
import {
  AnswerQueue,
  CHOSEN_MS,
  flushAnswers,
  getPlayState,
  getResult,
  getReview,
  lapToPlay,
  letterFor,
  openPlayEvents,
  pickCelebration,
  playProblem,
  POPUP_MS,
  popupFor,
  revealFor,
  streakToShow,
  type Reveal,
  RESULT_WAIT_MS,
  resumeIndex,
  sendsResults,
  type Celebration,
  type PlayProblem,
  type Popup,
} from "./api/play";
import { ApiError } from "./api/client";
import { useResendOnReconnect } from "./offline/reconnect";
import { answerStore } from "./api/answerStore";
import { dropBundles, loadServedLap } from "./api/lapBundle";
import { STUDENT_CHANGED } from "./api/student";
import type { OptionLetter } from "./api/types";
import type {
  AnalyticsScreenName,
  PlayReviewQuestion,
  PlayState,
  RunRanking,
  ServedLap,
  ServedQuestion,
  StudentResult,
} from "./api/types";
import { downloadQuizSummary } from "./auth";
import {
  AnswerReviewScreen,
  FinalResultsScreen,
  LapRankingScreen,
  WaitingScreen,
} from "./StudentResults";
import "./quiz-play.css";

type Screen =
  | { name: "loading" }
  | { name: "question" }
  | { name: "saving" }
  | { name: "lap-ranking"; lap: number }
  | { name: "waiting"; lap: number }
  | { name: "results" }
  | { name: "review" }
  | { name: "problem"; problem: PlayProblem };

/** Wait before resending answers after a failed send. */
const RESEND_MS = 3_000;
/** Answers count for 15 s after a run ends; then the result is final. Re-read a little after that. */
const FINAL_RECHECK_MS = 16_000;

export function QuizHeader({
  lap,
  totalLaps,
  question,
  totalQuestions,
  seconds,
  secondsTotal,
}: {
  lap: number;
  totalLaps: number;
  question: number;
  totalQuestions: number;
  seconds: number;
  secondsTotal: number;
}) {
  const state = seconds === 0 ? "expired" : seconds <= 5 ? "low" : "normal";
  return (
    <header className="quiz-header">
      <div className="quiz-progress-copy">
        <span>
          Lap {lap} of {totalLaps}
        </span>
        <StepProgress current={question} total={totalQuestions} />
      </div>
      <div className={`dynamic-countdown is-${state}`}>
        <CountdownRing state={state} />
        <div className="dynamic-countdown-value">
          <strong>{seconds}</strong>
          <span>sec</span>
        </div>
        <span className="countdown-a11y">of {secondsTotal} seconds</span>
      </div>
    </header>
  );
}

type Sync = "saved" | "saving" | "retrying";

/** F87: what the quiz flow passes back about one answer: the server's reveal and the right-answer streak so far. */
type Outcome = Reveal & { streak: number | null };

const LETTERS: readonly OptionLetter[] = ["A", "B", "C", "D"];
/** A wrong answer's pop-up shows a little longer, so the right option can be read (the server allows for it). */
const WRONG_POPUP_MS = 1150;
/** How long "Time's up" (and the right answer, once known) stays before the next question. */
const TIMEOUT_MS = 1800;

/** F87: each option's look once an answer is chosen and, when known, the right letter is shown. */
function optionState(
  index: number,
  selected: number | null,
  right: OptionLetter | null,
): "default" | "selected" | "disabled" | "correct" | "incorrect" {
  const letter = LETTERS[index];
  if (right !== null && selected !== null) {
    if (letter === right) return "correct";
    if (index === selected) return "incorrect";
    return "disabled";
  }
  return selected === index ? "selected" : selected !== null ? "disabled" : "default";
}

function QuestionScreen({
  question,
  lap,
  questionIndex,
  totalLaps,
  totalQuestions,
  offline,
  sync,
  expectResults,
  onSubmit,
  onNext,
}: {
  question: ServedQuestion;
  lap: number;
  questionIndex: number;
  totalLaps: number;
  totalQuestions: number;
  offline: boolean;
  sync: Sync;
  /** False once the server has said this quiz sends no right/wrong: then nothing waits for one. */
  expectResults: boolean;
  /** Sends the answer at once; resolves with what the ack reveals (null when it has none). May never resolve. */
  onSubmit: (option: number | null, elapsedMs: number) => Promise<Outcome | null>;
  /** Moves on to the next question (or the end of the lap). */
  onNext: () => void;
}) {
  const [seconds, setSeconds] = useState(question.seconds);
  const [selected, setSelected] = useState<number | null>(null);
  const [timedOut, setTimedOut] = useState(false);
  const [popup, setPopup] = useState<{
    kind: "correct" | "wrong";
    celebration: Celebration;
    streak: number | null;
  } | null>(null);
  /** F87: the right letter once the server has told us (after an answer or a real timeout). */
  const [rightLetter, setRightLetter] = useState<OptionLetter | null>(null);
  const resolved = useRef(false);
  const shownAt = useRef(performance.now());
  const interval = useRef<number | null>(null);
  const timers = useRef<number[]>([]);
  const alive = useRef(true);
  const submit = useRef(onSubmit);
  submit.current = onSubmit;
  const next = useRef(onNext);
  next.current = onNext;

  const later = (fn: () => void, ms: number) => {
    timers.current.push(window.setTimeout(fn, ms));
  };

  useEffect(() => {
    alive.current = true;
    interval.current = window.setInterval(
      () =>
        setSeconds((current) => {
          if (current <= 1) {
            if (interval.current !== null) window.clearInterval(interval.current);
            if (!resolved.current) {
              resolved.current = true;
              setTimedOut(true);
              const elapsed = Math.round(performance.now() - shownAt.current);
              // F87: sent at once, so the right answer can show while "Time's up" is on screen; no vibration
              void submit.current(null, elapsed).then((outcome) => {
                if (alive.current && outcome?.correctOption) setRightLetter(outcome.correctOption);
              });
              later(() => next.current(), TIMEOUT_MS);
            }
            return 0;
          }
          return current - 1;
        }),
      1000,
    );
    return () => {
      alive.current = false;
      if (interval.current !== null) window.clearInterval(interval.current);
      timers.current.forEach((timer) => window.clearTimeout(timer));
      timers.current = [];
    };
  }, []);

  const choose = (index: number) => {
    if (resolved.current) return;
    resolved.current = true;
    if (interval.current !== null) window.clearInterval(interval.current);
    setSelected(index);
    tapBuzz(studentHaptics.get());
    const elapsed = Math.round(performance.now() - shownAt.current);
    const sentAt = performance.now();
    let settled = false;
    // whichever comes first decides: the answer's result, or the wait running out (slow or offline)
    const settle = (kind: Popup, outcome: Outcome | null) => {
      if (settled || !alive.current) return;
      settled = true;
      if (kind === "none") {
        later(() => next.current(), Math.max(0, CHOSEN_MS - (performance.now() - sentAt)));
        return;
      }
      // F87: the right option glows, a wrong pick shakes; game-show sounds and haptics, all under 1.2 s
      if (outcome?.correctOption) setRightLetter(outcome.correctOption);
      setPopup({ kind, celebration: pickCelebration(), streak: kind === "correct" ? (outcome?.streak ?? null) : null });
      if (kind === "correct") {
        happyBuzz(studentHaptics.get());
        play("correct", studentSound.get());
      } else {
        wrongBuzz(studentHaptics.get());
        play("wrong", studentSound.get());
      }
      // a wrong answer stays a little longer, so the right one can be read
      later(() => next.current(), kind === "wrong" && outcome?.correctOption ? WRONG_POPUP_MS : POPUP_MS);
    };
    later(() => settle("none", null), expectResults ? RESULT_WAIT_MS : CHOSEN_MS);
    void submit
      .current(index, elapsed)
      .then((outcome) => settle(popupFor(outcome ? outcome.correct : null, performance.now() - sentAt), outcome));
  };

  return (
    <StudentLayout offline={offline}>
      <div className="question-screen">
        <p className="visually-hidden" role="status">
          {popup ? (popup.kind === "correct" ? "Correct" : "Not correct") : ""}
        </p>
        {popup && (
          <AnswerBurst kind={popup.kind} celebration={popup.celebration} streak={popup.streak} />
        )}
        <QuizHeader
          lap={lap}
          totalLaps={totalLaps}
          question={questionIndex + 1}
          totalQuestions={totalQuestions}
          seconds={seconds}
          secondsTotal={question.seconds}
        />
        <div className="question-scroll-region">
          <div className="question-meta">
            <span>{question.topic ?? ""}</span>
            {/* saving is silent (F40); only answers that can't be sent right now are mentioned */}
            {sync === "retrying" && (
              <span className="sync-status" role="status">
                <strong>Kept, resending</strong>
              </span>
            )}
          </div>
          <Card className="question-card">
            <p>{question.text}</p>
          </Card>
          {timedOut ? (
            <div className="times-up" role="status">
              <span>◷</span>
              <strong>Time's up</strong>
              {rightLetter ? (
                <p className="times-up__answer">
                  The answer was <strong>{rightLetter}</strong>:{" "}
                  {question.options[LETTERS.indexOf(rightLetter)]}
                </p>
              ) : (
                <p>No answer recorded. Moving on…</p>
              )}
            </div>
          ) : (
            <div className="answer-options" aria-label="Answer options">
              {question.options.map((option, index) => (
                <div
                  className={`answer-option-wrapper ${selected === index ? "is-selected" : ""}`}
                  onClick={() => choose(index)}
                  key={index}
                >
                  <OptionButton
                    letter={letterFor(index)}
                    state={optionState(index, selected, rightLetter)}
                  >
                    {option}
                  </OptionButton>
                  {selected === index && rightLetter === null && (
                    <span className="option-check" aria-label="Selected">
                      <Icon name="check" size={20} />
                    </span>
                  )}
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
    </StudentLayout>
  );
}

/** F70: the screen names recorded; loading, saving and problem screens aren't. */
const SCREEN_VIEWS: Partial<Record<Screen["name"], AnalyticsScreenName>> = {
  question: "quiz/question",
  "lap-ranking": "quiz/ranking",
  waiting: "quiz/waiting",
  results: "quiz/results",
  review: "quiz/review",
};

/**
 * One student's play of a quiz run: laps in the server's order, answers sent until acknowledged, lap unlocks and the
 * end of the run from the event stream (no polling).
 */
export default function QuizPlayFlow({
  runId,
  studentId,
  offline,
  onDone,
  onCheckIn,
}: {
  runId: string;
  /** F82: whose unsent answers this device may keep and resend; empty keeps nothing. */
  studentId: string;
  offline: boolean;
  onDone: () => void;
  onCheckIn: () => void;
}) {
  const [screen, setScreen] = useState<Screen>({ name: "loading" });
  const [state, setState] = useState<PlayState | null>(null);
  const [served, setServed] = useState<ServedLap | null>(null);
  const [index, setIndex] = useState(0);
  const [sync, setSync] = useState<Sync>("saved");
  const [ranking, setRanking] = useState<RunRanking | null>(null);
  const [result, setResult] = useState<StudentResult | null>(null);
  const [review, setReview] = useState<PlayReviewQuestion[]>([]);
  const [live, setLive] = useState(true);
  const [resultCheck, setResultCheck] = useState(0);

  // F70: which part of the quiz is open (never which question or answer)
  useEffect(() => {
    const name = SCREEN_VIEWS[screen.name];
    if (name) trackScreen(name);
  }, [screen.name]);

  // F82: unsent answers are also kept on the device (IndexedDB), so a reload can still send them
  const queue = useRef(new AnswerQueue(answerStore(), { studentId, runId }));
  const flushing = useRef<Promise<boolean> | null>(null);
  const resendTimer = useRef<number | null>(null);
  const screenRef = useRef(screen);
  screenRef.current = screen;
  /** F41: per lap, each question answered (true) or timed out (false) on this device; lost on a reload. */
  const marks = useRef(new Map<number, boolean[]>());
  /** Laps finished on this device: the event state's `answeredLaps` only changes on the next event. */
  const finished = useRef(new Set<number>());
  /** F46: each sent answer's wait for its right/wrong, by question ID. */
  const waiters = useRef(new Map<string, (result: Reveal | null) => void>());
  /** F87: right answers in a row on this device (reset by a wrong answer or a timeout). */
  const streak = useRef(0);
  /** F46: true once an ack came without results (the lecturer has right/wrong off): nothing waits then. */
  const resultsOff = useRef(false);
  const withFinished = (s: PlayState): PlayState => ({
    ...s,
    answeredLaps: [...new Set([...s.answeredLaps, ...finished.current])],
  });

  const showProblem = useCallback((error: unknown) => {
    const problem = playProblem(error);
    if (problem.next === "results") setScreen({ name: "results" });
    else setScreen({ name: "problem", problem });
  }, []);

  /** Sends the queue once; true when it is empty afterwards. Failed sends retry on a timer. */
  const flush = useCallback((): Promise<boolean> => {
    if (flushing.current) return flushing.current;
    if (!queue.current.size) return Promise.resolve(true);
    setSync("saving");
    const run = (async () => {
      try {
        while (queue.current.size) {
          try {
            const ack = await flushAnswers(runId, queue.current);
            if (ack) {
              setRanking(ack.ranking);
              resultsOff.current = !sendsResults(ack);
              for (const id of ack.acknowledged) {
                waiters.current.get(id)?.(revealFor(ack, id));
                waiters.current.delete(id);
              }
            }
          } catch (error) {
            // not_served answers were dropped from the queue: send the rest
            if (!(error instanceof ApiError && error.code === "not_served")) throw error;
          }
        }
        setSync("saved");
        return true;
      } catch (error) {
        const code = error instanceof ApiError ? error.code : undefined;
        if (
          code === "run_ended" ||
          code === "not_checked_in" ||
          code === "run_not_found" ||
          code === STUDENT_CHANGED
        ) {
          // these answers can never be stored now
          queue.current.remove(queue.current.pending().map((i) => i.questionId));
          setSync("saved");
          throw error;
        }
        setSync("retrying");
        if (resendTimer.current === null) {
          resendTimer.current = window.setTimeout(() => {
            resendTimer.current = null;
            void flush().catch(showProblem);
          }, RESEND_MS);
        }
        return false;
      } finally {
        flushing.current = null;
      }
    })();
    flushing.current = run;
    return run;
  }, [runId, showProblem]);

  // F50: answers still queued go out as soon as the phone is back online or the student returns to the tab
  const resend = useCallback(() => {
    void flush().catch(showProblem);
  }, [flush, showProblem]);
  useResendOnReconnect(resend);

  useEffect(() => {
    if (screen.name === "results") track("quiz.results_seen");
  }, [screen.name]);

  const loadLap = useCallback(
    async (lap: number) => {
      // the current screen stays until the lap's questions are here: the student never sees it load (F40)
      try {
        // F86: opened from the locked bundle downloaded at check-in when there is one, else fetched
        const fetched = await loadServedLap(runId, lap);
        track("quiz.lap_loaded", { code: `lap${lap}` });
        // F87: a quick "go" when a lap opens with questions still to answer
        if (fetched.answeredQuestionIds.length < fetched.questions.length) play("lap", studentSound.get());
        // F82: answers still waiting on this device count as answered, so a reload never asks them again
        const waiting = queue.current.ids();
        const next = waiting.length
          ? {
              ...fetched,
              answeredQuestionIds: [...new Set([...fetched.answeredQuestionIds, ...waiting])],
            }
          : fetched;
        const at = resumeIndex(next);
        setServed(next);
        setIndex(at);
        setScreen(at < next.questions.length ? { name: "question" } : { name: "saving" });
      } catch (error) {
        const problem = playProblem(error);
        if (problem.next === "wait") setScreen({ name: "waiting", lap: lap - 1 });
        else showProblem(error);
      }
    },
    [runId, showProblem],
  );

  /** Where a state puts this student: the next lap to play, the wait for one, or the results. */
  const follow = useCallback(
    (latest: PlayState) => {
      const next = withFinished(latest);
      const lap = lapToPlay(next);
      if (lap !== null) void loadLap(lap);
      else if (next.status === "ended" || next.answeredLaps.length >= next.laps)
        setScreen({ name: "results" });
      else setScreen({ name: "waiting", lap: next.unlockedLap });
    },
    [loadLap],
  );

  // start: the state decides where to begin (lap 1 after check-in, or where a reload left off)
  useEffect(() => {
    let alive = true;
    void (async () => {
      // F82: answers a reload left unsent go out first; if they can't yet, they keep retrying in the background
      const restored = await queue.current.restore();
      if (!alive) return;
      if (restored.length) void flush().catch(() => {});
      try {
        const first = await getPlayState(runId);
        if (!alive) return;
        setState(first);
        follow(first);
      } catch (error) {
        if (alive) showProblem(error);
      }
    })();
    return () => {
      alive = false;
    };
  }, [runId, follow, flush, showProblem]);

  // lap unlocks, the end of the run and released answers arrive as events
  useEffect(() => {
    const stream = openPlayEvents(runId, {
      onEvent: (event) => setState(event.state),
      onConnection: (on) => {
        setLive(on);
        if (!on) track("stream.reconnect", { code: "quiz" });
      },
      onFatal: showProblem,
    });
    return () => stream.close();
  }, [runId, showProblem]);

  useEffect(
    () => () => {
      if (resendTimer.current !== null) window.clearTimeout(resendTimer.current);
    },
    [],
  );

  // F86: the locked laps are dropped when the quiz ends and when this screen closes
  useEffect(() => {
    if (state?.status === "ended") dropBundles(runId);
  }, [state?.status, runId]);
  useEffect(() => () => dropBundles(runId), [runId]);

  // react to the run's state while waiting, and to its end anywhere
  useEffect(() => {
    if (!state) return;
    const current = screenRef.current.name;
    if (
      state.status === "ended" &&
      (current === "question" || current === "waiting" || current === "lap-ranking")
    ) {
      void flush()
        .catch(() => undefined)
        .finally(() => setScreen({ name: "results" }));
      return;
    }
    if (current === "waiting" && lapToPlay(withFinished(state)) !== null) follow(state);
  }, [state, flush, follow]);

  // the end of a lap: every answer stored, then the ranking or the results
  useEffect(() => {
    if (screen.name !== "saving" || !served) return;
    let alive = true;
    void flush()
      .then((empty) => {
        if (!alive || !empty) return;
        finished.current.add(served.lap);
        const laps = state?.laps ?? served.lap;
        setScreen(
          served.lap < laps ? { name: "lap-ranking", lap: served.lap } : { name: "results" },
        );
      })
      .catch((error) => alive && showProblem(error));
    return () => {
      alive = false;
    };
  }, [screen.name, served, state?.laps, flush, showProblem, sync]);

  // F82: once every answer is stored and the results show, nothing of this run stays on the device
  useEffect(() => {
    if (screen.name === "results" && sync === "saved" && !queue.current.size) {
      void answerStore().clearRun({ studentId, runId });
    }
  }, [screen.name, sync, runId, studentId]);

  // the results: loaded on arrival, and again when the run ends or answers are released
  useEffect(() => {
    if (screen.name !== "results") return;
    let alive = true;
    getResult(runId)
      .then((r) => alive && setResult(r))
      .catch((error) => alive && showProblem(error));
    return () => {
      alive = false;
    };
  }, [screen.name, runId, state?.status, state?.answersReleased, showProblem, resultCheck]);

  // after the end, answers are still accepted for a short grace, so the result turns final a little later: re-read
  const provisionalAfterEnd =
    screen.name === "results" && state?.status === "ended" && result?.status === "provisional";
  useEffect(() => {
    if (!provisionalAfterEnd) return;
    const timer = window.setTimeout(() => setResultCheck((n) => n + 1), FINAL_RECHECK_MS);
    return () => window.clearTimeout(timer);
  }, [provisionalAfterEnd, resultCheck]);

  /** Queues the answer and sends it at once. Resolves with its right/wrong when the ack carries one. */
  const submitAnswer = useCallback(
    (option: number | null, elapsedMs: number): Promise<Outcome | null> => {
      const question = served?.questions[index];
      if (!served || !question) return Promise.resolve(null);
      marks.current.set(served.lap, [...(marks.current.get(served.lap) ?? []), option !== null]);
      queue.current.add({
        questionId: question.id,
        option: option === null ? null : letterFor(option),
        elapsedMs,
      });
      const result = new Promise<Outcome | null>((resolve) => {
        waiters.current.set(question.id, (reveal) => {
          if (!reveal) return resolve(null);
          streak.current = reveal.correct ? streak.current + 1 : 0;
          resolve({ ...reveal, streak: streakToShow(streak.current) });
        });
      });
      void flush().catch(showProblem);
      return result;
    },
    [served, index, flush, showProblem],
  );

  const nextQuestion = useCallback(() => {
    if (!served) return;
    if (index < served.questions.length - 1) setIndex(index + 1);
    else setScreen({ name: "saving" });
  }, [served, index]);

  const afterRanking = useCallback(() => {
    if (state) follow(state);
    else setScreen({ name: "waiting", lap: served?.lap ?? 1 });
  }, [state, follow, served?.lap]);

  async function openReview() {
    try {
      setReview(await getReview(runId));
      setScreen({ name: "review" });
    } catch (error) {
      showProblem(error);
    }
  }

  function done() {
    if (result?.own) {
      downloadQuizSummary({
        title: result.title,
        completedAt: result.completedAt
          ? new Date(result.completedAt).toLocaleDateString()
          : new Date().toLocaleDateString(),
        score: `${result.own.correct}/${result.own.total}`,
        rank: `#${result.own.rank}`,
        topics: result.topics.map((t) => t.topic),
      });
    }
    onDone();
  }

  const totalLaps = state?.laps ?? 1;

  switch (screen.name) {
    case "question": {
      const question = served?.questions[index];
      if (!served || !question) return null;
      return (
        <QuestionScreen
          key={question.id}
          question={question}
          lap={served.lap}
          questionIndex={index}
          totalLaps={totalLaps}
          totalQuestions={served.questions.length}
          offline={offline}
          sync={sync}
          // offline, or with answers waiting to be resent, no result can come in time: don't wait for one
          expectResults={!resultsOff.current && !offline && sync !== "retrying"}
          onSubmit={submitAnswer}
          onNext={nextQuestion}
        />
      );
    }
    case "lap-ranking":
      return (
        <LapRankingScreen
          lap={screen.lap}
          snapshot={ranking}
          offline={offline}
          nextUnlocked={(state?.unlockedLap ?? 0) > screen.lap}
          onCountdownComplete={afterRanking}
        />
      );
    case "waiting": {
      // F41: the waiting room; the answered/missed dots only when this device saw the whole lap
      const lapMarks = marks.current.get(screen.lap) ?? null;
      const servedCount = served?.lap === screen.lap ? served.questions.length : null;
      return (
        <WaitingScreen
          offline={offline}
          lap={screen.lap}
          totalLaps={totalLaps}
          snapshot={ranking}
          answered={
            lapMarks && servedCount !== null && lapMarks.length === servedCount ? lapMarks : null
          }
        />
      );
    }
    case "saving":
      // the answers are being stored: shown as the lap's end, unless they really can't be sent
      return sync === "retrying" ? (
        <StudentLayout offline={offline}>
          <div className="system-state" role="status">
            <span className="system-state-icon">
              <Icon name="wifiOff" />
            </span>
            <h1>Your answers are safe</h1>
            <p>
              {queue.current.persistent
                ? "They're kept on this device and sent as soon as the connection is back."
                : "Keep this page open. They're sent as soon as the connection is back."}
            </p>
          </div>
        </StudentLayout>
      ) : (
        <BetweenLaps offline={offline} lap={served?.lap ?? 1} />
      );
    case "results":
      return (
        <FinalResultsScreen
          result={result}
          offline={offline}
          onReview={() => void openReview()}
          onDone={done}
        />
      );
    case "review":
      return (
        <AnswerReviewScreen
          questions={review}
          offline={offline}
          result={result}
          onBack={() => setScreen({ name: "results" })}
        />
      );
    case "problem":
      return (
        <StudentLayout
          offline={offline}
          action={
            screen.problem.next === "check-in" ? (
              <Button onClick={onCheckIn}>Back to check-in</Button>
            ) : (
              <Button
                onClick={() => {
                  setScreen({ name: "loading" });
                  getPlayState(runId)
                    .then((next) => {
                      setState(next);
                      follow(next);
                    })
                    .catch(showProblem);
                }}
              >
                <Icon name="refresh" />
                Try again
              </Button>
            )
          }
        >
          <div className="system-state" role="alert">
            <span className="system-state-icon is-error">
              <Icon name="warning" />
            </span>
            <h1>{screen.problem.title}</h1>
            <p>{screen.problem.message}</p>
          </div>
        </StudentLayout>
      );
    default:
      // opening the quiz: nothing to read for the moment it takes (F40)
      return (
        <StudentLayout offline={offline}>
          <div className="quiz-opening" role="status">
            <span className="visually-hidden">Opening the quiz</span>
          </div>
        </StudentLayout>
      );
  }
}

/** The end of a lap and the calm wait for the next one; the next lap replaces it as soon as it opens. */
function BetweenLaps({ offline, lap }: { offline: boolean; lap: number }) {
  // only while the lap's answers save (F42): "Lap N+1 starts soon" is said once, on the waiting room
  return (
    <StudentLayout offline={offline}>
      <div className="next-lap-screen">
        <span className="next-lap-icon">
          <Icon name="check" />
        </span>
        <h1>{`Lap ${lap} complete`}</h1>
      </div>
    </StudentLayout>
  );
}
