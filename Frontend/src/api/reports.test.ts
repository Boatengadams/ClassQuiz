import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, apiBase, fileNameFrom, tokenStore } from "./client";
import {
  attendanceExportPath,
  defaultRange,
  downloadAttendance,
  getQuizReport,
  listCourseRuns,
  percent,
  rangeProblem,
  reportErrorMessage,
  saveName,
  seconds,
} from "./reports";

type Call = { url: string; init: RequestInit };
let calls: Call[];
let responder: (call: Call) => Response;

beforeEach(() => {
  calls = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init: RequestInit) => {
      const call = { url: url.slice(apiBase().length), init };
      calls.push(call);
      return responder(call);
    }),
  );
  tokenStore.setCreator("access-1");
});

afterEach(() => {
  vi.unstubAllGlobals();
  tokenStore.clearCreator();
});

const auth = (call: Call) => new Headers(call.init.headers).get("Authorization");

describe("export range", () => {
  it("defaults to the first of this month up to today (UTC)", () => {
    expect(defaultRange(new Date("2026-12-05T10:00:00Z"))).toEqual({
      from: "2026-12-01",
      to: "2026-12-05",
    });
  });

  it("accepts one day up to 366 days and refuses the rest", () => {
    expect(rangeProblem("2026-12-05", "2026-12-05")).toBeNull();
    expect(rangeProblem("2026-01-01", "2027-01-02")).toBeNull();
    expect(rangeProblem("2026-01-01", "2027-01-03")).toMatch(/at most 366 days/);
    expect(rangeProblem("2026-12-05", "2026-12-04")).toMatch(/on or after/);
    expect(rangeProblem("", "2026-12-04")).toMatch(/Choose a start/);
  });

  it("builds the export path with every parameter encoded", () => {
    expect(attendanceExportPath("6", "2026-12-01", "2026-12-31", "xlsx")).toBe(
      "/reports/attendance?courseId=6&from=2026-12-01&to=2026-12-31&format=xlsx",
    );
    expect(attendanceExportPath("a&b", "2026-12-01", "2026-12-31", "csv")).toContain(
      "courseId=a%26b",
    );
  });
});

describe("downloading the export", () => {
  it("returns the bytes and the server's file name, with the access token", async () => {
    responder = () =>
      new Response('﻿"Index number"', {
        status: 200,
        headers: {
          "Content-Type": "text/csv;charset=UTF-8",
          "Content-Disposition":
            'attachment; filename="attendance-DEV101-2026-12-01-2026-12-31.csv"',
        },
      });
    const file = await downloadAttendance("6", "2026-12-01", "2026-12-31", "csv");
    expect(file.fileName).toBe("attendance-DEV101-2026-12-01-2026-12-31.csv");
    expect(await file.blob.text()).toContain("Index number");
    expect(auth(calls[0])).toBe("Bearer access-1");
  });

  it("refreshes an expired token once and retries", async () => {
    responder = (call) => {
      if (call.url === "/auth/refresh")
        return Response.json({
          token: "access-2",
          expiresAt: "x",
          user: { id: "1", name: "A", email: "a", role: "LECTURER" },
        });
      return auth(call) === "Bearer access-2"
        ? new Response(new Uint8Array([80, 75]), { status: 200 })
        : Response.json({ message: "Expired", code: "unauthenticated" }, { status: 401 });
    };
    const file = await downloadAttendance("6", "2026-12-01", "2026-12-31", "xlsx");
    expect(calls.map((c) => c.url)).toEqual([
      expect.stringContaining("/reports/attendance"),
      "/auth/refresh",
      expect.stringContaining("/reports/attendance"),
    ]);
    expect(file.fileName).toBeNull();
    expect(file.blob.size).toBe(2);
  });

  it("turns an error body into an ApiError with a clear message", async () => {
    responder = () =>
      Response.json({ message: "Bad range", code: "invalid_range" }, { status: 400 });
    const error = await downloadAttendance("6", "2026-12-31", "2026-12-01", "csv").catch(
      (e: unknown) => e,
    );
    expect(error).toBeInstanceOf(ApiError);
    expect(reportErrorMessage(error)).toMatch(/on or after the start date/);
  });

  it("reads plain and UTF-8 file names and makes them safe to save", () => {
    expect(fileNameFrom('attachment; filename="a.csv"')).toBe("a.csv");
    expect(fileNameFrom("attachment; filename=b.xlsx")).toBe("b.xlsx");
    expect(fileNameFrom("attachment; filename*=UTF-8''c%20d.csv")).toBe("c d.csv");
    expect(fileNameFrom(null)).toBeNull();
    expect(saveName({ blob: new Blob(), fileName: "../x:y.csv" }, "f.csv")).toBe(".._x_y.csv");
    expect(saveName({ blob: new Blob(), fileName: null }, "f.csv")).toBe("f.csv");
  });
});

describe("quiz report", () => {
  it("lists the course's lectures that had a run, newest first", async () => {
    responder = () =>
      Response.json({
        items: [
          { id: "1", runId: "7", opensAt: "2026-12-01T09:00:00Z" },
          { id: "2", runId: null, opensAt: "2026-12-03T09:00:00Z" },
          { id: "3", runId: "9", opensAt: "2026-12-04T09:00:00Z" },
        ],
        nextCursor: null,
      });
    const runs = await listCourseRuns("6");
    expect(calls[0].url).toBe("/lecture-sessions?courseId=6&limit=100");
    expect(runs.map((r) => r.runId)).toEqual(["9", "7"]);
  });

  it("loads a run's report and explains a missing run", async () => {
    responder = (call) =>
      call.url === "/quiz-runs/7/report"
        ? Response.json({ runId: "7", title: "Week 1" })
        : Response.json({ message: "No", code: "run_not_found" }, { status: 404 });
    expect((await getQuizReport("7")).title).toBe("Week 1");
    expect(reportErrorMessage(await getQuizReport("8").catch((e: unknown) => e))).toMatch(
      /isn't yours/,
    );
  });

  it("formats shares and times", () => {
    expect(percent(0.6667)).toBe(67);
    expect(seconds(3333)).toBe("3.3 s");
    expect(seconds(null)).toBe("–");
    expect(reportErrorMessage(new Error("x"))).toMatch(/Something went wrong/);
  });
});
