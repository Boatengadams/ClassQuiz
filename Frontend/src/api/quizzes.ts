import { ApiError, request } from "./client";
import { endpoints } from "./endpoints";
import type {
  LapSetting,
  OptionLetter,
  QuestionInput,
  QuizDetail,
  QuizInput,
  QuizQuestionRecord,
  QuizStatus,
  QuizSummary,
  QuizUpdate,
} from "./types";

/**
 * Quizzes of a course (api/openapi.yaml, tag "Quizzes"): the library, the editor's saves (a whole quiz with its
 * version), approving AI drafts, and the pure rules the editor checks before it saves or marks a quiz ready.
 */

export const listQuizzes = (courseId?: string) =>
  request<QuizSummary[]>(
    courseId ? `${endpoints.quizzes}?courseId=${encodeURIComponent(courseId)}` : endpoints.quizzes,
  );

export const getQuiz = (id: string) => request<QuizDetail>(endpoints.quiz(id));

export const createQuiz = (body: QuizInput) =>
  request<QuizDetail>(endpoints.quizzes, { method: "POST", body: JSON.stringify(body) });

export const updateQuiz = (id: string, body: QuizUpdate) =>
  request<QuizDetail>(endpoints.quiz(id), { method: "PUT", body: JSON.stringify(body) });

export const deleteQuiz = (id: string) => request<void>(endpoints.quiz(id), { method: "DELETE" });

export const approveQuestions = (id: string, questionIds: string[]) =>
  request<QuizDetail>(endpoints.quizApprove(id), {
    method: "POST",
    body: JSON.stringify({ questionIds }),
  });

// ── the editor's model ──

export const LETTERS = ["A", "B", "C", "D"] as const;
export const MAX_LAPS = 10;
export const MAX_QUESTIONS = 500;
export const SECONDS_CHOICES = [10, 15, 20, 30, 45, 60, 90, 120];

export type Options = [string, string, string, string];

/** A question as the editor holds it. `key` is stable in the browser; `id` is the server's, null until saved. */
export type EditableQuestion = {
  key: string;
  id: string | null;
  lap: number;
  topic: string;
  text: string;
  options: Options;
  correct: OptionLetter | "";
  explanation: string;
  seconds: number;
  status: "draft" | "approved";
  aiGenerated: boolean;
};

export type AiCoach = "off" | "questions" | "end" | "both";

export type EditableQuiz = {
  id: string;
  courseId: string;
  courseCode: string;
  title: string;
  status: QuizStatus;
  randomise: boolean;
  /** Students see right/wrong after each answer (B22). */
  instantFeedback: boolean;
  /** B56: after the start, laps open on their own ("auto") or only when the lecturer opens them. */
  lapMode: "auto" | "lecturer";
  /** B60: when the AI coach writes notes for the lecturer during the quiz. */
  aiCoach: AiCoach;
  defaultSeconds: number;
  version: number;
  laps: LapSetting[];
  questions: EditableQuestion[];
};

let nextKey = 0;
export const newKey = () => `new-${Date.now().toString(36)}-${(nextKey++).toString(36)}`;

const toOptions = (options: readonly string[]): Options => [
  options[0] ?? "",
  options[1] ?? "",
  options[2] ?? "",
  options[3] ?? "",
];

function fromRecord(q: QuizQuestionRecord): EditableQuestion {
  return {
    key: q.id,
    id: q.id,
    lap: q.lap,
    topic: q.topic ?? "",
    text: q.text,
    options: toOptions(q.options),
    correct: q.correct,
    explanation: q.explanation ?? "",
    seconds: q.seconds,
    status: q.status,
    aiGenerated: q.aiGenerated,
  };
}

