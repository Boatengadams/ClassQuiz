import { useEffect, useRef, useState, type FormEvent, type ReactNode } from "react";
import {
  Button,
  Icon,
  OfflineBanner,
  TextInput,
} from "./components/Foundation";
import QuizPlayFlow from "./QuizPlay";
import ClassQuizLogo from "./components/ClassQuizLogo";
import GoogleLogo from "./components/GoogleLogo";
import UserProfileDialog from "./components/UserProfileDialog";
import {
  clearStoredUser,
  downloadQuizSummary,
  getStoredUser,
  getStudentQuizHistory,
  getUserInitials,
  recordStudentQuiz,
  storeUser,
  type StudentQuizRecord,
} from "./auth";
import "./student-flow.css";

type Screen = "loading" | "landing" | "join" | "waiting" | "quiz";
type DownloadState = "downloading" | "ready" | "failed";

type PrototypeFlags = {
  offline: boolean;
  cached: boolean;
  sessionEnded: boolean;
  connectionError: boolean;
  downloadFailed: boolean;
  slowUpload: boolean;
  nextLapNotReady: boolean;
  secondsPerQuestion: 10 | 20;
  rankingUpdating: boolean;
  tiedRank: boolean;
  ownRankOutsideTopTen: boolean;
  noRankingYet: boolean;
  finalResultsState: "provisional" | "final" | "updated" | "waiting";
  answersReleased: boolean;
  explanationState: "available" | "loading" | "unavailable" | "error";
  nicknameTaken: boolean;
  hostStartedQuiz: boolean;
};

const initialFlags: PrototypeFlags = {
  offline: false,
  cached: false,
  sessionEnded: false,
  connectionError: false,
  downloadFailed: false,
  slowUpload: false,
  nextLapNotReady: false,
  secondsPerQuestion: 20,
  rankingUpdating: false,
  tiedRank: false,
  ownRankOutsideTopTen: false,
  noRankingYet: false,
  finalResultsState: "final",
  answersReleased: false,
  explanationState: "available",
  nicknameTaken: false,
  hostStartedQuiz: false,
};

export function StudentLayout({
  children,
  offline = false,
  action,
  profileAccess = false,
}: {
  children: ReactNode;
  offline?: boolean;
  action?: ReactNode;
  profileAccess?: boolean;
}) {
  const [profileUser, setProfileUser] = useState(getStoredUser);
  const [profileOpen, setProfileOpen] = useState(false);

  return (
    <div className={`student-layout ${profileAccess && profileUser ? "has-profile-access" : ""}`}>
      {offline && <div className="student-offline"><OfflineBanner /></div>}
      {profileAccess && profileUser && (
        <button className="student-floating-profile" onClick={() => setProfileOpen(true)} aria-label={`Open ${profileUser.name}'s settings`}>
          <span>{getUserInitials(profileUser.name)}</span>
        </button>
      )}
      <main className="student-column">
        <div className="student-content">{children}</div>
        {action && <div className="student-action">{action}</div>}
      </main>
      {profileOpen && profileUser && <UserProfileDialog user={profileUser} onUpdate={(updated) => { storeUser(updated); setProfileUser(updated); setProfileOpen(false); }} onClose={() => setProfileOpen(false)} onSignOut={() => { clearStoredUser(); setProfileUser(null); setProfileOpen(false); }} />}
    </div>
  );
}

export function LoadingScreen({
  cached: _cached,
  offline: _offline,
}: {
  cached: boolean;
  offline: boolean;
}) {
  return (
    <StudentLayout>
      <div className="loading-screen" aria-live="polite">
        <div className="splash-logo-stage" aria-hidden="true">
          <span className="splash-orbit"><i /><i /></span>
          <span className="app-mark splash-app-mark"><ClassQuizLogo /></span>
          <span className="splash-pulse" />
        </div>
        <h1 className="splash-app-name" aria-label="Class Quiz">
          <span aria-hidden="true">{"Class Quiz".split("").map((letter, index) => <span style={{ animationDelay: `${index * 70}ms` }} key={`${letter}-${index}`}>{letter === " " ? "\u00A0" : letter}</span>)}</span>
        </h1>
      </div>
    </StudentLayout>
  );
}

