import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { authErrorMessage, changePassword, passwordChangeErrors } from "./auth";
import { ApiError, apiBase, tokenStore } from "./client";

describe("changePassword", () => {
  let calls: { url: string; method?: string; body?: string; auth: string | null }[];

  beforeEach(() => {
    calls = [];
    tokenStore.setCreator("old-token");
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string, init: RequestInit) => {
        calls.push({
          url: url.slice(apiBase().length),
          method: init.method,
          body: init.body as string,
          auth: new Headers(init.headers).get("Authorization"),
        });
        return new Response(
          JSON.stringify({
            token: "new-token",
            expiresAt: "2026-12-06T10:15:00Z",
            user: { id: "1", name: "Admin", email: "a@uni.test", role: "ADMIN" },
          }),
          { status: 200, headers: { "Content-Type": "application/json" } },
        );
      }),
    );
  });

  afterEach(() => {
    tokenStore.clearCreator();
    vi.unstubAllGlobals();
  });

  it("sends PUT /auth/password and keeps the new session's token", async () => {
    const user = await changePassword({
      currentPassword: "old-pass-1",
      newPassword: "new-password-22",
    });
    expect(user.role).toBe("ADMIN");
    expect(calls[0]).toMatchObject({
      url: "/auth/password",
      method: "PUT",
      auth: "Bearer old-token",
    });
    expect(JSON.parse(calls[0].body ?? "")).toEqual({
      currentPassword: "old-pass-1",
      newPassword: "new-password-22",
    });
    expect(tokenStore.getCreator()).toBe("new-token");
  });
});

describe("passwordChangeErrors", () => {
  it("accepts a valid change", () => {
    expect(passwordChangeErrors("old-pass-1", "new-password-22", "new-password-22")).toEqual({});
  });

  it("follows the sign-up rule and the server's same-password rule", () => {
    expect(passwordChangeErrors("", "short", "short")).toEqual({
      currentPassword: "Enter your current password.",
      newPassword: "Use at least 10 characters.",
    });
    expect(passwordChangeErrors("a", "x".repeat(129), "").newPassword).toBe(
      "Use at most 128 characters.",
    );
    expect(
      passwordChangeErrors("same-password-1", "same-password-1", "same-password-1").newPassword,
    ).toMatch(/aren't using now/);
    expect(passwordChangeErrors("a", "new-password-22", "new-password-2").confirmPassword).toMatch(
      /don't match/,
    );
  });

  it("explains the server's error codes", () => {
    expect(authErrorMessage(new ApiError("x", 400, "current_password_wrong"))).toBe(
      "Your current password is wrong.",
    );
    expect(authErrorMessage(new ApiError("x", 400, "password_unchanged"))).toMatch(
      /aren't using now/,
    );
  });
});
