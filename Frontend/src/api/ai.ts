import { ApiError, request } from "./client";
import { endpoints } from "./endpoints";
import type { AiGenerationResult, AiReport, AiUsage } from "./types";
import type { components } from "./schema";

export type AiRewriteResult = components["schemas"]["AiRewriteResult"];
export type AiRewriteMode = components["schemas"]["AiRewriteRequest"]["mode"];

/**
 * AI question drafts (api/openapi.yaml, tag "AI"). Drafts are saved straight into a quiz as `draft` questions;
 * they are never played until the lecturer approves them (quizzes.ts `approveQuestions`).
 */

export const AI_MAX_PDF_BYTES = 20 * 1024 * 1024;
export const AI_MAX_COUNT = 20;
export type AiSourceKind = "topic" | "notes" | "pdf";
export type AiDifficulty = "easy" | "medium" | "hard";
export type AiStyle = "mixed" | "scenario" | "concept" | "calculation";

/** The kinds of question the AI can be asked for (B20). */
export const AI_STYLES: ReadonlyArray<{ value: AiStyle; label: string; hint: string }> = [
  {
    value: "mixed",
    label: "Mixed",
    hint: "Scenarios, concepts and, where there are figures, calculations.",
  },
  {
    value: "scenario",
    label: "Scenarios",
    hint: "A short situation where the student applies an idea.",
  },
  {
    value: "concept",
    label: "Concepts",
    hint: "How ideas relate and when they apply, not definitions.",
  },
  {
    value: "calculation",
    label: "Calculations",
    hint: "Short calculations; wrong options from typical mistakes.",
  },
];

export type AiForm = {
  quizId: string;
  source: AiSourceKind;
  topic: string;
  notes: string;
  file: File | null;
  count: number;
  difficulty: AiDifficulty;
  laps: number;
  seconds: number;
  realWorld: boolean;
  style: AiStyle;
  /** When true, `count` is per lap: every lap gets exactly that many. */
  perLap: boolean;
};

/** How many drafts the request asks for in all. */
export const aiTotal = (form: Pick<AiForm, "count" | "laps" | "perLap">) =>
  form.perLap ? form.count * form.laps : form.count;

export type AiFormErrors = Partial<Record<"topic" | "notes" | "file" | "count", string>>;

/** Only the chosen source is checked and sent: the server refuses none or more than one (`invalid_source`). */
export function validateAiForm(form: AiForm): AiFormErrors {
  const errors: AiFormErrors = {};
  if (form.source === "topic") {
    const topic = form.topic.trim();
    if (topic.length < 2) errors.topic = "Write a topic of at least 2 characters.";
    else if (topic.length > 200) errors.topic = "Keep the topic under 200 characters.";
  } else if (form.source === "notes") {
    const notes = form.notes.trim();
    if (notes.length < 20) errors.notes = "Paste at least 20 characters of notes.";
    else if (notes.length > 50000)
      errors.notes = "Keep the notes under 50,000 characters, or upload them as a PDF.";
  } else if (!form.file) {
    errors.file = "Choose a PDF.";
  } else if (form.file.size > AI_MAX_PDF_BYTES) {
    errors.file = "The PDF must be 20 MB or smaller.";
  } else if (
    !form.file.name.toLowerCase().endsWith(".pdf") &&
    form.file.type !== "application/pdf"
  ) {
    errors.file = "Use a PDF file.";
  }
  if (!Number.isInteger(form.count) || form.count < 1 || form.count > AI_MAX_COUNT) {
    errors.count = `Ask for 1 to ${AI_MAX_COUNT} questions.`;
  } else if (aiTotal(form) > AI_MAX_COUNT) {
    errors.count = `That's ${aiTotal(form)} in all; the most is ${AI_MAX_COUNT}. Ask for fewer per lap.`;
  }
  return errors;
}

