import type { Course, LecturerAccount } from "../api/types";

export type LecturerRow = LecturerAccount & { courses: Pick<Course, "id" | "code" | "title">[] };

/** Each lecturer with the courses they teach (by code), in the server's order (name, then id). */
export function lecturersWithCourses(
  lecturers: LecturerAccount[],
  courses: Course[],
): LecturerRow[] {
  return lecturers.map((lecturer) => ({
    ...lecturer,
    courses: courses
      .filter((course) => course.lecturers.some((l) => l.id === lecturer.id))
      .map(({ id, code, title }) => ({ id, code, title }))
      .sort((a, b) => a.code.localeCompare(b.code)),
  }));
}

/** Matches the name, email or any course code/title, ignoring case. */
export function matchesLecturer(row: LecturerRow, filter: string): boolean {
  const needle = filter.trim().toLowerCase();
  if (!needle) return true;
  return [row.name, row.email, ...row.courses.flatMap((c) => [c.code, c.title])].some((text) =>
    text.toLowerCase().includes(needle),
  );
}

/** "No courses yet", "1 course", "3 courses". */
export const courseCount = (n: number) =>
  n === 0 ? "No courses yet" : n === 1 ? "1 course" : `${n} courses`;
