import { endpoints } from "./endpoints";
import { getLap, getLapKey } from "./play";
import { studentRequest, studentTokens } from "./student";
import type { LapBundle, LapBundles, LapKey, ServedLap, ServedQuestion } from "./types";

/**
 * F86 (B57): the lecture's quiz, locked lap by lap, downloaded right after a correct lecturer code while the student
 * types their index number. Each lap opens with its key (`/quiz-runs/{runId}/laps/{lap}/key`) once the student is
 * checked in and the lap is open, so a lap starts with no question download.
 *
 * Bundles live only in this module's memory, never in storage, and keys are used once and never kept. Everything is
 * dropped when the quiz ends, when the quiz screen closes, and when the student who downloaded it is no longer the
 * one signed in (checked on every read, and every few seconds while anything is held).
 */

type Held = { owner: string; laps: Map<number, LapBundle> };

const held = new Map<string, Held>();
let watching: ReturnType<typeof setInterval> | null = null;

/** How often a sign-out is looked for while bundles are held. */
export const OWNER_CHECK_MS = 5_000;

/** The signed-in student, or null. */
const signedIn = (): string | null => studentTokens.studentId();

function startWatching() {
  if (watching !== null || typeof setInterval === "undefined") return;
  watching = setInterval(() => dropUnlessOwnedBy(signedIn()), OWNER_CHECK_MS);
}

function stopWatchingIfEmpty() {
  if (held.size === 0 && watching !== null) {
    clearInterval(watching);
    watching = null;
  }
}

/** Drops every run's bundles not downloaded by `student` (all of them when nobody is signed in). */
export function dropUnlessOwnedBy(student: string | null): void {
  for (const [runId, h] of held) {
    if (!student || h.owner !== student) held.delete(runId);
  }
  stopWatchingIfEmpty();
}

/** Drops one run's bundles, or every run's when none is named. */
export function dropBundles(runId?: string): void {
  if (runId === undefined) held.clear();
  else held.delete(runId);
  stopWatchingIfEmpty();
}

/** Keeps a run's bundles for the student who downloaded them. */
export function keepBundles(bundles: LapBundles, owner: string): void {
  held.set(bundles.runId, { owner, laps: new Map(bundles.laps.map((b) => [b.lap, b])) });
  startWatching();
}

/** The held bundle for this lap, only for the student who downloaded it. */
export function bundleFor(runId: string, lap: number): LapBundle | null {
  dropUnlessOwnedBy(signedIn());
  return held.get(runId)?.laps.get(lap) ?? null;
}

/** How many runs have bundles held (for tests). */
export const heldRuns = (): number => held.size;

/**
 * Downloads the locked laps for a correct lecturer code. Best effort: a failure only means the laps download the
 * usual way later, so it never reaches the screen. Never an attempt on the server.
 */
export async function preloadBundles(code: string): Promise<void> {
  const owner = signedIn();
  if (!owner) return;
  try {
    const bundles = await studentRequest<LapBundles>(
      `${endpoints.lapBundles}?code=${encodeURIComponent(code)}`,
    );
    // someone else may have signed in while it downloaded
    if (signedIn() === owner) keepBundles(bundles, owner);
  } catch {
    // no quiz, a code that changed, offline: the lap is fetched when it opens
  }
}

function fromBase64Url(text: string): Uint8Array<ArrayBuffer> {
  const base64 = text.replace(/-/g, "+").replace(/_/g, "/");
  const padded = base64 + "=".repeat((4 - (base64.length % 4)) % 4);
  const binary = atob(padded);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

/**
 * Opens one bundle with its key: AES-256-GCM, the bundle's 12-byte IV, the tag at the end of `data`. Throws when the
 * key doesn't fit (a question changed after the download, or the wrong key): the lap is then fetched instead.
 */
export async function openBundle(bundle: LapBundle, key: string): Promise<ServedQuestion[]> {
  const cryptoKey = await crypto.subtle.importKey("raw", fromBase64Url(key), "AES-GCM", false, [
    "decrypt",
  ]);
  const plain = await crypto.subtle.decrypt(
    { name: "AES-GCM", iv: fromBase64Url(bundle.iv), tagLength: 128 },
    cryptoKey,
    fromBase64Url(bundle.data),
  );
  return JSON.parse(new TextDecoder().decode(plain)) as ServedQuestion[];
}

/**
 * A lap to play: opened from its held bundle with the lap's key when there is one, else fetched. The key call is the
 * lap fetch on the server (same checks, and the first one starts the student's time), so either way the time is the
 * same. A key that doesn't open the bundle falls back to the fetch.
 */
export async function loadServedLap(runId: string, lap: number): Promise<ServedLap> {
  const bundle = bundleFor(runId, lap);
  if (!bundle) return getLap(runId, lap);
  const key: LapKey = await getLapKey(runId, lap);
  try {
    const questions = await openBundle(bundle, key.key);
    return { lap, servedAt: key.servedAt, questions, answeredQuestionIds: key.answeredQuestionIds };
  } catch {
    held.get(runId)?.laps.delete(lap);
    return getLap(runId, lap);
  }
}
