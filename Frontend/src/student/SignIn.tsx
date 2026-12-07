import { useEffect, useState } from "react";
import { Button, Icon } from "../components/Foundation";
import { SkeletonList } from "../components/Skeleton";
import {
  googleSignInUrl,
  readGoogleResult,
  restoreStudent,
  signOutStudent,
  type StudentUser,
} from "../api/student";
import { afterRestore, initialStep, stepForUser, type SignInStep } from "../api/studentSignIn";
import LinkAccount from "./LinkAccount";
import PasskeyStep from "./PasskeyStep";
import { GoogleButton, SetupSteps, SignInLayout, SignInMessage } from "./SignInParts";
import "../student-flow.css";

function useOnline(): boolean {
  const [online, setOnline] = useState(() => navigator.onLine);
  useEffect(() => {
    const on = () => setOnline(true);
    const off = () => setOnline(false);
    window.addEventListener("online", on);
    window.addEventListener("offline", off);
    return () => {
      window.removeEventListener("online", on);
      window.removeEventListener("offline", off);
    };
  }, []);
  return online;
}

/**
 * Student sign-in: Continue with Google, link once with index + ref + consent, register a passkey. Later
 * visits sign in from the refresh cookie (a passkey session) without Google.
 */
export default function SignIn() {
  const offline = !useOnline();
  const [result] = useState(() => readGoogleResult(window.location.hash));
  const [step, setStep] = useState<SignInStep>(() => initialStep(result));
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    // The fragment is read once; drop it so a reload doesn't replay it.
    if (window.location.hash) {
      window.history.replaceState(null, "", window.location.pathname + window.location.search);
    }
  }, []);

  useEffect(() => {
    if (step.name !== "checking") return;
    let alive = true;
    restoreStudent()
      .then((user) => {
        if (alive) setStep(afterRestore(result, user));
      })
      .catch(() => {
        if (alive)
          setStep({
            name: "start",
            message: "Can't reach ClassQuiz. Check your connection and try again.",
          });
      });
    return () => {
      alive = false;
    };
  }, [step.name, result, attempt]);

  const done = (user: StudentUser) => setStep(stepForUser(user));
  const restart = () => setStep({ name: "start" });

  switch (step.name) {
    case "checking":
      return (
        <SignInLayout offline={offline}>
          <SkeletonList rows={3} label="Signing you in" />
        </SignInLayout>
      );
    case "link":
      return (
        <LinkAccount offline={offline} message={step.message} onLinked={done} onStep={setStep} />
      );
    case "passkey-register":
      return (
        <PasskeyStep
          key="register"
          mode="register"
          user={step.user}
          offline={offline}
          message={step.message}
          onDone={done}
          onRestart={restart}
        />
      );
    case "passkey-signin":
      return (
        <PasskeyStep
          key="signin"
          mode="signin"
          user={step.user}
          offline={offline}
          message={step.message}
          onDone={done}
          onRestart={restart}
        />
      );
    case "ready":
      return (
        <ReadyScreen
          user={step.user}
          offline={offline}
          onSignOut={() => {
            void signOutStudent().finally(restart);
          }}
        />
      );
    default:
      return (
        <StartScreen
          offline={offline}
          message={step.message}
          onPasskey={() => setStep({ name: "passkey-signin", user: null })}
          onRetry={
            step.message?.startsWith("Can't reach")
              ? () => {
                  setAttempt((n) => n + 1);
                  setStep({ name: "checking" });
                }
              : undefined
          }
        />
      );
  }
}

function StartScreen({
  offline,
  message,
  onPasskey,
  onRetry,
}: {
  offline: boolean;
  message?: string;
  onPasskey: () => void;
  onRetry?: () => void;
}) {
  const [leaving, setLeaving] = useState(false);
  return (
    <SignInLayout
      offline={offline}
      action={
        <GoogleButton
          loading={leaving}
          disabled={offline || leaving}
          onClick={() => {
            setLeaving(true);
            window.location.assign(googleSignInUrl());
          }}
        />
      }
    >
      <SetupSteps current={1} />
      <div className="screen-heading">
        <h1>Sign in for class</h1>
        <p>
          The first time, sign in with Google and find yourself on your course register. After that,
          this phone signs you in by itself.
        </p>
      </div>
      {message && <SignInMessage>{message}</SignInMessage>}
      <div className="signin-alternatives">
        {onRetry && (
          <Button variant="secondary" onClick={onRetry} disabled={offline}>
            <Icon name="refresh" size={20} /> Try again
          </Button>
        )}
        <Button variant="ghost" onClick={onPasskey} disabled={offline}>
          I already set up a passkey
        </Button>
      </div>
    </SignInLayout>
  );
}

function ReadyScreen({
  user,
  offline,
  onSignOut,
}: {
  user: StudentUser;
  offline: boolean;
  onSignOut: () => void;
}) {
  // signed in: the lecture code is the next thing to do, so go there
  useEffect(() => {
    window.location.replace("/");
  }, []);
  return (
    <SignInLayout
      offline={offline}
      action={<Button onClick={() => window.location.replace("/")}>Enter a lecture code</Button>}
    >
      <div className="signin-ready">
        <span className="signin-ready__mark" aria-hidden="true">
          <Icon name="check" size={32} />
        </span>
        <h1>You're signed in</h1>
        <dl>
          <div>
            <dt>Name</dt>
            <dd>{user.name}</dd>
          </div>
          <div>
            <dt>Index number</dt>
            <dd className="signin-index">{user.indexNumber}</dd>
          </div>
        </dl>
        <p>Taking you to check-in…</p>
        <Button variant="ghost" onClick={onSignOut}>
          Not you? Sign out
        </Button>
      </div>
    </SignInLayout>
  );
}
