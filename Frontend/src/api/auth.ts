import { endpoints } from "./endpoints";
import { ApiError, refreshSession, request, tokenStore } from "./client";
import type { AuthRequest, AuthResponse, ProfileUpdate, SignupRequest, User } from "./types";

/** A signed-in lecturer or admin. The contract makes `email` optional only because students have none. */
export type StaffUser = User & { email: string };

function asStaff(user: User): StaffUser {
  return { ...user, email: user.email ?? "" };
}

function signedIn(result: AuthResponse): StaffUser {
  tokenStore.setCreator(result.token);
  return asStaff(result.user);
}

/**
 * A sign-out still on its way to the server. Sign-in waits for it: otherwise its reply (which clears
 * the refresh cookie) could arrive after the new sign-in's cookie and remove it.
 */
let pendingLogout: Promise<void> = Promise.resolve();

export async function login(body: AuthRequest): Promise<StaffUser> {
  await pendingLogout;
  const result = await request<AuthResponse>(
    endpoints.login,
    { method: "POST", body: JSON.stringify(body) },
    "none",
  );
  return signedIn(result);
}

export async function signup(body: SignupRequest): Promise<StaffUser> {
  await pendingLogout;
  const result = await request<AuthResponse>(
    endpoints.signup,
    { method: "POST", body: JSON.stringify(body) },
    "none",
  );
  return signedIn(result);
}

/**
 * After a page load: swaps the HttpOnly refresh cookie for an access token. Resolves to the user, or null
 * when there is no session (no cookie, expired or revoked). Network errors also give null.
 */
export async function restoreSession(): Promise<StaffUser | null> {
  try {
    const result = await refreshSession();
    return result ? asStaff(result.user) : null;
  } catch {
    return null;
  }
}

/** Ends the session on the server (revokes the refresh token, clears the cookie) and forgets the tokens. */
export async function logout(): Promise<void> {
  tokenStore.clearCreator();
  tokenStore.clearParticipant();
  tokenStore.clearParticipantSession();
  const done = request<void>(endpoints.logout, { method: "POST" }, "none").catch(
    (error: unknown) => {
      // Signed out locally either way; the cookie expires on its own if the server can't be reached.
      if (!(error instanceof ApiError)) throw error;
    },
  );
  pendingLogout = done.catch(() => undefined);
  await done;
}

export const currentUser = async (): Promise<StaffUser> =>
  asStaff(await request<User>(endpoints.me));

export const updateProfile = async (body: ProfileUpdate): Promise<StaffUser> =>
  asStaff(await request<User>(endpoints.profile, { method: "PUT", body: JSON.stringify(body) }));

/** A message for a sign-in or sign-up error, by the contract's error code. */
export function authErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "invalid_credentials":
      return "The email or password is wrong.";
    case "login_rate_limited":
      return `Too many failed attempts from this device. Try again${waitText(error)}.`;
    case "rate_limited":
      return `Too many requests. Try again${waitText(error)}.`;
    case "invite_invalid":
      return "This invite link is invalid, used or expired, or it was made for another email. Ask your admin for a new one.";
    case "email_taken":
      return "An account with this email already exists. Sign in instead.";
    case "validation_failed":
      return "Some fields are not valid. Check them and try again.";
    case "NETWORK_ERROR":
      return "Can't reach ClassQuiz. Check your connection and try again.";
    default:
      return error.message || "Something went wrong. Try again.";
  }
}

function waitText(error: ApiError): string {
  const seconds = retryAfterSeconds(error);
  return seconds ? ` in ${Math.ceil(seconds / 60)} min` : " later";
}

function retryAfterSeconds(error: ApiError): number | undefined {
  const details = error.body;
  if (details && typeof details === "object" && "retryAfterSeconds" in details) {
    const value = (details as { retryAfterSeconds: unknown }).retryAfterSeconds;
    return typeof value === "number" ? value : undefined;
  }
  return undefined;
}

/** Lecturer sign-up is invite-only. The admin's invite link is /signup#invite=<token>. */
export function readInviteToken(hash: string): string {
  return new URLSearchParams(hash.replace(/^#/, "")).get("invite")?.trim() ?? "";
}

export type SignupField = "name" | "email" | "password" | "confirmPassword" | "form";

/** Maps a sign-up error to the form: per-field messages for validation_failed, otherwise one message. */
export function serverErrors(error: unknown): Partial<Record<SignupField, string>> {
  if (error instanceof ApiError && error.code === "validation_failed") {
    const fields = (error.body as { fields?: Record<string, string> } | undefined)?.fields ?? {};
    const mapped: Partial<Record<SignupField, string>> = {};
    if (fields.name) mapped.name = fields.name;
    if (fields.email) mapped.email = fields.email;
    if (fields.password) mapped.password = fields.password;
    if (fields.inviteToken) mapped.form = authErrorMessage(new ApiError("", 403, "invite_invalid"));
    if (Object.keys(mapped).length) return mapped;
  }
  return { form: authErrorMessage(error) };
}
