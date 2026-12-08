import { describe, expect, it } from "vitest";
import { aiErrorMessage, aiFormData, aiTotal, usageText, validateAiForm, type AiForm } from "./ai";
import { ApiError } from "./client";

const base: AiForm = {
  quizId: "7",
  source: "topic",
  topic: "Break-even analysis",
  notes: "",
  file: null,
  count: 5,
  difficulty: "medium",
  laps: 2,
  seconds: 30,
  realWorld: true,
  style: "mixed",
  perLap: false,
};

const pdf = (size: number, name = "notes.pdf", type = "application/pdf") =>
  ({ name, size, type }) as unknown as File;

describe("validateAiForm", () => {
  it("checks only the chosen source", () => {
    expect(validateAiForm(base)).toEqual({});
    expect(validateAiForm({ ...base, topic: "a" })).toEqual({
      topic: "Write a topic of at least 2 characters.",
    });
    expect(validateAiForm({ ...base, source: "notes", topic: "" })).toEqual({
      notes: "Paste at least 20 characters of notes.",
    });
    expect(validateAiForm({ ...base, source: "notes", notes: "n".repeat(20) })).toEqual({});
    expect(validateAiForm({ ...base, source: "pdf" })).toEqual({ file: "Choose a PDF." });
  });

  it("refuses a PDF over 20 MB or a non-PDF, and counts outside 1..20", () => {
    expect(validateAiForm({ ...base, source: "pdf", file: pdf(20 * 1024 * 1024) })).toEqual({});
    expect(validateAiForm({ ...base, source: "pdf", file: pdf(20 * 1024 * 1024 + 1) })).toEqual({
      file: "The PDF must be 20 MB or smaller.",
    });
    expect(
      validateAiForm({ ...base, source: "pdf", file: pdf(10, "notes.docx", "application/msword") }),
    ).toEqual({
      file: "Use a PDF file.",
    });
    expect(validateAiForm({ ...base, count: 0 }).count).toBe("Ask for 1 to 20 questions.");
    expect(validateAiForm({ ...base, count: 21 }).count).toBe("Ask for 1 to 20 questions.");
  });
});

describe("aiFormData", () => {
  it("sends exactly one source, the quiz and the real-world switch", () => {
    const data = aiFormData({
      ...base,
      topic: "  Pricing  ",
      notes: "left over from the notes tab",
    });
    expect(data.get("quizId")).toBe("7");
    expect(data.get("topic")).toBe("Pricing");
    expect(data.has("notes")).toBe(false);
    expect(data.has("file")).toBe(false);
    expect(data.get("count")).toBe("5");
    expect(data.get("difficulty")).toBe("medium");
    expect(data.get("laps")).toBe("2");
    expect(data.get("seconds")).toBe("30");
    expect(data.get("realWorld")).toBe("true");

    const off = aiFormData({ ...base, source: "notes", notes: " notes ", realWorld: false });
    expect(off.has("topic")).toBe(false);
    expect(off.get("notes")).toBe("notes");
    expect(off.get("realWorld")).toBe("false");
  });
});

describe("usage and errors", () => {
  const usage = {
    month: "2026-12",
    used: 27,
    cap: 30,
    remaining: 3,
    resetsAt: "2027-01-01T00:00:00Z",
  };

  it("shows what's left, or when the cap resets", () => {
    expect(usageText(usage)).toBe("3 of 30 generations left this month.");
    expect(usageText({ ...usage, used: 30, remaining: 0 }, "en-GB")).toBe(
      "You've used all 30 generations this month. More from 1 January.",
    );
  });

  it("explains every AI error code", () => {
    const err = (code: string, body?: unknown) =>
      aiErrorMessage(new ApiError("", 400, code, body), "en-GB");
    expect(err("ai_cap_reached", { used: 30, cap: 30, resetsAt: "2027-01-01T00:00:00Z" })).toBe(
      "You've reached this month's AI limit. It resets on 1 January.",
    );
    expect(err("ai_cap_reached")).toBe("You've reached this month's AI limit.");
    expect(err("ai_bad_output")).toContain("didn't count");
    expect(err("ai_unavailable")).toContain("isn't available");
    expect(err("ai_not_configured")).toContain("admin needs to add a valid AI key");
    expect(err("ai_provider_limit")).toContain("limit for this server is used up");
    expect(err("invalid_source")).toContain("one source");
    expect(err("pdf_no_text")).toContain("scanned");
    expect(err("file_too_large")).toContain("20 MB");
    expect(err("unsupported_file_type")).toContain("isn't a PDF");
    expect(err("rate_limited")).toContain("Wait a minute");
    expect(err("ai_daily_limit")).toContain("Try again tomorrow");
    expect(err("ai_source_too_large")).toContain("200 pages");
    expect(err("ai_source_unreadable")).toContain("couldn't be read");
    expect(err("request_too_large")).toContain("too much");
    expect(aiErrorMessage(new Error("x"))).toBe("Something went wrong. Try again.");
  });
});

describe("F40: style, per lap and rewriting", () => {
  it("sends the style, and with per lap the total and the per-lap number", () => {
    const plain = aiFormData({ ...base, style: "calculation" });
    expect(plain.get("style")).toBe("calculation");
    expect(plain.get("count")).toBe("5");
    expect(plain.get("perLap")).toBeNull();
    const each = aiFormData({ ...base, perLap: true, count: 3, laps: 4 });
    expect(each.get("perLap")).toBe("3");
    expect(each.get("count")).toBe("12");
  });

  it("refuses more than 20 in all when every lap gets the same number", () => {
    expect(validateAiForm({ ...base, perLap: true, count: 7, laps: 3 }).count).toMatch(/21 in all/);
    expect(validateAiForm({ ...base, perLap: true, count: 5, laps: 4 }).count).toBeUndefined();
    expect(aiTotal({ count: 5, laps: 4, perLap: false })).toBe(5);
  });

  it("explains the rewrite errors", () => {
    const err = (code: string) => aiErrorMessage(new ApiError("", 409, code));
    expect(err("question_not_draft")).toMatch(/Only drafts/);
    expect(err("question_not_found")).toMatch(/no longer exists/);
  });
});
