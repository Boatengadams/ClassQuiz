import { endpoints } from "./endpoints"; import { request } from "./client"; import type { LiveResults, ReviewQuestion, SessionReport } from "./types";
export const getLiveResults = (pin: string, auth: "creator" | "participant" = "participant") => request<LiveResults>(endpoints.live(pin), {}, auth);
export const getSessionReport = (pin: string, auth: "creator" | "participant" = "creator") => request<SessionReport>(endpoints.report(pin), {}, auth);
export const getAnswerReview = (pin: string) => request<ReviewQuestion[]>(endpoints.review(pin), {}, "participant");
