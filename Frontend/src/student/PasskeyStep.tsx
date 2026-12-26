import { track } from "../observability/analytics";
import { useState } from "react";
import { Button, TextInput } from "../components/Foundation";
import {
  passkeyErrorMessage,
  registerPasskey,
  signInWithPasskey,
  type StudentUser,
} from "../api/student";
import { canAddDevice } from "../api/studentSignIn";
import { GoogleButton, SetupSteps, SignInLayout, SignInMessage } from "./SignInParts";
import InstallInvite, { canShowInstallInvite } from "../install/InstallInvite";
import MovePhone from "./MovePhone";

/**
 * A passkey makes this phone the student's: check-in needs a session that came from one.
 * "register" sets one up on this device; "signin" uses one that already exists.
 */
export default function PasskeyStep({
  mode,
  user,
  offline,
  message,
  onDone,
  onRestart,
}: {
  mode: "register" | "signin";
  user: StudentUser | null;
  offline: boolean;
  message?: string;
  onDone: (user: StudentUser) => void;
  onRestart: () => void;
}) {
  const [adding, setAdding] = useState(mode === "register");
  const [label, setLabel] = useState("My phone");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(message ?? "");
  const [registeredUser, setRegisteredUser] = useState<StudentUser | null>(null);

  async function run(action: () => Promise<StudentUser>) {
    setBusy(true);
    setError("");
    try {
      const signedIn = await action();
      if (mode === "register") track("student.passkey_added");
      // F59: the install invite gets its own screen only when this device has something to offer
      if (mode === "register" && canShowInstallInvite()) setRegisteredUser(signedIn);
      else onDone(signedIn);
    } catch (e) {
      setError(passkeyErrorMessage(e));
    } finally {
      setBusy(false);
    }
  }

  if (registeredUser) {
    return (
      <SignInLayout
        offline={offline}
        action={<Button onClick={() => onDone(registeredUser)}>Continue to ClassQuiz</Button>}
      >
        <h1>Passkey ready</h1>
        <p>You can now sign in on this phone without Google.</p>
        <InstallInvite />
      </SignInLayout>
    );
  }

  if (adding) {
    return (
      <SignInLayout
        offline={offline}
        action={
          <Button
            loading={busy}
            disabled={busy || offline}
            onClick={() => void run(() => registerPasskey(label))}
          >
            {busy ? "Waiting for your device" : "Create passkey"}
          </Button>
        }
      >
        {mode === "register" && <SetupSteps current={3} />}
        <div className="screen-heading">
          <h1>Make this phone yours</h1>
          <p>
            A passkey uses your fingerprint, face or screen lock. Next time you open ClassQuiz on
            this phone, you're signed in without Google.
          </p>
        </div>
        {error && <SignInMessage>{error}</SignInMessage>}
        <form
          className="signin-form"
          onSubmit={(event) => {
            event.preventDefault();
            void run(() => registerPasskey(label));
          }}
        >
          <TextInput
            label="Name this device"
            maxLength={60}
            value={label}
            hint="So you can tell your devices apart, for example My phone."
            onInput={(event) => setLabel(event.currentTarget.value)}
          />
        </form>
        {user && mode === "signin" && (
          <Button variant="ghost" onClick={() => setAdding(false)} disabled={busy}>
            Use a passkey I already have
          </Button>
        )}
      </SignInLayout>
    );
  }

  return (
    <SignInLayout
      offline={offline}
      action={
        <Button
          loading={busy}
          disabled={busy || offline}
          onClick={() => void run(() => signInWithPasskey())}
        >
          {busy ? "Waiting for your device" : "Sign in with passkey"}
        </Button>
      }
    >
      <div className="screen-heading">
        <h1>{user ? `Welcome back, ${user.name.split(" ")[0]}` : "Sign in with your passkey"}</h1>
        <p>Use the fingerprint, face or screen lock you set up on this phone.</p>
      </div>
      {error && <SignInMessage>{error}</SignInMessage>}
      <div className="signin-alternatives">
        {canAddDevice(user) && (
          <Button variant="secondary" onClick={() => setAdding(true)} disabled={busy}>
            Set up this device instead
          </Button>
        )}
        {user && !canAddDevice(user) && (
          <>
            <p className="field-helper">
              Your account is on another phone. Use your passkey there, or move your account here.
            </p>
            {/* F89 (B61): ask for a phone change; once approved, add the passkey on this phone */}
            <MovePhone offline={offline} onApproved={() => setAdding(true)} />
          </>
        )}
        <GoogleButton variant="ghost" onClick={onRestart} disabled={busy}>
          Continue with Google instead
        </GoogleButton>
      </div>
    </SignInLayout>
  );
}
