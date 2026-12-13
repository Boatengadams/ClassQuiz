import { describe, expect, it } from "vitest";
import { checksStart, resolveStart, startPathFor } from "./startRoute";

const at = (pathname: string, search = "", hash = "") => ({ pathname, search, hash });

describe("installed app start route", () => {
  it("checks only a bare / in the installed app", () => {
    expect(checksStart(at("/"), true)).toBe(true);
    expect(checksStart(at("/"), false)).toBe(false);
    expect(checksStart(at("/student/profile"), true)).toBe(false);
    expect(checksStart(at("/login"), true)).toBe(false);
    expect(checksStart(at("/", "?code=AB12"), true)).toBe(false);
    expect(checksStart(at("/", "", "#google=ok"), true)).toBe(false);
  });

  it("sends admins and lecturers to their area and everyone else to the student entry", () => {
    expect(startPathFor("ADMIN")).toBe("/admin");
    expect(startPathFor("LECTURER")).toBe("/lecturer");
    // F66: a teaching assistant works in the lecturer area
    expect(startPathFor("TA")).toBe("/lecturer");
    expect(startPathFor("STUDENT")).toBeNull();
    expect(startPathFor(undefined)).toBeNull();
  });

  it("restores once and keeps the student entry on no session or any failure", async () => {
    let calls = 0;
    const admin = async () => {
      calls += 1;
      return { user: { role: "ADMIN" } };
    };
    expect(await resolveStart(admin)).toBe("/admin");
    expect(calls).toBe(1);
    expect(await resolveStart(async () => null)).toBeNull();
    expect(await resolveStart(() => Promise.reject(new Error("offline")))).toBeNull();
  });
});
