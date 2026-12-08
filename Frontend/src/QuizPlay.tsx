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
import {
  AnswerQueue,
  flushAnswers,
  getLap,
  getPlayState,
  getResult,
  getReview,
  lapToPlay,
  letterFor,
  openPlayEvents,
  playProblem,
  resumeIndex,
  type PlayProblem,
} from "./api/play";
import { ApiError } from "./api/client";
import type {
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

function QuestionScreen({
  question,
  lap,
  questionIndex,
  totalLaps,
  totalQuestions,
  offline,
  sync,
  onAnswer,
}: {
  question: ServedQuestion;
  lap: number;
  questionIndex: number;
  totalLaps: number;
  totalQuestions: number;
  offline: boolean;
  sync: Sync;
  onAnswer: (option: number | null, elapsedMs: number) => void;
}) {
  const [seconds, setSeconds] = useState(question.seconds);
  const [selected, setSelected] = useState<number | null>(null);
  const [timedOut, setTimedOut] = useState(false);
  const resolved = useRef(false);
  const shownAt = useRef(performance.now());
  const timeout = useRef<number | null>(null);

  useEffect(() => {
    const interval = window.setInterval(
      () =>
        setSeconds((current) => {
          if (current <= 1) {
            window.clearInterval(interval);
            if (!resolved.current) {
              resolved.current = true;
              setTimedOut(true);
              const elapsed = Math.round(performance.now() - shownAt.current);
              timeout.current = window.setTimeout(() => onAnswer(null, elapsed), 1500);
            }
            return 0;
          }
          return current - 1;
        }),
      1000,
    );
    return () => {
      window.clearInterval(interval);
      if (timeout.current) window.clearTimeout(timeout.current);
    };
  }, [onAnswer]);

  const choose = (index: number) => {
    if (resolved.current) return;
    resolved.current = true;
    setSelected(index);
    const elapsed = Math.round(performance.now() - shownAt.current);
    timeout.current = window.setTimeout(() => onAnswer(index, elapsed), 400);
  };

  return (
    <StudentLayout offline={offline}>
      <div className="question-screen">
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
              <p>No answer recorded. Moving on…</p>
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
                    state={
                      selected === index ? "selected" : selected !== null ? "disabled" : "default"
                    }
                  >
                    {option}
                  </OptionButton>
                  {selected === index && (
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

/**
 * One student's play of a quiz run: laps in the server's order, answers sent until acknowledged, lap unlocks and the
 * end of the run from the event stream (no polling).
 */
export default function QuizPlayFlow({
  runId,
  offline,
  onDone,
  onCheckIn,
}: {
  runId: string;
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

  const queue = useRef(new AnswerQueue());
  const flushing = useRef<Promise<boolean> | null>(null);
  const resendTimer = useRef<number | null>(null);
  const screenRef = useRef(screen);
  screenRef.current = screen;
  /** F41: per lap, each question answered (true) or timed out (false) on this device; lost on a reload. */
  const marks = useRef(new Map<number, boolean[]>());
  /** Laps finished on this device: the event state's `answeredLaps` only changes on the next event. */
  const finished = useRef(new Set<number>());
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
            if (ack) setRanking(ack.ranking);
          } catch (error) {
            // not_served answers were dropped from the queue: send the rest
            if (!(error instanceof ApiError && error.code === "not_served")) throw error;
          }
        }
        setSync("saved");
        return true;
      } catch (error) {
        const code = error instanceof ApiError ? error.code : undefined;
        if (code === "run_ended" || code === "not_checked_in" || code === "run_not_found") {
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

  const loadLap = useCallback(
    async (lap: number) => {
      // the current screen stays until the lap's questions are here: the student never sees it load (F40)
      try {
        const next = await getLap(runId, lap);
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
    getPlayState(runId)
      .then((first) => {
        if (!alive) return;
        setState(first);
        follow(first);
      })
      .catch((error) => alive && showProblem(error));
    return () => {
      alive = false;
    };
  }, [runId, follow, showProblem]);

  // lap unlocks, the end of the run and released answers arrive as events
  useEffect(() => {
    const stream = openPlayEvents(runId, {
      onEvent: (event) => setState(event.state),
      onConnection: setLive,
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

  const answer = useCallback(
    (option: number | null, elapsedMs: number) => {
      if (!served) return;
      const question = served.questions[index];
      if (!question) return;
      marks.current.set(served.lap, [...(marks.current.get(served.lap) ?? []), option !== null]);
      queue.current.add({
        questionId: question.id,
        option: option === null ? null : letterFor(option),
        elapsedMs,
      });
      void flush().catch(showProblem);
      if (index < served.questions.length - 1) setIndex(index + 1);
      else setScreen({ name: "saving" });
    },
    [served, index, flush, showProblem],
  );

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
          onAnswer={answer}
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
          live={live}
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
            <p>They're kept on this device and sent as soon as the connection is back.</p>
          </div>
        </StudentLayout>
      ) : (
        <BetweenLaps offline={offline} lap={served?.lap ?? 1} totalLaps={totalLaps} />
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
function BetweenLaps({
  offline,
  lap,
  totalLaps,
}: {
  offline: boolean;
  lap: number;
  totalLaps: number;
}) {
  const next = lap + 1;
  return (
    <StudentLayout offline={offline}>
      <div className="next-lap-screen">
        <span className="next-lap-icon">
          <Icon name="check" />
        </span>
        <span className="screen-kicker">{lap > 0 ? `Lap ${lap} complete` : "Get ready"}</span>
        <h1>
          {lap === 0
            ? "The quiz starts soon"
            : next <= totalLaps
              ? `Lap ${next} starts soon`
              : "Your results are next"}
        </h1>
        <p className="next-lap-note">
          {next <= totalLaps || lap === 0
            ? "It opens here on its own. Keep this page open."
            : "They show here in a moment."}
        </p>
      </div>
    </StudentLayout>
  );
}
