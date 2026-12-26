import { useEffect, useState, type ReactNode } from "react";
import { Button, Icon } from "../components/Foundation";
import { SkeletonList } from "../components/Skeleton";
import {
  attendanceText,
  listMyCourses,
  listMyQuizzes,
  quizScore,
  quizStatus,
} from "../api/history";
import { getResult, getReview, playProblem } from "../api/play";
import {
  deviceErrorMessage,
  myPasskeys,
  removeMyPasskey,
  saveHaptics,
  saveSound,
  studentSound,
  settingsErrorMessage,
  studentHaptics,
  type StudentUser,
} from "../api/student";
import Modal from "../components/Modal";
import { canVibrate, tapBuzz } from "../components/haptics";
import { play } from "../components/sound";
import type {
  Passkey,
  PlayReviewQuestion,
  StudentCourse,
  StudentQuiz,
  StudentResult,
} from "../api/types";
import { AnswerReviewScreen, FinalResultsScreen } from "../StudentResults";
import { SignInLayout, SignInMessage } from "./SignInParts";
import InstallInvite from "../install/InstallInvite";
import { PushSettings } from "../push/Notifications";
import { CONSENT_VERSION, USAGE_PARAGRAPH, studentRequest } from "../api/student";
import {
  SHARE_USAGE_HINT,
  clickAttr,
  saveUsageSharing,
  trackScreen,
} from "../observability/analytics";

type Load<T> =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; items: T[] };

type View =
  | { name: "list" }
  | { name: "result"; runId: string; result: StudentResult | null }
  | { name: "review"; result: StudentResult | null; questions: PlayReviewQuestion[] };

const when = (iso: string) =>
  new Date(iso).toLocaleDateString([], { day: "numeric", month: "short", year: "numeric" });

const problemText = (error: unknown) => playProblem(error).message;

const deviceDate = (iso: string | null | undefined) => (iso ? when(iso) : "never");

/**
 * The signed-in student's page: who they are, their courses (lectures attended), the quizzes they played with
 * their score, and each quiz's results and answer review (once the lecturer releases the answers).
 */
