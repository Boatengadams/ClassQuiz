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
