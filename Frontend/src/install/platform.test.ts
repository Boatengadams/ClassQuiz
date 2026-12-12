import { describe, expect, it } from "vitest";
import { installMode } from "./platform";

describe("installMode", () => {
  it.each([
    [
      "iPhone Safari",
      {
        userAgent:
          "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 Version/17.0 Mobile/15E148 Safari/604.1",
        maxTouchPoints: 1,
      },
      "ios",
    ],
    [
      "iPadOS with Mac user agent and touch",
      {
        userAgent:
          "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15) AppleWebKit/605.1.15 Version/17.0 Safari/605.1.15",
        maxTouchPoints: 5,
      },
      "ios",
    ],
    [
      "Android Chrome",
      {
        userAgent:
          "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36",
        maxTouchPoints: 5,
        hasPromptEvent: true,
      },
      "prompt",
    ],
    [
      "Windows Chrome",
      {
        userAgent:
          "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36",
        maxTouchPoints: 0,
        hasPromptEvent: true,
      },
      "prompt",
    ],
    [
      "Linux Edge",
      {
        userAgent:
          "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36 Edg/120.0.0.0",
        maxTouchPoints: 0,
        hasPromptEvent: true,
      },
      "prompt",
    ],
    [
      "macOS Safari",
      {
        userAgent:
          "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 Version/17.0 Safari/605.1.15",
        maxTouchPoints: 0,
      },
      "safari-mac",
    ],
    [
      "Firefox",
      {
        userAgent: "Mozilla/5.0 (X11; Linux x86_64; rv:120.0) Gecko/20100101 Firefox/120.0",
        maxTouchPoints: 0,
      },
      "firefox",
    ],
    [
      "installed",
      {
        userAgent: "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0",
        maxTouchPoints: 5,
        standalone: true,
        hasPromptEvent: true,
      },
      "installed",
    ],
    ["unsupported browser", { userAgent: "UnknownBrowser/1.0", maxTouchPoints: 0 }, "unsupported"],
  ] as const)("detects %s", (_label, env, expected) => {
    expect(installMode(env)).toBe(expected);
  });
});
