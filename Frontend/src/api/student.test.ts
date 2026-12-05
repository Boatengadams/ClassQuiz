import { afterEach, describe, expect, it, vi } from "vitest";
import {
  linkAccount,
  linkErrorMessage,
  passkeyErrorMessage,
  readGoogleResult,
  registerPasskey,
  restoreStudent,
  signInWithPasskey,
  studentTokens,
  type WebAuthn,
} from "./student";
import { ApiError } from "./client";

type Call = { url: string; init: RequestInit };

function mockFetch(responses: Array<{ status: number; body?: unknown }>): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    calls.push({ url, init });
    const next = responses.shift() ?? { status: 500 };
    return new Response(next.body === undefined ? null : JSON.stringify(next.body), {
      status: next.status,
      headers: { "Content-Type": "application/json" },
    });
  });
  return calls;
}

const studentAuth = (over: Record<string, unknown> = {}) => ({
  token: "access-1",
  expiresAt: "2026-12-05T10:00:00Z",
  user: {
    id: "7",
    name: "Esi",
    role: "STUDENT",
    indexNumber: "4021",
    passkeyVerified: false,
    passkeyCount: 0,
    ...over,
  },
});

afterEach(() => {
  vi.unstubAllGlobals();
  studentTokens.clear();
});

describe("student API", () => {
  it("reads the Google result from the fragment", () => {
    expect(readGoogleResult("#result=link_required")).toBe("link_required");
    expect(readGoogleResult("#result=signed_in")).toBe("signed_in");
    expect(readGoogleResult("#result=<script>")).toBeNull();
    expect(readGoogleResult("")).toBeNull();
  });

  it("restores only a student session and keeps the token in memory", async () => {
    mockFetch([{ status: 200, body: studentAuth() }]);
    expect((await restoreStudent())?.indexNumber).toBe("4021");
    expect(studentTokens.get()).toBe("access-1");

    mockFetch([
      { status: 200, body: { ...studentAuth(), user: { id: "1", name: "L", role: "LECTURER" } } },
    ]);
    studentTokens.clear();
    expect(await restoreStudent()).toBeNull();
    expect(studentTokens.get()).toBeNull();

    mockFetch([{ status: 401, body: { code: "refresh_invalid", message: "x" } }]);
    expect(await restoreStudent()).toBeNull();
  });

  it("rejects when ClassQuiz can't be reached, so the screen can say so", async () => {
    vi.stubGlobal("fetch", async () => {
      throw new TypeError("offline");
    });
    await expect(restoreStudent()).rejects.toMatchObject({ code: "NETWORK_ERROR" });
  });

  it("links with index, ref and consent, and surfaces the server's code", async () => {
    const calls = mockFetch([{ status: 200, body: studentAuth() }]);
    await linkAccount({
      indexNumber: "4021",
      refNumber: "R-1",
      consent: true,
      consentVersion: "2026-12",
    });
    expect(calls[0].url).toMatch(/\/students\/link$/);
    expect(JSON.parse(String(calls[0].init.body))).toMatchObject({
      indexNumber: "4021",
      consent: true,
    });
    expect(calls[0].init.credentials).toBe("include");

    mockFetch([{ status: 423, body: { code: "link_locked", message: "locked" } }]);
    const error = await linkAccount({
      indexNumber: "4021",
      refNumber: "x",
      consent: true,
      consentVersion: "2026-12",
    }).catch((e) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(linkErrorMessage(error)).toContain("locked out");
  });

  it("registers a passkey with the bearer token and the ceremony id", async () => {
    mockFetch([{ status: 200, body: studentAuth() }]);
    await restoreStudent();
    const calls = mockFetch([
      { status: 200, body: { ceremonyId: "c-1", publicKey: { challenge: "abc" } } },
      { status: 200, body: studentAuth({ passkeyVerified: true, passkeyCount: 1 }) },
    ]);
    const webauthn: WebAuthn = {
      startRegistration: vi.fn(async () => ({
        id: "cred",
      })) as unknown as WebAuthn["startRegistration"],
      startAuthentication: vi.fn() as unknown as WebAuthn["startAuthentication"],
    };
    const user = await registerPasskey(" My phone ", webauthn);
    expect(user.passkeyVerified).toBe(true);
    expect(new Headers(calls[0].init.headers).get("Authorization")).toBe("Bearer access-1");
    expect(JSON.parse(String(calls[1].init.body))).toEqual({
      ceremonyId: "c-1",
      label: "My phone",
      credential: { id: "cred" },
    });
  });

  it("signs in with a passkey without Google", async () => {
    const calls = mockFetch([
      { status: 200, body: { ceremonyId: "c-2", publicKey: { challenge: "xyz" } } },
      { status: 200, body: studentAuth({ passkeyVerified: true, passkeyCount: 1 }) },
    ]);
    const webauthn: WebAuthn = {
      startRegistration: vi.fn() as unknown as WebAuthn["startRegistration"],
      startAuthentication: vi.fn(async () => ({
        id: "cred",
      })) as unknown as WebAuthn["startAuthentication"],
    };
    expect((await signInWithPasskey(webauthn)).passkeyVerified).toBe(true);
    expect(calls.map((c) => c.url.replace(/^.*\/passkeys/, "/passkeys"))).toEqual([
      "/passkeys/authentication/options",
      "/passkeys/authentication",
    ]);
  });

  it("explains passkey errors from the server and the browser", () => {
    expect(passkeyErrorMessage(new ApiError("", 409, "passkey_limit_reached"))).toContain(
      "2 passkeys",
    );
    const cancelled = new Error("x");
    cancelled.name = "NotAllowedError";
    expect(passkeyErrorMessage(cancelled)).toContain("closed");
  });
});
