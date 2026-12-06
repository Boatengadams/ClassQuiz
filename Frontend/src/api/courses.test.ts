import { describe, expect, it } from "vitest";
import { ApiError } from "./client";
import { courseErrorMessage, importReasonText, lecturerNames, roomOf } from "./courses";
import { parseCsv, previewCsv } from "./registerCsv";

describe("parseCsv", () => {
  it("handles quotes, escaped quotes, CRLF and empty lines", () => {
    expect(parseCsv('name,refId\r\n"Mensah, Ama","R""1"\r\n\r\nKofi,R2')).toEqual([
      ["name", "refId"],
      ["Mensah, Ama", 'R"1'],
      ["Kofi", "R2"],
    ]);
  });

  it("drops a byte-order mark", () => {
    expect(parseCsv("﻿name\nAma\n")[0]).toEqual(["name"]);
  });
});

describe("previewCsv", () => {
  it("reports missing columns in any order and case", () => {
    expect(previewCsv("IndexNumber,NAME\n1,Ama\n").missing).toEqual(["refId"]);
    expect(previewCsv("refid,name,indexnumber\n").missing).toEqual([]);
  });

  it("shows the first rows and counts all of them", () => {
    const text = [
      "name,refId,indexNumber",
      ...Array.from({ length: 8 }, (_, i) => `S${i},R${i},${i}`),
    ].join("\n");
    const preview = previewCsv(text, 3);
    expect(preview.rows).toHaveLength(3);
    expect(preview.rowCount).toBe(8);
  });
});

describe("courseErrorMessage", () => {
  it("lists the missing CSV columns from details", () => {
    const error = new ApiError("bad", 400, "csv_header_invalid", {
      missing: ["refId", "indexNumber"],
    });
    expect(courseErrorMessage(error)).toContain("Missing: refId, indexNumber.");
  });

  it("explains linked-student refusals", () => {
    expect(courseErrorMessage(new ApiError("", 403, "student_linked"))).toContain("Only an admin");
    expect(courseErrorMessage(new ApiError("", 409, "ref_mismatch_linked"))).toContain(
      "Ask an admin",
    );
  });

  it("falls back for unknown errors", () => {
    expect(courseErrorMessage(new Error("x"))).toBe("Something went wrong. Try again.");
  });
});

describe("importReasonText", () => {
  it("has words for every reason the contract lists", () => {
    const reasons = [
      "missing_field",
      "invalid_name",
      "invalid_ref",
      "invalid_index",
      "duplicate_in_file",
      "duplicate_index",
      "duplicate_ref",
      "ref_mismatch_linked",
    ] as const;
    for (const reason of reasons) expect(importReasonText(reason)).not.toBe("");
  });
});

describe("lecturerNames", () => {
  const course = (...names: string[]) => ({
    lecturers: names.map((name, i) => ({ id: String(i + 1), name })),
  });

  it("names nobody, one, two or more lecturers in plain words", () => {
    expect(lecturerNames(course())).toBe("No lecturer yet");
    expect(lecturerNames(course("Ama Mensah"))).toBe("Ama Mensah");
    expect(lecturerNames(course("Ama", "Kofi"))).toBe("Ama and Kofi");
    expect(lecturerNames(course("Ama", "Kofi", "Efua"))).toBe("Ama, Kofi and Efua");
  });
});

describe("roomOf and the B14 errors", () => {
  it("gives an empty room for a course without one", () => {
    expect(roomOf({ venueId: null })).toBe("");
    expect(roomOf({ venueId: "4" })).toBe("4");
    expect(roomOf(undefined)).toBe("");
  });

  it("explains a missing room or lecturer", () => {
    expect(courseErrorMessage(new ApiError("x", 404, "venue_not_found"))).toContain("room");
    expect(courseErrorMessage(new ApiError("x", 400, "lecturer_not_found"))).toContain("lecturers");
  });
});
