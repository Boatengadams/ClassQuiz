import { afterEach, describe, expect, it, vi } from "vitest";
import { dismissToast, getToasts, MAX_TOASTS, showToast, subscribeToasts, TOAST_MS } from "./toast";

afterEach(() => {
  for (const t of getToasts()) dismissToast(t.id);
  vi.useRealTimers();
});

describe("toasts", () => {
  it("shows, tells listeners and goes away by itself", () => {
    vi.useFakeTimers();
    const seen: number[] = [];
    const stop = subscribeToasts(() => seen.push(getToasts().length));
    showToast("Saved", { description: "Your class is ready." });
    expect(getToasts()).toMatchObject([{ title: "Saved", description: "Your class is ready.", tone: "success" }]);
    vi.advanceTimersByTime(TOAST_MS);
    expect(getToasts()).toEqual([]);
    expect(seen).toEqual([1, 0]);
    stop();
  });

  it("keeps at most a few, dropping the oldest, and can be dismissed", () => {
    for (let i = 0; i < MAX_TOASTS + 2; i++) showToast(`Toast ${i}`);
    expect(getToasts().map((t) => t.title)).toEqual(["Toast 2", "Toast 3", "Toast 4"]);
    dismissToast(getToasts()[0].id);
    expect(getToasts()).toHaveLength(2);
  });
});
