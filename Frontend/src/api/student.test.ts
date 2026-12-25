import { afterEach, describe, expect, it, vi } from "vitest";
import {
  deviceErrorMessage,
  linkAccount,
  linkErrorMessage,
  passkeyErrorMessage,
  readGoogleResult,
  registerPasskey,
  removeMyPasskey,
  restoreStudent,
  saveHaptics,
  settingsErrorMessage,
  signInWithPasskey,
  signOutStudent,
  STUDENT_CHANGED,
  studentHaptics,
  studentRequest,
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

describe("the vibration setting", () => {
  it("is on unless the student's profile says off", async () => {
    mockFetch([{ status: 200, body: studentAuth() }]);
    expect((await restoreStudent())?.haptics).toBe(true);
    expect(studentHaptics.get()).toBe(true);

    mockFetch([{ status: 200, body: studentAuth({ haptics: false }) }]);
    expect((await restoreStudent())?.haptics).toBe(false);
    expect(studentHaptics.get()).toBe(false);

    mockFetch([{ status: 200, body: studentAuth({ haptics: true }) }]);
    await restoreStudent();
    expect(studentHaptics.get()).toBe(true);
  });

  it("saves the student's own setting and follows what the server stored", async () => {
    mockFetch([{ status: 200, body: studentAuth() }]);
    await restoreStudent();
    const calls = mockFetch([{ status: 200, body: studentAuth({ haptics: false }).user }]);
    expect(await saveHaptics(false)).toBe(false);
    expect(studentHaptics.get()).toBe(false);
    expect(calls[0].url).toContain("/students/me/settings");
    expect(calls[0].init.method).toBe("PUT");
    expect(JSON.parse(String(calls[0].init.body))).toEqual({ haptics: false });
    expect(new Headers(calls[0].init.headers).get("Authorization")).toBe("Bearer access-1");
  });

  it("keeps the old setting when the save fails", async () => {
    mockFetch([{ status: 200, body: studentAuth() }]);
    await restoreStudent();
    mockFetch([{ status: 500, body: { message: "no", code: "server_error" } }]);
    await expect(saveHaptics(false)).rejects.toBeInstanceOf(ApiError);
    expect(studentHaptics.get()).toBe(true);
    expect(settingsErrorMessage(new ApiError("x", 0, "NETWORK_ERROR"))).toContain("Can't reach");
    expect(settingsErrorMessage(new Error("x"))).toContain("Try again");
  });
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
      "a passkey on another phone",
    );
    const cancelled = new Error("x");
    cancelled.name = "NotAllowedError";
    expect(passkeyErrorMessage(cancelled)).toContain("closed");
  });
});

describe("removing my device (F63)", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("deletes the passkey on the contract path with the student's token", async () => {
    const calls = mockFetch([{ status: 204 }]);
    await removeMyPasskey("pk/7");
    expect(calls).toHaveLength(1);
    expect(calls[0].url).toMatch(/\/students\/me\/passkeys\/pk%2F7$/);
    expect(calls[0].init.method).toBe("DELETE");
  });

  it("explains why a removal was refused", () => {
    expect(deviceErrorMessage(new ApiError("", 403, "passkey_required"))).toBe(
      "Sign in with your passkey to remove it. Lost your phone? Ask the admin.",
    );
    expect(deviceErrorMessage(new ApiError("", 404, "passkey_not_found"))).toContain(
      "already removed",
    );
    expect(deviceErrorMessage(new ApiError("", 429, "rate_limited"))).toContain("Too many tries");
    expect(deviceErrorMessage(new Error("x"))).toBe("Something went wrong. Try again.");
  });
});

describe("F82: one student per token", () => {
  it("remembers whose token it is and forgets on sign-out", async () => {
    mockFetch([{ status: 200, body: studentAuth() }, { status: 204 }]);
    await restoreStudent();
    expect(studentTokens.studentId()).toBe("7");
    await signOutStudent();
    expect(studentTokens.studentId()).toBeNull();
  });

  it("never repeats a call as a different student after a refresh", async () => {
    const calls = mockFetch([
      { status: 200, body: studentAuth() },
      { status: 401, body: { message: "expired", code: "unauthenticated" } },
      { status: 200, body: studentAuth({ id: "8", name: "Kofi" }) },
      { status: 200, body: { ok: true } },
    ]);
    await restoreStudent();
    await expect(studentRequest("/quiz-runs/1/answers", { method: "POST" })).rejects.toMatchObject({
      code: STUDENT_CHANGED,
    });
    // the refresh happened, but the answers call was not sent again
    expect(calls.map((c) => c.url.replace(/^.*\/api/, ""))).toEqual([
      "/auth/refresh",
      "/quiz-runs/1/answers",
      "/auth/refresh",
    ]);
  });

  it("repeats the call once when the refresh gives the same student", async () => {
    mockFetch([
      { status: 200, body: studentAuth() },
      { status: 401, body: { message: "expired", code: "unauthenticated" } },
      { status: 200, body: studentAuth({ token: "access-2" }) },
      { status: 200, body: { ok: true } },
    ]);
    await restoreStudent();
    await expect(studentRequest<{ ok: boolean }>("/x")).resolves.toEqual({ ok: true });
  });
});
