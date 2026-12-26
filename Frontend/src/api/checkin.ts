import { ApiError } from "./client";
import { endpoints } from "./endpoints";
import { studentRequest } from "./student";
import type { CheckInRequest, CheckInResult, CheckInVenue, PlayState, RoomOutline } from "./types";

/**
 * Check-in: the lecturer's code, the student's index number and their location. The server decides everything
 * (open session, register, accuracy, inside the venue); this module only sends and explains.
 */

/** The code alphabet has no 0/O, 1/I/L: what the lecturer's screen can show. */
export const CODE_PATTERN = /^[A-HJKMNP-Z2-9]{6}$/;
export const MAX_ACCURACY_M = 50;
export const GOOD_ACCURACY_M = 30;

/** Upper case, spaces and dashes removed: "k7m q2x" → "K7MQ2X". */
export function normalizeCode(value: string): string {
  return value.toUpperCase().replace(/[\s-]/g, "").slice(0, 6);
}

/** F84: a lecture code from the address (`/?code=K7MQ2X`, from the projector's QR), or "" when there is none. */
export function codeFromAddress(search: string): string {
  const raw = new URLSearchParams(search).get("code") ?? "";
  const code = normalizeCode(raw);
  return /^[A-HJKMNP-Z2-9]{6}$/.test(code) ? code : "";
}

/** The address for the projector's QR: opens ClassQuiz with the lecture code typed in. */
export const checkInLink = (origin: string, code: string) =>
  `${origin}/?code=${encodeURIComponent(code)}`;

export type CheckInForm = { code: string; indexNumber: string };
export type CheckInFormErrors = Partial<Record<keyof CheckInForm, string>>;

/** Fast feedback only; the server checks again. */
export function validateCheckIn(form: CheckInForm): CheckInFormErrors {
  const errors: CheckInFormErrors = {};
  const code = normalizeCode(form.code);
  if (!code) errors.code = "Enter the 6-character code your lecturer shows.";
  else if (code.length < 6) errors.code = "The code has 6 characters.";
  else if (!CODE_PATTERN.test(code))
    errors.code = "That code has a character lecture codes never use. Check it again.";
  const index = form.indexNumber.trim();
  if (!index) errors.indexNumber = "Enter your index number.";
  else if (index.length > 30) errors.indexNumber = "An index number has at most 30 characters.";
  return errors;
}

/** The room of the open lecture with this code, to draw under the student's reading. Never an attempt. */
export const checkInVenue = (code: string): Promise<CheckInVenue> =>
  studentRequest<CheckInVenue>(
    `${endpoints.checkInVenue}?code=${encodeURIComponent(normalizeCode(code))}`,
  );

/** A map point. GeoJSON lists longitude first; maps want latitude first. */
export type MapPoint = [lat: number, lng: number];

/** The outline's corners as map points, without GeoJSON's closing repeat of the first corner. */
export function outlinePoints(area: RoomOutline): MapPoint[] {
  const ring = area.coordinates[0] ?? [];
  const points = ring.filter((p) => p.length >= 2).map(([lng, lat]) => [lat, lng] as MapPoint);
  const [first] = points;
  const last = points[points.length - 1];
  if (points.length > 1 && first[0] === last[0] && first[1] === last[1]) points.pop();
  return points;
}

/** Look the room up only for a complete code, and only once per code (lookups share check-in's rate limit). */
export function roomLookupCode(code: string, lastLooked: string | null): string | null {
  const clean = normalizeCode(code);
  return CODE_PATTERN.test(clean) && clean !== lastLooked ? clean : null;
}

export const checkIn = (body: CheckInRequest): Promise<CheckInResult> =>
  studentRequest<CheckInResult>(endpoints.checkIn, { method: "POST", body: JSON.stringify(body) });

/** The quiz run the student is checked in to (after a reload, or when they were already checked in). */
export async function currentPlay(): Promise<PlayState | null> {
  try {
    return await studentRequest<PlayState>(endpoints.playCurrent);
  } catch (error) {
    if (error instanceof ApiError && error.code === "no_active_quiz") return null;
    throw error;
  }
}

// ── location ──

