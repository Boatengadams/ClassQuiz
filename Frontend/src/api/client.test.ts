import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, apiBase, onSignedOut, request, tokenStore } from "./client";
import { authErrorMessage, login, logout, restoreSession } from "./auth";

type Call = { url: string; init: RequestInit };

function json(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", ...headers },
  });
}

const user = { id: "7", name: "Dr Ama Mensah", email: "ama@uni.test", role: "LECTURER" };
const authResponse = (token: string) => ({ token, expiresAt: "2026-12-04T10:15:00Z", user });

let calls: Call[];
let responder: (call: Call) => Response | Promise<Response>;

beforeEach(() => {
  calls = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init: RequestInit) => {
      const call = { url: url.slice(apiBase().length), init };
      calls.push(call);
      return responder(call);
    }),
  );
  const tab = new Map<string, string>();
  vi.stubGlobal("sessionStorage", {
    getItem: (k: string) => tab.get(k) ?? null,
    setItem: (k: string, v: string) => void tab.set(k, v),
    removeItem: (k: string) => void tab.delete(k),
    clear: () => tab.clear(),
  });
  tokenStore.clearCreator();
  tokenStore.clearParticipant();
});

afterEach(() => {
  vi.unstubAllGlobals();
});

const bearer = (call: Call) => new Headers(call.init.headers).get("Authorization");

describe("request: refresh and retry", () => {
  it("refreshes once on a 401 and retries with the new token", async () => {
    tokenStore.setCreator("expired");
    responder = ({ url, init }) => {
      if (url === "/auth/refresh") return json(200, authResponse("fresh"));
      return new Headers(init.headers).get("Authorization") === "Bearer fresh"
        ? json(200, [{ id: "1" }])
        : json(401, { message: "Please sign in.", code: "unauthenticated" });
    };

    await expect(request("/quizzes")).resolves.toEqual([{ id: "1" }]);
    expect(calls.map((c) => c.url)).toEqual(["/quizzes", "/auth/refresh", "/quizzes"]);
    expect(bearer(calls[0])).toBe("Bearer expired");
    expect(bearer(calls[1])).toBeNull();
    expect(bearer(calls[2])).toBe("Bearer fresh");
    expect(calls.every((c) => c.init.credentials === "include")).toBe(true);
    expect(tokenStore.getCreator()).toBe("fresh");
  });

  it("shares one refresh between calls that fail at the same time", async () => {
    tokenStore.setCreator("expired");
    responder = ({ url, init }) => {
      if (url === "/auth/refresh") return json(200, authResponse("fresh"));
      return new Headers(init.headers).get("Authorization") === "Bearer fresh"
        ? json(200, { ok: url })
        : json(401, { message: "Please sign in.", code: "unauthenticated" });
    };

    await Promise.all([request("/a"), request("/b"), request("/c")]);
    expect(calls.filter((c) => c.url === "/auth/refresh")).toHaveLength(1);
  });

  it("signs out when the refresh fails, and reports the original 401", async () => {
    tokenStore.setCreator("expired");
    const signedOut = vi.fn();
    const stop = onSignedOut(signedOut);
    responder = ({ url }) =>
      url === "/auth/refresh"
        ? json(401, { message: "Please sign in again.", code: "refresh_invalid" })
        : json(401, { message: "Please sign in.", code: "unauthenticated" });

    await expect(request("/quizzes")).rejects.toMatchObject({
      status: 401,
      code: "unauthenticated",
    });
    expect(signedOut).toHaveBeenCalledTimes(1);
    expect(tokenStore.getCreator()).toBeNull();
    expect(calls.map((c) => c.url)).toEqual(["/quizzes", "/auth/refresh"]);
    stop();
  });

  it("does not refresh for participant or public calls", async () => {
    tokenStore.setParticipant("participant-uuid");
    responder = () => json(401, { message: "Please sign in.", code: "unauthenticated" });

    await expect(request("/sessions/123456/laps/1", {}, "participant")).rejects.toBeInstanceOf(
      ApiError,
    );
    await expect(
      request("/auth/login", { method: "POST", body: "{}" }, "none"),
    ).rejects.toBeInstanceOf(ApiError);
    expect(calls.map((c) => c.url)).toEqual(["/sessions/123456/laps/1", "/auth/login"]);
    expect(bearer(calls[0])).toBe("Bearer participant-uuid");
    expect(bearer(calls[1])).toBeNull();
  });
});

