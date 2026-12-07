import type { ButtonHTMLAttributes, InputHTMLAttributes, ReactNode } from "react";
import Modal from "./Modal";
import { SkeletonList } from "./Skeleton";
import { ToastItem } from "./Toast";
import { buttonClassName, type ButtonSize, type ButtonVariant, type VisualState } from "./ui";

export type IconName =
  | "home"
  | "quiz"
  | "chart"
  | "user"
  | "menu"
  | "check"
  | "close"
  | "info"
  | "warning"
  | "wifiOff"
  | "sparkles"
  | "arrowRight"
  | "inbox"
  | "refresh"
  | "location"
  | "play";

export function Icon({ name, size = 24 }: { name: IconName; size?: number }) {
  const paths: Record<IconName, ReactNode> = {
    home: (
      <>
        <path d="m3 11 9-8 9 8" />
        <path d="M5 10v11h14V10M9 21v-7h6v7" />
      </>
    ),
    quiz: (
      <>
        <rect x="4" y="3" width="16" height="18" rx="2" />
        <path d="M8 8h8M8 12h5M8 16h7" />
      </>
    ),
    chart: (
      <>
        <path d="M4 20V10M10 20V4M16 20v-7M22 20H2" />
      </>
    ),
    user: (
      <>
        <circle cx="12" cy="8" r="4" />
        <path d="M4 21c0-4 3.6-7 8-7s8 3 8 7" />
      </>
    ),
    menu: <path d="M4 7h16M4 12h16M4 17h16" />,
    check: <path d="m5 12 4 4L19 6" />,
    close: <path d="m6 6 12 12M18 6 6 18" />,
    info: (
      <>
        <circle cx="12" cy="12" r="9" />
        <path d="M12 11v6M12 7h.01" />
      </>
    ),
    warning: (
      <>
        <path d="M12 3 2.8 20h18.4L12 3Z" />
        <path d="M12 9v5M12 17h.01" />
      </>
    ),
    wifiOff: (
      <>
        <path d="m3 3 18 18M8.5 8.5A9.8 9.8 0 0 1 21 10M3 10a15 15 0 0 1 2.3-1.7M6.5 14a8 8 0 0 1 6.7-2.2M9.7 17.5a3.4 3.4 0 0 1 4.6 0M12 21h.01" />
      </>
    ),
    sparkles: (
      <>
        <path d="m12 3 1.2 3.8L17 8l-3.8 1.2L12 13l-1.2-3.8L7 8l3.8-1.2L12 3ZM19 14l.7 2.3L22 17l-2.3.7L19 20l-.7-2.3L16 17l2.3-.7L19 14ZM5 13l.7 2.3L8 16l-2.3.7L5 19l-.7-2.3L2 16l2.3-.7L5 13Z" />
      </>
    ),
    arrowRight: <path d="M5 12h14m-5-5 5 5-5 5" />,
    inbox: (
      <>
        <path d="M4 5h16l1 13H3L4 5Z" />
        <path d="M3.5 14H8l2 2h4l2-2h4.5" />
      </>
    ),
    refresh: (
      <>
        <path d="M20 7v5h-5" />
        <path d="M18.5 16a8 8 0 1 1 1.3-7L20 12" />
      </>
    ),
    location: (
      <>
        <path d="M12 21s-7-6.2-7-11a7 7 0 0 1 14 0c0 4.8-7 11-7 11z" />
        <circle cx="12" cy="10" r="2.5" />
      </>
    ),
    play: (
      <>
        <circle cx="12" cy="12" r="9" />
        <path d="m10 8 6 4-6 4V8Z" />
      </>
    ),
  };
  return (
    <svg
      className="icon"
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {paths[name]}
    </svg>
  );
}

export type { ButtonSize, ButtonVariant, VisualState } from "./ui";

/**
 * primary / secondary / ghost / danger ("destructive" is the older name) × sm / md / lg. Every size is at
 * least 44 px tall. `loading` shows a spinner, keeps the button's width and sets aria-busy.
 */
