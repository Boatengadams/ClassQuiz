import { useCallback, useEffect, useState, type ReactNode } from "react";
import { Button, OfflineBanner } from "./components/Foundation";
import { restoreStudent } from "./api/student";
import { currentPlay } from "./api/checkin";
import CheckIn, { CheckedInScreen, type CheckedIn } from "./student/CheckIn";
import { SignInLayout, SignInMessage } from "./student/SignInParts";
import QuizPlayFlow from "./QuizPlay";
import "./student-flow.css";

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
  | { name: "quiz"; runId: string };

/** How long "Checked in" shows before lap 1 opens on its own. */
const CHECKED_IN_PAUSE_MS = 2_000;

/**
 * The student entry: a signed-in student (Google + passkey, set up at /student) checks in to a lecture with the
 * lecturer's code and their index number, then the lecture's quiz opens.
 */
export default function StudentEntryFlow() {
  const [screen, setScreen] = useState<Screen>({ name: "loading" });
  const [offline, setOffline] = useState(!navigator.onLine);
  const [attempt, setAttempt] = useState(0);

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
    void (async () => {
      try {
        const user = await restoreStudent();
        if (!alive) return;
        if (!user) return setScreen({ name: "sign-in", reason: "signed-out" });
        if (!user.passkeyVerified) return setScreen({ name: "sign-in", reason: "passkey" });
        // already checked in to a lecture whose quiz is running (a reload, or a second tab)
        const play = await currentPlay();
        if (!alive) return;
        // a live run carries on where it left off; after a run ends, a reload starts at check-in
        setScreen(
          play && play.status !== "ended"
            ? { name: "quiz", runId: play.runId }
            : { name: "check-in" },
        );
      } catch {
        if (alive) setScreen({ name: "unreachable" });
      }
    })();
    return () => {
      alive = false;
    };
  }, [attempt]);

  const onCheckedIn = useCallback(async ({ result, checkedInAt }: CheckedIn) => {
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
    setScreen({
      name: "checked-in",
      courseCode: play?.courseCode,
      checkedInAt,
      runId: play && play.status !== "ended" ? play.runId : null,
    });
  }, []);

  // after "Checked in", lap 1 opens on its own
  const autoRun = screen.name === "checked-in" ? screen.runId : null;
  useEffect(() => {
    if (!autoRun) return;
    const timer = window.setTimeout(
      () => setScreen({ name: "quiz", runId: autoRun }),
      CHECKED_IN_PAUSE_MS,
    );
    return () => window.clearTimeout(timer);
  }, [autoRun]);

  switch (screen.name) {
    case "loading":
      return (
        <SignInLayout offline={offline}>
          <div className="system-state" role="status">
            <span className="spinner" aria-hidden="true" />
            <h1>Checking your sign-in</h1>
          </div>
        </SignInLayout>
      );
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
      if (screen.reason === "signed-out") {
        // The front page (F17): students start here; lecturers and admins have their own sign-in.
        return (
          <SignInLayout
            offline={offline}
            action={
              <>
                <Button onClick={() => window.location.assign("/student")}>Student sign in</Button>
                <a className="staff-signin-link" href="/login">
                  Lecturer or admin? Sign in here
                </a>
              </>
            }
          >
            <h1 className="checkin-title">Join your lecture</h1>
            <p className="checkin-lead">
              Check in to the lecture with your lecturer's code, then play the quiz.
            </p>
            <ol className="landing-steps">
              <li>
                <strong>Sign in with your student Google account.</strong>
                <span>The first time, you link it with your index and ref number and add a passkey.</span>
              </li>
              <li>
                <strong>Enter the lecture code and your index number.</strong>
                <span>Your lecturer shows the code in the room.</span>
              </li>
              <li>
                <strong>Play the quiz.</strong>
                <span>Lap 1 opens as soon as you're checked in.</span>
              </li>
            </ol>
          </SignInLayout>
        );
      }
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
          hasQuiz={autoRun !== null}
          onStartQuiz={autoRun ? () => setScreen({ name: "quiz", runId: autoRun }) : undefined}
        />
      );
    case "quiz":
      return (
        <QuizPlayFlow
          runId={screen.runId}
          offline={offline}
          onDone={() => setScreen({ name: "check-in" })}
          onCheckIn={() => setScreen({ name: "check-in" })}
        />
      );
    default:
      return (
        <CheckIn
          offline={offline}
          onCheckedIn={(value) => void onCheckedIn(value)}
          onSignIn={(reason) => setScreen({ name: "sign-in", reason })}
        />
      );
  }
}