describe("request: error mapping", () => {
  it("maps the contract's error body to ApiError", async () => {
    responder = () =>
      json(429, {
        message: "Too many.",
        code: "login_rate_limited",
        details: { retryAfterSeconds: 120 },
      });

    const error = await request("/auth/login", { method: "POST", body: "{}" }, "none").catch(
      (e: unknown) => e,
    );
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 429, code: "login_rate_limited", message: "Too many." });
    expect((error as ApiError).body).toEqual({ retryAfterSeconds: 120 });
  });

  it("uses the status text when the error body is not JSON", async () => {
    responder = () =>
      new Response("<html>Bad gateway</html>", { status: 502, statusText: "Bad Gateway" });
    await expect(request("/x", {}, "none")).rejects.toMatchObject({
      status: 502,
      code: undefined,
      message: "Bad Gateway",
    });
  });

  it("turns a network failure into NETWORK_ERROR with status 0", async () => {
    responder = () => {
      throw new TypeError("Failed to fetch");
    };
    await expect(request("/x", {}, "none")).rejects.toMatchObject({
      status: 0,
      code: "NETWORK_ERROR",
    });
  });

  it("returns undefined for 204 and sends JSON only when there is a body", async () => {
    responder = () => new Response(null, { status: 204 });
    await expect(request("/x", { method: "DELETE" }, "none")).resolves.toBeUndefined();
    expect(new Headers(calls[0].init.headers).has("Content-Type")).toBe(false);
  });
});

describe("auth: tokens stay in memory", () => {
  it("keeps the lecturer's token out of browser storage", async () => {
    const local = { getItem: vi.fn(), setItem: vi.fn(), removeItem: vi.fn(), clear: vi.fn() };
    const tab = {
      getItem: vi.fn(() => null),
      setItem: vi.fn(),
      removeItem: vi.fn(),
      clear: vi.fn(),
    };
    vi.stubGlobal("localStorage", local);
    vi.stubGlobal("sessionStorage", tab);
    responder = ({ url }) =>
      url === "/auth/logout" ? new Response(null, { status: 204 }) : json(200, authResponse("t1"));

    await expect(
      login({ email: "ama@uni.test", password: "correct-horse-1" }),
    ).resolves.toMatchObject({
      email: "ama@uni.test",
      role: "LECTURER",
    });
    expect(tokenStore.getCreator()).toBe("t1");
    await logout();
    expect(tokenStore.getCreator()).toBeNull();
    expect(calls.map((c) => c.url)).toEqual(["/auth/login", "/auth/logout"]);
    expect(local.setItem).not.toHaveBeenCalled();
    expect(local.getItem).not.toHaveBeenCalled();
    expect(tab.setItem).not.toHaveBeenCalled();
    // sign-out also ends a PIN-quiz participation in this tab
    expect(tab.removeItem).toHaveBeenCalledWith("class-quiz-participant-token");
  });

  it("keeps the legacy PIN-quiz participant in sessionStorage only, so a reload resumes the quiz", () => {
    const data = new Map<string, string>();
    const local = { getItem: vi.fn(), setItem: vi.fn(), removeItem: vi.fn(), clear: vi.fn() };
    const tab = {
      getItem: vi.fn((k: string) => data.get(k) ?? null),
      setItem: vi.fn((k: string, v: string) => void data.set(k, v)),
      removeItem: vi.fn((k: string) => void data.delete(k)),
      clear: vi.fn(),
    };
    vi.stubGlobal("localStorage", local);
    vi.stubGlobal("sessionStorage", tab);

    tokenStore.setParticipant("participant-uuid");
    tokenStore.setParticipantSession("123456");
    expect(tokenStore.getParticipant()).toBe("participant-uuid");
    expect(tokenStore.getParticipantSession()).toBe("123456");
    tokenStore.clearParticipant();
    tokenStore.clearParticipantSession();
    expect(tokenStore.getParticipant()).toBeNull();
    expect(local.setItem).not.toHaveBeenCalled();
  });

  it("restores the session from the refresh cookie after a reload", async () => {
    responder = () => json(200, authResponse("restored"));
    await expect(restoreSession()).resolves.toMatchObject({ name: "Dr Ama Mensah" });
    expect(calls[0]).toMatchObject({ url: "/auth/refresh" });
    expect(calls[0].init.credentials).toBe("include");
    expect(tokenStore.getCreator()).toBe("restored");
  });

  it("gives null when there is no session or no network", async () => {
    responder = () => json(401, { message: "Please sign in again.", code: "refresh_invalid" });
    await expect(restoreSession()).resolves.toBeNull();
    responder = () => {
      throw new TypeError("Failed to fetch");
    };
    await expect(restoreSession()).resolves.toBeNull();
  });
});