function StudentPinInput({
  value,
  onChange,
  error,
}: {
  value: string;
  onChange: (value: string) => void;
  error?: string;
}) {
  const inputRef = useRef<HTMLInputElement>(null);
  return (
    <label className={`student-pin ${error ? "has-error" : ""}`}>
      <span>Quiz PIN</span>
      <div className="student-pin-boxes" aria-hidden="true">
        {Array.from({ length: 6 }, (_, index) => (
          <span key={index} className={`${value[index] ? "is-filled" : ""} ${value.length < 6 && index === value.length ? "is-current" : ""}`}>{value[index] ?? ""}</span>
        ))}
      </div>
      <input
        ref={inputRef}
        aria-label="6-digit quiz PIN"
        aria-invalid={Boolean(error)}
        inputMode="numeric"
        autoComplete="one-time-code"
        maxLength={6}
        value={value}
        onChange={(event) => onChange(event.currentTarget.value.replace(/\D/g, "").slice(0, 6))}
        onFocus={() => inputRef.current?.parentElement?.classList.add("is-focus")}
        onBlur={() => inputRef.current?.parentElement?.classList.remove("is-focus")}
      />
      {error && <small><Icon name="warning" size={16} />{error}</small>}
    </label>
  );
}

function AccountChoiceDialog({ onClose }: { onClose: () => void }) {
  const [googleLoading, setGoogleLoading] = useState(false);
  function continueWithGoogle() {
    setGoogleLoading(true);
    window.setTimeout(() => {
      storeUser({ name: "Google User", email: "user@gmail.com", provider: "google" });
      window.location.href = "/";
    }, 700);
  }
  return (
    <div className="student-overlay" role="presentation" onMouseDown={onClose}>
      <div className="account-choice-dialog" role="dialog" aria-modal="true" aria-labelledby="account-choice-title" onMouseDown={(event) => event.stopPropagation()}>
        <span className="app-mark"><ClassQuizLogo /></span>
        <div><span className="screen-kicker">Class Quiz</span><h2 id="account-choice-title">One account for every quiz</h2><p>Join, review and create quizzes from one place.</p></div>
        <Button variant="secondary" visualState={googleLoading ? "loading" : "default"} onClick={continueWithGoogle} disabled={googleLoading}><GoogleLogo />{googleLoading ? "Continuing" : "Continue with Google"}</Button>
        <div className="account-choice-links">
          <button onClick={() => { window.location.href = "/signup"; }}>Create account</button>
          <button onClick={() => { window.location.href = "/login"; }}>Sign in</button>
          <button onClick={onClose}>Cancel</button>
        </div>
        <small>Your account works for both playing and creating.</small>
      </div>
    </div>
  );
}

