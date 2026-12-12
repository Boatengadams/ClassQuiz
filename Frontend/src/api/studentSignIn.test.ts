import { describe, expect, it } from "vitest";
import type { StudentUser } from "./student";
import {
  GOOGLE_ERROR_MESSAGE,
  SESSION_LOST_MESSAGE,
  afterLinkError,
  afterRestore,
  LINK_CODE_INVALID_MESSAGE,
  canAddDevice,
  cleanLinkCode,
  initialStep,
  linkMessage,
  stepForUser,
  validateLinkForm,
} from "./studentSignIn";

const student = (over: Partial<StudentUser> = {}): StudentUser => ({
  id: "1",
  name: "Esi Owusu",
  role: "STUDENT",
  indexNumber: "4021",
  passkeyVerified: false,
  passkeyCount: 0,
  ...over,
});

describe("student sign-in steps", () => {
  it("starts from the Google result in the address", () => {
    expect(initialStep("link_required")).toEqual({ name: "link" });
    expect(initialStep("error")).toEqual({ name: "start", message: GOOGLE_ERROR_MESSAGE });
    expect(initialStep("signed_in")).toEqual({ name: "checking" });
    expect(initialStep(null)).toEqual({ name: "checking" });
  });

  it("sends a new student to passkey registration, a known one to passkey sign-in", () => {
    expect(stepForUser(student()).name).toBe("passkey-register");
    expect(stepForUser(student({ passkeyCount: 1 })).name).toBe("passkey-signin");
    expect(stepForUser(student({ passkeyCount: 1, passkeyVerified: true })).name).toBe("ready");
  });

  it("signs in automatically when the refresh cookie still works", () => {
    expect(afterRestore(null, student({ passkeyVerified: true, passkeyCount: 1 })).name).toBe(
      "ready",
    );
    expect(afterRestore(null, null)).toEqual({ name: "start" });
    expect(afterRestore("signed_in", null)).toEqual({
      name: "start",
      message: SESSION_LOST_MESSAGE,
    });
  });

  it("offers this device as a second passkey only below the limit", () => {
    // B48: one device per student
    expect(canAddDevice(student({ passkeyCount: 0 }))).toBe(true);
    expect(canAddDevice(student({ passkeyCount: 1 }))).toBe(false);
    expect(canAddDevice(null)).toBe(false);
  });

  it("keeps link errors on the form, except an expired Google sign-in", () => {
    expect(afterLinkError("link_failed", "m")).toEqual({ name: "link", message: "m" });
    expect(afterLinkError("link_locked", "m")).toEqual({ name: "link", message: "m" });
    expect(afterLinkError("link_session_missing", "m")).toEqual({ name: "start", message: "m" });
  });

  it("checks the link form before sending it", () => {
    expect(validateLinkForm({ indexNumber: " ", refNumber: "", consent: false })).toEqual({
      indexNumber: "Enter your index number.",
      refNumber: "Enter your ref number.",
      consent: "Accept the data notice to continue.",
    });
    expect(validateLinkForm({ indexNumber: "4021", refNumber: "R-1", consent: true })).toEqual({});
    expect(
      validateLinkForm({ indexNumber: "x".repeat(31), refNumber: "R", consent: true }).indexNumber,
    ).toBeDefined();
  });
});

describe("linking with a code from the admin (F67)", () => {
  const base = { indexNumber: "7012345", refNumber: "", consent: true };

  it("asks for the code instead of the ref when the student has one", () => {
    expect(validateLinkForm({ ...base, useCode: true, linkCode: "" })).toEqual({
      linkCode: "Enter the code from the admin.",
    });
    expect(validateLinkForm({ ...base, useCode: true, linkCode: "ABCD2345" })).toEqual({});
    expect(validateLinkForm(base).refNumber).toBe("Enter your ref number.");
  });

  it("keeps the code upper case without spaces", () => {
    expect(cleanLinkCode(" abcd 2345 ")).toBe("ABCD2345");
  });

  it("explains a wrong or expired code, and a missing one", () => {
    expect(linkMessage("link_code_invalid", "fallback", true)).toBe(LINK_CODE_INVALID_MESSAGE);
    expect(LINK_CODE_INVALID_MESSAGE).toBe(
      "That code is wrong or has expired. Ask the admin for a new one.",
    );
    expect(linkMessage("validation_failed", "fallback", true)).toBe(
      "Enter your index number and the code from the admin.",
    );
    expect(linkMessage("link_failed", "fallback", false)).toBe("fallback");
  });
});
