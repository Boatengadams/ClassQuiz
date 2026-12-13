import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  adminRemoveAssistant,
  assistantErrorMessage,
  assistantLine,
  courseCodes,
  inviteAssistant,
  inviteHeadline,
  isAssistant,
  listAllAssistants,
  listMyAssistants,
  previewInvite,
  removeAssistant,
  revokeAssistantInvite,
  setAssistantCourses,
  toggledCourse,
} from "./assistants";
import { ApiError, apiBase, tokenStore } from "./client";

type Call = { url: string; method: string; body: unknown; auth: string | null };
let calls: Call[];
let reply: () => Response;

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

beforeEach(() => {
  calls = [];
  reply = () => json(200, { assistants: [], invites: [] });
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init: RequestInit = {}) => {
      calls.push({
        url: url.slice(apiBase().length),
        method: init.method ?? "GET",
        body: typeof init.body === "string" ? JSON.parse(init.body) : undefined,
        auth: new Headers(init.headers).get("Authorization"),
      });
      return reply();
    }),
  );
  tokenStore.setCreator("lecturer-token");
});

afterEach(() => {
  tokenStore.clearCreator();
  vi.unstubAllGlobals();
});

describe("assistant calls", () => {
  it("use the contract's paths and bodies", async () => {
    await listMyAssistants();
    reply = () => json(201, { id: "9", email: "ta@uni.test", courses: [], token: "t" });
    await inviteAssistant("  ta@uni.test ", ["1", "2"]);
    reply = () => json(200, { id: "4", courses: [] });
    await setAssistantCourses("4", []);
    reply = () => new Response(null, { status: 204 });
    await revokeAssistantInvite("9/x");
    await removeAssistant("4");
    reply = () => json(200, []);
    await listAllAssistants();
    reply = () => new Response(null, { status: 204 });
    await adminRemoveAssistant("4");
    expect(calls.map(({ url, method, body }) => ({ url, method, body }))).toEqual([
      { url: "/assistants", method: "GET", body: undefined },
      {
        url: "/assistants/invites",
        method: "POST",
        body: { email: "ta@uni.test", courseIds: ["1", "2"] },
      },
      { url: "/assistants/4/courses", method: "PUT", body: { courseIds: [] } },
      { url: "/assistants/invites/9%2Fx", method: "DELETE", body: undefined },
      { url: "/assistants/4", method: "DELETE", body: undefined },
      { url: "/admin/assistants", method: "GET", body: undefined },
      { url: "/admin/assistants/4", method: "DELETE", body: undefined },
    ]);
  });

  it("previews an invite without a sign-in, and gives null when the token is refused", async () => {
    reply = () => json(200, { kind: "TA", lecturerName: "Dr Mensah" });
    expect(await previewInvite("tok")).toEqual({ kind: "TA", lecturerName: "Dr Mensah" });
    expect(calls[0]).toEqual({
      url: "/auth/invite-preview",
      method: "POST",
      body: { inviteToken: "tok" },
      auth: null,
    });
    reply = () => json(403, { message: "no", code: "invite_invalid" });
    expect(await previewInvite("old")).toBeNull();
  });
});

describe("assistant wording", () => {
  it("says who a TA invite is from, and stays a lecturer account otherwise", () => {
    expect(inviteHeadline({ kind: "TA", lecturerName: "Dr Mensah" })).toBe(
      "You're joining as an assistant to Dr Mensah",
    );
    expect(inviteHeadline({ kind: "TA" })).toBe("You're joining as a teaching assistant");
    expect(inviteHeadline({ kind: "LECTURER" })).toBe("Lecturer account");
    expect(inviteHeadline(null)).toBe("Lecturer account");
    expect(assistantLine("Dr Mensah")).toBe("Assistant to Dr Mensah");
    expect(assistantLine(undefined)).toBe("Teaching assistant");
  });

  it("knows a TA, lists course codes and toggles ticks", () => {
    expect(isAssistant({ role: "TA" })).toBe(true);
    expect(isAssistant({ role: "LECTURER" })).toBe(false);
    expect(isAssistant(null)).toBe(false);
    expect(courseCodes([])).toBe("No courses yet");
    expect(
      courseCodes([
        { id: "1", code: "BS201", title: "a" },
        { id: "2", code: "BS305", title: "b" },
      ]),
    ).toBe("BS201, BS305");
    expect(toggledCourse(["1"], "2")).toEqual(["1", "2"]);
    expect(toggledCourse(["1", "2"], "1")).toEqual(["2"]);
  });

  it("words every B46 error", () => {
    const message = (code: string) => assistantErrorMessage(new ApiError("x", 400, code));
    expect(message("email_taken")).toMatch(/already has a ClassQuiz account/);
    expect(message("course_not_found")).toMatch(/isn't yours any more/);
    expect(message("assistant_not_found")).toMatch(/already been removed/);
    expect(message("invite_not_found")).toMatch(/no longer exists/);
    expect(message("invite_used")).toMatch(/already been used/);
    expect(message("validation_failed")).toMatch(/tick at least one course/);
    expect(message("rate_limited")).toMatch(/Too many invites/);
    expect(message("NETWORK_ERROR")).toMatch(/connection/);
    expect(assistantErrorMessage(new Error("boom"))).toBe("Something went wrong. Try again.");
  });
});
