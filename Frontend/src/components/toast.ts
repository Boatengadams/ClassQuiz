/**
 * App-wide toasts (F31): `showToast("Saved")` from anywhere; `ToastHost` (mounted once in main.tsx) shows them.
 * Confirmations only: errors stay inline next to what caused them, so they are never missed.
 */

export type ToastTone = "success" | "info";
export type ToastMessage = { id: number; title: string; description?: string; tone: ToastTone };

/** How long a toast stays; long enough to read two short lines. */
export const TOAST_MS = 4500;
/** At most this many at once: a new one pushes the oldest out. */
export const MAX_TOASTS = 3;

let items: ToastMessage[] = [];
let nextId = 1;
const listeners = new Set<() => void>();
const timers = new Map<number, ReturnType<typeof setTimeout>>();

function emit() {
  for (const listener of listeners) listener();
}

export function getToasts(): ToastMessage[] {
  return items;
}

export function subscribeToasts(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function dismissToast(id: number) {
  const timer = timers.get(id);
  if (timer) clearTimeout(timer);
  timers.delete(id);
  const next = items.filter((t) => t.id !== id);
  if (next.length !== items.length) {
    items = next;
    emit();
  }
}

export function showToast(
  title: string,
  options: { description?: string; tone?: ToastTone; durationMs?: number } = {},
): number {
  const id = nextId++;
  items = [...items, { id, title, description: options.description, tone: options.tone ?? "success" }];
  while (items.length > MAX_TOASTS) dismissToast(items[0].id);
  timers.set(id, setTimeout(() => dismissToast(id), options.durationMs ?? TOAST_MS));
  emit();
  return id;
}
