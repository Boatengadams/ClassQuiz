import { useCallback, useEffect, useState, type ReactNode } from "react";
import { Button, OfflineBanner } from "./components/Foundation";
import { restoreStudent, signOutStudent, type StudentUser } from "./api/student";
import { initials } from "./api/history";
import { currentPlay } from "./api/checkin";
import CheckIn, { CheckedInScreen, type CheckedIn } from "./student/CheckIn";
import { showToast } from "./components/toast";
import { holdUpdate } from "./components/update";
import { SignInLayout, SignInMessage } from "./student/SignInParts";
import QuizPlayFlow from "./QuizPlay";
import Landing from "./student/Landing";
import Profile from "./student/Profile";
import Splash from "./student/Splash";
import StudentTabBar, { type StudentTab } from "./student/StudentTabBar";
import "./student-flow.css";
import { PushPermissionCard } from "./push/Notifications";
import { CONSENT_VERSION, USAGE_PARAGRAPH, studentRequest } from "./api/student";
import { flush, saveUsageSharing, startAnalytics, track, trackScreen } from "./observability/analytics";
import { turnOffPushBeforeSignOut } from "./api/push";

export function StudentLayout({
  children,
  offline = false,
  action,
}: {
  children: ReactNode;
  offline?: boolean;
  action?: ReactNode;
}) {
  return (
    <div className="student-layout">
      {offline && (
        <div className="student-offline">
          <OfflineBanner />
        </div>
      )}
      <main className="student-column">
        <div className="student-content">{children}</div>
        {action && <div className="student-action">{action}</div>}
      </main>
    </div>
  );
}

type Screen =
  | { name: "loading" }
  | { name: "unreachable" }
  | { name: "sign-in"; reason: "signed-out" | "passkey" | "expired" }
  | { name: "check-in" }
  | {
      name: "checked-in";
      courseCode?: string;
      courseTitle?: string;
      checkedInAt: string | null;
      runId: string | null;
    }
  | { name: "quiz"; runId: string }
  | { name: "profile"; section: "profile" | "quizzes" };

/** The splash stays at least this long on the first load of a visit, so it never just flashes. */
const SPLASH_MIN_MS = 1_200;

/**
 * The student entry: a signed-in student (Google + passkey, set up at /student) checks in to a lecture with the
 * lecturer's code and their index number, then the lecture's quiz opens.
 */
