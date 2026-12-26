import { describe, expect, it, vi } from "vitest";
import { canVibrate, happyBuzz, HAPPY_PATTERN, tapBuzz, TAP_MS, vibrate } from "./haptics";

describe("haptics", () => {
  it("buzzes briefly on a tap and with a pattern for a correct answer", () => {
    const device = { vibrate: vi.fn(() => true) };
    expect(tapBuzz(true, device)).toBe(true);
    expect(happyBuzz(true, device)).toBe(true);
    expect(device.vibrate.mock.calls).toEqual([[TAP_MS], [[...HAPPY_PATTERN]]]);
    expect(TAP_MS).toBeLessThanOrEqual(20);
  });

  it("stays silent when the student has vibration off", () => {
    const device = { vibrate: vi.fn(() => true) };
    expect(tapBuzz(false, device)).toBe(false);
    expect(happyBuzz(false, device)).toBe(false);
    expect(device.vibrate).not.toHaveBeenCalled();
  });

  it("does nothing, without an error, where vibrate is missing (iPhone)", () => {
    expect(canVibrate({})).toBe(false);
    expect(canVibrate(undefined)).toBe(false);
    expect(tapBuzz(true, {})).toBe(false);
    expect(vibrate(TAP_MS, true, undefined)).toBe(false);
    // Node has a navigator without vibrate: the default device is guarded too
    expect(() => tapBuzz(true)).not.toThrow();
    expect(tapBuzz(true)).toBe(false);
  });

  it("knows a phone that can vibrate", () => {
    expect(canVibrate({ vibrate: () => true })).toBe(true);
  });

  it("swallows a browser that refuses or throws", () => {
    expect(tapBuzz(true, { vibrate: () => false })).toBe(false);
    expect(
      tapBuzz(true, {
        vibrate: () => {
          throw new Error("blocked");
        },
      }),
    ).toBe(false);
  });
});

describe("F87: a wrong answer's buzz", () => {
  it("is one longer buzz, different from the happy rhythm", async () => {
    const { wrongBuzz, WRONG_PATTERN, HAPPY_PATTERN } = await import("./haptics");
    const device = { vibrate: vi.fn(() => true) };
    expect(wrongBuzz(true, device)).toBe(true);
    expect(device.vibrate).toHaveBeenCalledWith([...WRONG_PATTERN]);
    expect(WRONG_PATTERN).not.toEqual(HAPPY_PATTERN);
    expect(wrongBuzz(false, device)).toBe(false);
  });
});
