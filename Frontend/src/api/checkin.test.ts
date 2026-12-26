import { afterEach, describe, expect, it, vi } from "vitest";
import {
  accuracyLevel,
  alreadyCheckedInAt,
  checkIn,
  checkInProblem,
  checkInVenue,
  outlinePoints,
  roomLookupCode,
  currentPlay,
  formatAccuracy,
  LocationError,
  normalizeCode,
  readLocation,
  bestFix,
  watchLocation,
  validateCheckIn,
} from "./checkin";
import { ApiError } from "./client";

type Call = { url: string; init: RequestInit };

function mockFetch(responses: Array<{ status: number; body?: unknown }>): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    calls.push({ url, init });
    const next = responses.shift() ?? { status: 500 };
    return new Response(next.body === undefined ? null : JSON.stringify(next.body), {
      status: next.status,
      headers: { "Content-Type": "application/json" },
    });
  });
  return calls;
}

afterEach(() => vi.unstubAllGlobals());

const apiError = (code: string, status = 422, details?: unknown) =>
  new ApiError("server text", status, code, details);

describe("code and index", () => {
  it("normalises what the student types", () => {
    expect(normalizeCode(" k7m q2-x ")).toBe("K7MQ2X");
    expect(normalizeCode("k7mq2xyz")).toBe("K7MQ2X");
  });

  it("explains a missing, short or impossible code", () => {
    expect(validateCheckIn({ code: "", indexNumber: "4021" }).code).toMatch(/6-character code/);
    expect(validateCheckIn({ code: "K7M", indexNumber: "4021" }).code).toMatch(/6 characters/);
    // 0, O, 1, I and L are never in a lecture code
    expect(validateCheckIn({ code: "K7MQ0X", indexNumber: "4021" }).code).toMatch(/never use/);
    expect(validateCheckIn({ code: "K7MQ2X", indexNumber: "4021" })).toEqual({});
  });

  it("needs an index number of a sensible length", () => {
    expect(validateCheckIn({ code: "K7MQ2X", indexNumber: "  " }).indexNumber).toBe(
      "Enter your index number.",
    );
    expect(validateCheckIn({ code: "K7MQ2X", indexNumber: "9".repeat(31) }).indexNumber).toMatch(
      /30/,
    );
  });
});

describe("requests", () => {
  it("posts the check-in to /checkin", async () => {
    const calls = mockFetch([
      {
        status: 201,
        body: {
          lectureSessionId: "4",
          courseCode: "BAC101",
          courseTitle: "Accounting",
          checkedInAt: "2026-12-05T09:01:00Z",
          runId: "9",
        },
      },
    ]);
    const result = await checkIn({
      code: "K7MQ2X",
      indexNumber: "4021",
      lat: 6.6745,
      lng: -1.5716,
      accuracy: 12,
    });
    expect(result.runId).toBe("9");
    expect(calls[0].url).toMatch(/\/checkin$/);
    expect(calls[0].init.method).toBe("POST");
    expect(JSON.parse(String(calls[0].init.body))).toEqual({
      code: "K7MQ2X",
      indexNumber: "4021",
      lat: 6.6745,
      lng: -1.5716,
      accuracy: 12,
    });
  });

  it("reads no active quiz as null and passes other errors on", async () => {
    mockFetch([{ status: 404, body: { message: "none", code: "no_active_quiz" } }]);
    expect(await currentPlay()).toBeNull();
    mockFetch([{ status: 500, body: { message: "boom", code: "internal_error" } }]);
    await expect(currentPlay()).rejects.toBeInstanceOf(ApiError);
  });
});

describe("the room map", () => {
  it("asks for the room of a normalised code", async () => {
    const calls = mockFetch([
      {
        status: 200,
        body: { venueName: "Great Hall", area: { type: "Polygon", coordinates: [] } },
      },
    ]);
    const room = await checkInVenue(" k7mq2x ");
    expect(calls[0].url).toMatch(/\/checkin\/venue\?code=K7MQ2X$/);
    expect(room.venueName).toBe("Great Hall");
  });

  it("looks a code up only when it is complete and new", () => {
    expect(roomLookupCode("K7MQ", null)).toBeNull();
    expect(roomLookupCode("k7mq2x", null)).toBe("K7MQ2X");
    expect(roomLookupCode("K7MQ2X", "K7MQ2X")).toBeNull();
    expect(roomLookupCode("K7MQ2Y", "K7MQ2X")).toBe("K7MQ2Y");
    expect(roomLookupCode("K7MQ2O", null)).toBeNull();
  });

  it("turns the GeoJSON outline into lat/lng corners without the closing repeat", () => {
    const area = {
      type: "Polygon" as const,
      coordinates: [
        [
          [-1.573, 6.674],
          [-1.572, 6.674],
          [-1.572, 6.6748],
          [-1.573, 6.674],
        ],
      ],
    };
    expect(outlinePoints(area)).toEqual([
      [6.674, -1.573],
      [6.674, -1.572],
      [6.6748, -1.572],
    ]);
    expect(outlinePoints({ type: "Polygon", coordinates: [] })).toEqual([]);
  });
});