export function fromDetail(quiz: QuizDetail): EditableQuiz {
  return {
    id: quiz.id,
    courseId: quiz.courseId,
    courseCode: quiz.courseCode,
    title: quiz.title,
    status: quiz.status,
    randomise: quiz.randomise,
    instantFeedback: quiz.instantFeedback === true,
    lapMode: quiz.lapMode === "lecturer" ? "lecturer" : "auto",
    aiCoach: quiz.aiCoach ?? "off",
    defaultSeconds: quiz.defaultSeconds,
    version: quiz.version,
    laps: quiz.laps.map((l) => ({
      lap: l.lap,
      questionsPerStudent: l.questionsPerStudent ?? null,
    })),
    questions: quiz.questions.map(fromRecord),
  };
}

export function emptyQuestion(lap: number, seconds: number): EditableQuestion {
  return {
    key: newKey(),
    id: null,
    lap,
    topic: "",
    text: "",
    options: ["", "", "", ""],
    correct: "",
    explanation: "",
    seconds,
    status: "approved",
    aiGenerated: false,
  };
}

/** The questions in the order they are sent: by lap, keeping the editor's order within each lap. */
export function sendOrder(questions: EditableQuestion[]): EditableQuestion[] {
  return questions
    .map((q, index) => ({ q, index }))
    .sort((a, b) => a.q.lap - b.q.lap || a.index - b.index)
    .map(({ q }) => q);
}

function toQuestionInput(q: EditableQuestion): QuestionInput {
  const input: QuestionInput = {
    lap: q.lap,
    topic: q.topic.trim() || null,
    text: q.text.trim(),
    options: q.options.map((o) => o.trim()),
    correct: q.correct as OptionLetter,
    explanation: q.explanation.trim() || null,
    seconds: q.seconds,
  };
  if (q.id) input.id = q.id;
  return input;
}

/** The PUT body: the whole quiz, laps 1..n and every question (missing ones are removed by the server). */
export function toInput(quiz: EditableQuiz): QuizUpdate {
  return {
    courseId: quiz.courseId,
    title: quiz.title.trim(),
    status: quiz.status,
    randomise: quiz.randomise,
    instantFeedback: quiz.instantFeedback,
    lapMode: quiz.lapMode,
    aiCoach: quiz.aiCoach,
    defaultSeconds: quiz.defaultSeconds,
    laps: quiz.laps.map((l) => ({
      lap: l.lap,
      questionsPerStudent: l.questionsPerStudent ?? null,
    })),
    questions: sendOrder(quiz.questions).map(toQuestionInput),
    version: quiz.version,
  };
}

/**
 * Matches what was sent to what the server saved. The server numbers each lap's questions in the order they were
 * sent, so the k-th question sent in lap L is the k-th saved question in lap L.
 */
export function savedByKey(
  sent: EditableQuestion[],
  saved: QuizQuestionRecord[],
): Map<string, QuizQuestionRecord> {
  const byLap = new Map<number, QuizQuestionRecord[]>();
  for (const q of [...saved].sort((a, b) => a.lap - b.lap || a.position - b.position)) {
    byLap.set(q.lap, [...(byLap.get(q.lap) ?? []), q]);
  }
  const seen = new Map<number, number>();
  const result = new Map<string, QuizQuestionRecord>();
  for (const q of sendOrder(sent)) {
    const k = seen.get(q.lap) ?? 0;
    seen.set(q.lap, k + 1);
    const match = byLap.get(q.lap)?.[k];
    if (match) result.set(q.key, match);
  }
  return result;
}

/**
 * Applies a save's result to the editor's current state, which may have changed while the save was in flight:
 * the new version, and the server's id and status for every question that was part of the save.
 */
export function mergeSaved(
  current: EditableQuiz,
  sent: EditableQuestion[],
  saved: QuizDetail,
): EditableQuiz {
  const matches = savedByKey(sent, saved.questions);
  return {
    ...current,
    version: saved.version,
    courseCode: saved.courseCode,
    questions: current.questions.map((q) => {
      const record = matches.get(q.key);
      return record
        ? { ...q, id: record.id, status: record.status, aiGenerated: record.aiGenerated }
        : q;
    }),
  };
}

/**
 * "Keep my changes" after a `quiz_edit_conflict`: my edits on top of the latest version, so the next save
 * replaces what was saved elsewhere. A question deleted elsewhere goes back as a new one; the server refuses
 * ids that are no longer in the quiz.
 */
