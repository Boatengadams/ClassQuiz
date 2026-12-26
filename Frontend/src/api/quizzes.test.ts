import { describe, expect, it } from "vitest";
import { ApiError } from "./client";
import { endpoints } from "./endpoints";
import {
  applyApproval,
  draftIds,
  duplicateInput,
  emptyQuestion,
  fromDetail,
  mergeSaved,
  newQuizInput,
  normalise,
  poolProblems,
  quizErrorMessage,
  rebaseOnLatest,
  readyProblems,
  savedByKey,
  sendOrder,
  setLapCount,
  toInput,
  validateQuestion,
  type EditableQuestion,
  type EditableQuiz,
} from "./quizzes";
import type { QuizDetail, QuizQuestionRecord } from "./types";

function record(
  id: string,
  lap: number,
  position: number,
  status: "draft" | "approved" = "approved",
): QuizQuestionRecord {
  return {
    id,
    lap,
    position,
    topic: null,
    text: `Question ${id}`,
    options: ["a", "b", "c", "d"],
    correct: "A",
    explanation: null,
    seconds: 30,
    status,
    aiGenerated: status === "draft",
  };
}

function detail(questions: QuizQuestionRecord[], overrides: Partial<QuizDetail> = {}): QuizDetail {
  return {
    id: "7",
    courseId: "3",
    courseCode: "BUS101",
    title: "Week 1",
    status: "draft",
    randomise: false,
    instantFeedback: false,
    laps: [
      { lap: 1, questionsPerStudent: null, questionCount: 0, approvedCount: 0 },
      { lap: 2, questionsPerStudent: null, questionCount: 0, approvedCount: 0 },
    ],
    questionCount: questions.length,
    draftCount: questions.filter((q) => q.status === "draft").length,
    updatedAt: "2026-12-05T10:00:00Z",
    defaultSeconds: 30,
    version: 4,
    questions,
    ...overrides,
  };
}

function question(lap: number, overrides: Partial<EditableQuestion> = {}): EditableQuestion {
  return {
    ...emptyQuestion(lap, 30),
    text: "Which costs are fixed?",
    options: ["Rent", "Raw materials", "Commission", "Fuel"],
    correct: "A",
    ...overrides,
  };
}

function quiz(questions: EditableQuestion[], overrides: Partial<EditableQuiz> = {}): EditableQuiz {
  return {
    id: "7",
    courseId: "3",
    courseCode: "BUS101",
    title: "Week 1",
    status: "draft",
    randomise: false,
    instantFeedback: false,
    lapMode: "auto",
    aiCoach: "off",
    defaultSeconds: 30,
    version: 4,
    laps: [
      { lap: 1, questionsPerStudent: null },
      { lap: 2, questionsPerStudent: null },
    ],
    questions,
    ...overrides,
  };
}

describe("fromDetail and toInput", () => {
  it("round-trips a quiz into the PUT body with its version, laps and question ids", () => {
    const editable = fromDetail(
      detail([record("10", 1, 1), record("11", 2, 1, "draft")], {
        randomise: true,
        laps: [
          { lap: 1, questionsPerStudent: 1, questionCount: 1, approvedCount: 1 },
          { lap: 2, questionsPerStudent: null, questionCount: 1, approvedCount: 0 },
        ],
      }),
    );
    expect(editable.questions[1]).toMatchObject({
      id: "11",
      key: "11",
      status: "draft",
      aiGenerated: true,
      topic: "",
    });

    const body = toInput(editable);
    expect(body).toMatchObject({
      courseId: "3",
      randomise: true,
      version: 4,
      laps: [
        { lap: 1, questionsPerStudent: 1 },
        { lap: 2, questionsPerStudent: null },
      ],
    });
    expect(body.questions.map((q) => q.id)).toEqual(["10", "11"]);
    // empty optional text is sent as null, not ""
    expect(body.questions[0]).toMatchObject({ topic: null, explanation: null });
  });

  it("sends new questions without an id and trims text", () => {
    const body = toInput(quiz([question(1, { text: "  Why?  ", topic: " Costs " })]));
    expect(body.questions[0]).not.toHaveProperty("id");
    expect(body.questions[0]).toMatchObject({ text: "Why?", topic: "Costs" });
  });

  it("sends questions grouped by lap, keeping the order within each lap", () => {
    const a = question(2, { key: "a" });
    const b = question(1, { key: "b" });
    const c = question(2, { key: "c" });
    const d = question(1, { key: "d" });
    expect(sendOrder([a, b, c, d]).map((q) => q.key)).toEqual(["b", "d", "a", "c"]);
  });
});

