import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  adminErrorMessage,
  canSearchStudents,
  createInvite,
  inviteLink,
  listInvites,
  reasonError,
  resetStudentPasskeys,
  revokeInvite,
  searchStudents,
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
  it("sends only the filters that are on", async () => {
    await searchStudents({ q: " 4567 ", refConflict: true, locked: false, alerts: false });
    expect(calls[0].url).toBe("/admin/students?q=4567&refConflict=true");
  });

  it("needs 2+ characters or a filter before searching", () => {
    expect(canSearchStudents({ q: " a " })).toBe(false);
    expect(canSearchStudents({ q: "ab" })).toBe(true);
    expect(canSearchStudents({ alerts: true })).toBe(true);
    expect(canSearchStudents({})).toBe(false);
  });

  it("unlinks and resets passkeys with the trimmed reason", async () => {
    reply = () => json(200, { studentId: "9" });
    await unlinkStudent("9", "  wrong Google account ");
    await resetStudentPasskeys("9", "lost phone");
    expect(calls).toEqual([
      { url: "/admin/students/9/unlink", method: "POST", body: { reason: "wrong Google account" } },
      { url: "/admin/students/9/passkeys/reset", method: "POST", body: { reason: "lost phone" } },
    ]);
  });

  it("checks the audit reason length like the server (5–500)", () => {
    expect(reasonError(" abc ")).not.toBe("");
    expect(reasonError("lost phone")).toBe("");
    expect(reasonError("x".repeat(501))).not.toBe("");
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
