import { afterEach, describe, expect, it, vi } from "vitest";
import { resolveApiBase } from "./base";

// The Railway build has no .env.local, so VITE_API_BASE_URL is missing there: every URL must still start with /api.
describe("API base URL", () => {
  afterEach(() => {
    vi.unstubAllEnvs();
    vi.unstubAllGlobals();
    vi.resetModules();
  });

  async function urlsWith(env: string | undefined) {
    vi.resetModules();
    vi.stubEnv("VITE_API_BASE_URL", env);
    const fetched: string[] = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string) => {
        fetched.push(url);
        return new Response(null, { status: 401 });
      }),
    );
    const { restoreSession } = await import("./auth");
    const { googleSignInUrl } = await import("./student");
    await restoreSession();
    return { refresh: fetched[0], google: googleSignInUrl() };
  }

  it.each([
    ["unset", undefined],
    ["empty", ""],
    ["blank", "  "],
  ])("defaults to /api when VITE_API_BASE_URL is %s", async (_, env) => {
    expect(await urlsWith(env)).toEqual({
      refresh: "/api/auth/refresh",
      google: "/api/oauth2/authorization/google",
    });
  });

  it("keeps VITE_API_BASE_URL as an override", async () => {
    expect(await urlsWith("https://api.example.test/v2/")).toEqual({
      refresh: "https://api.example.test/v2/auth/refresh",
      google: "https://api.example.test/v2/oauth2/authorization/google",
    });
  });

  it("resolves the prefix the same way for the build check", () => {
    expect(resolveApiBase(undefined)).toBe("/api");
    expect(resolveApiBase("")).toBe("/api");
    expect(resolveApiBase("/api/")).toBe("/api");
    expect(resolveApiBase("/")).toBe("");
  });
});
