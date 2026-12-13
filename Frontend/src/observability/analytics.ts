import type { Metric } from "web-vitals";
import { apiBase, tokenStore } from "../api/client";
import { endpoints } from "../api/endpoints";
import { studentTokens } from "../api/student";
import type {
  AnalyticsSettings,
  User,
  AnalyticsBatch,
  AnalyticsDevice,
  AnalyticsEvent,
  AnalyticsEventName,
} from "../api/types";

/**
 * F61: pseudonymous usage events (B41). Events wait in memory only (never localStorage) and go out in small
 * batches: at most every 10 s, and when the page is hidden. Nothing is sent until the signed-in user's
 * "Share usage data" setting is known and on, and nothing is kept while offline. Only the contract's fields:
 * no names, index numbers, locations, answers or free text; the OS and browser are reduced to family + major version.
 */

export const FLUSH_MS = 10_000;
export const MAX_QUEUE = 50;
const TOKEN = /^[a-z0-9_./-]{1,60}$/;

type Fields = {
  screen?: string;
  code?: string;
  durationMs?: number;
  courseId?: string;
  lectureSessionId?: string;
};

type Transport = (body: string, token: string | null) => void;

let sharing: boolean | null = null;
let queue: AnalyticsEvent[] = [];
let timer: ReturnType<typeof setTimeout> | null = null;
let sessionId = randomId();

const defaultTransport: Transport = (body, token) => {
  const headers: Record<string, string> = { "Content-Type": "application/json" };
  if (token) headers.Authorization = `Bearer ${token}`;
  // keepalive lets the request finish while the page is closing (sendBeacon can't carry the bearer token)
  void fetch(`${apiBase()}${endpoints.analyticsEvents}`, {
    method: "POST",
    body,
    headers,
    keepalive: true,
    credentials: "include",
  }).catch(() => undefined);
};
let transport: Transport = defaultTransport;