export function Button({
  variant = "primary",
  size = "md",
  visualState = "default",
  loading = false,
  className,
  children,
  disabled,
  ...props
}: ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: ButtonVariant;
  size?: ButtonSize;
  visualState?: VisualState;
  loading?: boolean;
}) {
  const isLoading = loading || visualState === "loading";
  return (
    <button
      {...props}
      className={buttonClassName({
        variant,
        size,
        visualState,
        loading: isLoading,
        className: className as string | undefined,
      })}
      disabled={disabled || visualState === "disabled" || isLoading}
      aria-busy={isLoading || undefined}
    >
      {isLoading && <span className="spinner" aria-hidden="true" />}
      <span className="button__label">{children}</span>
    </button>
  );
}

type FieldState = "default" | "focus" | "filled" | "error" | "disabled";

export function TextInput({
  label,
  state = "default",
  error,
  hint,
  ...props
}: InputHTMLAttributes<HTMLInputElement> & {
  label: string;
  state?: FieldState;
  error?: string;
  hint?: string;
}) {
  const invalid = state === "error" || Boolean(error);
  return (
    <label className={`field is-${invalid ? "error" : state}`}>
      <span>{label}</span>
      <input
        disabled={state === "disabled"}
        value={state === "filled" ? "Introduction to Biology" : undefined}
        readOnly={state === "filled"}
        aria-invalid={invalid || undefined}
        {...props}
      />
      {hint && !invalid && <small className="field-hint">{hint}</small>}
      {invalid && (
        <small>
          <Icon name="warning" size={16} /> {error ?? "Please enter a value"}
        </small>
      )}
    </label>
  );
}

export function PinInput({ state = "default" }: { state?: FieldState }) {
  return (
    <fieldset className={`pin-field is-${state}`} disabled={state === "disabled"}>
      <legend>6-digit PIN</legend>
      <div>
        {[0, 1, 2, 3, 4, 5].map((digit) => (
          <input
            key={digit}
            aria-label={`Digit ${digit + 1}`}
            inputMode="numeric"
            maxLength={1}
            value={state === "filled" ? String(digit + 1) : ""}
            readOnly
          />
        ))}
      </div>
      {state === "error" && (
        <small>
          <Icon name="warning" size={16} /> Check the code
        </small>
      )}
    </fieldset>
  );
}

export function Select({ label, state = "default" }: { label: string; state?: FieldState }) {
  return (
    <label className={`field is-${state}`}>
      <span>{label}</span>
      <select disabled={state === "disabled"} defaultValue={state === "filled" ? "biology" : ""}>
        <option value="" disabled>
          Choose a subject
        </option>
        <option value="biology">Biology</option>
        <option value="history">History</option>
      </select>
      {state === "error" && (
        <small>
          <Icon name="warning" size={16} /> Select an option
        </small>
      )}
    </label>
  );
}

export function Toggle({ label, state = "default" }: { label: string; state?: FieldState }) {
  const checked = state === "filled";
  return (
    <label className={`toggle-row is-${state}`}>
      <span>{label}</span>
      <input type="checkbox" checked={checked} disabled={state === "disabled"} readOnly />
      <span className="toggle-track" aria-hidden="true">
        <span />
      </span>
      {state === "error" && <small>Required</small>}
    </label>
  );
}

type OptionState = "default" | "selected" | "correct" | "incorrect" | "disabled";
export function OptionButton({
  letter,
  children,
  state = "default",
}: {
  letter: "A" | "B" | "C" | "D";
  children: ReactNode;
  state?: OptionState;
}) {
  const stateIcon = state === "correct" ? "check" : state === "incorrect" ? "close" : null;
  return (
    <button className={`option-button is-${state}`} disabled={state === "disabled"}>
      <span className="option-letter">{letter}</span>
      <span>{children}</span>
      {stateIcon && <Icon name={stateIcon} size={20} />}
    </button>
  );
}

