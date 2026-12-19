import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "./client";
import {
  barPercent,
  clickLabel,
  countText,
  countValue,
  defaultFilters,
  durationText,
  filterProblem,
  filterQuery,
  healthErrorMessage,
  healthFunnels,
  healthVisits,
  heatLevel,
  metricText,
  screenLabel,
  sharePercent,
  vitalText,
} from "./health";

const today = new Date("2026-12-13T10:00:00Z");

describe("filters", () => {
  it("default to the last 7 days, every device", () => {
    expect(defaultFilters(today)).toEqual({
      from: "2026-12-07",
      to: "2026-12-13",
      courseId: "",
      lectureSessionId: "",
      device: "",
      installed: "",
    });
  });

  it("leave empty ones out of the query", () => {
    expect(filterQuery({ ...defaultFilters(today), device: "phone", installed: "false" })).toBe(
      "?from=2026-12-07&to=2026-12-13&device=phone&installed=false",
    );
    expect(filterQuery({ ...defaultFilters(today), lectureSessionId: " 42 " })).toContain(
      "lectureSessionId=42",
    );
  });

  it("are checked before asking", () => {
    const ok = defaultFilters(today);
    expect(filterProblem(ok, today)).toBe("");
    expect(filterProblem({ ...ok, from: "2026-12-14" }, today)).toMatch(/after/);
    expect(filterProblem({ ...ok, from: "2026-09-01" }, today)).toMatch(/90 days/);
    expect(filterProblem({ ...ok, to: "2026-12-14", from: "2026-12-14" }, today)).toMatch(/future/);
    expect(filterProblem({ ...ok, courseId: "BS201" }, today)).toMatch(/course id/);
    expect(filterProblem({ ...ok, lectureSessionId: "-1" }, today)).toMatch(/lecture id/);
  });

  it("are sent to the server", async () => {
    const fetchMock = vi.fn(async (_url: string) => Response.json({ from: "a", to: "b", funnels: [] }));
    vi.stubGlobal("fetch", fetchMock);
    await healthFunnels({ ...defaultFilters(today), device: "tablet" });
    expect(String(fetchMock.mock.calls[0][0])).toContain(
      "/admin/health/funnels?from=2026-12-07&to=2026-12-13&device=tablet",
    );
  });
  afterEach(() => vi.unstubAllGlobals());
});

describe("counts", () => {
  it("show hidden groups as fewer than 5, never a number", () => {
    expect(countText({ value: null, fewerThan5: true })).toBe("fewer than 5");
    expect(countValue({ value: null, fewerThan5: true })).toBe(0);
    expect(countText({ value: 0, fewerThan5: false })).toBe("0");
    expect(countText({ value: 1234, fewerThan5: false })).toBe((1234).toLocaleString());
  });

  it("size bars and heat-map steps", () => {
    expect(barPercent(50, 100)).toBe(50);
    expect(barPercent(1, 10_000)).toBe(1);
    expect(barPercent(0, 100)).toBe(0);
    expect(barPercent(5, 0)).toBe(0);
    expect(heatLevel(0, 10)).toBe(0);
    expect(heatLevel(1, 10)).toBe(1);
    expect(heatLevel(10, 10)).toBe(4);
  });

  it("write metrics and vitals with units", () => {
    expect(metricText("apiP95Ms", 250)).toBe("250 ms");
    expect(metricText("uptimePercent", 99.5)).toBe("99.5 %");
    expect(metricText("checkIns", null)).toBe("—");
    expect(metricText("checkIns", 12, true)).toBe("fewer than 5");
    expect(vitalText("vitals.cls", 120)).toBe("0.12");
    expect(vitalText("vitals.lcp", 1800)).toBe(`${(1800).toLocaleString()} ms`);
  });
});

describe("errors", () => {
  it("are worded by code", () => {
    expect(healthErrorMessage(new ApiError("x", 0, "NETWORK_ERROR"))).toMatch(/reach/);
    expect(healthErrorMessage(new ApiError("x", 403, "forbidden"))).toMatch(/admins/);
    expect(healthErrorMessage(new ApiError("x", 400, "validation_failed"))).toMatch(/filters/);
    expect(healthErrorMessage("boom")).toMatch(/went wrong/);
  });
});

describe("visits", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("are asked for without a course or lecture", async () => {
    const fetchMock = vi.fn(async (_url: string) => Response.json({}));
    vi.stubGlobal("fetch", fetchMock);
    await healthVisits({
      ...defaultFilters(today),
      device: "phone",
      courseId: "12",
      lectureSessionId: "4",
    });
    expect(String(fetchMock.mock.calls[0][0])).toMatch(
      /\/admin\/health\/visits\?from=2026-12-07&to=2026-12-13&device=phone$/,
    );
  });

  it("show times as minutes and seconds", () => {
    expect(durationText(24_000)).toBe("0:24");
    expect(durationText(190_000)).toBe("3:10");
    expect(durationText(0)).toBe("0:00");
    expect(durationText(null)).toBe("—");
  });

  it("show screens and buttons with plain labels, unknown ones as they are", () => {
    expect(screenLabel("check-in")).toBe("Check-in");
    expect(screenLabel("quiz/question")).toBe("Quiz: question");
    expect(screenLabel("lecturer/courses/id")).toBe("Lecturer: one course");
    expect(screenLabel("x/y")).toBe("x/y");
    expect(clickLabel("checkin.submit")).toBe("Submit check-in");
    expect(clickLabel("new.button")).toBe("new.button");
    expect(clickLabel("toString")).toBe("toString");
  });

  it("show a share only when both groups may be shown", () => {
    const count = (value: number) => ({ value, fewerThan5: false });
    const hidden = { value: null, fewerThan5: true };
    expect(sharePercent(count(12), count(100))).toBe("12 %");
    expect(sharePercent(hidden, count(100))).toBe("fewer than 5");
    expect(sharePercent(count(5), hidden)).toBe("fewer than 5");
    expect(sharePercent(count(0), count(0))).toBe("—");
  });
});