export function LandingScreen({
  offline,
  onValidPin,
}: {
  offline: boolean;
  onValidPin: () => void;
}) {
  const [pin, setPin] = useState("");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<"not-found" | "ended" | null>(null);
  const [accountChoiceOpen, setAccountChoiceOpen] = useState(false);
  const [user, setUser] = useState(getStoredUser);
  const [profileOpen, setProfileOpen] = useState(false);
  const [history] = useState(getStudentQuizHistory);
  const [showWelcome, setShowWelcome] = useState(Boolean(user));

  useEffect(() => {
    if (!showWelcome) return;
    const timer = window.setTimeout(() => setShowWelcome(false), 3200);
    return () => window.clearTimeout(timer);
  }, [showWelcome]);

  function submit(event: FormEvent) {
    event.preventDefault();
    if (pin.length !== 6) {
      setError("not-found");
      return;
    }
    setLoading(true);
    setError(null);
    window.setTimeout(() => {
      setLoading(false);
      if (pin === "123456" || pin === "654321") onValidPin();
      else if (pin === "000000") setError("ended");
      else setError("not-found");
    }, 650);
  }

  return (
    <StudentLayout offline={offline}>
      <div className="landing-header">
        <button className="landing-brand" aria-label="Class Quiz logo — double tap to celebrate"><span className="app-mark app-mark--small"><ClassQuizLogo /></span><strong>Class Quiz</strong></button>
        {user ? (
          <button className="landing-profile" onClick={() => setProfileOpen(true)} aria-label={`Open ${user.name}'s profile`}>
            <span>{getUserInitials(user.name)}</span>
          </button>
        ) : (
          <Button variant="ghost" onClick={() => { window.location.href = "/login"; }}>Sign in</Button>
        )}
      </div>
      {showWelcome && user && <div className="welcome-toast" role="status"><span>{getUserInitials(user.name)}</span><p><strong>Welcome back</strong><small>Your quizzes are ready.</small></p></div>}
      <div className="landing-content">
        <div className="landing-hero">
          <div><span className="screen-kicker">Live classroom quiz</span><h1>Ready to play?</h1><p>Enter your class PIN and join the challenge.</p><small className="hero-delight-hint">Double tap for a surprise</small></div>
          <div className="student-hero-art" aria-hidden="true"><span>?</span><i /><i /><i /></div>
        </div>
        <form className="landing-join-card" onSubmit={submit} noValidate>
          <div><span className="screen-kicker">Enter your class</span><h2>Join a quiz</h2><p>Use the six-digit PIN shared by your host.</p></div>
          <StudentPinInput value={pin} onChange={(value) => { setPin(value); setError(null); }} />
          {error && (
            <div className="landing-error" role="alert">
              <Icon name={error === "ended" ? "inbox" : "warning"} />
              <span><strong>{error === "ended" ? "Session ended" : "Session not found"}</strong><small>{error === "ended" ? "This quiz is no longer accepting students." : "Check the PIN with your host and try again."}</small></span>
            </div>
          )}
          <Button type="submit" visualState={loading ? "loading" : "default"} disabled={loading}>{loading ? "Checking PIN" : "Join"}</Button>
        </form>
        <div className="landing-divider"><span>or</span></div>
        <Button variant="secondary" onClick={() => { if (user) window.location.href = "/lecturer/quizzes"; else setAccountChoiceOpen(true); }}>Create quiz</Button>
        {user && <StudentQuizLibrary history={history} />}
      </div>
      {accountChoiceOpen && <AccountChoiceDialog onClose={() => setAccountChoiceOpen(false)} />}
      {profileOpen && user && <UserProfileDialog user={user} onUpdate={(updated) => { storeUser(updated); setUser(updated); setProfileOpen(false); }} onClose={() => setProfileOpen(false)} onSignOut={() => { clearStoredUser(); setUser(null); setProfileOpen(false); }} />}
    </StudentLayout>
  );
}

function StudentQuizLibrary({ history }: { history: StudentQuizRecord[] }) {
  return (
    <section className="student-quiz-library">
      <div className="student-library-heading"><div><span className="screen-kicker">Your learning</span><h2>My quizzes</h2></div><span>{history.length} completed</span></div>
      {history.length === 0 ? (
        <div className="student-library-empty"><span><Icon name="quiz" /></span><div><strong>Your completed quizzes will appear here</strong><p>Join a live quiz to start building your history.</p></div></div>
      ) : (
        <div className="student-history-list">
          {history.map((quiz) => (
            <article className="student-history-card" key={quiz.id}>
              <span className="student-history-icon"><Icon name="quiz" /></span>
              <div><strong>{quiz.title}</strong><small>{quiz.completedAt} · Score {quiz.score} · Rank {quiz.rank}</small></div>
              <button onClick={() => downloadQuizSummary(quiz)}><Icon name="arrowRight" size={16} />Download</button>
            </article>
          ))}
        </div>
      )}
    </section>
  );
}

export function JoinScreen({
  offline,
  forceNicknameTaken,
  onJoin,
}: {
  offline: boolean;
  forceNicknameTaken: boolean;
  onJoin: () => void;
}) {
  const [username, setUsername] = useState("");
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [joining, setJoining] = useState(false);

  function submit(event: FormEvent) {
    event.preventDefault();
    const nextErrors: Record<string, string> = {};
    if (username.trim().length < 2 || username.trim().length > 20) nextErrors.username = "Use between 2 and 20 characters.";
    else if (username.trim().toLowerCase() === "admin" || forceNicknameTaken) nextErrors.username = "Username already taken. Try another.";
    setErrors(nextErrors);
    if (Object.keys(nextErrors).length) return;
    setJoining(true);
    window.setTimeout(() => {
      setJoining(false);
      onJoin();
    }, 650);
  }

  return (
    <StudentLayout
      offline={offline}
      profileAccess
      action={<Button type="submit" form="join-form" visualState={joining ? "loading" : "default"} disabled={joining}>{joining ? "Joining" : "Join quiz"}</Button>}
    >
      <div className="screen-heading">
        <span className="app-mark app-mark--small"><ClassQuizLogo /></span>
        <span className="screen-kicker">Class Quiz</span>
        <h1>Join your quiz</h1>
        <p>Choose the username your classmates will see.</p>
      </div>
      <form id="join-form" className="student-form" onSubmit={submit} noValidate>
        <div>
          <TextInput label="Username" placeholder="BAGS or 21876...." value={username} onChange={(event) => { setUsername(event.currentTarget.value); setErrors((current) => ({ ...current, username: "" })); }} state={errors.username ? "error" : "default"} maxLength={20} />
          <p className="field-helper">This is how others will see you</p>
          {errors.username && <p className="field-message"><Icon name="warning" size={16} />{errors.username}</p>}
        </div>
      </form>
    </StudentLayout>
  );
}

