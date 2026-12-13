import { trackApiError } from "../observability/analytics";
import { resolveApiBase } from "./base";
import { endpoints } from "./endpoints";
import type { ApiErrorBody, AuthResponse } from "./types";

/**
 * The lecturer's access token lives in memory only. Its refresh token is an HttpOnly cookie the browser
 * sends to /api/auth; JavaScript never sees it. After a reload the access token is gone and is fetched
 * again with POST /auth/refresh (see restoreSession in ./auth).
 *
 * Temporary (decided at F2): the legacy PIN quiz flow's participant token and PIN are kept in
 * sessionStorage, so a student who reloads mid-quiz stays in the quiz. It is cleared when the tab closes.
 * Remove this when student sign-in (F3/F4) replaces the PIN flow. Nothing is kept in localStorage.
 */
let creatorToken: string | null = null;
/** Bumped on every sign-out, so a refresh that was already in flight can't sign the user back in. */
let signOutGeneration = 0;

const PARTICIPANT_TOKEN = "class-quiz-participant-token";
const PARTICIPANT_SESSION = "class-quiz-participant-session";

/** sessionStorage, or nothing where there is none (tests, private modes that block it). */
function tabStore(): Storage | null {
  try {
    return typeof sessionStorage === "undefined" ? null : sessionStorage;
  } catch {
    return null;
  }
}

const tabGet = (key: string) => tabStore()?.getItem(key) ?? null;
const tabSet = (key: string, value: string) => tabStore()?.setItem(key, value);
const tabRemove = (key: string) => tabStore()?.removeItem(key);

export const tokenStore = {
  getCreator: () => creatorToken,
  setCreator: (token: string) => {
    creatorToken = token;
  },
  clearCreator: () => {
    creatorToken = null;
    signOutGeneration++;
  },
  getParticipant: () => tabGet(PARTICIPANT_TOKEN),
  setParticipant: (token: string) => tabSet(PARTICIPANT_TOKEN, token),
  clearParticipant: () => tabRemove(PARTICIPANT_TOKEN),
  getParticipantSession: () => tabGet(PARTICIPANT_SESSION),
  setParticipantSession: (pin: string) => tabSet(PARTICIPANT_SESSION, pin),
  clearParticipantSession: () => tabRemove(PARTICIPANT_SESSION),
};

export class ApiError extends Error {
  constructor(
    message: string,
    public status: number,
    public code?: string,
    public body?: unknown,
  ) {
    super(message);
    this.name = "ApiError";
  }
}

/** Called when the lecturer's session can't be refreshed any more (the app shows the sign-in screen). */
const signedOutListeners = new Set<() => void>();

export function onSignedOut(listener: () => void): () => void {
  signedOutListeners.add(listener);
  return () => signedOutListeners.delete(listener);
}

function signOutLocally() {
  const wasSignedIn = creatorToken !== null;
  creatorToken = null;
  signOutGeneration++;
  if (wasSignedIn) signedOutListeners.forEach((listener) => listener());
}

/** "/api" unless VITE_API_BASE_URL says otherwise (see ./base). */
export function apiBase(): string {
  return resolveApiBase(import.meta.env.VITE_API_BASE_URL);
}

/** Turns any failed response into an ApiError carrying the contract's {message, code, details}. */
async function toApiError(response: Response): Promise<ApiError> {
  let body: ApiErrorBody | undefined;
  try {
    body = (await response.json()) as ApiErrorBody;
  } catch {
    // empty or non-JSON error body
  }
  // F61: counted by code only (never the message); a 401 is the normal sign of an expired token
  if (response.status !== 401) trackApiError(body?.code ?? `http_${response.status}`);
  return new ApiError(
    body?.message || response.statusText || "Request failed",
    response.status,
    body?.code,
    body?.details,
  );
}

