import { answerStore } from "./answerStore";
import { startAuthentication, startRegistration } from "@simplewebauthn/browser";
import { setUsageSharing } from "../observability/analytics";
import { ApiError, apiBase, request } from "./client";
import { endpoints } from "./endpoints";
import type {
  AuthResponse,
  LinkRequest,
  Passkey,
  PasskeyAuthenticationOptions,
  PasskeyRegistrationOptions,
  User,
} from "./types";
import type { components } from "./schema";

type StudentSettings = components["schemas"]["StudentSettings"];

/**
 * Student sign-in: Google once (linked by index + ref), then passkeys. The access token lives in memory only;
 * the refresh token is the same HttpOnly cookie lecturers use, so a reload signs the student in again.
 */
export type StudentUser = User & {
  role: "STUDENT";
  indexNumber: string;
  passkeyVerified: boolean;
  passkeyCount: number;
};

/** The notice shown at linking; its version is stored with the consent (Act 843). */
export const CONSENT_VERSION = "2026-12-clicks";

/** B41/F61/F70: the consent notice's usage-data paragraph (also shown once to students who linked earlier). */
export const USAGE_PARAGRAPH =
  "To keep ClassQuiz working well, it records how the app is used: which screens you open, which main buttons you " +
  "tap, how long things take and which errors happen. It never records what you type or your quiz answers here. " +
  "These records carry a random ID, not your name, index number or location, and are deleted after 90 days. You can " +
  "turn this off in Profile under Share usage data.";

let studentToken: string | null = null;
/** F82: whose token `studentToken` is, so nothing queued for one student is ever sent as another. */
let tokenStudentId: string | null = null;

export const studentTokens = {
  get: () => studentToken,
  /** The signed-in student's ID, or null when signed out. */
  studentId: () => tokenStudentId,
  clear: () => {
    studentToken = null;
    tokenStudentId = null;
  },
};

/** The refresh gave a token for a different student than this tab was using (someone else signed in). */
export const STUDENT_CHANGED = "student_changed";

let studentHapticsOn = true;
let studentSoundOn = true;

/** F87 (B58): the signed-in student's sound setting, as last heard from the server (on until then). */
export const studentSound = {
  get: () => studentSoundOn,
};

/** The signed-in student's vibration setting, as last heard from the server (on until then). */
export const studentHaptics = {
  get: () => studentHapticsOn,
};

function asStudent(user: User): StudentUser | null {
  if (user.role !== "STUDENT" || !user.indexNumber) return null;
  studentHapticsOn = user.haptics !== false;
  studentSoundOn = user.sound !== false;
  // F61: nothing is sent until the student has seen the notice that explains it
  setUsageSharing(user.consentVersion === CONSENT_VERSION ? user.shareUsage !== false : null);
  return {
    ...user,
    role: "STUDENT",
    indexNumber: user.indexNumber,
    passkeyVerified: user.passkeyVerified === true,
    passkeyCount: user.passkeyCount ?? 0,
    haptics: studentHapticsOn,
  };
}

function signedIn(result: AuthResponse): StudentUser {
  const user = asStudent(result.user);
  if (!user) throw new ApiError("This account is not a student account.", 403, "not_a_student");
  studentToken = result.token;
  tokenStudentId = user.id;
  return user;
}

/** The browser address that starts "Continue with Google" (a navigation, not a fetch). */
export function googleSignInUrl(): string {
  return `${apiBase()}${endpoints.googleSignIn}`;
}

/** What the Google redirect put in the address fragment: `#result=signed_in|link_required|error`. */
export type GoogleResult = "signed_in" | "link_required" | "error" | null;

