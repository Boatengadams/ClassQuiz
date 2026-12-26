/** Pure helpers for the UI primitives (no JSX, so they can be unit-tested in Node). */

export type ButtonVariant = "primary" | "secondary" | "ghost" | "danger" | "destructive";
export type ButtonSize = "sm" | "md" | "lg";
/** Forced states for the design-system page; real screens use `loading`/`disabled` and the browser's own states. */
export type VisualState = "default" | "pressed" | "focus" | "disabled" | "loading";

export function buttonClassName(options: {
  variant?: ButtonVariant;
  size?: ButtonSize;
  visualState?: VisualState;
  loading?: boolean;
  className?: string;
}): string {
  const variant = options.variant === "destructive" ? "danger" : (options.variant ?? "primary");
  const state = options.loading ? "loading" : (options.visualState ?? "default");
  return [
    "button",
    `button--${variant}`,
    `button--${options.size ?? "md"}`,
    `is-${state}`,
    options.className,
  ]
    .filter(Boolean)
    .join(" ");
}

const FOCUSABLE = [
  "a[href]",
  "button:not([disabled])",
  "input:not([disabled]):not([type='hidden'])",
  "select:not([disabled])",
  "textarea:not([disabled])",
  "[tabindex]:not([tabindex='-1'])",
].join(",");

/** The keyboard-focusable elements inside a container, in tab order. */
export function focusableIn(container: ParentNode): HTMLElement[] {
  return Array.from(container.querySelectorAll<HTMLElement>(FOCUSABLE)).filter(
    (element) => !element.hasAttribute("inert") && element.getAttribute("aria-hidden") !== "true",
  );
}

/**
 * Where Tab should move inside a dialog: wraps from the last element to the first and back.
 * Returns null when the browser's default move stays inside.
 */
export function nextFocusInTrap(
  focusable: readonly HTMLElement[],
  active: Element | null,
  shiftKey: boolean,
): HTMLElement | null {
  if (focusable.length === 0) return null;
  const first = focusable[0];
  const last = focusable[focusable.length - 1];
  const index = active ? focusable.indexOf(active as HTMLElement) : -1;
  if (index === -1) return shiftKey ? last : first;
  if (shiftKey && active === first) return last;
  if (!shiftKey && active === last) return first;
  return null;
}

export type ToastTone = "success" | "error" | "info";

/** Errors interrupt (role=alert); everything else is announced politely (role=status). */
export function toastRole(tone: ToastTone): "alert" | "status" {
  return tone === "error" ? "alert" : "status";
}

// ── F41: lap results ──

/**
 * Two initials for an avatar: the first letters of the first and the last word, letters only, so a full name
 * ("Kwame Yaw Asante") and the short form classmates see ("Kwame A.") give the same "KA". One word gives one.
 */
export function initials(name: string | null | undefined): string {
  const words = (name ?? "")
    .split(/\s+/)
    .map((w) => w.replace(/[^\p{L}\p{N}]/gu, ""))
    .filter(Boolean);
  if (words.length === 0) return "?";
  const first = words[0][0];
  const last = words.length > 1 ? words[words.length - 1][0] : "";
  return (first + last).toUpperCase();
}

/** The share of answers that must be correct for a top-3 rank to be celebrated. */
export const CELEBRATE_SHARE = 0.6;

/** Gold and a trophy only for a top-3 rank with at least 60 % correct: never a trophy on a low score. */
export function celebrates(rank: number, correct: number, total: number): boolean {
  return rank >= 1 && rank <= 3 && total > 0 && correct / total >= CELEBRATE_SHARE;
}

/** "Top x%" needs at least this many students to mean something. */
export const TOP_PERCENT_MIN_STUDENTS = 10;

/** The whole percent a rank sits in (at least 1), or null with fewer than 10 students. */
export function topPercent(rank: number, studentCount: number): number | null {
  if (studentCount < TOP_PERCENT_MIN_STUDENTS || rank < 1) return null;
  return Math.max(1, Math.ceil((rank / studentCount) * 100));
}

/** A podium needs three places. */
export const PODIUM_MIN_ROWS = 3;
export const showsPodium = (rows: number) => rows >= PODIUM_MIN_ROWS;

/** The countdown line after a lap: straight into the next lap when it is open, else back to the waiting room. */
export function countdownText(lap: number, nextUnlocked: boolean, seconds: number): string {
  return nextUnlocked
    ? `Lap ${lap + 1} starts in ${seconds} s`
    : `Back to the waiting room in ${seconds} s`;
}

/**
 * F88: the room sees what classmates see in the student app: first name and surname initial ("Kwame Asante" →
 * "Kwame A."), never the full register name the lecturer's own screen shows.
 */
export function shortName(full: string): string {
  const words = full.trim().split(/\s+/).filter(Boolean);
  if (words.length < 2) return words[0] ?? "";
  return `${words[0]} ${words[words.length - 1][0].toUpperCase()}.`;
}

/** The server still takes answers for 15 s after a quiz ends; with a margin, results are safe to show after this. */
export const ANSWER_GRACE_MS = 20_000;

/** F88: true once no student can still answer: the quiz ended and its answer grace has passed. */
export function answersClosed(status: string, endedAt: string | null, now: number): boolean {
  if (status !== "ended" || !endedAt) return false;
  return now >= Date.parse(endedAt) + ANSWER_GRACE_MS;
}
