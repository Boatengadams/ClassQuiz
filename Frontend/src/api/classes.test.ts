import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "./client";
import {
  addExistingMembers,
  assignClassCourse,
  classErrorMessage,
  classNameProblem,
  classReasonText,
  createClass,
  removeClassMember,
  searchCandidates,
  syncText,
} from "./classes";

type Call = { url: string; init: RequestInit };

function mockFetch(body: unknown = {}, status = 200): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    calls.push({ url, init });
    return new Response(status === 204 ? null : JSON.stringify(body), {
      status,
      headers: { "Content-Type": "application/json" },
    });
  });
  return calls;
}

afterEach(() => vi.unstubAllGlobals());

describe("classes requests", () => {
  it("creates, searches, adds existing, assigns and removes with the right shapes", async () => {
    const calls = mockFetch();
    await createClass("  CS1 ");
    await searchCandidates("7", "  ama ");
    await addExistingMembers("7", ["A1", "B2"]);
    await assignClassCourse("7", "3");
    expect(calls[0].url).toMatch(/\/classes$/);
    expect(JSON.parse(String(calls[0].init.body))).toEqual({ name: "CS1" });
    expect(calls[1].url).toMatch(/\/classes\/7\/candidates\?q=ama$/);
    expect(JSON.parse(String(calls[2].init.body))).toEqual({ indexNumbers: ["A1", "B2"] });
    expect(calls[3].url).toMatch(/\/classes\/7\/courses\/3$/);
    expect(calls[3].init.method).toBe("PUT");
  });

  it("sends a reason only when there is one, and encodes the index", async () => {
    const calls = mockFetch(undefined, 204);
    await removeClassMember("7", "UG/123", "  ");
    await removeClassMember("7", "UG/123", "Moved to CS2");
    expect(calls[0].url).toMatch(/\/classes\/7\/members\/UG%2F123$/);
    expect(calls[0].init.body).toBeUndefined();
    expect(JSON.parse(String(calls[1].init.body))).toEqual({ reason: "Moved to CS2" });
  });
});

describe("classes words", () => {
  it("checks names", () => {
    expect(classNameProblem(" C ")).toMatch(/at least 2/);
    expect(classNameProblem("CS1")).toBe("");
    expect(classNameProblem("x".repeat(61))).toMatch(/60/);
  });

  it("says what a sync did", () => {
    expect(syncText({ added: 12, kept: 1, removed: 0 }, "BAC101")).toBe(
      "12 students added to BAC101's register. 1 student was already on it.",
    );
    expect(syncText({ added: 1, kept: 0, removed: 0 }, "X")).toBe("1 student added to X's register.");
    expect(syncText({ added: 0, kept: 0, removed: 0 }, "X")).toMatch(/no students yet/);
    expect(syncText({ added: 0, kept: 0, removed: 3 }, "X")).toBe("3 students taken off X's register.");
  });

  it("explains class reasons and errors", () => {
    expect(classReasonText("student_in_other_class")).toMatch(/another class/);
    expect(classReasonText("not_found")).toMatch(/register you can see/);
    expect(classReasonText("duplicate_index")).toMatch(/in this class/);
    expect(classReasonText("missing_field")).toMatch(/missing/);
    const other = new ApiError("x", 409, "student_in_other_class", { className: "CS2" });
    expect(classErrorMessage(other)).toBe("This student is already in CS2. Remove them there first.");
    expect(classErrorMessage(new ApiError("x", 409, "student_in_other_class"))).toMatch(/another class/);
    expect(classErrorMessage(new ApiError("x", 409, "class_name_taken"))).toMatch(/already a class/);
    expect(classErrorMessage(new ApiError("x", 400, "reason_required"))).toMatch(/reason/);
  });
});