export type Fix = { lat: number; lng: number; accuracy: number };

export type LocationProblem = "denied" | "unavailable" | "timeout" | "unsupported";

export class LocationError extends Error {
  constructor(public problem: LocationProblem) {
    super(problem);
    this.name = "LocationError";
  }
}

/** One fresh, high-accuracy reading (15 s at most). Never decides inside/outside: the server does. */
export function readLocation(
  geolocation: Geolocation | undefined = typeof navigator === "undefined"
    ? undefined
    : navigator.geolocation,
): Promise<Fix> {
  return new Promise((resolve, reject) => {
    if (!geolocation) {
      reject(new LocationError("unsupported"));
      return;
    }
    geolocation.getCurrentPosition(
      (position) =>
        resolve({
          lat: position.coords.latitude,
          lng: position.coords.longitude,
          accuracy: position.coords.accuracy,
        }),
      (error) =>
        reject(
          new LocationError(
            error.code === 1 ? "denied" : error.code === 3 ? "timeout" : "unavailable",
          ),
        ),
      { enableHighAccuracy: true, timeout: 15_000, maximumAge: 0 },
    );
  });
}

/** A reading with when it was taken (ms since epoch). */
export type TimedFix = Fix & { at: number };

/** Readings older than this aren't used for check-in. */
export const FIX_WINDOW_MS = 30_000;

/**
 * The reading to send: the most accurate one taken in the last 30 s (the newest when two are equally accurate).
 * Phones often improve over a few seconds indoors, and an early rough reading shouldn't win. Null when there is none.
 */
export function bestFix(fixes: TimedFix[], now: number, windowMs = FIX_WINDOW_MS): TimedFix | null {
  let best: TimedFix | null = null;
  for (const fix of fixes) {
    if (now - fix.at > windowMs) continue;
    if (
      !best ||
      fix.accuracy < best.accuracy ||
      (fix.accuracy === best.accuracy && fix.at > best.at)
    )
      best = fix;
  }
  return best;
}

/**
 * Live, high-accuracy readings while the check-in screen is open (F39). Returns a stop function. Errors after a
 * reading has arrived are passed on too; the screen decides whether they matter. Never decides inside/outside.
 */
export function watchLocation(
  onFix: (fix: TimedFix) => void,
  onError: (error: LocationError) => void,
  geolocation: Geolocation | undefined = typeof navigator === "undefined"
    ? undefined
    : navigator.geolocation,
): () => void {
  if (!geolocation) {
    onError(new LocationError("unsupported"));
    return () => undefined;
  }
  const id = geolocation.watchPosition(
    (position) =>
      onFix({
        lat: position.coords.latitude,
        lng: position.coords.longitude,
        accuracy: position.coords.accuracy,
        at: Date.now(),
      }),
    (error) =>
      onError(
        new LocationError(
          error.code === 1 ? "denied" : error.code === 3 ? "timeout" : "unavailable",
        ),
      ),
    { enableHighAccuracy: true, timeout: 20_000, maximumAge: 0 },
  );
  return () => geolocation.clearWatch(id);
}

export type AccuracyLevel = "good" | "fair" | "poor";

export function accuracyLevel(accuracy: number): AccuracyLevel {
  if (accuracy <= GOOD_ACCURACY_M) return "good";
  if (accuracy <= MAX_ACCURACY_M) return "fair";
  return "poor";
}

/** "±12 m", rounded up so it never looks better than it is. */
export function formatAccuracy(accuracy: number): string {
  return `±${Math.max(1, Math.ceil(accuracy))} m`;
}

export const LOCATION_HELP: Record<LocationProblem, string> = {
  denied:
    "Location is blocked for ClassQuiz. Tap the icon next to the web address, allow Location, then try again. " +
    "On iPhone: Settings → Privacy & Security → Location Services → turn it on for your browser, with Precise " +
    "Location on.",
  unavailable:
    "Your phone couldn't find its location. Turn on Location (and Wi-Fi, which helps indoors), then try again.",
  timeout: "Finding your location took too long. Move near a window or doorway and try again.",
  unsupported:
    "This browser can't share your location. Open ClassQuiz in Chrome, Safari or Firefox.",
};

