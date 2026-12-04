import { endpoints } from "./endpoints"; import { request, tokenStore } from "./client"; import type { AuthRequest, AuthResponse, SignupRequest } from "./types";
export async function login(body: AuthRequest) { const result = await request<AuthResponse>(endpoints.login, { method: "POST", body: JSON.stringify(body) }, "none"); tokenStore.setCreator(result.token); return result; }
export async function signup(body: SignupRequest) { const result = await request<AuthResponse>(endpoints.signup, { method: "POST", body: JSON.stringify(body) }, "none"); tokenStore.setCreator(result.token); return result; }
export function logout() { tokenStore.clearCreator(); tokenStore.clearParticipant(); }
export const currentUser = () => request<AuthResponse["user"]>(endpoints.me);
export const updateProfile = (body: { name: string }) => request<AuthResponse["user"]>(endpoints.profile, { method: "PUT", body: JSON.stringify(body) });