describe("matching a save's result", () => {
  it("matches the k-th question sent in a lap to the k-th saved one", () => {
    const sent = [question(2, { key: "x" }), question(1, { key: "y" }), question(2, { key: "z" })];
    const saved = [record("21", 2, 2), record("20", 2, 1), record("30", 1, 1)];
    const map = savedByKey(sent, saved);
    expect(map.get("y")?.id).toBe("30");
    expect(map.get("x")?.id).toBe("20");
    expect(map.get("z")?.id).toBe("21");
  });

  it("gives new questions their ids and keeps edits made while the save was in flight", () => {
    const sentQuestion = question(1, { key: "k1" });
    const sent = quiz([sentQuestion]);
    // while saving, the lecturer edits the same question and adds another
    const later = question(1, { key: "k2" });
    const current = quiz([{ ...sentQuestion, text: "Edited meanwhile" }, later]);

    const merged = mergeSaved(
      current,
      sent.questions,
      detail([record("50", 1, 1)], { version: 5 }),
    );
    expect(merged.version).toBe(5);
    expect(merged.questions[0]).toMatchObject({ id: "50", text: "Edited meanwhile" });
    expect(merged.questions[1].id).toBeNull();
  });

  it("keeps an edited AI draft a draft when the server says so", () => {
    const draft = {
      ...fromDetail(detail([record("9", 1, 1, "draft")])).questions[0],
      text: "Fixed wording",
    };
    const merged = mergeSaved(
      quiz([draft]),
      [draft],
      detail([record("9", 1, 1, "draft")], { version: 6 }),
    );
    expect(merged.questions[0].status).toBe("draft");
  });
});

describe("laps and questions per student", () => {
  it("reports a pool larger than the lap or a pool on an empty lap", () => {
    const q = quiz([question(1), question(1)], {
      laps: [
        { lap: 1, questionsPerStudent: 3 },
        { lap: 2, questionsPerStudent: 1 },
      ],
    });
    expect(poolProblems(q)).toEqual([
      "Lap 1 has 2 questions, so each student can get at most 2.",
      "Lap 2 has no questions, so it can't give each student 1.",
    ]);
    expect(
      poolProblems({
        ...q,
        laps: [
          { lap: 1, questionsPerStudent: 2 },
          { lap: 2, questionsPerStudent: null },
        ],
      }),
    ).toEqual([]);
  });

  it("clamps x to the lap's questions and clears it on an empty lap", () => {
    const q = normalise(
      quiz([question(1), question(1)], {
        laps: [
          { lap: 1, questionsPerStudent: 5 },
          { lap: 2, questionsPerStudent: 2 },
        ],
      }),
    );
    expect(q.laps).toEqual([
      { lap: 1, questionsPerStudent: 2 },
      { lap: 2, questionsPerStudent: null },
    ]);
    expect(poolProblems(q)).toEqual([]);
  });

  it("adds laps keeping their settings and refuses to remove a lap that has questions", () => {
    const q = quiz([question(1), question(2)], {
      laps: [
        { lap: 1, questionsPerStudent: 1 },
        { lap: 2, questionsPerStudent: null },
      ],
    });
    const grown = setLapCount(q, 3);
    expect("quiz" in grown && grown.quiz.laps).toEqual([
      { lap: 1, questionsPerStudent: 1 },
      { lap: 2, questionsPerStudent: null },
      { lap: 3, questionsPerStudent: null },
    ]);
    expect(setLapCount(q, 1)).toEqual({
      error: "Move or delete the questions in lap 2 before removing it.",
    });
    expect(
      "quiz" in setLapCount(q, 99) && (setLapCount(q, 99) as { quiz: EditableQuiz }).quiz.laps,
    ).toHaveLength(10);
  });
});

