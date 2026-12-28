import { createCipheriv, randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { LapBundle, LapBundles, LapKey, ServedLap, ServedQuestion } from "./types";

// who is signed in, and the server's answers, are under the test's control
const signedIn = { id: "7" as string | null };
const requests: string[] = [];
let bundlesReply: () => Promise<LapBundles> = () => Promise.reject(new Error("unset"));

vi.mock("./student", () => ({
  studentTokens: { studentId: () => signedIn.id },
  studentRequest: (path: string) => {
    requests.push(path);
    return bundlesReply();
  },
}));

const getLap = vi.fn<(runId: string, lap: number) => Promise<ServedLap>>();
const getLapKey = vi.fn<(runId: string, lap: number) => Promise<LapKey>>();
vi.mock("./play", () => ({
  getLap: (runId: string, lap: number) => getLap(runId, lap),
  getLapKey: (runId: string, lap: number) => getLapKey(runId, lap),
}));

const {
  OWNER_CHECK_MS,
  bundleFor,
  dropBundles,
  heldRuns,
  keepBundles,
  loadServedLap,
  openBundle,
  preloadBundles,
} = await import("./lapBundle");

const b64url = (bytes: Uint8Array) => Buffer.from(bytes).toString("base64url");

const questions: ServedQuestion[] = [
  {
    id: "31",
    number: 1,
    topic: "Pricing",
    text: "Raise or hold?",
    options: ["Raise", "Cut", "Hold", "Exit"],
    seconds: 30,
  },
  {
    id: "29",
    number: 2,
    topic: null,
    text: "Who pays?",
    options: ["A", "B", "C", "D"],
    seconds: 20,
  },
];

/** Locks like the server: AES-256-GCM, 12-byte IV, the 16-byte tag after the ciphertext, all base64url. */
function lock(
  lap: number,
  plain: unknown,
  key: Uint8Array = randomBytes(32),
): { bundle: LapBundle; key: string } {
  const iv = randomBytes(12);
  const cipher = createCipheriv("aes-256-gcm", key, iv);
  const data = Buffer.concat([
    cipher.update(JSON.stringify(plain), "utf8"),
    cipher.final(),
    cipher.getAuthTag(),
  ]);
  return { bundle: { lap, iv: b64url(iv), data: b64url(data) }, key: b64url(key) };
}

const lapKey = (key: string, over: Partial<LapKey> = {}): LapKey => ({
  lap: 1,
  key,
  servedAt: "2026-12-28T10:00:00.000Z",
  answeredQuestionIds: [],
  ...over,
});

beforeEach(() => {
  signedIn.id = "7";
  requests.length = 0;
  getLap.mockReset();
  getLapKey.mockReset();
  dropBundles();
});

afterEach(() => {
  vi.useRealTimers();
  dropBundles();
});

describe("openBundle", () => {
  it("opens a bundle locked the way the server locks it", async () => {
    const { bundle, key } = lock(1, questions);
    await expect(openBundle(bundle, key)).resolves.toEqual(questions);
  });

  it("refuses the wrong key, and a bundle changed in transit", async () => {
    const { bundle } = lock(1, questions);
    await expect(openBundle(bundle, b64url(randomBytes(32)))).rejects.toThrow();
    const { bundle: other, key } = lock(1, questions);
    const bytes = Buffer.from(other.data, "base64url");
    bytes[0] ^= 1;
    await expect(openBundle({ ...other, data: b64url(bytes) }, key)).rejects.toThrow();
  });
});

describe("loadServedLap", () => {
  it("opens the held bundle with the lap's key, without fetching the lap", async () => {
    const { bundle, key } = lock(1, questions);
    keepBundles({ runId: "9", laps: [bundle] }, "7");
    getLapKey.mockResolvedValue(lapKey(key, { answeredQuestionIds: ["31"] }));
    const lap = await loadServedLap("9", 1);
    expect(lap).toEqual({
      lap: 1,
      servedAt: "2026-12-28T10:00:00.000Z",
      questions,
      answeredQuestionIds: ["31"],
    });
    expect(getLapKey).toHaveBeenCalledWith("9", 1);
    expect(getLap).not.toHaveBeenCalled();
  });

  it("fetches the lap when its key doesn't open the bundle, and forgets that bundle", async () => {
    const { bundle } = lock(1, questions);
    keepBundles({ runId: "9", laps: [bundle] }, "7");
    getLapKey.mockResolvedValue(lapKey(b64url(randomBytes(32))));
    const fetched: ServedLap = { lap: 1, servedAt: "t", questions: [], answeredQuestionIds: [] };
    getLap.mockResolvedValue(fetched);
    await expect(loadServedLap("9", 1)).resolves.toBe(fetched);
    expect(bundleFor("9", 1)).toBeNull();
  });

  it("fetches the lap, and asks for no key, when nothing is held", async () => {
    const fetched: ServedLap = { lap: 2, servedAt: "t", questions: [], answeredQuestionIds: [] };
    getLap.mockResolvedValue(fetched);
    await expect(loadServedLap("9", 2)).resolves.toBe(fetched);
    expect(getLapKey).not.toHaveBeenCalled();
  });

  it("passes on the key's refusal (a lap not open yet) like the lap's", async () => {
    const { bundle } = lock(2, questions);
    keepBundles({ runId: "9", laps: [bundle] }, "7");
    getLapKey.mockRejectedValue(new Error("lap_locked"));
    await expect(loadServedLap("9", 2)).rejects.toThrow("lap_locked");
    expect(getLap).not.toHaveBeenCalled();
  });
});

describe("dropping", () => {
  it("drops one run, or all", () => {
    keepBundles({ runId: "9", laps: [lock(1, questions).bundle] }, "7");
    keepBundles({ runId: "10", laps: [lock(1, questions).bundle] }, "7");
    dropBundles("9");
    expect(bundleFor("9", 1)).toBeNull();
    expect(bundleFor("10", 1)).not.toBeNull();
    dropBundles();
    expect(heldRuns()).toBe(0);
  });

  it("drops everything on sign-out, and another student's bundles when someone else signs in", () => {
    keepBundles({ runId: "9", laps: [lock(1, questions).bundle] }, "7");
    signedIn.id = "8";
    expect(bundleFor("9", 1)).toBeNull();
    expect(heldRuns()).toBe(0);
    keepBundles({ runId: "9", laps: [lock(1, questions).bundle] }, "8");
    signedIn.id = null;
    expect(bundleFor("9", 1)).toBeNull();
    expect(heldRuns()).toBe(0);
  });

  it("notices a sign-out within a few seconds even when nothing reads the bundles", () => {
    vi.useFakeTimers();
    keepBundles({ runId: "9", laps: [lock(1, questions).bundle] }, "7");
    signedIn.id = null;
    expect(heldRuns()).toBe(1);
    vi.advanceTimersByTime(OWNER_CHECK_MS);
    expect(heldRuns()).toBe(0);
  });

  it("never writes bundles or keys to storage", () => {
    const source = readFileSync(new URL("./lapBundle.ts", import.meta.url), "utf8");
    expect(source).not.toMatch(/localStorage|sessionStorage|indexedDB|caches\.|document\.cookie/);
  });
});

describe("preloadBundles", () => {
  it("keeps the bundles for the student who asked, with the code in the address", async () => {
    const { bundle } = lock(1, questions);
    bundlesReply = () => Promise.resolve({ runId: "9", laps: [bundle] });
    await preloadBundles("K7MQ2X");
    expect(requests).toEqual(["/checkin/bundles?code=K7MQ2X"]);
    expect(bundleFor("9", 1)).toEqual(bundle);
  });

  it("keeps nothing when the download fails, nobody is signed in, or someone else signed in meanwhile", async () => {
    bundlesReply = () => Promise.reject(new Error("no_quiz"));
    await expect(preloadBundles("K7MQ2X")).resolves.toBeUndefined();
    expect(heldRuns()).toBe(0);

    signedIn.id = null;
    await preloadBundles("K7MQ2X");
    expect(requests).toHaveLength(1);

    signedIn.id = "7";
    bundlesReply = () => {
      signedIn.id = "8";
      return Promise.resolve({ runId: "9", laps: [lock(1, questions).bundle] });
    };
    await preloadBundles("K7MQ2X");
    expect(heldRuns()).toBe(0);
  });
});
