import type { ApiErrorBody } from "./types";
const CREATOR_TOKEN = "class-quiz-creator-token";
const PARTICIPANT_TOKEN = "class-quiz-participant-token";
const PARTICIPANT_SESSION = "class-quiz-participant-session";
export const tokenStore = {
  getCreator: () => localStorage.getItem(CREATOR_TOKEN), setCreator: (token: string) => localStorage.setItem(CREATOR_TOKEN, token), clearCreator: () => localStorage.removeItem(CREATOR_TOKEN),
  getParticipant: () => localStorage.getItem(PARTICIPANT_TOKEN), setParticipant: (token: string) => localStorage.setItem(PARTICIPANT_TOKEN, token), clearParticipant: () => localStorage.removeItem(PARTICIPANT_TOKEN),
  getParticipantSession: () => localStorage.getItem(PARTICIPANT_SESSION), setParticipantSession: (pin: string) => localStorage.setItem(PARTICIPANT_SESSION, pin), clearParticipantSession: () => localStorage.removeItem(PARTICIPANT_SESSION),
};
export class ApiError extends Error { constructor(message: string, public status: number, public code?: string, public body?: unknown) { super(message); this.name = "ApiError"; } }
export async function request<T>(path: string, init: RequestInit = {}, auth: "creator" | "participant" | "none" = "creator"): Promise<T> {
  const base = import.meta.env.VITE_API_BASE_URL?.replace(/\/$/, "") ?? "";
  const token = auth === "creator" ? tokenStore.getCreator() : auth === "participant" ? tokenStore.getParticipant() : null;
  const headers = new Headers(init.headers);
  if (!(init.body instanceof FormData) && !headers.has("Content-Type")) headers.set("Content-Type", "application/json");
  if (token) headers.set("Authorization", `Bearer ${token}`);
  try {
    const response = await fetch(`${base}${path}`, { ...init, headers });
    if (!response.ok) {
      let body: ApiErrorBody = {};
      try { body = await response.json() as ApiErrorBody; } catch { /* empty error response */ }
      throw new ApiError(body.message || response.statusText || "Request failed", response.status, body.code, body.details);
    }
    if (response.status === 204) return undefined as T;
    return await response.json() as T;
  } catch (error) {
    if (error instanceof ApiError) throw error;
    throw new ApiError(error instanceof Error ? error.message : "Network request failed", 0, "NETWORK_ERROR");
  }
}
