import { ApiError, request } from "./client";
import { endpoints } from "./endpoints";
import type {
  Course,
  CourseInput,
  LecturerAccount,
  ImportReport,
  ImportRow,
  RegisterPage,
  RegisterRow,
  RegisterRowInput,
  RegisterRowUpdate,
} from "./types";

export const listCourses = () => request<Course[]>(endpoints.courses);
export const getCourse = (id: string) => request<Course>(endpoints.course(id));
export const createCourse = (body: CourseInput) =>
  request<Course>(endpoints.courses, { method: "POST", body: JSON.stringify(body) });
export const updateCourse = (id: string, body: CourseInput) =>
  request<Course>(endpoints.course(id), { method: "PUT", body: JSON.stringify(body) });
export const deleteCourse = (id: string) =>
  request<void>(endpoints.course(id), { method: "DELETE" });

/** Admin only: replaces who teaches the course. */
export const setCourseLecturers = (id: string, lecturerIds: string[]) =>
  request<Course>(endpoints.courseLecturers(id), {
    method: "PUT",
    body: JSON.stringify({ lecturerIds }),
  });

/** Admin only: every lecturer account, to pick who teaches a course. */
export const listLecturerAccounts = () => request<LecturerAccount[]>(endpoints.adminLecturers);

/** "Ama Mensah and Kofi Boateng", or a plain note when nobody teaches it yet. */
export function lecturerNames(course: Pick<Course, "lecturers">): string {
  const names = course.lecturers.map((l) => l.name);
  if (names.length === 0) return "No lecturer yet";
  if (names.length === 1) return names[0];
  return `${names.slice(0, -1).join(", ")} and ${names[names.length - 1]}`;
}

/** The course's room for the form: "" means none. */
export const roomOf = (course?: Pick<Course, "venueId">) => course?.venueId ?? "";

export function listRegister(
  courseId: string,
  options: { q?: string; limit?: number; cursor?: string | null } = {},
): Promise<RegisterPage> {
  const params = new URLSearchParams();
  if (options.q?.trim()) params.set("q", options.q.trim());
  if (options.limit) params.set("limit", String(options.limit));
  if (options.cursor) params.set("cursor", options.cursor);
  const query = params.toString();
  return request<RegisterPage>(endpoints.register(courseId) + (query ? `?${query}` : ""));
}

export const addRegisterRow = (courseId: string, body: RegisterRowInput) =>
  request<RegisterRow>(endpoints.register(courseId), {
    method: "POST",
    body: JSON.stringify(body),
  });

export const updateRegisterRow = (courseId: string, rowId: string, body: RegisterRowUpdate) =>
  request<RegisterRow>(endpoints.registerRow(courseId, rowId), {
    method: "PUT",
    body: JSON.stringify(body),
  });

/** `reason` is needed only when an admin removes a linked student. */
export const removeRegisterRow = (courseId: string, rowId: string, reason?: string) =>
  request<void>(endpoints.registerRow(courseId, rowId), {
    method: "DELETE",
    body: reason ? JSON.stringify({ reason }) : undefined,
  });

export function importRegister(courseId: string, file: File): Promise<ImportReport> {
  const form = new FormData();
  form.append("file", file);
  return request<ImportReport>(endpoints.registerImport(courseId), { method: "POST", body: form });
}

export const MAX_IMPORT_BYTES = 2 * 1024 * 1024;

/** What went wrong, in words a lecturer can act on. */
export function courseErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "course_exists":
      return "A course with this code and term already exists.";
    case "course_in_use":
      return "This course has lecture sessions or quizzes, so it can't be deleted.";
    case "course_not_found":
      return "This course doesn't exist or isn't yours.";
    case "venue_not_found":
      return "That room no longer exists. Pick another one.";
    case "lecturer_not_found":
      return "One of the lecturers no longer has an account. Reload and try again.";
    case "row_not_found":
      return "This student is no longer on the register. Reload the list.";
    case "duplicate_index":
      return "This index number is already on this course's register.";
    case "duplicate_ref":
      return "This ref ID is already on this course's register.";
    case "ref_mismatch_linked":
      return "This index number belongs to a student who has linked their account, and the ref doesn't match. Ask an admin.";
    case "student_linked":
      return "This student has linked their account. Only an admin can change their index or ref, or remove them.";
    case "reason_required":
      return "Give a reason (at least 5 characters) for this change.";
    case "file_too_large":
      return "The file is larger than 2 MB. Split the register into smaller files.";
    case "unsupported_file_type":
      return "Upload a .csv file.";
    case "csv_unreadable":
      return "The file couldn't be read. Save it as CSV (UTF-8) and try again.";
    case "csv_header_invalid": {
      const missing = missingColumns(error);
      return missing.length
        ? `The first row must name the columns name, refId and indexNumber. Missing: ${missing.join(", ")}.`
        : "The first row must name the columns name, refId and indexNumber, each once.";
    }
    case "too_many_rows":
      return "A register file can have at most 5,000 students.";
    case "rate_limited":
      return "Too many attempts on linked students' index numbers. Try again later.";
    case "validation_failed":
      return "Some fields are not valid. Check them and try again.";
    case "NETWORK_ERROR":
      return "Can't reach ClassQuiz. Check your connection and try again.";
    default:
      return error.message || "Something went wrong. Try again.";
  }
}

function missingColumns(error: ApiError): string[] {
  const details = error.body;
  if (details && typeof details === "object" && "missing" in details) {
    const value = (details as { missing: unknown }).missing;
    if (Array.isArray(value))
      return value.filter((item): item is string => typeof item === "string");
  }
  return [];
}

/** Why one import row was skipped. */
export function importReasonText(reason: ImportRow["reason"]): string {
  switch (reason) {
    case "missing_field":
      return "A name, ref ID or index number is missing.";
    case "invalid_name":
      return "The name must be 2–120 characters.";
    case "invalid_ref":
      return "The ref ID may only use letters, digits, / and - (up to 30).";
    case "invalid_index":
      return "The index number may only use letters, digits, / and - (up to 30).";
    case "duplicate_in_file":
      return "This index number or ref ID appears earlier in the file.";
    case "duplicate_index":
      return "This index number is already on the register.";
    case "duplicate_ref":
      return "This ref ID is already on the register.";
    case "ref_mismatch_linked":
      return "This student has linked their account with a different ref. Ask an admin.";
    default:
      return "";
  }
}
