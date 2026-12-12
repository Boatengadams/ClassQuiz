import { ApiError, request } from "./client";
import { endpoints } from "./endpoints";
import type {
  InviteCreated,
  InvitePage,
  InviteStatus,
  AdminPasswordConfirm,
  StudentAccount,
  StudentAccountPage,
  StudentDetail,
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

export type StudentSort = "name" | "index" | "attendance";
export type SortOrder = "asc" | "desc";

/** The directory's filters. All optional: with none, the server lists every student. */
export type StudentSearch = {
  q?: string;
  classId?: string;
  courseId?: string;
  sort?: StudentSort;
  order?: SortOrder;
  refConflict?: boolean;
  locked?: boolean;
  alerts?: boolean;
  cursor?: string | null;
};

export const STUDENT_PAGE_SIZE = 50;

/** The server needs at least 2 characters in the search box. Empty string when the box is fine. */
export function studentQueryProblem(q: string | undefined): string {
  return q?.trim().length === 1 ? "Type at least 2 characters, or clear the box." : "";
}

export const searchStudents = (search: StudentSearch) =>
  request<StudentAccountPage>(
    withQuery(endpoints.adminStudents, {
      q: search.q?.trim(),
      classId: search.classId,
      courseId: search.courseId,
      sort: search.sort,
      order: search.order,
      refConflict: search.refConflict,
      locked: search.locked,
      alerts: search.alerts,
      limit: STUDENT_PAGE_SIZE,
      cursor: search.cursor,
    }),
  );

export const getStudentDetail = (studentId: string) =>
  request<StudentDetail>(endpoints.adminStudent(studentId));

/** The admin's own password confirms each account action. It is sent as typed and never kept. */
const confirmBody = (password: string): string =>
  JSON.stringify({ password } satisfies AdminPasswordConfirm);

export const unlinkStudent = (studentId: string, password: string) =>
  request<StudentAccount>(endpoints.adminUnlinkStudent(studentId), {
    method: "POST",
    body: confirmBody(password),
  });

export const resetStudentPasskeys = (studentId: string, password: string) =>
  request<StudentAccount>(endpoints.adminResetPasskeys(studentId), {
    method: "POST",
    body: confirmBody(password),
  });

export const removeStudentPasskey = (studentId: string, passkeyId: string, password: string) =>
  request<StudentAccount>(endpoints.adminRemovePasskey(studentId, passkeyId), {
    method: "POST",
    body: confirmBody(password),
  });

/** What went wrong in the password dialog. */
export function passwordConfirmError(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.code === "password_incorrect") return "That password is wrong.";
    if (error.code === "rate_limited") return "Too many tries. Wait a few minutes.";
    if (error.code === "passkey_not_found")
      return "This device was already removed. Reload the page to see the current devices.";
  }
  return adminErrorMessage(error);
}

/** Words for the audit actions on a student; unknown ones are shown as the server wrote them. */
const HISTORY_TEXT: Record<string, string> = {
  "student.link": "Linked a Google account",
  "student.unlink": "Unlinked the Google account",
  "student.passkey_register": "Added a device",
  "passkey.remove": "Removed a device",
  "student.passkeys_reset": "Reset all devices",
  "attendance.manual": "Marked attendance by hand",
  "attendance.override": "Changed an attendance mark",
  "register.add": "Added to a register",
  "register.update": "Changed a register row",
  "register.remove": "Removed from a register",
};

export const historyText = (action: string): string => HISTORY_TEXT[action] ?? action;

/** "75 %", or a dash when no lecture has been held. */
export const percentText = (percent: number | null | undefined): string =>
  percent === null || percent === undefined ? "–" : `${Math.round(percent)} %`;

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