export function readGoogleResult(hash: string): GoogleResult {
  const value = new URLSearchParams(hash.replace(/^#/, "")).get("result");
  return value === "signed_in" || value === "link_required" || value === "error" ? value : null;
}

/**
 * Swaps the refresh cookie for a student session. Null when there is none, or when the cookie belongs to a
 * lecturer. Network errors reject, so the screen can say it can't reach ClassQuiz.
 */
export async function restoreStudent(): Promise<StudentUser | null> {
  try {
    const result = await request<AuthResponse>(endpoints.refresh, { method: "POST" }, "none");
    const user = asStudent(result.user);
    if (!user) return null;
    studentToken = result.token;
    tokenStudentId = user.id;
    return user;
  } catch (error) {
    if (error instanceof ApiError && error.code !== "NETWORK_ERROR") return null;
    throw error;
  }
}

export async function linkAccount(body: LinkRequest): Promise<StudentUser> {
  const result = await request<AuthResponse>(
    endpoints.studentLink,
    { method: "POST", body: JSON.stringify(body) },
    "none",
  );
  return signedIn(result);
}

/** A student call with the in-memory token; an expired token gets one refresh and one retry. */
export async function studentRequest<T>(path: string, init: RequestInit = {}): Promise<T> {
  const call = () => {
    const headers = new Headers(init.headers);
    if (studentToken) headers.set("Authorization", `Bearer ${studentToken}`);
    return request<T>(path, { ...init, headers }, "none");
  };
  const before = tokenStudentId;
  try {
    return await call();
  } catch (error) {
    if (!(error instanceof ApiError) || error.status !== 401) throw error;
    const user = await restoreStudent();
    if (!user) throw error;
    // F82: another student signed in on this phone meanwhile: never repeat this tab's call as them
    if (before !== null && user.id !== before) {
      throw new ApiError("Someone else signed in on this phone.", 401, STUDENT_CHANGED);
    }
    return call();
  }
}

/** A message for a failed settings save. */
export function settingsErrorMessage(error: unknown): string {
  if (error instanceof ApiError && error.code === "NETWORK_ERROR")
    return "Can't reach ClassQuiz. Your setting wasn't changed.";
  return "That couldn't be saved. Try again.";
}

export type WebAuthn = {
  startRegistration: typeof startRegistration;
  startAuthentication: typeof startAuthentication;
};

const browserWebAuthn: WebAuthn = { startRegistration, startAuthentication };

/** Registers a passkey on this device. The new session is passkey-verified. */
export async function registerPasskey(
  label: string,
  webauthn: WebAuthn = browserWebAuthn,
): Promise<StudentUser> {
  const options = await studentRequest<PasskeyRegistrationOptions>(
    endpoints.passkeyRegistrationOptions,
    {
      method: "POST",
    },
  );
  const credential = await webauthn.startRegistration({
    optionsJSON: options.publicKey as unknown as Parameters<
      typeof startRegistration
    >[0]["optionsJSON"],
  });
  const result = await studentRequest<AuthResponse>(endpoints.passkeyRegistration, {
    method: "POST",
    body: JSON.stringify({
      ceremonyId: options.ceremonyId,
      label: label.trim() || undefined,
      credential,
    }),
  });
  return signedIn(result);
}

/** Signs in with a passkey already on this device (no Google needed). */
export async function signInWithPasskey(
  webauthn: WebAuthn = browserWebAuthn,
): Promise<StudentUser> {
  const options = await request<PasskeyAuthenticationOptions>(
    endpoints.passkeyAuthenticationOptions,
    { method: "POST" },
    "none",
  );
  const credential = await webauthn.startAuthentication({
    optionsJSON: options.publicKey as unknown as Parameters<
      typeof startAuthentication
    >[0]["optionsJSON"],
  });
  const result = await request<AuthResponse>(
    endpoints.passkeyAuthentication,
    { method: "POST", body: JSON.stringify({ ceremonyId: options.ceremonyId, credential }) },
    "none",
  );
  return signedIn(result);
}

/** Saves the student's own vibration setting. The app follows it only once the server has stored it. */
export async function saveHaptics(haptics: boolean): Promise<boolean> {
  const user = await studentRequest<User>(endpoints.mySettings, {
    method: "PUT",
    body: JSON.stringify({ haptics } satisfies StudentSettings),
  });
  studentHapticsOn = user.haptics !== false;
  return studentHapticsOn;
}

/** F87 (B58): saves the student's sound setting; returns what the server stored. */
export async function saveSound(sound: boolean): Promise<boolean> {
  const user = await studentRequest<User>(endpoints.mySettings, {
    method: "PUT",
    body: JSON.stringify({ sound } satisfies StudentSettings),
  });
  studentSoundOn = user.sound !== false;
  return studentSoundOn;
}

export const myPasskeys = (): Promise<Passkey[]> => studentRequest<Passkey[]>(endpoints.myPasskeys);

/**
 * F63: removes one of the student's own passkeys. Needs a passkey-verified session (B43). The server then ends
 * every session of theirs, so the app signs out after this.
 */
export const removeMyPasskey = (passkeyId: string): Promise<void> =>
  studentRequest<void>(`${endpoints.myPasskeys}/${encodeURIComponent(passkeyId)}`, {
    method: "DELETE",
  });

/** A message for a failed device removal. */
export function deviceErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "passkey_required":
      return "Sign in with your passkey to remove it. Lost your phone? Ask the admin.";
    case "passkey_not_found":
      return "This device was already removed. Reload Profile to see your devices.";
    case "rate_limited":
      return "Too many tries. Wait a few minutes and try again.";
    case "NETWORK_ERROR":
      return "Can't reach ClassQuiz. Check your connection and try again.";
    default:
      return error.message || "Something went wrong. Try again.";
  }
}