describe("location", () => {
  const geo = (impl: Geolocation["getCurrentPosition"]) =>
    ({ getCurrentPosition: impl }) as Geolocation;

  it("asks for a fresh high-accuracy reading within 15 s", async () => {
    let options: PositionOptions | undefined;
    const fix = await readLocation(
      geo((ok, _fail, opts) => {
        options = opts ?? undefined;
        ok({
          coords: { latitude: 6.6745, longitude: -1.5716, accuracy: 18.4 },
        } as GeolocationPosition);
      }),
    );
    expect(fix).toEqual({ lat: 6.6745, lng: -1.5716, accuracy: 18.4 });
    expect(options).toEqual({ enableHighAccuracy: true, timeout: 15000, maximumAge: 0 });
  });

  it.each([
    [1, "denied"],
    [2, "unavailable"],
    [3, "timeout"],
  ])("turns error code %i into %s", async (code, problem) => {
    await expect(
      readLocation(geo((_ok, fail) => fail?.({ code } as GeolocationPositionError))),
    ).rejects.toMatchObject({ problem });
  });

  it("says when the browser has no geolocation", async () => {
    await expect(readLocation(undefined)).rejects.toMatchObject({ problem: "unsupported" });
  });

  it("explains how to turn location on when it is blocked", () => {
    const p = checkInProblem(new LocationError("denied"));
    expect(p.field).toBe("location");
    expect(p.next).toBe("retry-location");
    expect(p.message).toMatch(/allow Location/);
    expect(p.message).toMatch(/Precise/);
  });

  it("shows accuracy in whole metres, rounded up, with a level", () => {
    expect(formatAccuracy(12.2)).toBe("±13 m");
    expect(formatAccuracy(0.3)).toBe("±1 m");
    expect(accuracyLevel(30)).toBe("good");
    expect(accuracyLevel(50)).toBe("fair");
    expect(accuracyLevel(50.1)).toBe("poor");
  });
});

describe("server answers", () => {
  // every check-in error code in openapi.yaml, plus the generic ones
  const codes: Array<[string, number, string, string]> = [
    ["unknown_code", 404, "code", "fix"],
    ["session_closed", 409, "code", "ask-lecturer"],
    ["index_mismatch", 403, "indexNumber", "fix"],
    ["not_enrolled", 403, "form", "ask-lecturer"],
    ["too_many_attempts", 429, "form", "ask-lecturer"],
    ["gps_accuracy_too_low", 422, "location", "retry-location"],
    ["outside_venue", 422, "location", "retry-location"],
    ["passkey_required", 403, "form", "sign-in"],
    ["unauthenticated", 401, "form", "sign-in"],
    ["forbidden", 403, "form", "sign-in"],
    ["rate_limited", 429, "form", "wait"],
    ["validation_failed", 400, "form", "fix"],
    ["NETWORK_ERROR", 0, "form", "retry"],
  ];

  it.each(codes)("%s has its own message and next step", (code, status, field, next) => {
    const p = checkInProblem(apiError(code, status));
    expect(p.field).toBe(field);
    expect(p.next).toBe(next);
    expect(p.message).not.toBe("server text");
    expect(p.message.length).toBeGreaterThan(10);
  });

  it("gives every code a different message", () => {
    const messages = codes.map(([code, status]) => checkInProblem(apiError(code, status)).message);
    expect(new Set(messages).size).toBe(messages.length);
  });

  it("gives location problems without distances, with the tries left", () => {
    const rough = checkInProblem(
      apiError("gps_accuracy_too_low", 422, { accuracy: 87.2, maxAccuracy: 50, attemptsLeft: 3 }),
    );
    expect(rough.message).not.toMatch(/\d+ ?m\b/);
    expect(rough.message).toMatch(/3 tries left/);
    const outside = checkInProblem(apiError("outside_venue", 422, { attemptsLeft: 1 }));
    expect(outside.message).toMatch(/^Out of class boundaries\./);
    expect(outside.message).toMatch(/1 try left/);
  });

  it("names the room when the student is out of class boundaries", () => {
    const outside = checkInProblem(apiError("outside_venue", 422, { attemptsLeft: 2 }), "SF 19");
    expect(outside.message).toMatch(/^Out of class boundaries · SF 19\./);
    expect(outside.message).not.toMatch(/\d+ ?m\b/);
  });

  it("falls back to the server's message for a code it doesn't know", () => {
    expect(checkInProblem(apiError("something_new", 409)).message).toBe("server text");
    expect(checkInProblem(new Error("x")).next).toBe("retry");
  });

  it("treats already_checked_in as being in", () => {
    expect(
      alreadyCheckedInAt(
        apiError("already_checked_in", 409, { checkedInAt: "2026-12-05T09:01:00Z" }),
      ),
    ).toBe("2026-12-05T09:01:00Z");
    expect(alreadyCheckedInAt(apiError("already_checked_in", 409))).toBeNull();
    expect(alreadyCheckedInAt(apiError("unknown_code", 404))).toBeUndefined();
  });
});

