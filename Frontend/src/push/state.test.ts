import { describe, expect, it } from "vitest";
import { decodeApplicationServerKey, pushErrorMessage, pushStateFrom } from "./state";

describe("push helpers", () => {
  it("decodes a URL-safe VAPID key without padding", () => {
    expect([...decodeApplicationServerKey("AQAB-_8")]).toEqual([1, 0, 1, 251, 255]);
  });

  it("reports push availability and subscription state", () => {
    expect(
      pushStateFrom({
        supported: false,
        configured: true,
        permission: "default",
        subscribed: false,
      }),
    ).toBe("unsupported");
    expect(
      pushStateFrom({
        supported: true,
        configured: false,
        permission: "default",
        subscribed: false,
      }),
    ).toBe("not-configured");
    expect(
      pushStateFrom({ supported: true, configured: true, permission: "denied", subscribed: false }),
    ).toBe("denied");
    expect(
      pushStateFrom({
        supported: true,
        configured: true,
        permission: "granted",
        subscribed: false,
      }),
    ).toBe("off");
    expect(
      pushStateFrom({ supported: true, configured: true, permission: "granted", subscribed: true }),
    ).toBe("on");
  });

  it("explains push API errors in plain words", () => {
    expect(pushErrorMessage("too_many_subscriptions")).toContain("5 devices");
    expect(pushErrorMessage("push_not_configured")).toContain("aren't available");
    expect(pushErrorMessage("invalid_push_endpoint")).toContain("browser");
  });
});