export function CountdownRing({ state = "normal" }: { state?: "normal" | "low" | "expired" }) {
  const value = state === "normal" ? 24 : state === "low" ? 5 : 0;
  return (
    <div className={`countdown is-${state}`} role="timer" aria-label={`${value} seconds remaining`}>
      <svg viewBox="0 0 80 80">
        <circle cx="40" cy="40" r="34" />
        <circle className="countdown-value" cx="40" cy="40" r="34" />
      </svg>
      <strong>{value}</strong>
      <span>{state === "expired" ? "Time" : "sec"}</span>
    </div>
  );
}

export function ProgressBar({ value = 60, label }: { value?: number; label?: string }) {
  return (
    <div className="progress-wrap">
      {label && (
        <div className="progress-label">
          <span>{label}</span>
          <span>{value}%</span>
        </div>
      )}
      <div
        className="progress"
        role="progressbar"
        aria-valuenow={value}
        aria-valuemin={0}
        aria-valuemax={100}
      >
        <span style={{ width: `${value}%` }} />
      </div>
    </div>
  );
}

export function StepProgress({ current = 3, total = 5 }: { current?: number; total?: number }) {
  return (
    <div className="step-progress">
      <div>
        <strong>
          Question {current} of {total}
        </strong>
        <span>{Math.round((current / total) * 100)}% complete</span>
      </div>
      <ProgressBar value={(current / total) * 100} />
    </div>
  );
}

export function Card({ children, className = "" }: { children: ReactNode; className?: string }) {
  return <div className={`card ${className}`}>{children}</div>;
}

export function StatCard({
  label,
  value,
  detail,
}: {
  label: string;
  value: string;
  detail: string;
}) {
  return (
    <Card className="stat-card">
      <span>{label}</span>
      <strong>{value}</strong>
      <small>{detail}</small>
    </Card>
  );
}

export function ListRow({
  title,
  description,
  icon = "quiz",
}: {
  title: string;
  description: string;
  icon?: IconName;
}) {
  return (
    <div className="list-row">
      <span className="row-icon">
        <Icon name={icon} />
      </span>
      <span>
        <strong>{title}</strong>
        <small>{description}</small>
      </span>
      <Icon name="arrowRight" />
    </div>
  );
}

export function RankRow({
  rank,
  name,
  score,
  time,
  own = false,
}: {
  rank: number;
  name: string;
  score: string;
  time: string;
  own?: boolean;
}) {
  return (
    <div className={`rank-row ${own ? "is-own" : ""}`}>
      <strong>{rank}</strong>
      <span className="avatar">{name.slice(0, 2).toUpperCase()}</span>
      <span className="rank-name">
        <b>
          {name}
          {own && " (You)"}
        </b>
        <small>{time}</small>
      </span>
      <b>{score}</b>
    </div>
  );
}

export function StatusBadge({ status }: { status: "Live" | "Draft" | "Complete" | "Offline" }) {
  return (
    <span className={`badge badge--${status.toLowerCase()}`}>
      <span />
      {status}
    </span>
  );
}

export function AIBadge() {
  return (
    <span className="badge badge--ai">
      <Icon name="sparkles" size={16} />
      AI generated
    </span>
  );
}

type BannerVariant = "offline" | "info" | "error";
const bannerConfig: Record<BannerVariant, { icon: IconName; title: string; body: string }> = {
  offline: { icon: "wifiOff", title: "You’re offline", body: "Check your connection to continue." },
  info: {
    icon: "info",
    title: "Quick tip",
    body: "You can change your answer before time runs out.",
  },
  error: {
    icon: "warning",
    title: "Something went wrong",
    body: "Your answer wasn’t sent. Please try again.",
  },
};
export function Banner({ variant }: { variant: BannerVariant }) {
  const item = bannerConfig[variant];
  return (
    <div className={`banner banner--${variant}`}>
      <Icon name={item.icon} />
      <span>
        <strong>{item.title}</strong>
        <small>{item.body}</small>
      </span>
    </div>
  );
}
export const OfflineBanner = () => <Banner variant="offline" />;
export const InfoBanner = () => <Banner variant="info" />;
export const ErrorBanner = () => <Banner variant="error" />;

