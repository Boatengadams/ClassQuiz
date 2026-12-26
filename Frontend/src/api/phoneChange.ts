import { ApiError, request } from "./client";
import { endpoints } from "./endpoints";
import { studentRequest } from "./student";
import type { PhoneChange, PhoneChangeReason } from "./types";

/** F89 (B61): moving a student's account to a new phone. */

export const PHONE_CHANGE_REASONS: { value: PhoneChangeReason; label: string }[] = [
  { value: "lost", label: "I lost my phone" },
  { value: "broken", label: "My phone is broken" },
  { value: "new_phone", label: "I got a new phone" },
  { value: "other", label: "Something else" },
];

export const reasonLabel = (reason: PhoneChangeReason) =>
  PHONE_CHANGE_REASONS.find((r) => r.value === reason)?.label ?? reason;

/** The student's latest request, or null. */
export const myPhoneChange = () => studentRequest<PhoneChange | null>(endpoints.myPhoneChange);

export const askForPhoneChange = (reason: PhoneChangeReason, note: string) =>
  studentRequest<PhoneChange>(endpoints.myPhoneChange, {
    method: "POST",
    body: JSON.stringify({ reason, note: note.trim() || null }),
  });

/** Staff: requests they may decide (an admin all; a lecturer or TA only their students'). */
export const listPhoneChanges = (status?: PhoneChange["status"]) =>
  request<PhoneChange[]>(`${endpoints.phoneChanges}${status ? `?status=${status}` : ""}`);

/** Staff: approve (with their own password) or refuse, with a reason. */
export const decidePhoneChange = (
  id: string,
  approve: boolean,
  reason: string,
  password?: string,
) =>
  request<PhoneChange>(`${endpoints.phoneChanges}/${encodeURIComponent(id)}/decision`, {
    method: "POST",
    body: JSON.stringify({ approve, reason: reason.trim(), password: approve ? password : null }),
  });

/** A clear message for each error code of the phone-change routes. */
export function phoneChangeErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "phone_change_pending":
      return "You already asked. Wait for your lecturer or admin to answer.";
    case "checkin_open":
      return "A lecture of yours has check-in open. Try again after it closes.";
    case "phone_change_decided":
      return "This request was already decided.";
    case "phone_change_not_found":
      return "This request no longer exists, or isn't for one of your students.";
    case "password_incorrect":
      return "That password is wrong.";
    case "rate_limited":
      return "Too many tries. Wait a little and try again.";
    case "validation_failed":
      return "Give a reason of at least 3 characters.";
    case "NETWORK_ERROR":
      return "Can't reach ClassQuiz. Check your connection and try again.";
    default:
      return error.message || "Something went wrong. Try again.";
  }
}
