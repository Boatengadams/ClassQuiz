import { describe, expect, it } from "vitest";
import { readInviteToken, serverErrors } from "./auth";
import { ApiError } from "./client";

describe("readInviteToken", () => {
  it("reads the token from the #invite= fragment", () => {
    expect(readInviteToken("#invite=abcDEF123_-xyz")).toBe("abcDEF123_-xyz");
    expect(readInviteToken("invite=tok")).toBe("tok");
  });

  it("gives an empty string without an invite", () => {
    expect(readInviteToken("")).toBe("");
    expect(readInviteToken("#other=1")).toBe("");
  });
});

describe("serverErrors", () => {
  it("puts validation errors next to their fields", () => {
    const error = new ApiError("Invalid.", 400, "validation_failed", {
      fields: {
        email: "must be a well-formed email address",
        password: "size must be between 10 and 128",
      },
    });
    expect(serverErrors(error)).toEqual({
      email: "must be a well-formed email address",
      password: "size must be between 10 and 128",
    });
  });

  it("explains a bad invite token as a form error", () => {
    expect(
      serverErrors(
        new ApiError("Invalid.", 400, "validation_failed", { fields: { inviteToken: "x" } }),
      ).form,
    ).toContain("invite link");
    expect(serverErrors(new ApiError("No.", 403, "invite_invalid")).form).toContain("invite link");
  });

  it("shows other errors as one form message", () => {
    expect(serverErrors(new ApiError("Taken.", 409, "email_taken"))).toEqual({
      form: "An account with this email already exists. Sign in instead.",
    });
  });
});