export function Toast({ onClose }: { onClose: () => void }) {
  return (
    <ToastItem
      title="Changes saved"
      description="Your settings are up to date."
      onClose={onClose}
    />
  );
}

export function Dialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  return (
    <Modal
      open={open}
      onClose={onClose}
      icon={<Icon name="warning" />}
      title="Leave this quiz?"
      description="Your answers so far are saved, but you can't rejoin this lap."
      actions={
        <>
          <Button variant="secondary" onClick={onClose}>
            Stay
          </Button>
          <Button variant="danger" onClick={onClose}>
            Leave quiz
          </Button>
        </>
      }
    />
  );
}

export function BottomSheet({ open, onClose }: { open: boolean; onClose: () => void }) {
  return (
    <Modal
      open={open}
      onClose={onClose}
      variant="sheet"
      title="Choose an action"
      description="Pick what to do with this quiz."
      actions={
        <Button variant="secondary" onClick={onClose}>
          Close
        </Button>
      }
    />
  );
}

/** An empty list or screen: says what's missing and offers the next step. */
export function EmptyState({
  icon = "inbox",
  title = "Nothing here yet",
  description = "Items you add will appear in this space.",
  action,
}: {
  icon?: IconName;
  title?: ReactNode;
  description?: ReactNode;
  action?: ReactNode;
}) {
  return (
    <div className="empty-state">
      <span className="state-icon" aria-hidden="true">
        <Icon name={icon} />
      </span>
      <h2>{title}</h2>
      <p>{description}</p>
      {action === undefined ? <Button variant="secondary">Add first item</Button> : action}
    </div>
  );
}

export function LoadingSkeleton() {
  return <SkeletonList rows={1} label="Loading content" />;
}

export function ErrorState() {
  return (
    <div className="state-card">
      <span className="state-icon state-icon--error">
        <Icon name="warning" />
      </span>
      <strong>Couldn’t load content</strong>
      <p>Check your connection and try again.</p>
      <Button variant="secondary">
        <Icon name="refresh" size={20} />
        Try again
      </Button>
    </div>
  );
}

const navItems: { label: string; icon: IconName }[] = [
  { label: "Home", icon: "home" },
  { label: "Quizzes", icon: "quiz" },
  { label: "Results", icon: "chart" },
  { label: "Profile", icon: "user" },
];

export function MobileBottomBar() {
  return (
    <nav className="mobile-nav" aria-label="Mobile navigation">
      {navItems.map((item, index) => (
        <button className={index === 0 ? "is-active" : ""} key={item.label}>
          <Icon name={item.icon} />
          <span>{item.label}</span>
        </button>
      ))}
    </nav>
  );
}

export function TabletSideRail() {
  return (
    <nav className="tablet-rail" aria-label="Tablet navigation">
      <span className="brand-mark">Q</span>
      {navItems.map((item, index) => (
        <button className={index === 0 ? "is-active" : ""} key={item.label} aria-label={item.label}>
          <Icon name={item.icon} />
        </button>
      ))}
    </nav>
  );
}

export function DesktopSidebar() {
  return (
    <nav className="desktop-sidebar" aria-label="Desktop navigation">
      <div className="brand">
        <span className="brand-mark">Q</span>
        <strong>QuickClass</strong>
      </div>
      <div>
        {navItems.map((item, index) => (
          <button className={index === 0 ? "is-active" : ""} key={item.label}>
            <Icon name={item.icon} />
            <span>{item.label}</span>
          </button>
        ))}
      </div>
      <div className="sidebar-user">
        <span className="avatar">AL</span>
        <span>
          <strong>Alex Lee</strong>
          <small>Lecturer</small>
        </span>
      </div>
    </nav>
  );
}