export function rebaseOnLatest(mine: EditableQuiz, latest: EditableQuiz): EditableQuiz {
  const stillThere = new Set(latest.questions.map((q) => q.id));
  return {
    ...mine,
    version: latest.version,
    courseCode: latest.courseCode,
    questions: mine.questions.map((q) => (q.id && !stillThere.has(q.id) ? { ...q, id: null } : q)),
  };
}

// ── the rules the editor checks ──

export type LapCount = { lap: number; total: number; approved: number };

export function lapCounts(quiz: Pick<EditableQuiz, "laps" | "questions">): LapCount[] {
  return quiz.laps.map(({ lap }) => {
    const inLap = quiz.questions.filter((q) => q.lap === lap);
    return {
      lap,
      total: inLap.length,
      approved: inLap.filter((q) => q.status === "approved").length,
    };
  });
}

/** Problems that would make the server refuse the save (invalid_lap_settings). */
export function poolProblems(quiz: Pick<EditableQuiz, "laps" | "questions">): string[] {
  const counts = lapCounts(quiz);
  return quiz.laps.flatMap(({ lap, questionsPerStudent: x }) => {
    if (x == null) return [];
    const n = counts.find((c) => c.lap === lap)?.total ?? 0;
    if (n === 0) return [`Lap ${lap} has no questions, so it can't give each student ${x}.`];
    if (x > n)
      return [
        `Lap ${lap} has ${n} question${n === 1 ? "" : "s"}, so each student can get at most ${n}.`,
      ];
    return [];
  });
}

/** What still stops the quiz being ready to run in a lecture. Drafts don't: they just aren't played. */
export function readyProblems(quiz: EditableQuiz): string[] {
  const problems: string[] = [];
  if (!quiz.title.trim()) problems.push("Add a quiz title.");
  for (const { lap, approved } of lapCounts(quiz)) {
    if (approved === 0) problems.push(`Lap ${lap} needs at least one approved question.`);
  }
  for (const { lap, questionsPerStudent: x } of quiz.laps) {
    const approved = lapCounts(quiz).find((c) => c.lap === lap)?.approved ?? 0;
    if (x != null && approved > 0 && x > approved) {
      problems.push(`Lap ${lap} gives each student ${x} questions but has ${approved} approved.`);
    }
  }
  return problems;
}

/** Laps 1..n. Laps that still hold questions can't be removed. */
export function setLapCount(
  quiz: EditableQuiz,
  count: number,
): { quiz: EditableQuiz } | { error: string } {
  const n = Math.max(1, Math.min(MAX_LAPS, Math.trunc(count)));
  const blocked = quiz.questions.find((q) => q.lap > n);
  if (blocked) {
    return { error: `Move or delete the questions in lap ${blocked.lap} before removing it.` };
  }
  const laps: LapSetting[] = Array.from({ length: n }, (_, i) => ({
    lap: i + 1,
    questionsPerStudent: quiz.laps.find((l) => l.lap === i + 1)?.questionsPerStudent ?? null,
  }));
  return { quiz: { ...quiz, laps } };
}

export type QuestionErrors = Partial<
  Record<
    "text" | "option0" | "option1" | "option2" | "option3" | "correct" | "topic" | "explanation",
    string
  >
>;

export function validateQuestion(q: EditableQuestion): QuestionErrors {
  const errors: QuestionErrors = {};
  if (!q.text.trim()) errors.text = "Write the question.";
  else if (q.text.trim().length > 2000) errors.text = "Keep the question under 2,000 characters.";
  q.options.forEach((option, index) => {
    const key = `option${index}` as "option0";
    if (!option.trim()) errors[key] = `Write option ${LETTERS[index]}.`;
    else if (option.trim().length > 500) errors[key] = "Keep each option under 500 characters.";
  });
  if (!q.correct) errors.correct = "Choose the correct answer.";
  if (q.topic.trim().length > 100) errors.topic = "Keep the topic under 100 characters.";
  if (q.explanation.trim().length > 2000)
    errors.explanation = "Keep the explanation under 2,000 characters.";
  return errors;
}

