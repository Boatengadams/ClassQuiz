import { afterEach, describe, expect, it, vi } from "vitest";
import { pushPublicKey } from "./push";

afterEach(() => vi.unstubAllGlobals());

describe("push API", () => {
  it("reads the configured public VAPID key", async () => {
    const fetchMock = vi.fn(
      async (_input: RequestInfo | URL, _init?: RequestInit) => new Response(JSON.stringify({ publicKey: "AQAB" }), { status: 200 }),
    );
    vi.stubGlobal("fetch", fetchMock);
    await expect(pushPublicKey()).resolves.toBe("AQAB");
    expect(fetchMock.mock.calls[0]?.[0]).toContain("/push/public-key");
  });

  it("returns null when push is not configured", async () => {
    vi.stubGlobal(
      "fetch",
      async () => new Response(JSON.stringify({ publicKey: null }), { status: 200 }),
    );
    await expect(pushPublicKey()).resolves.toBeNull();
  });
});
