import { ApiError, request } from "./client";
import { endpoints } from "./endpoints";
import type {
  HealthAlert,
  HealthCount,
  HealthDevices,
  HealthDifficulties,
  HealthFunnels,
  HealthMetric,
  HealthOverview,
  HealthSpeed,
} from "./types";

/** F62: Admin → System health (B42). Counts and timings only; groups under 5 accounts come back hidden. */

export type HealthFilters = {
  from: string;
  to: string;
  courseId: string;
  lectureSessionId: string;
  device: "" | "phone" | "tablet" | "desktop";
  installed: "" | "true" | "false";
};

/** The last 7 days (UTC), every device. */
export function defaultFilters(today: Date = new Date()): HealthFilters {
  const to = today.toISOString().slice(0, 10);
  const from = new Date(today.getTime() - 6 * 86_400_000).toISOString().slice(0, 10);
  return { from, to, courseId: "", lectureSessionId: "", device: "", installed: "" };
}

/** The query string for the filters; empty ones are left out. */
export function filterQuery(filters: HealthFilters): string {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(filters)) {
    const clean = value.trim();
    if (clean) params.set(key, clean);
  }
  const query = params.toString();
  return query ? `?${query}` : "";
}

/** Problems the screen can show before asking the server (it checks again). */
export function filterProblem(filters: HealthFilters, today: Date = new Date()): string {
  if (!filters.from || !filters.to) return "Choose both dates.";
  if (filters.from > filters.to) return "The first day must not be after the last.";
  const oldest = new Date(today.getTime() - 90 * 86_400_000).toISOString().slice(0, 10);
  if (filters.from < oldest) return "Usage events are kept 90 days. Choose a later first day.";
  if (filters.to > today.toISOString().slice(0, 10)) return "The last day can't be in the future.";
  if (filters.courseId && !/^\d{1,18}$/.test(filters.courseId.trim()))
    return "A course id is a number.";
  if (filters.lectureSessionId && !/^\d{1,18}$/.test(filters.lectureSessionId.trim()))
    return "A lecture id is a number.";
  return "";
}

const get = <T>(path: string) => request<T>(`${endpoints.health}${path}`);

export const healthOverview = () => get<HealthOverview>("/overview");
export const healthAlerts = () => get<HealthAlert[]>("/alerts");
export const healthFunnels = (f: HealthFilters) => get<HealthFunnels>(`/funnels${filterQuery(f)}`);
export const healthDifficulties = (f: HealthFilters) =>
  get<HealthDifficulties>(`/difficulties${filterQuery(f)}`);
export const healthSpeed = (f: HealthFilters) => get<HealthSpeed>(`/speed${filterQuery(f)}`);
export const healthDevices = (f: HealthFilters) => get<HealthDevices>(`/devices${filterQuery(f)}`);

/** A count as text: the number, or "fewer than 5" for a hidden group. */
export function countText(count: HealthCount): string {
  return count.fewerThan5 || count.value === null || count.value === undefined
    ? "fewer than 5"
    : count.value.toLocaleString();
}

/** The number to draw (0 for a hidden group, which is drawn hatched instead). */
export const countValue = (count: HealthCount): number =>
  count.fewerThan5 ? 0 : (count.value ?? 0);

/** A bar's width in percent of the largest (at least 1 % for a non-zero value, so it stays visible). */
export function barPercent(value: number, max: number): number {
  if (max <= 0 || value <= 0) return 0;
  return Math.max(1, Math.round((value / max) * 100));
}

/** A heat-map step 0–4 for one cell. */
export function heatLevel(value: number, max: number): number {
  if (max <= 0 || value <= 0) return 0;
  return Math.min(4, Math.max(1, Math.ceil((value / max) * 4)));
}

export const METRIC_LABELS: Record<HealthMetric["key"], string> = {
  activeAccounts: "Active accounts",
  visits: "Visits",
  checkIns: "Check-ins",
  refusals: "Check-in refusals",
  errors: "Errors",
  apiP95Ms: "API time (p95)",
  uptimePercent: "Uptime",
};

/** A metric value with its unit, or "fewer than 5" / "—" when there is none. */
export function metricText(
  key: HealthMetric["key"],
  value: number | null | undefined,
  hidden = false,
) {
  if (hidden) return "fewer than 5";
  if (value === null || value === undefined) return "—";
  if (key === "apiP95Ms") return `${Math.round(value)} ms`;
  if (key === "uptimePercent") return `${value.toFixed(1)} %`;
  return Math.round(value).toLocaleString();
}

export const RULE_LABELS: Record<HealthAlert["rule"], string> = {
  spike: "Spike",
  slow_api: "Slow API",
  health_check: "Health check",
  push_failures: "Push failures",
};

export const EVENT_LABELS: Record<string, string> = {
  "student.linked": "Linked account",
  "student.passkey_added": "Added passkey",
  "student.checkin_ok": "Checked in",
  "quiz.lap_loaded": "Opened lap 1",
  "quiz.results_seen": "Saw results",
  "lecturer.lecture_opened": "Opened lecture",
  "lecturer.lap_unlocked": "Unlocked a lap",
  "lecturer.run_ended": "Ended quiz",
  "lecturer.answers_released": "Released answers",
  "student.checkin_refused": "Check-in refused",
  "api.error": "API error",
  "screen.error": "Screen error",
  "vitals.lcp": "Page load (LCP)",
  "vitals.inp": "Interaction (INP)",
  "vitals.cls": "Layout shift (CLS × 1000)",
};

export const eventLabel = (name: string) => EVENT_LABELS[name] ?? name;

/** A vital's value with its unit (CLS is sent × 1000 and shown as the usual 0.00 score). */
export function vitalText(name: string, value: number | null | undefined): string {
  if (value === null || value === undefined) return "—";
  return name === "vitals.cls" ? (value / 1000).toFixed(2) : `${value.toLocaleString()} ms`;
}

export const WEEKDAYS = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];

/** A message for a failed health call. */
export function healthErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "NETWORK_ERROR":
      return "Can't reach ClassQuiz. Check your connection and try again.";
    case "forbidden":
      return "Only admins can see System health.";
    case "validation_failed":
      return "Those filters aren't valid. Check the dates and ids.";
    default:
      return error.message || "Something went wrong. Try again.";
  }
}
