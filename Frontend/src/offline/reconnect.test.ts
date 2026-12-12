import { afterEach, describe, expect, it, vi } from "vitest";
import { watchReconnect } from "./reconnect";

describe("watchReconnect", () => {
  afterEach(() => vi.restoreAllMocks());

  it("flushes on reconnect and when the page becomes visible, then cleans up", () => {
    const win = new EventTarget();
    const doc = Object.assign(new EventTarget(), { visibilityState: "hidden" as string });
    const flush = vi.fn();
    const cleanup = watchReconnect(win, doc, flush);

    win.dispatchEvent(new Event("online"));
    expect(flush).toHaveBeenCalledTimes(1);

    doc.visibilityState = "visible";
    doc.dispatchEvent(new Event("visibilitychange"));
    expect(flush).toHaveBeenCalledTimes(2);

    doc.visibilityState = "hidden";
    doc.dispatchEvent(new Event("visibilitychange"));
    expect(flush).toHaveBeenCalledTimes(2);

    cleanup();
    win.dispatchEvent(new Event("online"));
    doc.visibilityState = "visible";
    doc.dispatchEvent(new Event("visibilitychange"));
    expect(flush).toHaveBeenCalledTimes(2);
  });
});