// ── what to tell the student ──

export type CheckInProblem = {
  /** Where to show it. */
  field: "code" | "indexNumber" | "location" | "form";
  message: string;
  /** What the screen offers next. */
  next: "fix" | "retry-location" | "sign-in" | "ask-lecturer" | "wait" | "retry";
};

function tries(details: unknown): string {
  const left = (details as { attemptsLeft?: unknown } | undefined)?.attemptsLeft;
  if (typeof left !== "number") return "";
  return left === 1 ? " 1 try left." : ` ${left} tries left.`;
}

/**
 * A clear message and next step for every check-in error code in the contract. `room` is the lecture room's name
 * when the code's lookup found it; location messages name it and never give distances.
 */
export function checkInProblem(error: unknown, room?: string): CheckInProblem {
  if (error instanceof LocationError) {
    return {
      field: "location",
      message: LOCATION_HELP[error.problem],
      next: error.problem === "unsupported" ? "fix" : "retry-location",
    };
  }
  if (!(error instanceof ApiError)) {
    return { field: "form", message: "Something went wrong. Try again.", next: "retry" };
  }
  switch (error.code) {
    case "unknown_code":
      return {
        field: "code",
        message: "No open lecture has this code. Check the code on the screen and try again.",
        next: "fix",
      };
    case "code_expired":
      return {
        field: "code",
        message: "That code has changed. Type the code on the screen now.",
        next: "fix",
      };
    case "session_closed":
      return {
        field: "code",
        message:
          "Check-in for this lecture has closed. If you're in the room, ask your lecturer to mark you.",
        next: "ask-lecturer",
      };
    case "index_mismatch":
      return {
        field: "indexNumber",
        message: "This isn't the index number linked to your account. Check it and try again.",
        next: "fix",
      };
    case "not_enrolled":
      return {
        field: "form",
        message: "You aren't on this course's register. Ask your lecturer to add you.",
        next: "ask-lecturer",
      };
    case "too_many_attempts":
      return {
        field: "form",
        message: "Too many failed tries for this lecture. Ask your lecturer to mark you present.",
        next: "ask-lecturer",
      };
    case "gps_accuracy_too_low":
      return {
        field: "location",
        message:
          "Your location isn't clear enough yet. Turn on precise location, tap the location button and refresh." +
          tries(error.body),
        next: "retry-location",
      };
    case "outside_venue":
      return {
        field: "location",
        message: `Out of class boundaries${room ? ` · ${room}` : ""}. Go into the room, then refresh your location.${tries(error.body)}`,
        next: "retry-location",
      };
    case "passkey_required":
      return {
        field: "form",
        message: "Sign in with your passkey on this device to check in.",
        next: "sign-in",
      };
    case "session_ended":
      return {
        field: "form",
        message: "You were signed out on this phone. Sign in again to check in.",
        next: "sign-in",
      };
    case "unauthenticated":
      return {
        field: "form",
        message: "Your sign-in has expired. Sign in again.",
        next: "sign-in",
      };
    case "forbidden":
      return {
        field: "form",
        message: "Only student accounts can check in. Sign in with your student account.",
        next: "sign-in",
      };
    case "rate_limited":
      return {
        field: "form",
        message: "Too many tries. Wait a minute, then try again.",
        next: "wait",
      };
    case "validation_failed":
      return { field: "form", message: "Check the code and your index number.", next: "fix" };
    case "NETWORK_ERROR":
      return {
        field: "form",
        message: "Can't reach ClassQuiz. Check your connection and try again.",
        next: "retry",
      };
    default:
      return {
        field: "form",
        message: error.message || "Something went wrong. Try again.",
        next: "retry",
      };
  }
}

/** `already_checked_in` is not a failure: the student is in. When it happened, if the server said. */
export function alreadyCheckedInAt(error: unknown): string | null | undefined {
  if (!(error instanceof ApiError) || error.code !== "already_checked_in") return undefined;
  const at = (error.body as { checkedInAt?: unknown } | undefined)?.checkedInAt;
  return typeof at === "string" ? at : null;
}
