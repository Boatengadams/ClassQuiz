import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  adminErrorMessage,
  createInvite,
  getStudentDetail,
  historyText,
  inviteLink,
  listInvites,
  passwordConfirmError,
  percentText,
  removeStudentPasskey,
  resetStudentPasskeys,
  revokeInvite,
  searchStudents,
  studentQueryProblem,
  unlinkStudent,
} from "./admin";
import { ApiError, apiBase, tokenStore } from "./client";
import { readInviteToken } from "./auth";
import { adminPath, parseAdminRoute, sectionOf } from "../admin/adminRoutes";

type Call = { url: string; method: string; body: unknown };
let calls: Call[];
let reply: () => Response;

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

beforeEach(() => {
  calls = [];
  reply = () => json(200, { items: [], nextCursor: null });
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init: RequestInit = {}) => {
      calls.push({
        url: url.slice(apiBase().length),
        method: init.method ?? "GET",
        body: typeof init.body === "string" ? JSON.parse(init.body) : undefined,
      });
      return reply();
    }),
  );
  tokenStore.setCreator("admin-token");
});

afterEach(() => {
  tokenStore.clearCreator();
  vi.unstubAllGlobals();
});

describe("admin invites", () => {
  it("lists, creates and revokes on the contract paths", async () => {
    await listInvites({ status: "pending", cursor: "c1" });
    reply = () => json(201, { id: "5", email: "ama@uni.test", token: "t" });
    await createInvite("  ama@uni.test ");
    reply = () => new Response(null, { status: 204 });
    await revokeInvite("5/x");
    expect(calls).toEqual([
      { url: "/admin/invites?status=pending&cursor=c1", method: "GET", body: undefined },
      { url: "/admin/invites", method: "POST", body: { email: "ama@uni.test" } },
      { url: "/admin/invites/5%2Fx", method: "DELETE", body: undefined },
    ]);
  });

  it("builds a sign-up link the sign-up screen reads back, with the token only in the fragment", () => {
    const link = inviteLink("a+b/c=", "https://classquiz.up.railway.app");
    expect(link).toBe("https://classquiz.up.railway.app/signup#invite=a%2Bb%2Fc%3D");
    expect(readInviteToken(new URL(link).hash)).toBe("a+b/c=");
  });
});

describe("admin students", () => {
  it("lists every student with no filter, 50 a page", async () => {
    await searchStudents({});
    expect(calls[0]).toEqual({ url: "/admin/students?limit=50", method: "GET", body: undefined });
  });

  it("sends only the filters that are on, with sort, order and cursor", async () => {
    await searchStudents({
      q: " 4567 ",
      classId: "c/1",
      courseId: "7",
      sort: "attendance",
      order: "desc",
      refConflict: true,
      locked: false,
      alerts: false,
      cursor: "n2",
    });
    expect(calls[0].url).toBe(
      "/admin/students?q=4567&classId=c%2F1&courseId=7&sort=attendance&order=desc&refConflict=true&limit=50&cursor=n2",
    );
  });

  it("asks for 2+ characters only when one is typed", () => {
    expect(studentQueryProblem(" a ")).not.toBe("");
    expect(studentQueryProblem("ab")).toBe("");
    expect(studentQueryProblem("")).toBe("");
    expect(studentQueryProblem(undefined)).toBe("");
  });

  it("loads one student's details", async () => {
    reply = () => json(200, { account: { studentId: "9" } });
    await getStudentDetail("9/x");
    expect(calls[0]).toEqual({ url: "/admin/students/9%2Fx", method: "GET", body: undefined });
  });

  it("confirms unlink, reset and remove with the password exactly as typed, and no reason", async () => {
    reply = () => json(200, { studentId: "9" });
    await unlinkStudent("9", " pass word ");
    await resetStudentPasskeys("9", "pw");
    await removeStudentPasskey("9", "pk/1", "pw");
    expect(calls).toEqual([
      { url: "/admin/students/9/unlink", method: "POST", body: { password: " pass word " } },
      { url: "/admin/students/9/passkeys/reset", method: "POST", body: { password: "pw" } },
      { url: "/admin/students/9/passkeys/pk%2F1/remove", method: "POST", body: { password: "pw" } },
    ]);
  });

  it("explains a wrong password and too many tries in the dialog's words", () => {
    expect(passwordConfirmError(new ApiError("x", 403, "password_incorrect"))).toBe(
      "That password is wrong.",
    );
    expect(passwordConfirmError(new ApiError("x", 429, "rate_limited"))).toBe(
      "Too many tries. Wait a few minutes.",
    );
    expect(passwordConfirmError(new ApiError("x", 404, "student_not_found"))).toContain(
      "no longer exists",
    );
  });

  it("names known audit actions and keeps unknown ones as sent", () => {
    expect(historyText("passkey.remove")).toBe("Removed a device");
    expect(historyText("student.passkeys_reset")).toBe("Reset all devices");
    expect(historyText("something.new")).toBe("something.new");
  });

  it("writes attendance as a rounded percent, or a dash when none was held", () => {
    expect(percentText(66.666)).toBe("67 %");
    expect(percentText(0)).toBe("0 %");
    expect(percentText(null)).toBe("–");
    expect(percentText(undefined)).toBe("–");
  });
});

describe("adminErrorMessage", () => {
  it.each([
    ["email_taken", "already exists"],
    ["invite_used", "already been used"],
    ["filter_required", "at least 2 characters"],
    ["forbidden", "Only admins"],
  ])("explains %s", (code, text) => {
    expect(adminErrorMessage(new ApiError("x", 400, code))).toContain(text);
  });

  it("falls back for unknown errors", () => {
    expect(adminErrorMessage(new Error("boom"))).toBe("Something went wrong. Try again.");
  });
});

describe("admin routes", () => {
  it.each([
    ["/admin", { page: "venues" }],
    ["/admin/", { page: "venues" }],
    ["/admin/venues", { page: "venues" }],
    ["/admin/invites", { page: "invites" }],
    ["/admin/students/", { page: "students" }],
    ["/admin/students/9%2F1", { page: "student", id: "9/1" }],
    ["/admin/courses", { page: "courses" }],
    ["/admin/courses/12%2F3", { page: "course", id: "12/3" }],
    ["/admin/unknown", { page: "venues" }],
  ])("parses %s", (path, route) => {
    expect(parseAdminRoute(path)).toEqual(route);
  });

  it("round-trips paths and maps a course to Courses", () => {
    const route = { page: "course" as const, id: "12/3" };
    expect(parseAdminRoute(adminPath(route))).toEqual(route);
    expect(sectionOf(route)).toBe("courses");
  });
});
