import { logout } from "./api/auth";

export type AppUser = { name: string; email: string };

export type QuizSummaryRecord = {
  title: string;
  completedAt: string;
  score: string;
  rank: string;
  topics: string[];
};

/** Signs out: forgets the in-memory tokens and asks the server to revoke the refresh cookie. */
export function clearStoredUser() {
  void logout().catch(() => undefined);
}

export function getUserInitials(name: string) {
  return (
    name
      .trim()
      .split(/\s+/)
      .map((part) => part[0])
      .slice(0, 2)
      .join("")
      .toUpperCase() || "CQ"
  );
}

const HTML_ESCAPES: Record<string, string> = {
  "&": "&amp;",
  "<": "&lt;",
  ">": "&gt;",
  '"': "&quot;",
  "'": "&#39;",
};

/** Escapes & < > " ' so a value can be placed in HTML text or a quoted attribute. */
export function escapeHtml(value: string): string {
  return value.replace(/[&<>"']/g, (char) => HTML_ESCAPES[char]);
}

const SUMMARY_STYLES =
  "body{max-width:720px;margin:48px auto;padding:0 24px;font-family:system-ui,sans-serif;color:#17213d}" +
  "header{padding:28px;border-radius:20px;background:#e0f2fe}" +
  "section{margin-top:24px;padding:20px;border:1px solid #dce3f2;border-radius:16px}" +
  ".stats{display:grid;grid-template-columns:1fr 1fr;gap:12px}" +
  ".stats div{padding:16px;border-radius:12px;background:#f7f8fc}" +
  ".topics{display:flex;flex-wrap:wrap;gap:8px}" +
  ".topics span{padding:8px 12px;border-radius:999px;background:#e0f2fe;color:#0369a1}";

/** Builds the downloadable result page. Every value from the record is HTML-escaped. */
export function buildQuizSummaryHtml(record: QuizSummaryRecord): string {
  const title = escapeHtml(record.title);
  const topics = record.topics.map((topic) => `<span>${escapeHtml(topic)}</span>`).join("");
  return (
    `<!doctype html><html lang="en"><head><meta charset="utf-8"><title>${title} results</title>` +
    `<style>${SUMMARY_STYLES}</style></head><body>` +
    `<header><small>CLASS QUIZ · RESULT SUMMARY</small><h1>${title}</h1>` +
    `<p>Completed ${escapeHtml(record.completedAt)}</p></header>` +
    `<section class="stats"><div><small>Score</small><h2>${escapeHtml(record.score)}</h2></div>` +
    `<div><small>Final rank</small><h2>${escapeHtml(record.rank)}</h2></div></section>` +
    `<section><h2>Topics reviewed</h2><div class="topics">${topics}</div></section>` +
    `</body></html>`
  );
}

export function downloadQuizSummary(record: QuizSummaryRecord) {
  const safeTitle = record.title
    .replace(/[^\w-]+/g, "-")
    .replace(/^-|-$/g, "")
    .toLowerCase();
  const content = buildQuizSummaryHtml(record);
  const link = document.createElement("a");
  link.href = URL.createObjectURL(new Blob([content], { type: "text/html" }));
  link.download = `${safeTitle || "quiz"}-results.html`;
  link.click();
  URL.revokeObjectURL(link.href);
}

/** Characters that make spreadsheet apps treat a cell as a formula. */
const FORMULA_START = /^[=+\-@\t\r]/;

/**
 * One CSV cell: a value starting with = + - @ tab or carriage return gets a leading ' so spreadsheets
 * show it as text, then the cell is always quoted with inner quotes doubled.
 */
export function csvCell(value: string | number): string {
  let text = String(value);
  if (FORMULA_START.test(text)) text = `'${text}`;
  return `"${text.replace(/"/g, '""')}"`;
}

/** Joins rows of cells into CSV text with CRLF line endings. */
export function toCsv(rows: (string | number)[][]): string {
  return rows.map((row) => row.map(csvCell).join(",")).join("\r\n");
}
