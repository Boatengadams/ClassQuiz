import { ApiError, request } from "./client";
import { endpoints } from "./endpoints";
import type {
  InviteCreated,
  InvitePage,
  InviteStatus,
  StudentAccount,
  StudentAccountPage,
} from "./types";

/** Admin-only calls (api/openapi.yaml, tag "Admin"). The server checks the ADMIN role on every one. */

function withQuery(
  path: string,
  params: Record<string, string | boolean | number | null | undefined>,
) {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined || value === null || value === "" || value === false) continue;
    query.set(key, String(value));
  }
  const text = query.toString();
  return text ? `${path}?${text}` : path;
}

export const listInvites = (options: { status?: InviteStatus; cursor?: string | null } = {}) =>
  request<InvitePage>(
    withQuery(endpoints.adminInvites, { status: options.status, cursor: options.cursor }),
  );

export const createInvite = (email: string) =>
  request<InviteCreated>(endpoints.adminInvites, {
    method: "POST",
    body: JSON.stringify({ email: email.trim() }),
  });

export const revokeInvite = (id: string) =>
  request<void>(endpoints.adminInvite(id), { method: "DELETE" });

/** The lecturer's sign-up link. The token stays in the #fragment, so it never reaches a server log. */
export function inviteLink(token: string, origin = window.location.origin): string {
  return `${origin}/signup#invite=${encodeURIComponent(token)}`;
}

export type StudentSearch = {
  q?: string;
  refConflict?: boolean;
  locked?: boolean;
  alerts?: boolean;
  cursor?: string | null;
};

/** True when the search has something the server accepts: a name/index of 2+ characters or a filter. */
export function canSearchStudents(search: StudentSearch): boolean {
  return (
    (search.q?.trim().length ?? 0) >= 2 ||
    Boolean(search.refConflict || search.locked || search.alerts)
  );
}

export const searchStudents = (search: StudentSearch) =>
  request<StudentAccountPage>(
    withQuery(endpoints.adminStudents, {
      q: search.q?.trim(),
      refConflict: search.refConflict,
      locked: search.locked,
      alerts: search.alerts,
      cursor: search.cursor,
    }),
  );

export const unlinkStudent = (studentId: string, reason: string) =>
  request<StudentAccount>(endpoints.adminUnlinkStudent(studentId), {
    method: "POST",
    body: JSON.stringify({ reason: reason.trim() }),
  });

export const resetStudentPasskeys = (studentId: string, reason: string) =>
  request<StudentAccount>(endpoints.adminResetPasskeys(studentId), {
    method: "POST",
    body: JSON.stringify({ reason: reason.trim() }),
  });

/** The audit reason the server accepts (AdminReason: 5–500 characters). Empty string when it is fine. */
export function reasonError(reason: string): string {
  const length = reason.trim().length;
  if (length < 5) return "Give a reason of at least 5 characters. It is kept in the audit log.";
  if (length > 500) return "Keep the reason under 500 characters.";
  return "";
}

/** What went wrong, in words an admin can act on. */
export function adminErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "email_taken":
      return "An account with this email already exists, so it doesn't need an invite.";
    case "invite_used":
      return "This invite has already been used, so it can't be revoked.";
    case "invite_not_found":
      return "This invite no longer exists. Reload the list.";
    case "student_not_found":
      return "This student no longer exists. Search again.";
    case "filter_required":
      return "Type a name or index number (at least 2 characters), or pick a filter.";
    case "validation_failed":
      return "Some fields are not valid. Check them and try again.";
    case "rate_limited":
      return "Too many requests. Wait a minute and try again.";
    case "forbidden":
      return "Only admins can do this. Sign in with the admin account.";
    case "unauthenticated":
      return "Your session has ended. Sign in again.";
    case "NETWORK_ERROR":
      return "Can't reach ClassQuiz. Check your connection and try again.";
    default:
      return error.message || "Something went wrong. Try again.";
  }
}
