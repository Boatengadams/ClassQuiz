import { useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import {
  Button,
  Card,
  CountdownRing,
  Icon,
  OptionButton,
  ProgressBar,
  StatusBadge,
  StepProgress,
} from "./components/Foundation";
import { StudentLayout } from "./StudentEntryFlow";
import { mockQuizData, type MockQuestion } from "./data/mockQuizData";
import {
  AnswerReviewScreen,
  FinalResultsScreen,
  LapRankingScreen,
  type ResultsSettings,
} from "./StudentResults";
import "./quiz-play.css";

type Answer = {
  questionId: string;
  option: number | null;
};

type PlayScreen = "question" | "waiting-next" | "lap-ranking" | "final-results" | "review";
type NextLapState = "downloading" | "waiting" | "ready";

export type QuizPlaySettings = {
  offline: boolean;
  slowUpload: boolean;
  nextLapNotReady: boolean;
  secondsPerQuestion: 10 | 20;
};

function ClockIcon() {
  return (
    <svg className="icon" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <circle cx="12" cy="12" r="9" />
      <path d="M12 7v5l3 2" />
    </svg>
  );
}

function DynamicCountdown({ seconds, total }: { seconds: number; total: number }) {
  const state = seconds === 0 ? "expired" : seconds <= 5 ? "low" : "normal";
  return (
    <div className={`dynamic-countdown is-${state}`}>
      <CountdownRing state={state} />
      <div className="dynamic-countdown-value">
        <strong>{seconds}</strong>
        <span>sec</span>
      </div>
      <span className="countdown-a11y">of {total} seconds</span>
    </div>
  );
}

export function QuizHeader({
  lap,
  totalLaps,
  question,
  totalQuestions,
  seconds,
  secondsTotal,
  showSharedTimeHint,
}: {
  lap: number;
  totalLaps: number;
  question: number;
  totalQuestions: number;
  seconds: number;
  secondsTotal: number;
  showSharedTimeHint: boolean;
}) {
  const low = seconds > 0 && seconds <= 5;
  return (
    <header className="quiz-header">
      <div className="quiz-progress-copy">
        <span>Lap {lap} of {totalLaps}</span>
        <StepProgress current={question} total={totalQuestions} />
      </div>
      <DynamicCountdown seconds={seconds} total={secondsTotal} />
      {showSharedTimeHint && <p className="shared-time-hint"><ClockIcon />Same time for everyone</p>}
      {low && <p className="low-time-message" role="status"><ClockIcon />Hurry, {seconds} seconds left</p>}
    </header>
  );
}

export function SyncStatus({
  offline,
  slowUpload,
  pendingAnswers,
}: {
  offline: boolean;
  slowUpload: boolean;
  pendingAnswers: number;
}) {
  const title = offline ? "Saved on this phone" : slowUpload ? "Saving" : "Synced";
  return (
    <div className={`sync-status ${offline ? "is-offline" : slowUpload ? "is-saving" : "is-synced"}`} aria-live="polite">
      <StatusBadge status={offline ? "Offline" : slowUpload ? "Live" : "Complete"} />
      <span className="sync-icon"><Icon name={offline ? "wifiOff" : slowUpload ? "refresh" : "check"} size={16} /></span>
      <span>
        <strong>{title}</strong>
        {offline && pendingAnswers >= 2 && <small>2 answers waiting to send</small>}
        {!offline && slowUpload && <small>Sending securely</small>}
      </span>
    </div>
  );
}

function BackToast({ onClose }: { onClose: () => void }) {
  useEffect(() => {
    const timer = window.setTimeout(onClose, 2600);
    return () => window.clearTimeout(timer);
  }, [onClose]);
  return (
    <div className="toast back-toast" role="status">
      <span className="toast-check"><Icon name="info" size={18} /></span>
      <span><strong>Back is turned off</strong><small>Back is turned off during the quiz.</small></span>
      <button aria-label="Close message" onClick={onClose}><Icon name="close" /></button>
    </div>
  );
}

export function QuestionScreen({
  questionData,
  lap,
  questionNumber,
  settings,
  pendingAnswers,
  onAnswer,
}: {
  questionData: MockQuestion;
  lap: number;
  questionNumber: number;
  settings: QuizPlaySettings;
  pendingAnswers: number;
  onAnswer: (answer: number | null) => void;
}) {
  const [seconds, setSeconds] = useState<number>(settings.secondsPerQuestion);
  const [selected, setSelected] = useState<number | null>(null);
  const [timedOut, setTimedOut] = useState(false);
  const [showBackToast, setShowBackToast] = useState(false);
  const resolvedRef = useRef(false);
  const answerTimeoutRef = useRef<number | null>(null);

  const closeBackToast = useCallback(() => setShowBackToast(false), []);

  useEffect(() => {
    window.history.pushState({ quizFocus: true }, "");
    const blockBack = () => {
      window.history.pushState({ quizFocus: true }, "");
      setShowBackToast(true);
    };
    window.addEventListener("popstate", blockBack);
    return () => window.removeEventListener("popstate", blockBack);
  }, []);

  useEffect(() => {
    const interval = window.setInterval(() => {
      setSeconds((current) => {
        if (current <= 1) {
          window.clearInterval(interval);
          if (!resolvedRef.current) {
            resolvedRef.current = true;
            setTimedOut(true);
            answerTimeoutRef.current = window.setTimeout(() => onAnswer(null), 1500);
          }
          return 0;
        }
        return current - 1;
      });
    }, 1000);
    return () => {
      window.clearInterval(interval);
      if (answerTimeoutRef.current) window.clearTimeout(answerTimeoutRef.current);
    };
  }, [onAnswer]);

  function chooseOption(index: number) {
    if (resolvedRef.current) return;
    resolvedRef.current = true;
    setSelected(index);
    answerTimeoutRef.current = window.setTimeout(() => onAnswer(index), 400);
  }

  return (
    <StudentLayout offline={settings.offline}>
      <div className="question-screen">
        <QuizHeader
          lap={lap + 1}
          totalLaps={mockQuizData.length}
          question={questionNumber + 1}
          totalQuestions={mockQuizData[lap].questions.length}
          seconds={seconds}
          secondsTotal={settings.secondsPerQuestion}
          showSharedTimeHint={lap === 0 && questionNumber === 0}
        />
        <div className="question-scroll-region">
          <div className="question-meta">
            <span>{questionData.topic}</span>
            <SyncStatus offline={settings.offline} slowUpload={settings.slowUpload} pendingAnswers={pendingAnswers} />
          </div>
          <Card className="question-card">
            <p>{questionData.text}</p>
          </Card>
          {timedOut ? (
            <div className="times-up" role="status">
              <span><ClockIcon /></span>
              <strong>Time’s up</strong>
              <p>No answer recorded. Moving on…</p>
            </div>
          ) : (
            <div className="answer-options" aria-label="Answer options">
              {questionData.options.map((option, index) => (
                <div className={`answer-option-wrapper ${selected === index ? "is-selected" : ""}`} onClick={() => chooseOption(index)} key={option}>
                  <OptionButton
                    letter={(["A", "B", "C", "D"] as const)[index]}
                    state={selected === index ? "selected" : selected !== null ? "disabled" : "default"}
                  >
                    {option}
                  </OptionButton>
                  {selected === index && <span className="option-check" aria-label="Selected"><Icon name="check" size={20} /></span>}
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
      {showBackToast && <BackToast onClose={closeBackToast} />}
    </StudentLayout>
  );
}

function NextLapFallbackSheet({
  open,
  onClose,
  onConfirm,
}: {
  open: boolean;
  onClose: () => void;
  onConfirm: () => void;
}) {
  const [code, setCode] = useState("");
  if (!open) return null;
  return (
    <div className="student-overlay sheet-position" role="presentation" onMouseDown={onClose}>
      <div className="student-sheet next-lap-sheet" role="dialog" aria-modal="true" aria-labelledby="next-fallback-title" onMouseDown={(event) => event.stopPropagation()}>
        <span className="sheet-grabber" />
        <h2 id="next-fallback-title">Enter fallback code</h2>
        <p>Use the code shown by your host to prepare the next lap.</p>
        <label className="student-code-input">
          <span>Fallback code</span>
          <input value={code} onChange={(event) => setCode(event.currentTarget.value.toUpperCase())} placeholder="Enter code" maxLength={12} />
        </label>
        <Button onClick={onConfirm} disabled={!code.trim()}>Confirm code</Button>
        <Button variant="ghost" onClick={onClose}>Cancel</Button>
      </div>
    </div>
  );
}

export function WaitingForNextLapScreen({
  settings,
  onReady,
}: {
  settings: QuizPlaySettings;
  onReady: () => void;
}) {
  const [state, setState] = useState<NextLapState>("downloading");
  const [progress, setProgress] = useState(0);
  const [retrySeconds, setRetrySeconds] = useState(5);
  const [sheetOpen, setSheetOpen] = useState(false);

  useEffect(() => {
    if (!settings.nextLapNotReady) {
      setState("ready");
      const readyTimer = window.setTimeout(onReady, 1200);
      return () => window.clearTimeout(readyTimer);
    }
    setState("downloading");
    setProgress(0);
    const downloadTimer = window.setInterval(() => {
      setProgress((current) => {
        const next = Math.min(100, current + 10);
        if (next === 100) {
          window.clearInterval(downloadTimer);
          setState("waiting");
          setRetrySeconds(5);
        }
        return next;
      });
    }, 180);
    return () => window.clearInterval(downloadTimer);
  }, [settings.nextLapNotReady, onReady]);

  useEffect(() => {
    if (state !== "waiting") return;
    const retryTimer = window.setInterval(() => {
      setRetrySeconds((current) => current <= 1 ? 5 : current - 1);
    }, 1000);
    return () => window.clearInterval(retryTimer);
  }, [state]);

  return (
    <StudentLayout offline={settings.offline}>
      <div className="next-lap-screen">
        <span className="next-lap-icon"><Icon name={state === "ready" ? "check" : "refresh"} /></span>
        <span className="screen-kicker">Lap 1 complete</span>
        <h1>Waiting for the next lap</h1>
        {state === "downloading" && (
          <Card className="next-lap-status">
            <strong>Downloading next lap</strong>
            <p>Preparing the next questions for offline play.</p>
            <ProgressBar value={progress} label="Lap 2" />
          </Card>
        )}
        {state === "waiting" && (
          <Card className="next-lap-status">
            <strong>Waiting for the unlock key</strong>
            <p><Icon name="refresh" size={16} />Retrying in {retrySeconds} seconds</p>
            <small>The host will unlock the next lap.</small>
          </Card>
        )}
        {state === "ready" && (
          <Card className="next-lap-status is-ready">
            <strong><Icon name="check" size={18} />Lap 2 ready</strong>
            <p>Continuing automatically…</p>
          </Card>
        )}
        <Button variant="ghost" onClick={() => setSheetOpen(true)}>Can’t connect? Enter fallback code</Button>
      </div>
      <NextLapFallbackSheet open={sheetOpen} onClose={() => setSheetOpen(false)} onConfirm={() => { setSheetOpen(false); setState("ready"); window.setTimeout(onReady, 700); }} />
    </StudentLayout>
  );
}

export default function QuizPlayFlow({ settings, resultsSettings, onDone }: { settings: QuizPlaySettings; resultsSettings: ResultsSettings; onDone: () => void }) {
  const [screen, setScreen] = useState<PlayScreen>("question");
  const [lapIndex, setLapIndex] = useState(0);
  const [questionIndex, setQuestionIndex] = useState(0);
  const [answers, setAnswers] = useState<Answer[]>([]);

  const handleAnswer = useCallback((option: number | null) => {
    const question = mockQuizData[lapIndex].questions[questionIndex];
    setAnswers((current) => [...current, { questionId: question.id, option }]);
    const lastQuestion = questionIndex === mockQuizData[lapIndex].questions.length - 1;
    const lastLap = lapIndex === mockQuizData.length - 1;
    if (!lastQuestion) {
      setQuestionIndex((current) => current + 1);
    } else if (lastLap) {
      setScreen("final-results");
    } else {
      setScreen("lap-ranking");
    }
  }, [lapIndex, questionIndex, settings.nextLapNotReady]);

  function startNextLap() {
    setLapIndex((current) => current + 1);
    setQuestionIndex(0);
    setScreen("question");
  }

  let content: ReactNode;
  if (screen === "question") {
    content = (
      <QuestionScreen
        key={mockQuizData[lapIndex].questions[questionIndex].id}
        questionData={mockQuizData[lapIndex].questions[questionIndex]}
        lap={lapIndex}
        questionNumber={questionIndex}
        settings={settings}
        pendingAnswers={answers.filter((answer) => answer.option !== null).length}
        onAnswer={handleAnswer}
      />
    );
  } else if (screen === "waiting-next") {
    content = <WaitingForNextLapScreen settings={settings} onReady={startNextLap} />;
  } else if (screen === "lap-ranking") {
    content = <LapRankingScreen lap={lapIndex} settings={resultsSettings} onCountdownComplete={() => settings.nextLapNotReady ? setScreen("waiting-next") : startNextLap()} />;
  } else if (screen === "final-results") {
    content = <FinalResultsScreen settings={resultsSettings} onReview={() => setScreen("review")} onDone={onDone} />;
  } else {
    content = <AnswerReviewScreen settings={resultsSettings} />;
  }
  return content;
}