function LeaveQuizDialog({
  open,
  onClose,
  onLeave,
}: {
  open: boolean;
  onClose: () => void;
  onLeave: () => void;
}) {
  if (!open) return null;
  return (
    <div className="student-overlay" role="presentation" onMouseDown={onClose}>
      <div className="student-dialog" role="dialog" aria-modal="true" aria-labelledby="leave-title" onMouseDown={(event) => event.stopPropagation()}>
        <span className="dialog-symbol"><Icon name="warning" /></span>
        <h2 id="leave-title">Leave quiz?</h2>
        <p>You’ll need to enter the quiz PIN and your details again.</p>
        <div>
          <Button variant="secondary" onClick={onClose}>Stay</Button>
          <Button variant="destructive" onClick={onLeave}>Leave</Button>
        </div>
      </div>
    </div>
  );
}

export function WaitingScreen({
  offline,
  forceDownloadFailure,
  initialDownloadProgress = 0,
  hostStartedQuiz,
  onContinue,
}: {
  offline: boolean;
  forceDownloadFailure: boolean;
  initialDownloadProgress?: number;
  hostStartedQuiz: boolean;
  onContinue: () => void;
}) {
  const [downloadState, setDownloadState] = useState<DownloadState>("downloading");
  const [progress, setProgress] = useState(0);

  useEffect(() => {
    const startingProgress = initialDownloadProgress;
    setProgress(startingProgress);
    if (startingProgress >= 100 && !forceDownloadFailure) {
      setDownloadState("ready");
      return;
    }
    setDownloadState("downloading");
    const timer = window.setInterval(() => {
      setProgress((current) => {
        const next = Math.min(current + 5, 100);
        if (next === 100) {
          window.clearInterval(timer);
          if (forceDownloadFailure) {
            setDownloadState("failed");
          } else {
            setDownloadState("ready");
          }
        }
        return next;
      });
    }, 200);
    return () => window.clearInterval(timer);
  }, [forceDownloadFailure, initialDownloadProgress]);

  useEffect(() => {
    if (downloadState !== "ready" || !hostStartedQuiz) return;
    const timer = window.setTimeout(onContinue, 900);
    return () => window.clearTimeout(timer);
  }, [downloadState, hostStartedQuiz, onContinue]);

  return <StudentLayout offline={offline}><div className="minimal-ready-screen"><h1>Cell Biology Challenge</h1><p aria-label="Get ready"><span aria-hidden="true">{"Get ready…".split("").map((letter, index) => <span style={{ animationDelay: `${index * 70}ms` }} key={`${letter}-${index}`}>{letter === " " ? "\u00A0" : letter}</span>)}</span></p></div></StudentLayout>;
}

function SystemState({
  kind,
  offline,
  onAction,
}: {
  kind: "not-found" | "ended" | "connection";
  offline: boolean;
  onAction: () => void;
}) {
  const content = {
    "not-found": { icon: "warning" as const, title: "Session not found", body: "Check the PIN with your host and try again.", action: "Try another PIN" },
    ended: { icon: "inbox" as const, title: "Session ended", body: "This quiz is no longer accepting students.", action: "Try another PIN" },
    connection: { icon: "wifiOff" as const, title: "Connection error", body: "We couldn’t reach the session. Check your connection.", action: "Retry" },
  }[kind];
  return (
    <StudentLayout offline={offline} profileAccess>
      <div className="system-state">
        <span className={`system-state-icon ${kind === "ended" ? "" : "is-error"}`}><Icon name={content.icon} /></span>
        <h1>{content.title}</h1>
        <p>{content.body}</p>
        <Button variant="secondary" onClick={onAction}>{kind === "connection" && <Icon name="refresh" size={20} />}{content.action}</Button>
      </div>
    </StudentLayout>
  );
}

