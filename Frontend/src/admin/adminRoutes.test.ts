import { describe, expect, it } from "vitest";
import { adminPath, LECTURER_TABS, parseAdminRoute, sectionOf } from "./adminRoutes";

describe("admin routes", () => {
  it("reads every page, and opens Venues for anything unknown", () => {
    expect(parseAdminRoute("/admin/lectures")).toEqual({ page: "lectures" });
    expect(parseAdminRoute("/admin/lectures/")).toEqual({ page: "lectures" });
    expect(parseAdminRoute("/admin/lecturers")).toEqual({ page: "lecturers" });
    expect(parseAdminRoute("/admin/assistants")).toEqual({ page: "assistants" });
    expect(parseAdminRoute("/admin/classes")).toEqual({ page: "classes" });
    expect(parseAdminRoute("/admin/classes/9")).toEqual({ page: "class", id: "9" });
    expect(parseAdminRoute("/admin/courses/12")).toEqual({ page: "course", id: "12" });
    expect(parseAdminRoute("/admin/students")).toEqual({ page: "students" });
    expect(parseAdminRoute("/admin/students/42")).toEqual({ page: "student", id: "42" });
    expect(parseAdminRoute("/admin/students/42/")).toEqual({ page: "student", id: "42" });
    expect(parseAdminRoute("/admin/health")).toEqual({ page: "health" });
    expect(parseAdminRoute("/admin/nope")).toEqual({ page: "venues" });
  });

  it("writes paths and menu sections back", () => {
    expect(adminPath({ page: "lectures" })).toBe("/admin/lectures");
    expect(adminPath({ page: "lecturers" })).toBe("/admin/lecturers");
    expect(adminPath({ page: "assistants" })).toBe("/admin/assistants");
    expect(adminPath({ page: "course", id: "a b" })).toBe("/admin/courses/a%20b");
    expect(sectionOf({ page: "lectures" })).toBe("lecturers");
    expect(sectionOf({ page: "invites" })).toBe("lecturers");
    expect(sectionOf({ page: "lecturers" })).toBe("lecturers");
    expect(sectionOf({ page: "assistants" })).toBe("lecturers");
    expect(sectionOf({ page: "class", id: "9" })).toBe("classes");
    expect(adminPath({ page: "class", id: "9" })).toBe("/admin/classes/9");
    expect(adminPath({ page: "health" })).toBe("/admin/health");
    expect(sectionOf({ page: "health" })).toBe("health");
    expect(LECTURER_TABS.map((t) => t.page)).toEqual([
      "lecturers",
      "assistants",
      "invites",
      "lectures",
    ]);
    expect(sectionOf({ page: "course", id: "1" })).toBe("courses");
    expect(adminPath({ page: "student", id: "a/b" })).toBe("/admin/students/a%2Fb");
    expect(sectionOf({ page: "student", id: "42" })).toBe("students");
  });
});

describe("F90: the System health tabs", () => {
  it("read and write the activity log, live and settings pages under System health", async () => {
    const { parseAdminRoute, adminPath, sectionOf, HEALTH_TABS } = await import("./adminRoutes");
    for (const page of ["activity", "live", "settings"] as const) {
      expect(parseAdminRoute(`/admin/${page}`)).toEqual({ page });
      expect(adminPath({ page })).toBe(`/admin/${page}`);
      expect(sectionOf({ page })).toBe("health");
    }
    expect(HEALTH_TABS.map((t) => t.page)).toEqual(["health", "activity", "live", "settings"]);
  });
});