describe("ready rules", () => {
  it("needs a title and an approved question in every lap; drafts don't count", () => {
    const q = quiz([question(1), question(2, { status: "draft" })], { title: " " });
    expect(readyProblems(q)).toEqual([
      "Add a quiz title.",
      "Lap 2 needs at least one approved question.",
    ]);
  });

  it("needs x to fit the approved questions, as the server checks when a lecture opens", () => {
    const q = quiz([question(1), question(1, { status: "draft" }), question(2)], {
      laps: [
        { lap: 1, questionsPerStudent: 2 },
        { lap: 2, questionsPerStudent: null },
      ],
    });
    expect(readyProblems(q)).toEqual(["Lap 1 gives each student 2 questions but has 1 approved."]);
  });

  it("sends a ready quiz back to draft when it stops meeting the rules", () => {
    const ready = quiz([question(1), question(2)], { status: "ready" });
    expect(normalise(ready).status).toBe("ready");
    expect(normalise({ ...ready, questions: [question(1)] }).status).toBe("draft");
  });
});

describe("approving drafts", () => {
  it("lists only saved drafts and applies the server's statuses and version", () => {
    const local = fromDetail(
      detail([record("1", 1, 1, "draft"), record("2", 1, 2, "draft"), record("3", 2, 1)]),
    );
    const unsaved = question(2, { status: "draft" });
    const q = { ...local, questions: [...local.questions, unsaved] };
    expect(draftIds(q)).toEqual(["1", "2"]);

    const after = applyApproval(
      q,
      detail([record("1", 1, 1), record("2", 1, 2, "draft"), record("3", 2, 1)], { version: 9 }),
    );
    expect(after.version).toBe(9);
    expect(after.questions.map((x) => x.status)).toEqual([
      "approved",
      "draft",
      "approved",
      "draft",
    ]);
  });
});

describe("validateQuestion", () => {
  it("needs the text, four options and the correct letter; topic and explanation are optional", () => {
    expect(validateQuestion(question(1))).toEqual({});
    const errors = validateQuestion({
      ...question(1),
      text: " ",
      options: ["a", "", "c", " "],
      correct: "",
    });
    expect(errors).toEqual({
      text: "Write the question.",
      option1: "Write option B.",
      option3: "Write option D.",
      correct: "Choose the correct answer.",
    });
  });

  it("enforces the contract's lengths", () => {
    const errors = validateQuestion({
      ...question(1),
      topic: "t".repeat(101),
      explanation: "e".repeat(2001),
    });
    expect(errors).toEqual({
      topic: "Keep the topic under 100 characters.",
      explanation: "Keep the explanation under 2,000 characters.",
    });
  });
});