/** A copy of a quiz as a new draft quiz. Drafts are left out: a re-created question would be saved as approved. */
export function duplicateInput(quiz: QuizDetail): { input: QuizInput; skippedDrafts: number } {
  const approved = quiz.questions.filter((q) => q.status === "approved");
  const editable = fromDetail({ ...quiz, questions: approved });
  const { version: _version, ...input } = toInput({
    ...editable,
    title: `${quiz.title} (copy)`.slice(0, 200),
    status: "draft",
    // a pool larger than what's left would be refused
    laps: editable.laps.map((l) => {
      const n = approved.filter((q) => q.lap === l.lap).length;
      return {
        lap: l.lap,
        questionsPerStudent:
          l.questionsPerStudent != null && l.questionsPerStudent <= n
            ? l.questionsPerStudent
            : null,
      };
    }),
    questions: editable.questions.map((q) => ({ ...q, id: null })),
  });
  return { input, skippedDrafts: quiz.questions.length - approved.length };
}

export function newQuizInput(courseId: string, title: string): QuizInput {
  return {
    courseId,
    title: title.trim(),
    status: "draft",
    randomise: false,
    instantFeedback: false,
    lapMode: "auto",
    aiCoach: "off",
    defaultSeconds: 30,
    laps: [{ lap: 1, questionsPerStudent: null }],
    questions: [],
  };
}

/** A clear message for every error code the quiz routes can return. */
export function quizErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong. Try again.";
  switch (error.code) {
    case "quiz_edit_conflict":
      return "This quiz was changed somewhere else. Keep your changes to save them over it, or load the latest version.";
    case "quiz_in_use":
      return "This quiz is running in a lecture, or has run before. End the run first; a quiz with past runs can't be deleted.";
    case "invalid_lap_settings":
      return error.message || "Check the laps and questions per student.";
    case "question_not_in_quiz":
      return "A question no longer belongs to this quiz. Reload it.";
    case "quiz_not_found":
      return "This quiz no longer exists.";
    case "course_not_found":
      return "That course no longer exists, or isn't yours.";
    case "validation_failed":
      return error.message || "Check the quiz: a question or setting isn't valid.";
    case "request_too_large":
      return "This quiz is too large to save in one go (over 2 MB). Shorten long explanations or split the quiz.";
    case "NETWORK_ERROR":
      return "Can't reach ClassQuiz. Check your connection; your changes will be saved when you retry.";
    default:
      return error.message || "Something went wrong. Try again.";
  }
}

/**
 * Keeps the quiz saveable while it is edited: each lap's "questions per student" is clamped to the questions the
 * lap has (cleared when it has none), and a ready quiz that no longer meets the rules goes back to draft.
 */
export function normalise(quiz: EditableQuiz): EditableQuiz {
  const counts = lapCounts(quiz);
  const laps = quiz.laps.map((l) => {
    const n = counts.find((c) => c.lap === l.lap)?.total ?? 0;
    const x = l.questionsPerStudent ?? null;
    return { lap: l.lap, questionsPerStudent: x == null || n === 0 ? null : Math.min(x, n) };
  });
  const next = { ...quiz, laps };
  return next.status === "ready" && readyProblems(next).length > 0
    ? { ...next, status: "draft" }
    : next;
}

/** Applies an approve result: the new version and each question's status, matched by id. */
export function applyApproval(current: EditableQuiz, approved: QuizDetail): EditableQuiz {
  const status = new Map(approved.questions.map((q) => [q.id, q.status]));
  return {
    ...current,
    version: approved.version,
    questions: current.questions.map((q) => {
      const s = q.id ? status.get(q.id) : undefined;
      return s ? { ...q, status: s } : q;
    }),
  };
}

export const draftIds = (quiz: Pick<EditableQuiz, "questions">) =>
  quiz.questions.filter((q) => q.status === "draft" && q.id).map((q) => q.id as string);