function randomId(): string {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

/** A value fit for `screen` or `code`, or undefined (anything else is never sent). */
export function token(value: string | null | undefined): string | undefined {
  if (!value) return undefined;
  const clean = value.toLowerCase();
  return TOKEN.test(clean) ? clean : undefined;
}

/** The current page as a screen name, with ids replaced, e.g. "/lecturer/courses/12" → "lecturer/courses/id". */
export function screenOf(pathname: string): string {
  const parts = pathname
    .split("/")
    .filter(Boolean)
    .map((part) => (/\d/.test(part) ? "id" : part.toLowerCase().replace(/[^a-z0-9_-]/g, "")));
  return token(parts.join("/").slice(0, 60)) ?? "home";
}

const major = (value: string | undefined) => {
  const n = value ? Number.parseInt(value, 10) : Number.NaN;
  return Number.isFinite(n) && n >= 0 && n <= 999 ? n : null;
};

/** OS and browser family and major version only. The user-agent string itself is never sent. */
export function deviceOf(
  userAgent: string,
  installed: boolean,
  touchPoints = 0,
  width = 1024,
): AnalyticsDevice {
  const ua = userAgent;
  let os: AnalyticsDevice["os"] = "other";
  let osMajor: number | null = null;
  const android = /Android (\d+)/.exec(ua);
  const ios = /(?:iPhone|iPad|iPod).*? OS (\d+)/.exec(ua);
  if (android) [os, osMajor] = ["android", major(android[1])];
  else if (ios) [os, osMajor] = ["ios", major(ios[1])];
  else if (/CrOS/.test(ua)) os = "chromeos";
  else if (/Windows NT/.test(ua)) os = "windows";
  else if (/Mac OS X (\d+)/.test(ua))
    // an iPad asking for the desktop site says "Macintosh"; touch gives it away
    [os, osMajor] =
      touchPoints > 1 ? ["ios", null] : ["macos", major(/Mac OS X (\d+)/.exec(ua)?.[1])];
  else if (/Linux/.test(ua)) os = "linux";

  let browser: AnalyticsDevice["browser"] = "other";
  let browserMajor: number | null = null;
  const pick = (name: AnalyticsDevice["browser"], match: RegExpExecArray | null) => {
    if (browser === "other" && match) [browser, browserMajor] = [name, major(match[1])];
  };
  pick("samsung", /SamsungBrowser\/(\d+)/.exec(ua));
  pick("edge", /Edg(?:A|iOS)?\/(\d+)/.exec(ua));
  pick("opera", /(?:OPR|OPT)\/(\d+)/.exec(ua));
  pick("firefox", /(?:Firefox|FxiOS)\/(\d+)/.exec(ua));
  pick("chrome", /(?:Chrome|CriOS)\/(\d+)/.exec(ua));
  pick("safari", /Version\/(\d+).*Safari/.exec(ua));

  const tablet =
    /iPad|Tablet/.test(ua) ||
    (os === "ios" && touchPoints > 1 && !/iPhone/.test(ua)) ||
    (os === "android" && !/Mobile/.test(ua));
  const phone = !tablet && (/Mobi|iPhone/.test(ua) || (touchPoints > 0 && width < 600));
  return {
    class: tablet ? "tablet" : phone ? "phone" : "desktop",
    os,
    osMajor,
    browser,
    browserMajor,
    installed,
  };
}

function currentDevice(): AnalyticsDevice {
  if (typeof window === "undefined") return deviceOf(navigator.userAgent ?? "", false);
  const installed =
    typeof window.matchMedia === "function" &&
    window.matchMedia("(display-mode: standalone)").matches;
  return deviceOf(navigator.userAgent, installed, navigator.maxTouchPoints ?? 0, window.innerWidth);
}

const appVersion = () =>
  token(String(import.meta.env.VITE_APP_VERSION ?? "web").replace(/[^A-Za-z0-9._-]/g, "")) ?? "web";

/**
 * The signed-in user's "Share usage data" setting. `null` (unknown, or signed out) sends nothing; turning it off
 * drops anything waiting.
 */
export function setUsageSharing(on: boolean | null | undefined) {
  sharing = on ?? null;
  if (sharing !== true) {
    queue = [];
    if (timer) clearTimeout(timer);
    timer = null;
  }
}

export const usageSharing = () => sharing;

/** A signed-in call: `studentRequest` for students, `request` for staff. */
export type UsageRequester = <T>(path: string, init?: RequestInit) => Promise<T>;

/**
 * Saves the "Share usage data" switch (B41). A student may also accept the current consent notice with it. The
 * app follows the stored value; turning it off drops anything waiting.
 */
export async function saveUsageSharing(
  requester: UsageRequester,
  shareUsage: boolean,
  consentVersion?: string,
): Promise<User> {
  const body: AnalyticsSettings = consentVersion ? { shareUsage, consentVersion } : { shareUsage };
  const user = await requester<User>(endpoints.analyticsSettings, {
    method: "PUT",
    body: JSON.stringify(body),
  });
  setUsageSharing(user.shareUsage !== false);
  return user;
}

/** One line under the switch. */
export const SHARE_USAGE_HINT = "Anonymous speed and error records, kept 90 days.";

/** Records one event (dropped when sharing is off or unknown, offline, or the queue is full). */
export function track(name: AnalyticsEventName, fields: Fields = {}) {
  if (sharing !== true || (typeof navigator !== "undefined" && !navigator.onLine)) return;
  if (queue.length >= MAX_QUEUE) return;
  const event: AnalyticsEvent = { name, at: new Date().toISOString() };
  const screen = token(fields.screen) ?? screenOf(globalThis.location?.pathname ?? "/");
  event.screen = screen;
  const code = token(fields.code);
  if (code) event.code = code;
  if (fields.durationMs !== undefined && Number.isFinite(fields.durationMs))
    event.durationMs = Math.min(3_600_000, Math.max(0, Math.round(fields.durationMs)));
  if (fields.courseId && /^\d{1,18}$/.test(fields.courseId)) event.courseId = fields.courseId;
  if (fields.lectureSessionId && /^\d{1,18}$/.test(fields.lectureSessionId))
    event.lectureSessionId = fields.lectureSessionId;
  queue.push(event);
  timer ??= setTimeout(flush, FLUSH_MS);
}

/** Sends what is waiting, if anything (and only while sharing is on and online). */
export function flush() {
  if (timer) clearTimeout(timer);
  timer = null;
  if (queue.length === 0 || sharing !== true || !navigator.onLine) {
    queue = [];
    return;
  }
  const batch: AnalyticsBatch = {
    sessionId,
    device: currentDevice(),
    appVersion: appVersion(),
    events: queue,
  };
  queue = [];
  transport(JSON.stringify(batch), studentTokens.get() ?? tokenStore.getCreator());
}

let started = false;

/** Once per page: sends on page hide, and reports LCP, INP and CLS once each. */
export function startAnalytics() {
  if (started || typeof window === "undefined") return;
  started = true;
  const hidden = () => {
    if (document.visibilityState === "hidden") flush();
  };
  document.addEventListener("visibilitychange", hidden);
  window.addEventListener("pagehide", flush);
  void import("web-vitals")
    .then(({ onLCP, onINP, onCLS }) => {
      const report = (name: AnalyticsEventName, scale: number) => (metric: Metric) =>
        track(name, { durationMs: metric.value * scale });
      onLCP(report("vitals.lcp", 1));
      onINP(report("vitals.inp", 1));
      // CLS has no unit: sent × 1000, as the contract says
      onCLS(report("vitals.cls", 1000));
    })
    .catch(() => undefined);
}

/** Records the error code of a failed API call (never its message). */
export function trackApiError(code: string | undefined) {
  const clean = token(code);
  if (clean) track("api.error", { code: clean });
}

/** Tests only. */
export function resetAnalyticsForTests(nextTransport?: Transport) {
  setUsageSharing(null);
  transport = nextTransport ?? defaultTransport;
  sessionId = randomId();
  started = false;
}

export const peekQueueForTests = () => [...queue];
