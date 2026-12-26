/**
 * Small vibrations on phones that support them. `navigator.vibrate` doesn't exist on iPhone (Safari), so every
 * call checks for it first and nothing here ever throws. Whether the student wants vibration (their `haptics`
 * setting) is passed in by the caller.
 */

type Vibrator = { vibrate?: (pattern: number | number[]) => boolean };

/** A short buzz when an answer is chosen. */
export const TAP_MS = 15;
/** A happy rhythm for a correct answer: buzz, pause, buzz, pause, longer buzz. */
export const HAPPY_PATTERN: readonly number[] = [20, 40, 20, 40, 45];

const browserVibrator = (): Vibrator | undefined =>
  typeof navigator === "undefined" ? undefined : (navigator as Vibrator);

/** True where the browser can vibrate the phone. */
export function canVibrate(device: Vibrator | undefined = browserVibrator()): boolean {
  return typeof device?.vibrate === "function";
}

/** Vibrates when the student has it on and the phone can; true when the phone took the pattern. */
export function vibrate(
  pattern: number | readonly number[],
  enabled: boolean,
  device: Vibrator | undefined = browserVibrator(),
): boolean {
  if (!enabled || !device || typeof device.vibrate !== "function") return false;
  try {
    return device.vibrate(typeof pattern === "number" ? pattern : [...pattern]) !== false;
  } catch {
    return false;
  }
}

export const tapBuzz = (enabled: boolean, device?: Vibrator) => vibrate(TAP_MS, enabled, device);

export const happyBuzz = (enabled: boolean, device?: Vibrator) =>
  vibrate(HAPPY_PATTERN, enabled, device);

/** F87: one longer, softer buzz for a wrong answer: clearly different from the happy rhythm. */
export const WRONG_PATTERN: readonly number[] = [70];

export const wrongBuzz = (enabled: boolean, device?: Vibrator) =>
  vibrate(WRONG_PATTERN, enabled, device);
