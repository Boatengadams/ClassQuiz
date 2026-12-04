import { describe, expect, it } from "vitest";
import { buildQuizSummaryHtml, csvCell, escapeHtml, toCsv } from "./auth";

describe("escapeHtml", () => {
  it("escapes the five HTML-special characters", () => {
    expect(escapeHtml(`& < > " '`)).toBe("&amp; &lt; &gt; &quot; &#39;");
  });

  it("escapes & first, so existing entities are not left active", () => {
    expect(escapeHtml("&lt;b&gt;")).toBe("&amp;lt;b&amp;gt;");
  });

  it("leaves plain text unchanged", () => {
    expect(escapeHtml("Intro to OS 2025")).toBe("Intro to OS 2025");
  });
});

describe("buildQuizSummaryHtml", () => {
  const record = {
    title: "<script>alert(1)</script>",
    completedAt: `4 Dec "2026"`,
    score: "5/6",
    rank: "#1",
    topics: ["<img src=x onerror=alert(2)>", "Linux & shells"],
  };
  const html = buildQuizSummaryHtml(record);

  it("never contains a script tag or a raw injected element from the data", () => {
    expect(html).not.toContain("<script>");
    expect(html).not.toContain("<img");
  });

  it("shows the title as escaped text in both the title and the heading", () => {
    const escaped = "&lt;script&gt;alert(1)&lt;/script&gt;";
    expect(html).toContain(`<title>${escaped} results</title>`);
    expect(html).toContain(`<h1>${escaped}</h1>`);
  });

  it("escapes the date, score, rank and every topic", () => {
    expect(html).toContain("Completed 4 Dec &quot;2026&quot;");
    expect(html).toContain("<h2>5/6</h2>");
    expect(html).toContain("<h2>#1</h2>");
    expect(html).toContain("<span>&lt;img src=x onerror=alert(2)&gt;</span>");
    expect(html).toContain("<span>Linux &amp; shells</span>");
  });
});

describe("csvCell", () => {
  it.each([
    ["=1+1", `"'=1+1"`],
    ["+1", `"'+1"`],
    ["-1", `"'-1"`],
    ["@SUM(A1)", `"'@SUM(A1)"`],
    ["\tTab", `"'\tTab"`],
    ["\rReturn", `"'\rReturn"`],
  ])("neutralises a cell starting with a formula character: %j", (input, expected) => {
    expect(csvCell(input)).toBe(expected);
  });

  it("quotes every cell, including plain text and numbers", () => {
    expect(csvCell("Linux basics")).toBe(`"Linux basics"`);
    expect(csvCell(85)).toBe(`"85"`);
  });

  it("doubles quotes and keeps commas and newlines inside the quoted cell", () => {
    expect(csvCell(`say "hi", ok\nnext`)).toBe(`"say ""hi"", ok\nnext"`);
  });

  it("only checks the first character", () => {
    expect(csvCell("a=b")).toBe(`"a=b"`);
  });
});

describe("toCsv", () => {
  it("builds the report export with a header and CRLF line endings", () => {
    const csv = toCsv([
      ["Topic", "Accuracy"],
      ["=1+1", "80%"],
      ["Permissions", "55%"],
    ]);
    expect(csv).toBe(`"Topic","Accuracy"\r\n"'=1+1","80%"\r\n"Permissions","55%"`);
  });
});
