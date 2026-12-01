export type AppUser = {
  name: string;
  email: string;
  provider: "google" | "email";
};

const USER_STORAGE_KEY = "class-quiz-user";
const QUIZ_HISTORY_STORAGE_KEY = "class-quiz-history";

export type StudentQuizRecord = {
  id: string;
  title: string;
  completedAt: string;
  score: string;
  rank: string;
  topics: string[];
};

export function getStoredUser(): AppUser | null {
  try {
    const value = window.localStorage.getItem(USER_STORAGE_KEY);
    return value ? JSON.parse(value) as AppUser : null;
  } catch {
    return null;
  }
}

export function storeUser(user: AppUser) {
  window.localStorage.setItem(USER_STORAGE_KEY, JSON.stringify(user));
}

export function clearStoredUser() {
  window.localStorage.removeItem(USER_STORAGE_KEY);
}

export function getStudentQuizHistory(): StudentQuizRecord[] {
  try {
    const value = window.localStorage.getItem(QUIZ_HISTORY_STORAGE_KEY);
    return value ? JSON.parse(value) as StudentQuizRecord[] : [];
  } catch {
    return [];
  }
}

export function recordStudentQuiz(record: StudentQuizRecord) {
  const history = getStudentQuizHistory();
  const next = [record, ...history.filter((item) => item.id !== record.id)].slice(0, 20);
  window.localStorage.setItem(QUIZ_HISTORY_STORAGE_KEY, JSON.stringify(next));
}

export function downloadQuizSummary(record: StudentQuizRecord) {
  const safeTitle = record.title.replace(/[^\w-]+/g, "-").replace(/^-|-$/g, "").toLowerCase();
  const content = `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><title>${record.title} results</title>
<style>body{max-width:720px;margin:48px auto;padding:0 24px;font-family:system-ui,sans-serif;color:#17213d}header{padding:28px;border-radius:20px;background:#e0f2fe}h1{margin:0 0 8px}section{margin-top:24px;padding:20px;border:1px solid #dce3f2;border-radius:16px}.stats{display:grid;grid-template-columns:1fr 1fr;gap:12px}.stats div{padding:16px;border-radius:12px;background:#f7f8fc}.topics{display:flex;flex-wrap:wrap;gap:8px}.topics span{padding:8px 12px;border-radius:999px;background:#e0f2fe;color:#0369a1}@media print{body{margin:24px auto}}</style>
</head><body><header><small>CLASS QUIZ · RESULT SUMMARY</small><h1>${record.title}</h1><p>Completed ${record.completedAt}</p></header>
<section class="stats"><div><small>Score</small><h2>${record.score}</h2></div><div><small>Final rank</small><h2>${record.rank}</h2></div></section>
<section><h2>Topics reviewed</h2><div class="topics">${record.topics.map((topic) => `<span>${topic}</span>`).join("")}</div><p>Open this file in a browser and choose Print → Save as PDF for a PDF copy.</p></section>
</body></html>`;
  const link = document.createElement("a");
  link.href = URL.createObjectURL(new Blob([content], { type: "text/html" }));
  link.download = `${safeTitle || "quiz"}-results.html`;
  link.click();
  URL.revokeObjectURL(link.href);
}

export function getUserInitials(name: string) {
  return name
    .trim()
    .split(/\s+/)
    .map((part) => part[0])
    .slice(0, 2)
    .join("")
    .toUpperCase() || "CQ";
}
