import type { ReactNode } from "react";
import { Button, Icon, OfflineBanner } from "../components/Foundation";
import ClassQuizLogo from "../components/ClassQuizLogo";

/** The student column with an optional sticky action bar (same layout as the rest of the student flow). */
export function SignInLayout({
  children,
  offline,
  action,
  corner,
}: {
  children: ReactNode;
  offline: boolean;
  action?: ReactNode;
  /** Top right of the brand row: the signed-in student's profile button. */
  corner?: ReactNode;
}) {
  return (
    <div className="student-layout">
      {offline && (
        <div className="student-offline">
          <OfflineBanner />
        </div>
      )}
      <main className="student-column">
        <div className="student-content">
          <div className="signin-brand">
            <span className="app-mark app-mark--small">
              <ClassQuizLogo />
            </span>
            <strong>Class Quiz</strong>
            {corner && <span className="signin-brand__corner">{corner}</span>}
          </div>
          {children}
        </div>
        {action && <div className="student-action">{action}</div>}
      </main>
    </div>
  );
}

const STEPS = ["Google", "Your details", "Passkey"] as const;

/** Where the student is in the one-time setup. */
export function SetupSteps({ current }: { current: 1 | 2 | 3 }) {
  return (
    <ol className="signin-steps" aria-label={`Step ${current} of ${STEPS.length}`}>
      {STEPS.map((label, index) => {
        const step = index + 1;
        const state = step < current ? "is-done" : step === current ? "is-current" : "";
        return (
          <li key={label} className={state} aria-current={step === current ? "step" : undefined}>
            <span aria-hidden="true">
              {step < current ? <Icon name="check" size={14} /> : step}
            </span>
            {label}
          </li>
        );
      })}
    </ol>
  );
}

/** Google's "G", in Google's own colours (brand colours, so not design tokens). */
export function GoogleMark({ size = 18 }: { size?: number }) {
  return (
    <svg viewBox="0 0 48 48" width={size} height={size} aria-hidden="true" focusable="false">
      <path
        fill="#EA4335"
        d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z"
      />
      <path
        fill="#4285F4"
        d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z"
      />
      <path
        fill="#FBBC05"
        d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z"
      />
      <path
        fill="#34A853"
        d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z"
      />
    </svg>
  );
}

/** "Continue with Google" with the Google logo on a white chip, so its colours show on any button colour. */
export function GoogleButton({
  onClick,
  loading = false,
  disabled = false,
  variant = "primary",
  children = "Continue with Google",
}: {
  onClick: () => void;
  loading?: boolean;
  disabled?: boolean;
  variant?: "primary" | "secondary" | "ghost";
  children?: ReactNode;
}) {
  return (
    <Button variant={variant} loading={loading} disabled={disabled} onClick={onClick}>
      <span className="google-chip">
        <GoogleMark />
      </span>
      {children}
    </Button>
  );
}

/** An error the student can act on. */
export function SignInMessage({ children }: { children: ReactNode }) {
  return (
    <div className="signin-message" role="alert">
      <Icon name="warning" size={20} />
      <p>{children}</p>
    </div>
  );
}
