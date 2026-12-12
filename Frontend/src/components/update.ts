/**
 * F69: "a new version is ready" state. The service worker waits (registerType "prompt") until the user reloads;
 * screens that must not be interrupted (a quiz lap) mark themselves busy, and the bar waits until they are done.
 * Kept in memory only: dismissing hides the bar for this visit.
 */

export type UpdateState = { waiting: boolean; busy: number; dismissed: boolean };

let state: UpdateState = { waiting: false, busy: 0, dismissed: false };
const listeners = new Set<() => void>();

function set(next: UpdateState) {
  state = next;
  for (const listener of listeners) listener();
}

export const getUpdateState = (): UpdateState => state;

export function subscribeUpdate(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** The bar shows only when a version is waiting, nothing is busy and it wasn't closed this visit. */
export function showsUpdateBar(value: UpdateState): boolean {
  return value.waiting && value.busy === 0 && !value.dismissed;
}

export function markUpdateWaiting() {
  if (!state.waiting) set({ ...state, waiting: true });
}

export function dismissUpdate() {
  set({ ...state, dismissed: true });
}

/** Marks a screen busy (no bar while it is open). Returns the function that ends it; calling it twice is safe. */
export function holdUpdate(): () => void {
  set({ ...state, busy: state.busy + 1 });
  let released = false;
  return () => {
    if (released) return;
    released = true;
    set({ ...state, busy: Math.max(0, state.busy - 1) });
  };
}

/** For tests only. */
export function resetUpdateState() {
  set({ waiting: false, busy: 0, dismissed: false });
}
