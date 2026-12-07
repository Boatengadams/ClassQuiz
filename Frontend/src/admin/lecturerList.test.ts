import { describe, expect, it } from "vitest";
import { courseCount, lecturersWithCourses, matchesLecturer } from "./lecturerList";
import type { Course, LecturerAccount } from "../api/types";

const lecturers: LecturerAccount[] = [
  { id: "1", name: "Demo Lecturer", email: "demo@uni.test" },
  { id: "2", name: "Kwame Asare", email: "kwame@uni.test" },
];
const course = (id: string, code: string, ids: string[]): Course => ({
  id,
  code,
  title: `${code} title`,
  description: null,
  term: "2026/27",
  lecturers: ids.map((l) => ({ id: l, name: l })),
  venueId: null,
  venueName: null,
  studentCount: 0,
  createdAt: "2026-12-01T00:00:00Z",
});

describe("the admin's lecturer list", () => {
  const rows = lecturersWithCourses(lecturers, [
    course("a", "MKT 201", ["1", "2"]),
    course("b", "DEV101", ["1"]),
  ]);

  it("gives each lecturer the courses they teach, by code", () => {
    expect(rows.map((r) => [r.name, r.courses.map((c) => c.code)])).toEqual([
      ["Demo Lecturer", ["DEV101", "MKT 201"]],
      ["Kwame Asare", ["MKT 201"]],
    ]);
    expect(lecturersWithCourses(lecturers, [])[1].courses).toEqual([]);
  });

  it("filters on name, email and course", () => {
    expect(rows.filter((r) => matchesLecturer(r, "kwame")).length).toBe(1);
    expect(rows.filter((r) => matchesLecturer(r, "DEMO@")).length).toBe(1);
    expect(rows.filter((r) => matchesLecturer(r, "dev101")).map((r) => r.id)).toEqual(["1"]);
    expect(rows.filter((r) => matchesLecturer(r, "  ")).length).toBe(2);
  });

  it("counts courses in words", () => {
    expect([courseCount(0), courseCount(1), courseCount(4)]).toEqual([
      "No courses yet",
      "1 course",
      "4 courses",
    ]);
  });
});
