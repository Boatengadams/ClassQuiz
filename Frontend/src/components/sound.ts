/**
 * F87: short quiz sounds made in the browser (Web Audio): nothing to download, so they cost no data on 3G. Whether
 * the student wants them is their `sound` setting, stored on the server (B58) and passed in by the caller. The audio
 * context starts on the first tap (browsers only allow sound after one), and nothing here ever throws.
 */

export type Cue = "correct" | "wrong" | "lap" | "tick";

/** Each cue as notes: [frequency Hz, start s, length s]. Quiet and short: under half a second. */
export const CUES: Record<Cue, readonly (readonly [number, number, number])[]> = {
  // a bright rising pair
  correct: [
    [660, 0, 0.12],
    [990, 0.1, 0.18],
  ],
  // one soft, low note: clear, never harsh
  wrong: [[220, 0, 0.28]],
  // a quick three-note "go"
  lap: [
    [523, 0, 0.1],
    [659, 0.09, 0.1],
    [784, 0.18, 0.16],
  ],
  // a tiny click for the last seconds
  tick: [[1200, 0, 0.03]],
};

type AudioLike = Pick<AudioContext, "currentTime" | "destination" | "state" | "resume"> & {
  createOscillator: () => OscillatorNode;
  createGain: () => GainNode;
};

let context: AudioLike | null = null;

function audio(create?: () => AudioLike): AudioLike | null {
  if (context) return context;
  try {
    const Ctor =
      typeof window === "undefined"
        ? undefined
        : (window.AudioContext ??
          (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext);
    context = create ? create() : Ctor ? new Ctor() : null;
  } catch {
    context = null;
  }
  return context;
}

/** Plays a cue when the student has sound on; true when it was scheduled. */
export function play(cue: Cue, enabled: boolean, create?: () => AudioLike): boolean {
  if (!enabled) return false;
  const ctx = audio(create);
  if (!ctx) return false;
  try {
    if (ctx.state === "suspended") void ctx.resume();
    const start = ctx.currentTime;
    for (const [frequency, at, length] of CUES[cue]) {
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = cue === "wrong" ? "triangle" : "sine";
      osc.frequency.value = frequency;
      // a quick fade in and out, so no clicks
      gain.gain.setValueAtTime(0, start + at);
      gain.gain.linearRampToValueAtTime(cue === "tick" ? 0.05 : 0.12, start + at + 0.015);
      gain.gain.exponentialRampToValueAtTime(0.0001, start + at + length);
      osc.connect(gain).connect(ctx.destination);
      osc.start(start + at);
      osc.stop(start + at + length + 0.02);
    }
    return true;
  } catch {
    return false;
  }
}

/** For tests: forget the audio context. */
export function resetSound(): void {
  context = null;
}
