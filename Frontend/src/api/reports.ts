import { ApiError, requestFile, request, type DownloadedFile } from "./client";
import { endpoints } from "./endpoints";
import type { AttendanceFormat, LectureSession, LectureSessionPage, QuizReport } from "./types";

/** The longest export range the server accepts, in days between the two dates. */
export const MAX_RANGE_DAYS = 366;

/** A calendar date as YYYY-MM-DD (UTC). */
export function isoDate(date: Date): string {
  return date.toISOString().slice(0, 10);
}

/** The default export period: the first of this month (UTC) to today. */
export function defaultRange(today: Date = new Date()): { from: string; to: string } {
  const first = new Date(Date.UTC(today.getUTCFullYear(), today.getUTCMonth(), 1));
  return { from: isoDate(first), to: isoDate(today) };
}

/** Why the range can't be exported, or null when it can (the server checks the same). */
export function rangeProblem(from: string, to: string): string | null {
  const pattern = /^\d{4}-\d{2}-\d{2}$/;
  if (!pattern.test(from) || !pattern.test(to)) return "Choose a start and an end date.";
  const days = (Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000;
  if (Number.isNaN(days)) return "Choose a start and an end date.";
  if (days < 0) return "The end date must be on or after the start date.";
  if (days > MAX_RANGE_DAYS) return `Choose a period of at most ${MAX_RANGE_DAYS} days.`;
  return null;
}

export function attendanceExportPath(
  courseId: string,
  from: string,
  to: string,
  format: AttendanceFormat,
): string {
  const query = new URLSearchParams({ courseId, from, to, format });
  return `${endpoints.attendanceExport}?${query.toString()}`;
}

export const downloadAttendance = (
  courseId: string,
  from: string,
  to: string,
  format: AttendanceFormat,
) => requestFile(attendanceExportPath(courseId, from, to, format));

/** The name to save a download under: the server's, else a safe local one. */
export function saveName(file: DownloadedFile, fallback: string): string {
  const name = file.fileName?.replace(/[\\/:*?"<>|\u0000-\u001f]/g, "_").trim();
  return name ? name : fallback;
}

/** The course's lectures that had a quiz run, newest first (the most recent 100). */
export async function listCourseRuns(courseId: string): Promise<LectureSession[]> {
  const query = new URLSearchParams({ courseId, limit: "100" });
  const page = await request<LectureSessionPage>(
    `${endpoints.lectureSessions}?${query.toString()}`,
  );
  return page.items
    .filter((s) => s.runId)
    .sort((a, b) => Date.parse(b.opensAt) - Date.parse(a.opensAt));
}

export const getQuizReport = (runId: string) => request<QuizReport>(endpoints.quizReport(runId));

/** A 0–1 share as a whole percentage. */
export const percent = (share: number) => Math.round(share * 100);

/** Milliseconds as seconds with one decimal, or a dash. */
export function seconds(ms: number | null | undefined): string {
  return ms == null ? "–" : `${(ms / 1000).toFixed(1)} s`;
}

/** What went wrong, in words a lecturer can act on. */
export function reportErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "invalid_range":
      return `The end date must be on or after the start date, at most ${MAX_RANGE_DAYS} days later.`;
    case "course_not_found":
      return "This course doesn't exist or isn't yours.";
    case "run_not_found":
      return "This quiz run doesn't exist or isn't yours.";
    case "validation_failed":
      return "Check the course, dates and format, then try again.";
    case "NETWORK_ERROR":
      return "Can't reach the server. Check your connection and try again.";
    default:
      return error.status === 401
        ? "Your session has ended. Sign in again."
        : "Something went wrong. Try again.";
  }
}
