import { expect, type APIRequestContext } from "@playwright/test";

/**
 * Setup through the real API (via Vite's /api proxy). Tokens stay in memory and are never logged.
 * Uses the backend's dev-only POST /dev/test-login.
 */
export type Venue = {
  id: string;
  name: string;
  area: { type: "Polygon"; coordinates: number[][][] };
};
export type Course = { id: string; code: string; title: string };

export const env = {
  lecturer: process.env.E2E_LECTURER_EMAIL ?? "lecturer@classquiz.local",
  course: process.env.E2E_COURSE_CODE ?? "DEV101",
  venue: process.env.E2E_VENUE_NAME ?? "",
  /** Two linked students on the course register: the first checks in inside the room, the second outside. */
  students: (process.env.E2E_STUDENTS ?? "F3-TEST-1,B8-TEST-2").split(",").map((s) => s.trim()),
};

/** Signs in through the dev route. With a browser context's request, the refresh cookie lands in that context. */
export async function devLogin(
  request: APIRequestContext,
  body: { role: "LECTURER" | "ADMIN"; email: string } | { role: "STUDENT"; indexNumber: string },
): Promise<string> {
  const res = await request.post("/api/dev/test-login", { data: body });
  expect(
    res.status(),
    "POST /api/dev/test-login failed: is the backend running with the dev profile, and does the user exist?",
  ).toBe(200);
  return ((await res.json()) as { token: string }).token;
}

export class Api {
  constructor(
    private readonly request: APIRequestContext,
    private readonly token: string,
  ) {}

  private headers() {
    return { Authorization: `Bearer ${this.token}` };
  }

  async get<T>(path: string): Promise<T> {
    const res = await this.request.get(`/api${path}`, { headers: this.headers() });
    expect(res.status(), `GET ${path}`).toBe(200);
    return (await res.json()) as T;
  }

  async post<T>(path: string, data?: unknown, status = [200, 201]): Promise<T> {
    const res = await this.request.post(`/api${path}`, { headers: this.headers(), data });
    expect(status, `POST ${path} returned ${res.status()}`).toContain(res.status());
    const text = await res.text();
    return (text ? JSON.parse(text) : undefined) as T;
  }
}

/** A point inside the venue (the ring's vertex average) and one about 5 km north of it. */
export function points(venue: Venue) {
  const ring = venue.area.coordinates[0].slice(0, -1);
  const lng = ring.reduce((s, p) => s + p[0], 0) / ring.length;
  const lat = ring.reduce((s, p) => s + p[1], 0) / ring.length;
  return {
    inside: { latitude: lat, longitude: lng },
    outside: { latitude: lat + 0.05, longitude: lng },
  };
}

/** A ready quiz with randomise on: lap 1 has three questions, lap 2 two. Answer A is always correct. */
export function quizInput(courseId: string, title: string) {
  const q = (lap: number, n: number) => ({
    lap,
    topic: `E2E topic ${lap}`,
    text: `E2E lap ${lap} question ${n}: which option is right?`,
    options: [
      `Right ${lap}.${n}`,
      `Wrong ${lap}.${n} b`,
      `Wrong ${lap}.${n} c`,
      `Wrong ${lap}.${n} d`,
    ],
    correct: "A",
    seconds: 30,
  });
  return {
    courseId,
    title,
    status: "ready",
    randomise: true,
    defaultSeconds: 30,
    laps: [{ lap: 1 }, { lap: 2 }],
    questions: [q(1, 1), q(1, 2), q(1, 3), q(2, 1), q(2, 2)],
  };
}
