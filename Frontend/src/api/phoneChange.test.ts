import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError, tokenStore } from "./client";
import { decidePhoneChange, phoneChangeErrorMessage, reasonLabel } from "./phoneChange";

afterEach(() => vi.unstubAllGlobals());

describe("F89: phone changes", () => {
  it("sends the approver's password only when approving", async () => {
    tokenStore.setCreator("lecturer-token");
    const bodies: unknown[] = [];
    vi.stubGlobal("fetch", async (_url: string, init: RequestInit) => {
      bodies.push(JSON.parse(String(init.body)));
      return new Response(JSON.stringify({ id: "1" }), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    });
    await decidePhoneChange("1", true, " Saw ID ", "secret-pw");
    await decidePhoneChange("1", false, "Not them", "secret-pw");
    expect(bodies).toEqual([
      { approve: true, reason: "Saw ID", password: "secret-pw" },
      { approve: false, reason: "Not them", password: null },
    ]);
  });

  it("explains each refusal", () => {
    expect(phoneChangeErrorMessage(new ApiError("x", 409, "checkin_open"))).toMatch(
      /check-in open/,
    );
    expect(phoneChangeErrorMessage(new ApiError("x", 409, "phone_change_pending"))).toMatch(
      /already asked/,
    );
    expect(phoneChangeErrorMessage(new ApiError("x", 403, "password_incorrect"))).toMatch(
      /password is wrong/,
    );
    expect(reasonLabel("broken")).toBe("My phone is broken");
  });
});
