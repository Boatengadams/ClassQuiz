import type { ReactNode } from "react";
import { Icon, OfflineBanner } from "../components/Foundation";
import ClassQuizLogo from "../components/ClassQuizLogo";

/** The student column with an optional sticky action bar (same layout as the rest of the student flow). */
export function SignInLayout({
  children,
  offline,
  action,
}: {
  children: ReactNode;
  offline: boolean;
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
        <div className="student-content">
          <div className="signin-brand">
            <span className="app-mark app-mark--small">
              <ClassQuizLogo />
            </span>
            <strong>Class Quiz</strong>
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

/** An error the student can act on. */
export function SignInMessage({ children }: { children: ReactNode }) {
  return (
    <div className="signin-message" role="alert">
      <Icon name="warning" size={20} />
      <p>{children}</p>
    </div>
  );
}