/** Ends the student's session on the server and forgets the token. */
export async function signOutStudent(): Promise<void> {
  studentToken = null;
  tokenStudentId = null;
  setUsageSharing(null);
  // F82: unsent quiz answers belong to this student, so the next person on this phone never sees them. Clearing them
  // never holds up the sign-out itself: both start at once, and the clear gets at most 1.5 s.
  const clearing = Promise.race([
    answerStore().clearAll(),
    new Promise<void>((resolve) => setTimeout(resolve, 1500)),
  ]);
  const logout = request<void>(endpoints.logout, { method: "POST" }, "none").catch(
    (error: unknown) => {
      if (!(error instanceof ApiError)) throw error;
    },
  );
  const [, loggedOut] = await Promise.allSettled([clearing, logout]);
  if (loggedOut.status === "rejected") throw loggedOut.reason;
}

/** A message for a linking error, by the contract's code. */
export function linkErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "link_failed":
      return "That index number and ref number don't match your course register. Check both and try again. After 3 failed tries this Google account is locked out.";
    case "link_locked":
      return "This Google account is locked out after 3 failed tries. Ask your admin to unlock it, then sign in again.";
    case "already_linked":
      return "This student or this Google account is already linked. If that's wrong, ask your admin.";
    case "consent_required":
      return "Tick the box to accept the data notice, then try again.";
    case "link_session_missing":
      return "Your Google sign-in has expired. Continue with Google again.";
    case "rate_limited":
      return "Too many tries. Wait a few minutes and try again.";
    case "validation_failed":
      return "Enter your index number and your ref number.";
    case "NETWORK_ERROR":
      return "Can't reach ClassQuiz. Check your connection and try again.";
    default:
      return error.message || "Something went wrong. Try again.";
  }
}

/** A message for a passkey error: the server's codes, and the browser's when the user cancels. */
export function passkeyErrorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    switch (error.code) {
      case "passkey_limit_reached":
        return "You already have a passkey on another phone. Remove it there, or ask your admin to remove it.";
      case "passkey_ceremony_expired":
        return "That took too long. Try again.";
      case "another_phone_signed_in":
        return "Your account is signed in on another phone. Sign out there, or ask to move your account to this phone.";
      case "passkey_invalid":
        return "That passkey couldn't be checked. Try again, or use another device.";
      case "link_locked":
        return "Your account was unlinked by an admin. Continue with Google to link it again.";
      case "rate_limited":
        return "Too many tries. Wait a minute and try again.";
      case "NETWORK_ERROR":
        return "Can't reach ClassQuiz. Check your connection and try again.";
      default:
        return error.message || "Something went wrong. Try again.";
    }
  }
  const name = error instanceof Error ? error.name : "";
  if (name === "NotAllowedError" || name === "AbortError")
    return "The passkey prompt was closed. Try again when you're ready.";
  if (name === "InvalidStateError")
    return "This device already has a passkey for your account. Sign in with it instead.";
  if (name === "NotSupportedError" || name === "SecurityError")
    return "This browser can't use passkeys here. Try Chrome or Safari on your phone.";
  return "Something went wrong with the passkey. Try again.";
}
