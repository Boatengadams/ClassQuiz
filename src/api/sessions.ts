import { endpoints } from "./endpoints"; import { request } from "./client"; import type { CreateSessionRequest, JoinSessionRequest, JoinSessionResponse, Session, SessionDescriptor, SessionState, UnlockRequest } from "./types";
export const getSession = (pin: string) => request<SessionDescriptor>(endpoints.session(pin), {}, "none");
export const createSession = (body: CreateSessionRequest) => request<Session>(endpoints.sessions, { method: "POST", body: JSON.stringify(body) });
export const joinSession = (pin: string, body: JoinSessionRequest) => request<JoinSessionResponse>(endpoints.join(pin), { method: "POST", body: JSON.stringify(body) }, "none");
export const getSessionState = (pin: string) => request<SessionState>(endpoints.state(pin), {}, "participant");
export const unlockLap = (pin: string, body: UnlockRequest) => request<SessionState>(endpoints.unlock(pin), { method: "POST", body: JSON.stringify(body) });
export const endSession = (pin: string) => request<SessionState>(endpoints.endSession(pin), { method: "POST" });
export const removeParticipant = (pin: string, id: string) => request<void>(endpoints.participant(pin, id), { method: "DELETE" });
