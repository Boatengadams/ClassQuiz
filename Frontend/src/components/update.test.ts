import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  dismissUpdate,
  getUpdateState,
  holdUpdate,
  markUpdateWaiting,
  resetUpdateState,
  showsUpdateBar,
  subscribeUpdate,
} from "./update";

beforeEach(() => resetUpdateState());

describe("new-version bar", () => {
  it("shows only once a version is waiting", () => {
    expect(showsUpdateBar(getUpdateState())).toBe(false);
    markUpdateWaiting();
    expect(showsUpdateBar(getUpdateState())).toBe(true);
  });

  it("waits while a screen is busy, and shows when the last one is done", () => {
    markUpdateWaiting();
    const quiz = holdUpdate();
    const other = holdUpdate();
    expect(showsUpdateBar(getUpdateState())).toBe(false);
    quiz();
    expect(showsUpdateBar(getUpdateState())).toBe(false);
    other();
    expect(showsUpdateBar(getUpdateState())).toBe(true);
  });

  it("releasing a hold twice doesn't release someone else's", () => {
    markUpdateWaiting();
    const first = holdUpdate();
    holdUpdate();
    first();
    first();
    expect(getUpdateState().busy).toBe(1);
    expect(showsUpdateBar(getUpdateState())).toBe(false);
  });

  it("stays hidden for this visit once closed", () => {
    markUpdateWaiting();
    dismissUpdate();
    expect(showsUpdateBar(getUpdateState())).toBe(false);
    markUpdateWaiting();
    expect(showsUpdateBar(getUpdateState())).toBe(false);
  });

  it("tells listeners about changes", () => {
    const listener = vi.fn();
    const stop = subscribeUpdate(listener);
    markUpdateWaiting();
    markUpdateWaiting();
    expect(listener).toHaveBeenCalledTimes(1);
    stop();
    dismissUpdate();
    expect(listener).toHaveBeenCalledTimes(1);
  });
});