async function send(path: string, init: RequestInit, token: string | null): Promise<Response> {
  const headers = new Headers(init.headers);
  if (init.body !== undefined && !(init.body instanceof FormData) && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }
  if (token) headers.set("Authorization", `Bearer ${token}`);
  try {
    return await fetch(`${apiBase()}${path}`, { ...init, headers, credentials: "include" });
  } catch (error) {
    trackApiError("network_error");
    throw new ApiError(
      error instanceof Error ? error.message : "Network request failed",
      0,
      "NETWORK_ERROR",
    );
  }
}

let refreshing: Promise<AuthResponse | null> | null = null;

// B46: a teaching assistant signs in like a lecturer
const STAFF_ROLES = new Set(["LECTURER", "ADMIN", "TA"]);

/**
 * Swaps the refresh cookie for a new lecturer/admin access token. Concurrent callers share one request,
 * so two expired calls never race each other into a "reused token" sign-out. Resolves to null when
 * there is no valid staff session (no cookie, revoked, a student's session, an unreadable reply, or a
 * sign-out while the refresh was in flight); only a network error rejects.
 */
export function refreshSession(): Promise<AuthResponse | null> {
  refreshing ??= (async () => {
    const generation = signOutGeneration;
    try {
      const response = await send(endpoints.refresh, { method: "POST" }, null);
      let result: AuthResponse | null = null;
      if (response.ok) {
        try {
          result = (await response.json()) as AuthResponse;
        } catch {
          result = null;
        }
      }
      if (!result?.token || !STAFF_ROLES.has(result.user?.role)) {
        signOutLocally();
        return null;
      }
      if (generation !== signOutGeneration) return null;
      creatorToken = result.token;
      return result;
    } finally {
      refreshing = null;
    }
  })();
  return refreshing;
}

export type AuthMode = "creator" | "participant" | "none";

export async function request<T>(
  path: string,
  init: RequestInit = {},
  auth: AuthMode = "creator",
): Promise<T> {
  const token =
    auth === "creator"
      ? tokenStore.getCreator()
      : auth === "participant"
        ? tokenStore.getParticipant()
        : null;
  let response = await send(path, init, token);

  // Lecturer calls: an expired access token gets one refresh and one retry.
  if (response.status === 401 && auth === "creator") {
    const refreshed = await refreshSession();
    if (!refreshed) throw await toApiError(response);
    response = await send(path, init, refreshed.token);
  }

  if (!response.ok) throw await toApiError(response);
  if (response.status === 204) return undefined as T;
  return (await response.json()) as T;
}

/** A downloaded file: its bytes and the name the server gave it (Content-Disposition), if any. */
export type DownloadedFile = { blob: Blob; fileName: string | null };

/** The filename in a Content-Disposition header (`filename*=UTF-8''…` preferred), or null. */
export function fileNameFrom(header: string | null): string | null {
  if (!header) return null;
  const extended = /filename\*\s*=\s*UTF-8''([^;]+)/i.exec(header);
  if (extended) {
    try {
      return decodeURIComponent(extended[1].trim());
    } catch {
      // malformed encoding: fall back to the plain filename
    }
  }
  const plain = /filename\s*=\s*"([^"]*)"|filename\s*=\s*([^;]+)/i.exec(header);
  const name = (plain?.[1] ?? plain?.[2])?.trim();
  return name ? name : null;
}

/**
 * A lecturer GET that returns a file instead of JSON (exports). Same sign-in handling as `request`:
 * an expired access token gets one refresh and one retry; errors are ApiErrors from the JSON error body.
 */
export async function requestFile(path: string): Promise<DownloadedFile> {
  let response = await send(path, {}, tokenStore.getCreator());
  if (response.status === 401) {
    const refreshed = await refreshSession();
    if (!refreshed) throw await toApiError(response);
    response = await send(path, {}, refreshed.token);
  }
  if (!response.ok) throw await toApiError(response);
  return { blob: await response.blob(), fileName: fileNameFrom(response.headers.get("Content-Disposition")) };
}
