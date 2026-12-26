import { ApiError, request } from "./client";
import { endpoints } from "./endpoints";
import type {
  Assistant,
  AssistantInviteCreated,
  AssistantList,
  CourseRef,
  InvitePreview,
} from "./types";

/** Teaching assistants (B46, api/openapi.yaml tag "Assistants"). The server checks every role and course again. */

export const listMyAssistants = () => request<AssistantList>(endpoints.assistants);

export const inviteAssistant = (email: string, courseIds: string[]) =>
  request<AssistantInviteCreated>(endpoints.assistantInvites, {
    method: "POST",
    body: JSON.stringify({ email: email.trim(), courseIds }),
  });

export const revokeAssistantInvite = (id: string) =>
  request<void>(endpoints.assistantInvite(id), { method: "DELETE" });

export const setAssistantCourses = (id: string, courseIds: string[]) =>
  request<Assistant>(endpoints.assistantCourses(id), {
    method: "PUT",
    body: JSON.stringify({ courseIds }),
  });

/** B65: lets an assistant download attendance exports, or not (off until switched on). */
export const setAssistantExport = (id: string, mayExport: boolean) =>
  request<Assistant>(endpoints.assistantExport(id), {
    method: "PUT",
    body: JSON.stringify({ mayExport }),
  });

export const removeAssistant = (id: string) =>
  request<void>(endpoints.assistant(id), { method: "DELETE" });

export const listAllAssistants = () => request<Assistant[]>(endpoints.adminAssistants);

export const adminRemoveAssistant = (id: string) =>
  request<void>(endpoints.adminAssistant(id), { method: "DELETE" });

/** What a sign-up link is for (no sign-in needed). Null when the token is unusable or the check fails. */
export async function previewInvite(inviteToken: string): Promise<InvitePreview | null> {
  try {
    return await request<InvitePreview>(
      endpoints.invitePreview,
      { method: "POST", body: JSON.stringify({ inviteToken }) },
      "none",
    );
  } catch {
    return null;
  }
}

/** True for a teaching assistant's account. */
export const isAssistant = (user: { role?: string } | null | undefined) => user?.role === "TA";

/** "BS201, BS305" or "No courses yet". */
export function courseCodes(courses: CourseRef[]): string {
  return courses.length ? courses.map((course) => course.code).join(", ") : "No courses yet";
}

/** The sign-up screen's line for an invite. */
export function inviteHeadline(preview: InvitePreview | null): string {
  if (preview?.kind === "TA") {
    return preview.lecturerName
      ? `You're joining as an assistant to ${preview.lecturerName}`
      : "You're joining as a teaching assistant";
  }
  return "Lecturer account";
}

/** The header line for a signed-in TA. */
export const assistantLine = (lecturerName: string | undefined) =>
  lecturerName ? `Assistant to ${lecturerName}` : "Teaching assistant";

/** The course ticks in the order the list shows them, with nothing else. */
export function toggledCourse(selected: string[], id: string): string[] {
  return selected.includes(id) ? selected.filter((item) => item !== id) : [...selected, id];
}

export function assistantErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "email_taken":
      return "This email already has a ClassQuiz account, so it can't be invited as an assistant.";
    case "course_not_found":
      return "One of the ticked courses isn't yours any more. Reload and tick again.";
    case "assistant_not_found":
      return "This assistant has already been removed. Reload the list.";
    case "invite_not_found":
      return "This invite no longer exists. Reload the list.";
    case "invite_used":
      return "This invite has already been used, so it can't be revoked.";
    case "validation_failed":
      return "Check the email and tick at least one course.";
    case "rate_limited":
      return "Too many invites at once. Wait a while and try again.";
    case "forbidden":
      return "Only the lecturer can manage their assistants.";
    case "unauthenticated":
      return "Your session has ended. Sign in again.";
    case "NETWORK_ERROR":
      return "Can't reach ClassQuiz. Check your connection and try again.";
    default:
      return error.message || "Something went wrong. Try again.";
  }
}