describe("auth: review fixes", () => {
  it("does not let a student's refresh cookie into the lecturer app", async () => {
    responder = () =>
      json(200, {
        ...authResponse("student-jwt"),
        user: { id: "s1", name: "Kofi", role: "STUDENT" },
      });
    await expect(restoreSession()).resolves.toBeNull();
    expect(tokenStore.getCreator()).toBeNull();
  });

  it("treats a refresh reply that is not JSON as no session", async () => {
    responder = () => new Response("<html>portal</html>", { status: 200 });
    await expect(restoreSession()).resolves.toBeNull();
    tokenStore.setCreator("expired");
    responder = ({ url }) =>
      url === "/auth/refresh"
        ? new Response("<html>portal</html>", { status: 200 })
        : json(401, { message: "Please sign in.", code: "unauthenticated" });
    await expect(request("/quizzes")).rejects.toBeInstanceOf(ApiError);
    expect(tokenStore.getCreator()).toBeNull();
  });

  it("drops a refresh that finishes after the user signed out", async () => {
    let finishRefresh: (r: Response) => void = () => undefined;
    responder = ({ url }) =>
      url === "/auth/refresh"
        ? new Promise<Response>((resolve) => (finishRefresh = resolve))
        : new Response(null, { status: 204 });
    const restoring = restoreSession();
    await Promise.resolve();
    await logout();
    finishRefresh(json(200, authResponse("rotated")));
    await restoring;
    expect(tokenStore.getCreator()).toBeNull();
  });

  it("waits for a sign-out to reach the server before signing in again", async () => {
    const order: string[] = [];
    let finishLogout: (r: Response) => void = () => undefined;
    responder = ({ url }) => {
      order.push(`start ${url}`);
      if (url === "/auth/logout")
        return new Promise<Response>((resolve) => (finishLogout = resolve));
      return json(200, authResponse("t2"));
    };
    const loggingOut = logout();
    const loggingIn = login({ email: "ama@uni.test", password: "correct-horse-1" });
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(order).toEqual(["start /auth/logout"]);
    finishLogout(new Response(null, { status: 204 }));
    await loggingOut;
    await loggingIn;
    expect(order).toEqual(["start /auth/logout", "start /auth/login"]);
    expect(tokenStore.getCreator()).toBe("t2");
  });
});

describe("authErrorMessage", () => {
  it.each([
    ["invalid_credentials", "The email or password is wrong."],
    ["invite_invalid", "invite link is invalid"],
    ["email_taken", "already exists"],
    ["NETWORK_ERROR", "Can't reach ClassQuiz"],
  ])("explains %s", (code, text) => {
    expect(authErrorMessage(new ApiError("server text", 400, code))).toContain(text);
  });

  it("tells the user how long to wait when the login is rate limited", () => {
    const error = new ApiError("Too many.", 429, "login_rate_limited", { retryAfterSeconds: 290 });
    expect(authErrorMessage(error)).toBe(
      "Too many failed attempts from this device. Try again in 5 min.",
    );
  });

  it("does not blame failed attempts for a general rate limit", () => {
    const error = new ApiError("Too many.", 429, "rate_limited", { retryAfterSeconds: 60 });
    expect(authErrorMessage(error)).toBe("Too many requests. Try again in 1 min.");
  });

  it("falls back to the server message, then to a generic one", () => {
    expect(authErrorMessage(new ApiError("Server said no.", 500, "internal_error"))).toBe(
      "Server said no.",
    );
    expect(authErrorMessage(new Error("boom"))).toBe("Something went wrong. Try again.");
  });
});