export default function Profile({
  user,
  offline,
  section,
  tabs,
  onUsageSaved,
  onSignOut,
}: {
  user: StudentUser;
  offline: boolean;
  /** "profile": who they are and their courses; "quizzes": the quizzes they played (F32). */
  section: "profile" | "quizzes";
  /** The bottom bar, shown with the lists (not over results or review). */
  tabs?: ReactNode;
  /** F70: the saved "Share usage data" setting and the notice version they have accepted. */
  onUsageSaved: (shareUsage: boolean, consentVersion: string | null | undefined) => void;
  onSignOut: () => void;
}) {
  const [courses, setCourses] = useState<Load<StudentCourse>>({ state: "loading" });
  const [quizzes, setQuizzes] = useState<Load<StudentQuiz>>({ state: "loading" });
  const [view, setView] = useState<View>({ name: "list" });
  const [problem, setProblem] = useState("");
  const [attempt, setAttempt] = useState(0);
  const [haptics, setHaptics] = useState(studentHaptics.get());
  const [savingHaptics, setSavingHaptics] = useState(false);
  const [hapticsProblem, setHapticsProblem] = useState("");
  const [sound, setSound] = useState(studentSound.get());
  const [savingSound, setSavingSound] = useState(false);
  const [soundProblem, setSoundProblem] = useState("");
  const [shareUsage, setShareUsage] = useState(user.shareUsage !== false);
  const [savingUsage, setSavingUsage] = useState(false);
  const [usageProblem, setUsageProblem] = useState("");
  const [devices, setDevices] = useState<Load<Passkey>>({ state: "loading" });
  const [removing, setRemoving] = useState<Passkey | null>(null);
  const [removeBusy, setRemoveBusy] = useState(false);
  const [removeProblem, setRemoveProblem] = useState("");
  const vibrates = canVibrate();
  // F70: they haven't accepted the current notice, so its wording is shown with the switch
  const oldNotice = user.consentVersion !== CONSENT_VERSION;

  useEffect(() => {
    if (view.name === "result") trackScreen("quiz/results");
    else if (view.name === "review") trackScreen("quiz/review");
    else trackScreen(section === "quizzes" ? "my-quizzes" : "profile");
  }, [view.name, section, user.shareUsage, user.consentVersion]);

  async function removeDevice() {
    if (!removing || removeBusy) return;
    setRemoveBusy(true);
    setRemoveProblem("");
    try {
      await removeMyPasskey(removing.id);
    } catch (error) {
      setRemoveProblem(deviceErrorMessage(error));
      setRemoveBusy(false);
      return;
    }
    // the server has ended every session of theirs: sign out here too and go to sign-in. The dialog stays open
    // with its button busy until the page changes (turning push off first can take up to 2 s)
    onSignOut();
  }

  async function changeHaptics(on: boolean) {
    setHapticsProblem("");
    setHaptics(on);
    setSavingHaptics(true);
    try {
      const stored = await saveHaptics(on);
      setHaptics(stored);
      // a short buzz says "on" better than the switch alone
      tapBuzz(stored);
    } catch (error) {
      setHaptics(studentHaptics.get());
      setHapticsProblem(settingsErrorMessage(error));
    } finally {
      setSavingHaptics(false);
    }
  }

  async function changeSound(on: boolean) {
    setSoundProblem("");
    setSound(on);
    setSavingSound(true);
    try {
      const stored = await saveSound(on);
      setSound(stored);
      // a short chime says "on" better than the switch alone
      play("correct", stored);
    } catch (error) {
      setSound(studentSound.get());
      setSoundProblem(settingsErrorMessage(error));
    } finally {
      setSavingSound(false);
    }
  }

  async function changeShareUsage(on: boolean) {
    setUsageProblem("");
    setShareUsage(on);
    setSavingUsage(true);
    try {
      // turning it on accepts the notice shown under the switch
      const saved = await saveUsageSharing(studentRequest, on, on ? CONSENT_VERSION : undefined);
      setShareUsage(saved.shareUsage !== false);
      onUsageSaved(saved.shareUsage !== false, on ? CONSENT_VERSION : user.consentVersion);
    } catch (error) {
      setShareUsage(!on);
      setUsageProblem(settingsErrorMessage(error));
    } finally {
      setSavingUsage(false);
    }
  }

  useEffect(() => {
    let alive = true;
    setCourses({ state: "loading" });
    setQuizzes({ state: "loading" });
    listMyCourses()
      .then((items) => alive && setCourses({ state: "ready", items }))
      .catch(
        (error: unknown) => alive && setCourses({ state: "error", message: problemText(error) }),
      );
    if (section === "profile") {
      setDevices({ state: "loading" });
      myPasskeys()
        .then((items) => alive && setDevices({ state: "ready", items }))
        .catch(
          (error: unknown) =>
            alive && setDevices({ state: "error", message: deviceErrorMessage(error) }),
        );
    }
    listMyQuizzes()
      .then((items) => alive && setQuizzes({ state: "ready", items }))
      .catch(
        (error: unknown) => alive && setQuizzes({ state: "error", message: problemText(error) }),
      );
    return () => {
      alive = false;
    };
  }, [attempt, section]);

  async function openResult(runId: string) {
    setProblem("");
    setView({ name: "result", runId, result: null });
    try {
      const result = await getResult(runId);
      setView({ name: "result", runId, result });
    } catch (error) {
      setView({ name: "list" });
      setProblem(problemText(error));
    }
  }

  async function openReview(runId: string, result: StudentResult | null) {
    try {
      setView({ name: "review", result, questions: await getReview(runId) });
    } catch (error) {
      setView({ name: "list" });
      setProblem(problemText(error));
    }
  }

  if (view.name === "result") {
    return (
      <FinalResultsScreen
        result={view.result}
        offline={offline}
        onReview={() => void openReview(view.runId, view.result)}
        onDone={() => setView({ name: "list" })}
      />
    );
  }
  if (view.name === "review") {
    return (
      <AnswerReviewScreen
        questions={view.questions}
        result={view.result}
        offline={offline}
        onBack={() => setView({ name: "list" })}
      />
    );
  }

  return (
    <>
      <SignInLayout offline={offline}>
        {section === "profile" ? (
          <>
            <section className="profile-head" aria-labelledby="profile-name">
              <h1 id="profile-name">{user.name}</h1>
              <p>
                Index number <strong className="signin-index">{user.indexNumber}</strong>
              </p>
              <Button
                variant="ghost"
                size="sm"
                onClick={onSignOut}
                {...clickAttr("profile.signout")}
              >
                Sign out
              </Button>
            </section>

            {problem && <SignInMessage>{problem}</SignInMessage>}

            <section className="profile-section" aria-labelledby="my-courses">
              <h2 id="my-courses">My courses</h2>
              {courses.state === "loading" && (
                <SkeletonList rows={2} label="Loading your courses" />
              )}
              {courses.state === "error" && (
                <Retry message={courses.message} onRetry={() => setAttempt((n) => n + 1)} />
              )}
              {courses.state === "ready" && courses.items.length === 0 && (
                <p className="profile-empty">
                  You aren't on a course register yet. Ask your lecturer.
                </p>
              )}
              {courses.state === "ready" && courses.items.length > 0 && (
                <ul className="profile-list">
                  {courses.items.map((course) => (
                    <li key={course.id} className="profile-item">
                      <span className="profile-item__code">{course.code}</span>
                      <strong>{course.title}</strong>
                      <span>
                        {attendanceText(course)}
                        {course.lecturers.length > 0 ? ` · ${course.lecturers.join(", ")}` : ""}
                      </span>
                    </li>
                  ))}
                </ul>
              )}
            </section>

            <section className="profile-section" aria-labelledby="my-devices">
              <h2 id="my-devices">My device</h2>
              {devices.state === "loading" && <SkeletonList rows={1} label="Loading your device" />}
              {devices.state === "error" && (
                <Retry message={devices.message} onRetry={() => setAttempt((n) => n + 1)} />
              )}
              {devices.state === "ready" && devices.items.length === 0 && (
                <p className="profile-empty">
                  No passkey yet. You set one up the next time you sign in.
                </p>
              )}
              {devices.state === "ready" && devices.items.length > 0 && (
                <ul className="profile-list">
                  {devices.items.map((device) => (
                    <li key={device.id} className="profile-item">
                      <strong>{device.label}</strong>
                      <span>
                        Added {deviceDate(device.createdAt)} · Last used{" "}
                        {deviceDate(device.lastUsedAt)}
                      </span>
                      <Button
                        variant="secondary"
                        size="sm"
                        aria-label={`Remove ${device.label}`}
                        disabled={offline}
                        onClick={() => {
                          setRemoveProblem("");
                          setRemoving(device);
                        }}
                      >
                        Remove
                      </Button>
                    </li>
                  ))}
                </ul>
              )}
            </section>

            <section className="profile-section" aria-labelledby="my-settings">
              <h2 id="my-settings">Settings</h2>
              <label className="toggle-row profile-setting">
                <span>
                  Vibration
                  <span className="profile-setting__hint">
                    {vibrates
                      ? "A short buzz when you choose an answer."
                      : "Not supported on this phone"}
                  </span>
                </span>
                <input
                  type="checkbox"
                  role="switch"
                  checked={haptics}
                  disabled={offline || savingHaptics}
                  onChange={(event) => void changeHaptics(event.currentTarget.checked)}
                />
                <span className="toggle-track" aria-hidden="true">
                  <span />
                </span>
              </label>
              {hapticsProblem && <SignInMessage>{hapticsProblem}</SignInMessage>}
              <label className="toggle-row profile-setting">
                <span>
                  Sound
                  <span className="profile-setting__hint">
                    Short sounds for right, wrong and a new lap.
                  </span>
                </span>
                <input
                  type="checkbox"
                  role="switch"
                  checked={sound}
                  disabled={offline || savingSound}
                  onChange={(event) => void changeSound(event.currentTarget.checked)}
                />
                <span className="toggle-track" aria-hidden="true">
                  <span />
                </span>
              </label>
              {soundProblem && <SignInMessage>{soundProblem}</SignInMessage>}
              <label className="toggle-row profile-setting">
                <span>
                  Share usage data
                  <span className="profile-setting__hint">{SHARE_USAGE_HINT}</span>
                </span>
                <input
                  type="checkbox"
                  role="switch"
                  checked={shareUsage}
                  disabled={offline || savingUsage}
                  onChange={(event) => void changeShareUsage(event.currentTarget.checked)}
                />
                <span className="toggle-track" aria-hidden="true">
                  <span />
                </span>
              </label>
              {oldNotice && <p className="profile-setting__hint">{USAGE_PARAGRAPH}</p>}
              {usageProblem && <SignInMessage>{usageProblem}</SignInMessage>}
            </section>
            <section className="profile-section" aria-labelledby="install-classquiz">
              <h2 id="install-classquiz">Install ClassQuiz</h2>
              <InstallInvite always />
            </section>
            <section className="profile-section" aria-labelledby="notifications-setting">
              <h2 id="notifications-setting">Notifications</h2>
              <PushSettings requester={studentRequest} />
            </section>
          </>
        ) : (
          <>
            {problem && <SignInMessage>{problem}</SignInMessage>}
            <section className="profile-section profile-section--page" aria-labelledby="my-quizzes">
              <h1 id="my-quizzes">My quizzes</h1>
              {quizzes.state === "loading" && (
                <SkeletonList rows={3} label="Loading your quizzes" />
              )}
              {quizzes.state === "error" && (
                <Retry message={quizzes.message} onRetry={() => setAttempt((n) => n + 1)} />
              )}
              {quizzes.state === "ready" && quizzes.items.length === 0 && (
                <p className="profile-empty">
                  No quizzes yet. They appear here after you play one in a lecture.
                </p>
              )}
              {quizzes.state === "ready" && quizzes.items.length > 0 && (
                <ul className="profile-list">
                  {quizzes.items.map((quiz) => {
                    const score = quizScore(quiz);
                    return (
                      <li key={quiz.runId}>
                        <button
                          type="button"
                          className="profile-item profile-item--button"
                          onClick={() => void openResult(quiz.runId)}
                          disabled={offline}
                        >
                          <span className="profile-item__code">
                            {quiz.courseCode} · {when(quiz.playedAt)}
                          </span>
                          <strong>{quiz.quizTitle}</strong>
                          <span className={quiz.answersReleased ? "is-ready" : ""}>
                            {quizStatus(quiz)}
                          </span>
                          <span className="profile-item__score" aria-label={`Score ${score.text}`}>
                            {score.text}
                          </span>
                        </button>
                      </li>
                    );
                  })}
                </ul>
              )}
            </section>
          </>
        )}
      </SignInLayout>
      {tabs}
      <Modal
        open={removing !== null}
        onClose={() => {
          if (!removeBusy) setRemoving(null);
        }}
        title={removing ? `Remove "${removing.label}"?` : ""}
        description="This signs you out on every device. To sign in again, continue with Google and set up a passkey on the phone you want to use."
        actions={
          <>
            <Button variant="secondary" onClick={() => setRemoving(null)} disabled={removeBusy}>
              Cancel
            </Button>
            <Button variant="danger" onClick={() => void removeDevice()} loading={removeBusy}>
              Remove and sign out
            </Button>
          </>
        }
      >
        {removeProblem && <SignInMessage>{removeProblem}</SignInMessage>}
      </Modal>
    </>
  );
}

function Retry({ message, onRetry }: { message: string; onRetry: () => void }) {
  return (
    <div className="profile-retry">
      <SignInMessage>{message}</SignInMessage>
      <Button variant="secondary" size="sm" onClick={onRetry}>
        <Icon name="refresh" size={16} /> Try again
      </Button>
    </div>
  );
}
