import { ApiError, request } from "./client";
import type { ActivityPage, AppSetting, LiveLectureSummary, TrendRow } from "./types";

/** F90 (B62, B63, B64): the admin's activity log, live monitor, settings and trends. */

export type ActivityFilters = {
  actorType?: string;
  action?: string;
  target?: string;
  from?: string;
  to?: string;
  cursor?: string | null;
};

export function activityQuery(filters: ActivityFilters): string {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(filters)) {
    if (typeof value === "string" && value.trim()) query.set(key, value.trim());
  }
  query.set("limit", "50");
  return query.toString();
}

export const listActivity = (filters: ActivityFilters) =>
  request<ActivityPage>(`/admin/activity?${activityQuery(filters)}`);

export const listLive = () => request<LiveLectureSummary[]>("/admin/live");

export const listSettings = () => request<AppSetting[]>("/admin/settings");

export const updateSetting = (name: AppSetting["name"], value: number, reason: string) =>
  request<AppSetting>(`/admin/settings/${encodeURIComponent(name)}`, {
    method: "PUT",
    body: JSON.stringify({ value, reason: reason.trim() }),
  });

export const listTrends = (groupBy: "course" | "lecturer" | "term", from?: string, to?: string) => {
  const query = new URLSearchParams({ groupBy });
  if (from) query.set("from", from);
  if (to) query.set("to", to);
  return request<TrendRow[]>(`/admin/reports/trends?${query.toString()}`);
};

/** A plain sentence for one log row: "Dr Mensah · attendance.manual · lecture_session:12". */
export function describeActivity(row: {
  actorType: string;
  actorName?: string | null;
  action: string;
  target?: string | null;
}) {
  const who =
    row.actorName ?? (row.actorType === "SYSTEM" ? "ClassQuiz" : row.actorType.toLowerCase());
  return `${who} · ${row.action}${row.target ? ` · ${row.target}` : ""}`;
}

export function settingErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  if (error.code === "setting_out_of_range") return error.message;
  if (error.code === "validation_failed") return "Give a reason of at least 3 characters.";
  if (error.code === "NETWORK_ERROR")
    return "Can't reach ClassQuiz. Check your connection and try again.";
  return error.message || "Something went wrong. Try again.";
}