export default function StudentEntryFlow() {
  const [screen, setScreen] = useState<Screen>({ name: "loading" });
  const [offline, setOffline] = useState(!navigator.onLine);
  const [attempt, setAttempt] = useState(0);
  const [user, setUser] = useState<StudentUser | null>(null);

  // F69: no "new version" bar while a quiz is open; it shows again once the student leaves the quiz.
  const inQuiz = screen.name === "quiz";
  // F70: the quiz and Profile name their own screens. Runs again when sharing turns on, so this one is counted.
  useEffect(() => {
    if (user && (screen.name === "check-in" || screen.name === "checked-in"))
      trackScreen(screen.name);
  }, [screen.name, user?.id, user?.shareUsage, user?.consentVersion]);

  useEffect(() => (inQuiz ? holdUpdate() : undefined), [inQuiz]);

  useEffect(() => {
    const online = () => setOffline(false);
    const off = () => setOffline(true);
    window.addEventListener("online", online);
    window.addEventListener("offline", off);
    return () => {
      window.removeEventListener("online", online);
      window.removeEventListener("offline", off);
    };
  }, []);

  useEffect(() => {
    let alive = true;
    let timer = 0;
    const started = performance.now();
    // the first load keeps the splash up a moment; a retry moves on at once
    const show = (next: Screen) => {
      const wait = attempt === 0 ? Math.max(0, SPLASH_MIN_MS - (performance.now() - started)) : 0;
      timer = window.setTimeout(() => alive && setScreen(next), wait);
    };
    void (async () => {
      try {
        const user = await restoreStudent();
        if (!alive) return;
        if (!user) return show({ name: "sign-in", reason: "signed-out" });
        if (!user.passkeyVerified) return show({ name: "sign-in", reason: "passkey" });
        setUser(user);
        startAnalytics();
        track("app.open");
        // already checked in to a lecture whose quiz is running (a reload, or a second tab)
        const play = await currentPlay();
        if (!alive) return;
        // a live run carries on where it left off; after a run ends, a reload starts at check-in
        show(
          play && play.status !== "ended"
            ? { name: "quiz", runId: play.runId }
            : { name: "check-in" },
        );
      } catch {
        if (alive) show({ name: "unreachable" });
      }
    })();
    return () => {
      alive = false;
      window.clearTimeout(timer);
    };
  }, [attempt]);

  // a lecture with a quiz goes straight into lap 1 (F40): a toast says the check-in worked, and the quiz screen
  // shows the first question as soon as it has it, with no loading screen of its own
  const onCheckedIn = useCallback(async ({ result, checkedInAt }: CheckedIn) => {
    if (result?.runId) {
      showToast("Checked in", {
        description: `${result.courseCode} · your attendance is recorded.`,
      });
      setScreen({ name: "quiz", runId: result.runId });
      return;
    }
    if (result) {
      setScreen({
        name: "checked-in",
        courseCode: result.courseCode,
        courseTitle: result.courseTitle,
        checkedInAt,
        runId: result.runId ?? null,
      });
      return;
    }
    // already checked in: find the lecture's quiz, if it has one
    const play = await currentPlay().catch(() => null);
    if (play && play.status !== "ended") {
      showToast("You're already checked in");
      setScreen({ name: "quiz", runId: play.runId });
      return;
    }
    setScreen({
      name: "checked-in",
      courseCode: play?.courseCode,
      checkedInAt,
      runId: play && play.status !== "ended" ? play.runId : null,
    });
  }, []);

  // the bottom bar on signed-in pages (F32); never over check-in progress, a quiz or results
  const tabs = (active: StudentTab) =>
    user ? (
      <StudentTabBar
        active={active}
        onSelect={(tab) =>
          setScreen(
            tab === "join"
              ? { name: "check-in" }
              : { name: "profile", section: tab === "quizzes" ? "quizzes" : "profile" },
          )
        }
      />
    ) : undefined;

  switch (screen.name) {
    case "loading":
      return <Splash />;
    case "unreachable":
      return (
        <SignInLayout
          offline={offline}
          action={<Button onClick={() => setAttempt((n) => n + 1)}>Try again</Button>}
        >
          <SignInMessage>Can't reach ClassQuiz. Check your connection and try again.</SignInMessage>
        </SignInLayout>
      );
    case "sign-in":
      // the front page (F24): the lecture-code box first; tapping it asks the student to sign in
      if (screen.reason === "signed-out") return <Landing offline={offline} />;
      return (
        <SignInLayout
          offline={offline}
          action={<Button onClick={() => window.location.assign("/student")}>Sign in</Button>}
        >
          <h1 className="checkin-title">
            {screen.reason === "passkey" ? "Confirm it's you" : "Sign in to check in"}
          </h1>
          <p className="checkin-lead">
            {screen.reason === "passkey"
              ? "Check-in needs your passkey on this device. Sign in with it, then come back here."
              : "Your sign-in has expired. Sign in again, then come back here."}
          </p>
        </SignInLayout>
      );
    case "checked-in":
      return (
        <CheckedInScreen
          offline={offline}
          courseCode={screen.courseCode}
          courseTitle={screen.courseTitle}
          checkedInAt={screen.checkedInAt}
          hasQuiz={false}
        />
      );
    case "quiz":
      return (
        <QuizPlayFlow
          runId={screen.runId}
          studentId={user?.id ?? ""}
          offline={offline}
          onDone={() => setScreen({ name: "check-in" })}
          onCheckIn={() => setScreen({ name: "check-in" })}
        />
      );
    case "profile":
      return user ? (
        <>
          <PushPermissionCard requester={studentRequest} />
          <Profile
            key={screen.section}
            user={user}
            offline={offline}
            section={screen.section}
            tabs={tabs(screen.section)}
            onUsageSaved={(shareUsage, consentVersion) =>
              setUser((u) => u && { ...u, shareUsage, consentVersion })
            }
            onSignOut={() => {
              flush(); // what is waiting, while the sign-in still works
              void turnOffPushBeforeSignOut(studentRequest)
                .finally(() => signOutStudent())
                .finally(() => window.location.replace("/"));
            }}
          />
        </>
      ) : null;
    default:
      return (
        <>
          {user && user.shareUsage !== false && user.consentVersion !== CONSENT_VERSION && (
            <UsageNotice
              offline={offline}
              onAnswered={(shareUsage) =>
                setUser((u) => u && { ...u, shareUsage, consentVersion: CONSENT_VERSION })
              }
            />
          )}
          {user && <PushPermissionCard requester={studentRequest} />}
          <CheckIn
            offline={offline}
            tabs={tabs("join")}
            corner={
              user ? (
                <button
                  type="button"
                  className="student-avatar"
                  aria-label={`Your profile: ${user.name}`}
                  onClick={() => setScreen({ name: "profile", section: "profile" })}
                >
                  {initials(user.name)}
                </button>
              ) : undefined
            }
            onCheckedIn={(value) => void onCheckedIn(value)}
            onSignIn={(reason) => setScreen({ name: "sign-in", reason })}
          />
        </>
      );
  }
}

/**
 * F61: shown once to a sharing student who linked under an older notice (F70: not to one who opted out). Either answer accepts the current notice
 * (stored with B41's settings call); they can change the switch later in Profile.
 */
function UsageNotice({
  offline,
  onAnswered,
}: {
  offline: boolean;
  onAnswered: (shareUsage: boolean) => void;
}) {
  const [busy, setBusy] = useState<boolean | null>(null);
  const [problem, setProblem] = useState("");
  async function answer(shareUsage: boolean) {
    setBusy(shareUsage);
    setProblem("");
    try {
      const saved = await saveUsageSharing(studentRequest, shareUsage, CONSENT_VERSION);
      onAnswered(saved.shareUsage !== false);
    } catch {
      setProblem("That couldn't be saved. Try again.");
      setBusy(null);
    }
  }
  return (
    <section
      aria-label="Usage data"
      style={{ margin: "16px 0", padding: 16, borderRadius: 16, background: "var(--color-surface)" }}
    >
      <h2>Usage data</h2>
      <p>{USAGE_PARAGRAPH}</p>
      {problem && <p role="alert">{problem}</p>}
      <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
        <Button loading={busy === true} disabled={offline || busy !== null} onClick={() => void answer(true)}>
          OK
        </Button>
        <Button
          variant="ghost"
          loading={busy === false}
          disabled={offline || busy !== null}
          onClick={() => void answer(false)}
        >
          Turn it off
        </Button>
      </div>
    </section>
  );
}