describe("F39: live location", () => {
  const fix = (accuracy: number, at: number) => ({ lat: 6.67, lng: -1.57, accuracy, at });

  it("picks the most accurate reading of the last 30 s, the newest on a tie", () => {
    const now = 100_000;
    expect(bestFix([], now)).toBeNull();
    expect(
      bestFix([fix(40, now - 5000), fix(12, now - 3000), fix(25, now - 1000)], now)?.accuracy,
    ).toBe(12);
    expect(bestFix([fix(12, now - 31_000), fix(25, now - 1000)], now)?.accuracy).toBe(25);
    expect(bestFix([fix(12, now - 31_000)], now)).toBeNull();
    expect(bestFix([fix(15, now - 4000), fix(15, now - 2000)], now)?.at).toBe(now - 2000);
  });

  it("watches with high accuracy, passes readings and errors, and stops", () => {
    let success: PositionCallback = () => undefined;
    let failure: PositionErrorCallback = () => undefined;
    const clearWatch = vi.fn();
    const geolocation = {
      watchPosition: vi.fn(
        (ok: PositionCallback, bad: PositionErrorCallback, options: PositionOptions) => {
          success = ok;
          failure = bad;
          expect(options.enableHighAccuracy).toBe(true);
          expect(options.maximumAge).toBe(0);
          return 7;
        },
      ),
      clearWatch,
    } as unknown as Geolocation;
    const fixes: number[] = [];
    const errors: string[] = [];
    const stop = watchLocation(
      (f) => fixes.push(f.accuracy),
      (e) => errors.push(e.problem),
      geolocation,
    );
    success({ coords: { latitude: 6.67, longitude: -1.57, accuracy: 18 } } as GeolocationPosition);
    failure({ code: 1 } as GeolocationPositionError);
    failure({ code: 3 } as GeolocationPositionError);
    expect(fixes).toEqual([18]);
    expect(errors).toEqual(["denied", "timeout"]);
    stop();
    expect(clearWatch).toHaveBeenCalledWith(7);
  });

  it("says when the browser can't share a location", () => {
    const errors: LocationError[] = [];
    watchLocation(
      () => undefined,
      (e) => errors.push(e),
      undefined,
    )();
    expect(errors[0].problem).toBe("unsupported");
  });
});

describe("F84: the projector's QR", () => {
  it("reads a valid lecture code from the address and ignores anything else", async () => {
    const { codeFromAddress, checkInLink } = await import("./checkin");
    expect(codeFromAddress("?code=k7mq2x")).toBe("K7MQ2X");
    expect(codeFromAddress("?code=K7M-Q2X")).toBe("K7MQ2X");
    expect(codeFromAddress("?code=K7MQ")).toBe("");
    expect(codeFromAddress("?code=K7MQ2O")).toBe("");
    expect(codeFromAddress("")).toBe("");
    expect(checkInLink("https://classquiz.test", "K7MQ2X")).toBe(
      "https://classquiz.test/?code=K7MQ2X",
    );
  });
});
