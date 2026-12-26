import { afterEach, describe, expect, it, vi } from "vitest";
import { CUES, play, resetSound } from "./sound";

function fakeContext() {
  const started: number[] = [];
  const node = () => ({
    connect: vi.fn().mockReturnThis(),
    frequency: { value: 0 },
    gain: {
      setValueAtTime: vi.fn(),
      linearRampToValueAtTime: vi.fn(),
      exponentialRampToValueAtTime: vi.fn(),
    },
    start: vi.fn((at: number) => started.push(at)),
    stop: vi.fn(),
    type: "sine",
  });
  const ctx = {
    currentTime: 10,
    destination: {},
    state: "running",
    resume: vi.fn(),
    createOscillator: vi.fn(node),
    createGain: vi.fn(node),
  };
  return { ctx, started };
}

afterEach(() => resetSound());

describe("F87: quiz sounds", () => {
  it("play nothing when the student has sound off", () => {
    const { ctx } = fakeContext();
    expect(play("correct", false, () => ctx as never)).toBe(false);
    expect(ctx.createOscillator).not.toHaveBeenCalled();
  });

  it("schedule each note of a cue, short and quiet", () => {
    const { ctx, started } = fakeContext();
    expect(play("lap", true, () => ctx as never)).toBe(true);
    expect(started).toEqual(CUES.lap.map(([, at]) => 10 + at));
    for (const notes of Object.values(CUES)) {
      for (const [, at, length] of notes) expect(at + length).toBeLessThan(0.5);
    }
  });

  it("never throws without Web Audio", () => {
    expect(
      play("wrong", true, () => {
        throw new Error("no audio");
      }),
    ).toBe(false);
  });
});
