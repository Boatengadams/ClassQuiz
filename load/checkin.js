// k6 load test (B11): 500 students check in to one lecture within 120 s.
// Needs the stack running with SPRING_PROFILES_ACTIVE=prod,dev (for /api/dev/test-login) and load/seed.sql
// loaded. LOCAL/TEST STACKS ONLY. Run:  k6 run -e BASE_URL=https://localhost -e INSECURE=1 load/checkin.js
// Thresholds: p95 under 500 ms and under 1 % errors on the check-in requests; every student recorded once.
import http from "k6/http";
import { check } from "k6";
import exec from "k6/execution";
import { Counter, Rate } from "k6/metrics";

const BASE = __ENV.BASE_URL || "https://localhost";
const STUDENTS = Number(__ENV.STUDENTS || 500);
const STAFF_EMAIL = __ENV.STAFF_EMAIL || "admin@classquiz.local";
const JSON_HEADERS = { "Content-Type": "application/json" };

const checkedIn = new Counter("checkins_ok");
const recordedOnce = new Rate("recorded_once");

export const options = {
  insecureSkipTLSVerify: __ENV.INSECURE === "1",
  setupTimeout: "300s",
  scenarios: {
    checkin: {
      executor: "shared-iterations",
      vus: Number(__ENV.VUS || 50),
      iterations: STUDENTS,
      maxDuration: "120s",
    },
  },
  thresholds: {
    "http_req_duration{name:checkin}": ["p(95)<500"],
    "http_req_failed{name:checkin}": ["rate<0.01"],
    checkins_ok: [`count>=${Math.ceil(STUDENTS * 0.99)}`],
    recorded_once: ["rate==1"],
  },
};

function api(method, path, body, token, name) {
  const params = { headers: { ...JSON_HEADERS }, tags: { name } };
  if (token) params.headers.Authorization = `Bearer ${token}`;
  return http.request(method, `${BASE}/api${path}`, body === undefined ? null : JSON.stringify(body), params);
}

const index = (i) => `LOAD-${String(i + 1).padStart(4, "0")}`;

export function setup() {
  const staff = api("POST", "/dev/test-login", { role: "ADMIN", email: STAFF_EMAIL }, null, "setup");
  if (staff.status !== 200) throw new Error(`staff sign-in failed (${staff.status}): is the dev profile on?`);
  const token = staff.json("token");

  const course = (api("GET", "/courses", undefined, token, "setup").json() || []).find((c) => c.code === "LOAD999");
  const venue = (api("GET", "/venues", undefined, token, "setup").json() || []).find((v) => v.name === "Load test hall");
  if (!course || !venue) throw new Error("LOAD999 or 'Load test hall' missing: load load/seed.sql first");

  const opened = api("POST", "/lecture-sessions", { courseId: course.id, venueId: venue.id, windowMinutes: 10 },
    token, "setup");
  if (opened.status !== 201) throw new Error(`opening the lecture failed (${opened.status})`);

  // student tokens, 50 at a time (not measured: tagged "setup")
  const tokens = [];
  for (let start = 0; start < STUDENTS; start += 50) {
    const batch = [];
    for (let i = start; i < Math.min(STUDENTS, start + 50); i++) {
      batch.push(["POST", `${BASE}/api/dev/test-login`, JSON.stringify({ role: "STUDENT", indexNumber: index(i) }),
        { headers: JSON_HEADERS, tags: { name: "setup" } }]);
    }
    for (const res of http.batch(batch)) {
      if (res.status !== 200) throw new Error(`student sign-in failed (${res.status})`);
      tokens.push(res.json("token"));
    }
  }
  return { token, sessionId: opened.json("id"), code: opened.json("code"), tokens };
}

export default function (data) {
  const i = exec.scenario.iterationInTest;
  // a different point inside the hall for each student, accuracy 8–28 m
  const lat = 6.6738 + Math.random() * 0.0014;
  const lng = -1.5732 + Math.random() * 0.0014;
  const res = api("POST", "/checkin",
    { code: data.code, indexNumber: index(i), lat, lng, accuracy: 8 + Math.random() * 20 }, data.tokens[i], "checkin");
  if (check(res, { "check-in recorded (201)": (r) => r.status === 201 }, { name: "checkin" })) {
    checkedIn.add(1);
  }
}

export function teardown(data) {
  const live = api("GET", `/lecture-sessions/${data.sessionId}`, undefined, data.token, "teardown");
  const checkedInCount = live.json("checkedIn");
  console.log(`lecture ${data.code}: ${checkedInCount} of ${live.json("registerSize")} checked in`);
  // the unique (session, student) key means each student is recorded at most once; all should be in
  recordedOnce.add(checkedInCount === STUDENTS);
  api("POST", `/lecture-sessions/${data.sessionId}/close`, undefined, data.token, "teardown");
}
