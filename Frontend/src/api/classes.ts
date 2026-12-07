import { ApiError, request } from "./client";
import { courseErrorMessage, importReasonText } from "./courses";
import { endpoints } from "./endpoints";
import type {
  ClassCandidate,
  ClassCourseSync,
  ClassDetail,
  ClassMember,
  ImportReport,
  ImportRow,
  RegisterRowInput,
  SchoolClass,
} from "./types";

/**
 * Classes (B18): groups of students (CS1, CS2…). Every course assigned to a class has its students on the register,
 * kept in sync by the server. Refs are sent when adding a student and never come back.
 */

const withReason = (reason?: string) => (reason?.trim() ? JSON.stringify({ reason: reason.trim() }) : undefined);

export const listClasses = () => request<SchoolClass[]>(endpoints.classes);
export const getClass = (id: string) => request<ClassDetail>(endpoints.schoolClass(id));
export const createClass = (name: string) =>
  request<SchoolClass>(endpoints.classes, { method: "POST", body: JSON.stringify({ name: name.trim() }) });
export const renameClass = (id: string, name: string) =>
  request<SchoolClass>(endpoints.schoolClass(id), { method: "PATCH", body: JSON.stringify({ name: name.trim() }) });
export const deleteClass = (id: string, reason?: string) =>
  request<void>(endpoints.schoolClass(id), { method: "DELETE", body: withReason(reason) });

export const addClassMember = (id: string, body: RegisterRowInput) =>
  request<ClassMember>(endpoints.classMembers(id), { method: "POST", body: JSON.stringify(body) });
export const removeClassMember = (id: string, indexNumber: string, reason?: string) =>
  request<void>(endpoints.classMember(id, indexNumber), { method: "DELETE", body: withReason(reason) });
export function importClassMembers(id: string, file: File): Promise<ImportReport> {
  const form = new FormData();
  form.append("file", file);
  return request<ImportReport>(endpoints.classImport(id), { method: "POST", body: form });
}
export const addExistingMembers = (id: string, indexNumbers: string[]) =>
  request<ImportReport>(endpoints.classExisting(id), {
    method: "POST",
    body: JSON.stringify({ indexNumbers }),
  });
export const searchCandidates = (id: string, q: string) =>
  request<ClassCandidate[]>(`${endpoints.classCandidates(id)}?q=${encodeURIComponent(q.trim())}`);

export const assignClassCourse = (id: string, courseId: string) =>
  request<ClassCourseSync>(endpoints.classCourse(id, courseId), { method: "PUT" });
export const unassignClassCourse = (id: string, courseId: string, reason?: string) =>
  request<ClassCourseSync>(endpoints.classCourse(id, courseId), { method: "DELETE", body: withReason(reason) });

/** A class name is 2–60 characters; returns a message, or "" when fine. */
export function classNameProblem(name: string): string {
  const n = name.trim();
  if (n.length < 2) return "Name the class with at least 2 characters, for example CS1.";
  if (n.length > 60) return "Keep the class name to 60 characters.";
  return "";
}

const students = (n: number) => (n === 1 ? "1 student" : `${n} students`);

/** "12 students added to the register, 1 was already on it." */
export function syncText(sync: ClassCourseSync, courseCode: string): string {
  if (sync.removed > 0) return `${students(sync.removed)} taken off ${courseCode}'s register.`;
  if (sync.added === 0 && sync.kept === 0) return `${courseCode} is assigned. The class has no students yet.`;
  const kept = sync.kept > 0 ? ` ${students(sync.kept)} ${sync.kept === 1 ? "was" : "were"} already on it.` : "";
  return `${students(sync.added)} added to ${courseCode}'s register.${kept}`;
}

/** Why a row of a class import (or of "add existing") was skipped. */
export function classReasonText(reason: ImportRow["reason"]): string {
  switch (reason) {
    case "duplicate_index":
      return "This index number is already in this class.";
    case "duplicate_ref":
      return "This ref ID is already in this class.";
    case "student_in_other_class":
      return "This student is already in another class. Remove them there first.";
    case "not_found":
      return "No student with this index number on a register you can see.";
    default:
      return importReasonText(reason);
  }
}

/** Every error a classes route can return, in words. */
export function classErrorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    switch (error.code) {
      case "class_not_found":
        return "This class no longer exists. Reload the list.";
      case "class_name_taken":
        return "There is already a class with this name.";
      case "member_not_found":
        return "This student is no longer in the class. Reload the page.";
      case "class_course_not_found":
        return "This course is no longer assigned to the class.";
      case "student_in_other_class": {
        const name = (error.body as { className?: unknown } | undefined)?.className;
        return typeof name === "string"
          ? `This student is already in ${name}. Remove them there first.`
          : "This student is already in another class. Remove them there first.";
      }
      case "duplicate_index":
        return "This index number is already in this class.";
      case "duplicate_ref":
        return "This ref ID is already in this class.";
      case "student_linked":
        return "This would remove a student who has linked their account. Ask an admin to do it.";
      case "forbidden":
        return "Only the class's creator or an admin can change this class.";
      case "course_not_found":
        return "That course doesn't exist or isn't yours.";
    }
  }
  return courseErrorMessage(error);
}
