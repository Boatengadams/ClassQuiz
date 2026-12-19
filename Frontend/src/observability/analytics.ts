import type { Metric } from "web-vitals";
import { apiBase, tokenStore } from "../api/client";
import { endpoints } from "../api/endpoints";
import { studentTokens } from "../api/student";
import type {
  AnalyticsSettings,
  User,
  AnalyticsBatch,
  AnalyticsClickName,
  AnalyticsDevice,
  AnalyticsEvent,
  AnalyticsEventName,
  AnalyticsScreenName,
} from "../api/types";

/**
 * F61: pseudonymous usage events (B41). Events wait in memory only (never localStorage) and go out in small
 * batches: at most every 10 s, and when the page is hidden. Nothing is sent until the signed-in user's
 * "Share usage data" setting is known and on, and nothing is kept while offline. Only the contract's fields:
 * no names, index numbers, locations, answers or free text; the OS and browser are reduced to family + major version.
 */

export const FLUSH_MS = 10_000;
export const MAX_QUEUE = 50;
/** F70: screen views and clicks stop here, so funnel and error events still fit. */
export const LOW_PRIORITY_MAX = 40;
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
/** F70: the last screen recorded, so staying on a screen is one view. */
let lastScreen: AnalyticsScreenName | null = null;
let lastScreenAt = 0;
/** A gap this long starts a new visit (as the server counts them). */
const VISIT_GAP_MS = 30 * 60_000;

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
    lastScreen = null;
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
export const SHARE_USAGE_HINT = 
  "Anonymous records of screens, buttons, speed and errors, kept 90 days.";

/**
 * Records one event (dropped when sharing is off or unknown, offline, or the queue is full). True when it was
 * queued.
 */
export function track(name: AnalyticsEventName, fields: Fields = {}): boolean {
  if (sharing !== true || (typeof navigator !== "undefined" && !navigator.onLine)) return false;
  const low = name === "screen.view" || name === "ui.click";
  if (queue.length >= (low ? LOW_PRIORITY_MAX : MAX_QUEUE)) return false;
  const event: AnalyticsEvent = { name, at: new Date().toISOString() };
  // a click is only its button's name: no page
  if (name !== "ui.click")
    event.screen = token(fields.screen) ?? screenOf(globalThis.location?.pathname ?? "/");
  const code = token(fields.code);
  if (code) event.code = code;
  if (fields.durationMs !== undefined && Number.isFinite(fields.durationMs))
    event.durationMs = Math.min(3_600_000, Math.max(0, Math.round(fields.durationMs)));
  if (fields.courseId && /^\d{1,18}$/.test(fields.courseId)) event.courseId = fields.courseId;
  if (fields.lectureSessionId && /^\d{1,18}$/.test(fields.lectureSessionId))
    event.lectureSessionId = fields.lectureSessionId;
  queue.push(event);
  timer ??= setTimeout(flush, FLUSH_MS);
  return true;
}

/** F70: the signed-in person's screen changed. Only the contract's names: the server drops any other. */
export function trackScreen(screen: AnalyticsScreenName): void {
  if (screen === lastScreen || !track("screen.view", { screen })) return;
  lastScreen = screen;
  lastScreenAt = Date.now();
}

/** F70: back in an app that stayed open for 30 minutes or more: the open screen counts again, as a new visit. */
export function onAppVisible(): void {
  if (lastScreen === null || Date.now() - lastScreenAt < VISIT_GAP_MS) return;
  if (track("screen.view", { screen: lastScreen })) lastScreenAt = Date.now();
}

/** F70: marks a button whose use is counted. Never put it on an answer option. */
export const clickAttr = (name: AnalyticsClickName) => ({ "data-track": name });

/** F70: counts a tap on a marked button. Reads only the mark: no text, value or position. */
export function onTrackedClick(event: { target: unknown }): void {
  const target = event.target as Partial<Element> | null;
  if (typeof target?.closest !== "function") return;
  const name = token(target.closest("[data-track]")?.getAttribute("data-track"));
  if (name) track("ui.click", { code: name });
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

/** Once per page: sends on page hide, counts marked buttons, and reports LCP, INP and CLS once each. */
export function startAnalytics() {
  if (started || typeof window === "undefined") return;
  started = true;
  const visibility = () => {
    if (document.visibilityState === "hidden") flush();
    else onAppVisible();
  };
  document.addEventListener("visibilitychange", visibility);
  window.addEventListener("pagehide", flush);
  document.addEventListener("click", onTrackedClick, true);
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