export function QuizStartPlaceholder({ offline }: { offline: boolean }) {
  return (
    <StudentLayout offline={offline}>
      <div className="quiz-placeholder">
        <span className="success-ring"><Icon name="check" /></span>
        <span className="screen-kicker">Entry complete</span>
        <h1>Quiz starts here</h1>
        <p>Built in Phase 3</p>
      </div>
    </StudentLayout>
  );
}

export default function StudentEntryFlow() {
  const [screen, setScreen] = useState<Screen>("loading");
  const [flags, setFlags] = useState(initialFlags);
  const [unlocked, setUnlocked] = useState(false);
  const [backgroundLoadProgress, setBackgroundLoadProgress] = useState(0);

  useEffect(() => {
    if (screen !== "loading") return;
    const timer = window.setTimeout(() => setScreen("landing"), 3800);
    return () => window.clearTimeout(timer);
  }, [screen, flags.cached]);

  useEffect(() => {
    if (screen !== "join" || backgroundLoadProgress >= 100) return;
    const timer = window.setInterval(() => {
      setBackgroundLoadProgress((current) => Math.min(100, current + 5));
    }, 200);
    return () => window.clearInterval(timer);
  }, [screen, backgroundLoadProgress]);

  function updateFlag<Key extends keyof PrototypeFlags>(key: Key, value: PrototypeFlags[Key]) {
    setFlags((current) => ({
      ...current,
      [key]: value,
      ...(key === "sessionEnded" && value ? { connectionError: false } : {}),
      ...(key === "connectionError" && value ? { sessionEnded: false } : {}),
    }));
  }

  function leaveQuiz() {
    if (unlocked) return;
    setScreen("landing");
  }

  let content: ReactNode;
  if (flags.connectionError) {
    content = <SystemState kind="connection" offline={flags.offline} onAction={() => updateFlag("connectionError", false)} />;
  } else if (flags.sessionEnded) {
    content = <SystemState kind="ended" offline={flags.offline} onAction={() => { updateFlag("sessionEnded", false); setScreen("landing"); }} />;
  } else if (screen === "loading") {
    content = <LoadingScreen cached={flags.cached} offline={flags.offline} />;
  } else if (screen === "landing") {
    content = <LandingScreen offline={flags.offline} onValidPin={() => { setBackgroundLoadProgress(0); setScreen("join"); }} />;
  } else if (screen === "join") {
    content = <JoinScreen offline={flags.offline} forceNicknameTaken={flags.nicknameTaken} onJoin={() => setScreen("waiting")} />;
  } else if (screen === "waiting") {
    content = <WaitingScreen offline={flags.offline} forceDownloadFailure={flags.downloadFailed} initialDownloadProgress={backgroundLoadProgress} hostStartedQuiz={flags.hostStartedQuiz} onContinue={() => { setUnlocked(true); setScreen("quiz"); }} />;
  } else {
    content = (
      <QuizPlayFlow
        settings={{ offline: flags.offline, slowUpload: flags.slowUpload, nextLapNotReady: flags.nextLapNotReady, secondsPerQuestion: flags.secondsPerQuestion }}
        resultsSettings={{
          offline: flags.offline,
          rankingUpdating: flags.rankingUpdating,
          tiedRank: flags.tiedRank,
          ownRankOutsideTopTen: flags.ownRankOutsideTopTen,
          noRankingYet: flags.noRankingYet,
          finalResultsState: flags.finalResultsState,
          answersReleased: flags.answersReleased,
          explanationState: flags.explanationState,
        }}
        onDone={() => {
          if (getStoredUser()) recordStudentQuiz({ id: "cell-biology-challenge", title: "Cell Biology Challenge", completedAt: new Date().toLocaleDateString(), score: "7/8", rank: "#3", topics: ["Cell structure", "Cell transport", "Cell division"] });
          setUnlocked(false);
          setScreen("landing");
        }}
      />
    );
  }

  return content;
}