export function aiFormData(form: AiForm): FormData {
  const data = new FormData();
  data.set("quizId", form.quizId);
  if (form.source === "topic") data.set("topic", form.topic.trim());
  else if (form.source === "notes") data.set("notes", form.notes.trim());
  else if (form.file) data.set("file", form.file);
  data.set("count", String(aiTotal(form)));
  if (form.perLap) data.set("perLap", String(form.count));
  data.set("style", form.style);
  data.set("difficulty", form.difficulty);
  data.set("laps", String(form.laps));
  data.set("seconds", String(form.seconds));
  data.set("realWorld", String(form.realWorld));
  return data;
}

export const generateQuestions = (form: AiForm) =>
  request<AiGenerationResult>(endpoints.aiQuestions, { method: "POST", body: aiFormData(form) });

export const getAiUsage = () => request<AiUsage>(endpoints.aiUsage);

/** Rewrites one draft in place, or makes it harder or easier (one generation). */
export const rewriteQuestion = (questionId: string, mode: AiRewriteMode) =>
  request<AiRewriteResult>(endpoints.aiRewrite(questionId), {
    method: "POST",
    body: JSON.stringify({ mode }),
  });

export const getAiReport = (sessionId: string) => request<AiReport>(endpoints.aiReport(sessionId));

/** "3 of 30 left this month", or a note that the cap is reached and when it resets. */
export function usageText(usage: AiUsage, locale?: string): string {
  if (usage.remaining <= 0) {
    return `You've used all ${usage.cap} generations this month. More from ${resetDate(usage.resetsAt, locale)}.`;
  }
  return `${usage.remaining} of ${usage.cap} generation${usage.cap === 1 ? "" : "s"} left this month.`;
}

const resetDate = (iso: string, locale?: string) =>
  new Date(iso).toLocaleDateString(locale, { day: "numeric", month: "long" });

/** A clear message for every error code the AI routes can return. */
export function aiErrorMessage(error: unknown, locale?: string): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "ai_cap_reached": {
      // client.ts stores the error's `details` object as `body`.
      const resetsAt = (error.body as { resetsAt?: unknown } | undefined)?.resetsAt;
      return typeof resetsAt === "string"
        ? `You've reached this month's AI limit. It resets on ${resetDate(resetsAt, locale)}.`
        : "You've reached this month's AI limit.";
    }
    case "ai_daily_limit":
      return "You've made today's AI attempts (failed ones count too). Try again tomorrow, or write the questions by hand.";
    case "ai_source_too_large":
      return "That PDF has more than 200 pages. Upload just the part you need.";
    case "ai_source_unreadable":
      return "That PDF couldn't be read (it may be damaged, protected or too slow to read). Paste the notes instead.";
    case "request_too_large":
      return "That's too much to send at once. Shorten the notes or upload them as a PDF.";
    case "rate_limited":
      return "Too many generations in a row. Wait a minute and try again.";
    case "ai_bad_output":
      return "The AI's answer wasn't usable, so nothing was saved and it didn't count. Try again or change the source.";
    case "ai_not_configured":
      return "AI isn't set up on this server yet: the admin needs to add a valid AI key. Write the questions by hand for now.";
    case "ai_provider_limit":
      return "The AI provider's limit for this server is used up for now. Try again later, or write the questions by hand.";
    case "ai_unavailable":
      return "The AI service isn't available right now. Try again later, or write the questions by hand.";
    case "invalid_source":
      return "Use one source: a topic, notes or a PDF.";
    case "pdf_no_text":
      return "That PDF has no text to read (it may be scanned). Paste the notes instead.";
    case "file_too_large":
      return "The PDF must be 20 MB or smaller.";
    case "unsupported_file_type":
      return "That file isn't a PDF.";
    case "question_not_draft":
      return "Only drafts can be rewritten with AI. Edit an approved question by hand.";
    case "question_not_found":
      return "That question no longer exists. Reload the quiz.";
    case "quiz_not_found":
      return "This quiz no longer exists.";
    case "validation_failed":
      return error.message || "Check the topic, notes and number of questions.";
    case "NETWORK_ERROR":
      return "Can't reach ClassQuiz. Check your connection and try again.";
    default:
      return error.message || "Something went wrong. Try again.";
  }
}