describe("new and duplicated quizzes", () => {
  it("starts a quiz in the chosen course with one lap and randomise off", () => {
    expect(newQuizInput("3", "  Week 2 ")).toEqual({
      courseId: "3",
      title: "Week 2",
      status: "draft",
      randomise: false,
      instantFeedback: false,
      lapMode: "auto",
      aiCoach: "off",
      defaultSeconds: 30,
      laps: [{ lap: 1, questionsPerStudent: null }],
      questions: [],
    });
  });

  it("B56: carries the lap setting from the quiz to the PUT body", () => {
    expect(fromDetail(detail([])).lapMode).toBe("auto");
    const waits = fromDetail(detail([record("1", 1, 1)], { lapMode: "lecturer" }));
    expect(waits.lapMode).toBe("lecturer");
    expect(toInput(waits).lapMode).toBe("lecturer");
  });

  it("carries the right/wrong setting from the quiz to the PUT body and into a copy", () => {
    expect(fromDetail(detail([])).instantFeedback).toBe(false);
    const on = fromDetail(detail([record("1", 1, 1)], { instantFeedback: true }));
    expect(on.instantFeedback).toBe(true);
    expect(toInput(on).instantFeedback).toBe(true);
    expect(toInput({ ...on, instantFeedback: false }).instantFeedback).toBe(false);
    expect(
      duplicateInput(detail([record("1", 1, 1)], { instantFeedback: true })).input.instantFeedback,
    ).toBe(true);
  });

  it("copies approved questions only, as a draft without ids or version, and fits x to what's left", () => {
    const source = detail([record("1", 1, 1), record("2", 1, 2, "draft"), record("3", 2, 1)], {
      status: "ready",
      randomise: true,
      laps: [
        { lap: 1, questionsPerStudent: 2, questionCount: 2, approvedCount: 1 },
        { lap: 2, questionsPerStudent: 1, questionCount: 1, approvedCount: 1 },
      ],
    });
    const { input, skippedDrafts } = duplicateInput(source);
    expect(skippedDrafts).toBe(1);
    expect(input).not.toHaveProperty("version");
    expect(input).toMatchObject({ title: "Week 1 (copy)", status: "draft", randomise: true });
    expect(input.laps).toEqual([
      { lap: 1, questionsPerStudent: null },
      { lap: 2, questionsPerStudent: 1 },
    ]);
    expect(input.questions.map((q) => q.text)).toEqual(["Question 1", "Question 3"]);
    expect(input.questions.every((q) => !("id" in q))).toBe(true);
  });
});

describe("quizErrorMessage", () => {
  it("explains every quiz error code", () => {
    const msg = (code: string, message = "") => quizErrorMessage(new ApiError(message, 409, code));
    expect(msg("quiz_edit_conflict")).toBe(
      "This quiz was changed somewhere else. Keep your changes to save them over it, or load the latest version.",
    );
    expect(msg("quiz_in_use")).toContain("running in a lecture");
    expect(msg("invalid_lap_settings", "Lap 1 gives each student 3 questions but has 2.")).toBe(
      "Lap 1 gives each student 3 questions but has 2.",
    );
    expect(msg("question_not_in_quiz")).toContain("Reload");
    expect(msg("quiz_not_found")).toBe("This quiz no longer exists.");
    expect(msg("course_not_found")).toContain("course");
    expect(msg("request_too_large")).toContain("2 MB");
    expect(msg("NETWORK_ERROR")).toContain("connection");
    expect(quizErrorMessage(new Error("boom"))).toBe("Something went wrong. Try again.");
  });
});

describe("paths", () => {
  it("match the contract", () => {
    expect(endpoints.quizApprove("7")).toBe("/quizzes/7/questions/approve");
    expect(endpoints.aiUsage).toBe("/ai/usage");
    expect(endpoints.aiQuestions).toBe("/ai/questions");
  });
});

describe("keeping my changes after an edit conflict", () => {
  it("takes the latest version and keeps everything the lecturer wrote here", () => {
    const mine = quiz(
      [question(1, { key: "a", id: "10", text: "My wording" }), question(2, { key: "b" })],
      { title: "My title", version: 4 },
    );
    const latest = fromDetail(detail([record("10", 1, 1)], { version: 9, title: "Their title" }));

    const rebased = rebaseOnLatest(mine, latest);
    expect(rebased.version).toBe(9);
    expect(rebased.title).toBe("My title");
    expect(rebased.questions.map((q) => [q.key, q.id, q.text])).toEqual([
      ["a", "10", "My wording"],
      ["b", null, "Which costs are fixed?"],
    ]);
  });

  it("sends a question deleted elsewhere as a new one, so the save isn't refused", () => {
    const mine = quiz([question(1, { key: "a", id: "10" }), question(1, { key: "c", id: "11" })]);
    const latest = fromDetail(detail([record("10", 1, 1)], { version: 5 }));

    const rebased = rebaseOnLatest(mine, latest);
    expect(rebased.questions.map((q) => q.id)).toEqual(["10", null]);
    expect(toInput(rebased).version).toBe(5);
  });
});
