// k6 load test (B31): one full hall. 500 students check in within 120 s, keep their quiz event stream open,
// and answer 2 laps × 10 questions, each question within a 10 s window; the lecturer's live stream stays open
// throughout. Needs SPRING_PROFILES_ACTIVE=prod,dev (for /api/dev/test-login) and load/seed.sql loaded.
// LOCAL DEV STACK OR THE RAILWAY STAGING ENVIRONMENT ONLY, NEVER PRODUCTION. See load/README.md.
//
//   k6 run -e BASE_URL=http://localhost:8080 load/hall.js              # full hall (500)
//   k6 run -e BASE_URL=http://localhost:8080 -e STUDENTS=50 load/hall.js   # dry run
//
// Pass (Global Constraints of the P1 plan): p95 < 500 ms on check-in, lap fetch and answer requests, no failed
// request at all, and no stream dropped before the quiz is over.
//
// Timeline (seconds after setup; CHECKIN_SECONDS, QUESTION_SLOT and HOLD_MINUTES change it):
//   0                 lecturer opens the live stream; check-ins start (spread evenly over CHECKIN_SECONDS)
//   CHECKIN+2 … +12   each student opens their play stream
//   CHECKIN+15        lap 1: students fetch it (1–4 s in), then question q's window opens 5 s + q × SLOT in
//   … + LAP_SPAN      lap 2: the lead VU unlocks it, the same again
//   END               the lead ends the quiz, releases the answers and closes the lecture: every stream ends
//                     by itself, and one that ended earlier counts as dropped
// The lecture's check-in window stays open until END, so the server's autopilot (B21) never opens a lap or ends
// the quiz on its own: the script decides when laps open.
import http from "k6/http";
import { check, sleep } from "k6";
import exec from "k6/execution";
import { Counter } from "k6/metrics";

const BASE = (__ENV.BASE_URL || "http://localhost:8080").replace(/\/$/, "");
const STUDENTS = Number(__ENV.STUDENTS || 500);
const STAFF_EMAIL = __ENV.STAFF_EMAIL || "admin@classquiz.local";
const CHECKIN_S = Number(__ENV.CHECKIN_SECONDS || 120);
const SLOT_S = Number(__ENV.QUESTION_SLOT || 12); // one question: a 10 s answer window plus a gap
const HOLD_S = Math.round(Number(__ENV.HOLD_MINUTES || 0) * 60); // keep streams open longer after lap 2
const ANSWER_WINDOW_S = 10;
const LAPS = 2;
const QUESTIONS = 10; // per lap, as in seed.sql
const LAP_LEAD_S = 5; // from a lap opening to its first question: the students fetch the lap in between

const STREAMS_AT = CHECKIN_S + 2;
const STREAM_SPREAD_S = 10;
const ANSWERS_AT = CHECKIN_S + 15;
const LAP_SPAN_S = LAP_LEAD_S + QUESTIONS * SLOT_S;
const END_AT = ANSWERS_AT + LAPS * LAP_SPAN_S + 3 + HOLD_S;
const WINDOW_MINUTES = Math.ceil(END_AT / 60) + 3; // check-in stays open past END (setup time included)
const JSON_HEADERS = { "Content-Type": "application/json" };

if (!(STUDENTS >= 1 && STUDENTS <= 500)) throw new Error("STUDENTS must be 1–500 (seed.sql has 500)");
if (SLOT_S < ANSWER_WINDOW_S) throw new Error(`QUESTION_SLOT must be at least ${ANSWER_WINDOW_S}`);
if (WINDOW_MINUTES > 60) throw new Error("the run is longer than a lecture's 60-minute window: lower HOLD_MINUTES");
const targetMatch = BASE.match(/^https?:\/\/([^/:]+)/i);
const targetHost = targetMatch ? targetMatch[1].toLowerCase() : "";
const localTarget = ["localhost", "127.0.0.1", "[::1]"].includes(targetHost);
const stagingTarget = __ENV.ALLOW_STAGING === "1" && /(^|[-.])staging([-.]|$)/i.test(targetHost);
if (!localTarget && !stagingTarget) {
  throw new Error("BASE_URL must be localhost; staging requires ALLOW_STAGING=1 and a staging hostname");
}
if (/classquiz\.up\.railway\.app$/i.test(targetHost)) throw new Error("never load-test production");

const streamsDropped = new Counter("streams_dropped");
const checkinsOk = new Counter("checkins_ok");
const lapsOk = new Counter("laps_ok");
const answersOk = new Counter("answers_ok");

export const options = {
  insecureSkipTLSVerify: __ENV.INSECURE === "1",
  setupTimeout: "300s",
  scenarios: {
    streams: {
      executor: "per-vu-iterations",
      exec: "streams",
      vus: STUDENTS + 1, // the last one is the lecturer
      iterations: 1,
      startTime: "0s",
      maxDuration: `${END_AT + 120}s`,
    },
    checkin: {
      executor: "constant-arrival-rate",
      exec: "checkin",
      rate: STUDENTS,
      timeUnit: `${CHECKIN_S}s`,
      duration: `${CHECKIN_S}s`,
      preAllocatedVUs: Math.min(STUDENTS, 100),
      startTime: "0s",
    },
    answers: {
      executor: "per-vu-iterations",
      exec: "answers",
      vus: STUDENTS,
      iterations: 1,
      startTime: `${ANSWERS_AT - 1}s`,
      maxDuration: `${END_AT - ANSWERS_AT + 90}s`,
    },
  },
  thresholds: {
    "http_req_duration{name:checkin}": ["p(95)<500"],
    "http_req_duration{name:lap}": ["p(95)<500"],
    "http_req_duration{name:answer}": ["p(95)<500"],
    http_req_failed: ["rate==0"],
    streams_dropped: ["count==0"],
  },
};

function api(method, path, body, token, name, extra = {}) {
  const params = { headers: { ...JSON_HEADERS }, tags: { name }, ...extra };
  if (token) params.headers.Authorization = `Bearer ${token}`;
  return http.request(method, `${BASE}/api${path}`, body === undefined ? null : JSON.stringify(body), params);
}

const index = (i) => `LOAD-${String(i + 1).padStart(4, "0")}`;

/** Sleeps until `seconds` after setup ended (data.t0). */
function sleepUntil(data, seconds) {
  const wait = data.t0 + seconds * 1000 - Date.now();
  if (wait > 0) sleep(wait / 1000);
}

function staffToken() {
  const res = api("POST", "/dev/test-login", { role: "ADMIN", email: STAFF_EMAIL }, null, "setup");
  if (res.status !== 200) throw new Error(`staff sign-in failed (${res.status}): is the dev profile on?`);
  return res.json("token");
}

export function setup() {
  const token = staffToken();
  const course = (api("GET", "/courses", undefined, token, "setup").json() || []).find((c) => c.code === "LOAD999");
  const venue = (api("GET", "/venues", undefined, token, "setup").json() || []).find((v) => v.name === "Load test hall");
  if (!course || !venue) throw new Error("LOAD999 or 'Load test hall' missing: load load/seed.sql first");
  const quiz = (api("GET", `/quizzes?courseId=${course.id}`, undefined, token, "setup").json() || [])
    .find((q) => q.title === "Load test quiz");
  if (!quiz) throw new Error("'Load test quiz' missing: load the B31 load/seed.sql first");

  const opened = api("POST", "/lecture-sessions",
    { courseId: course.id, venueId: venue.id, quizId: quiz.id, windowMinutes: WINDOW_MINUTES }, token, "setup");
  if (opened.status !== 201) {
    throw new Error(`opening the lecture failed (${opened.status}): run cleanup.sql + seed.sql if one is still open`);
  }
  const runId = opened.json("runId");
  if (!runId) throw new Error("the lecture has no quiz run");

  // student tokens, 50 at a time (not measured: tagged "setup"); valid 15 minutes, the run is shorter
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
  console.log(`lecture ${opened.json("code")} open for ${WINDOW_MINUTES} min, run ${runId}, ${STUDENTS} students; `
    + `quiz over about ${END_AT} s after setup`);
  return { token, sessionId: opened.json("id"), code: opened.json("code"), runId, tokens, t0: Date.now() };
}

/** Holds one SSE stream open until the server ends it; an end before END_AT, or an error, is a drop. */
function holdStream(data, query, path, token, name) {
  const ticket = api("POST", "/stream-tickets", query, token, "ticket");
  if (!check(ticket, { "stream ticket issued (201)": (r) => r.status === 201 })) {
    streamsDropped.add(1);
    return;
  }
  const res = http.get(`${BASE}/api${path}?ticket=${encodeURIComponent(ticket.json("ticket"))}`, {
    headers: { Accept: "text/event-stream" },
    tags: { name },
    responseType: "none",
    timeout: `${Math.max(3600, END_AT + 300)}s`,
  });
  const endedEarly = Date.now() < data.t0 + END_AT * 1000;
  if (res.status !== 200 || res.error_code !== 0 || endedEarly) {
    console.warn(`${name} stream dropped: status ${res.status}, error ${res.error_code}, `
      + `${Math.round((Date.now() - data.t0) / 1000)} s after setup`);
    streamsDropped.add(1);
  } else {
    streamsDropped.add(0);
  }
}

export function streams(data) {
  const i = exec.scenario.iterationInTest;
  if (i === STUDENTS) {
    holdStream(data, { stream: "lecture", id: data.sessionId }, `/lecture-sessions/${data.sessionId}/live`,
      data.token, "live");
    return;
  }
  // after this student's check-in, as the app does
  sleepUntil(data, STREAMS_AT + Math.random() * STREAM_SPREAD_S);
  holdStream(data, { stream: "play", id: data.runId }, `/quiz-runs/${data.runId}/events`, data.tokens[i], "stream");
}

export function checkin(data) {
  const i = exec.scenario.iterationInTest;
  if (i >= STUDENTS) return;
  // a different point inside the hall for each student, accuracy 8–28 m
  const lat = 6.6738 + Math.random() * 0.0014;
  const lng = -1.5732 + Math.random() * 0.0014;
  const res = api("POST", "/checkin",
    { code: data.code, indexNumber: index(i), lat, lng, accuracy: 8 + Math.random() * 20 }, data.tokens[i], "checkin");
  if (check(res, { "check-in recorded (201)": (r) => r.status === 201 })) checkinsOk.add(1);
}

export function answers(data) {
  const i = exec.scenario.iterationInTest;
  const token = data.tokens[i];
  const letters = ["A", "B", "C", "D"];
  for (let lap = 1; lap <= LAPS; lap++) {
    const lapAt = ANSWERS_AT + (lap - 1) * LAP_SPAN_S;
    if (i === 0 && lap > 1) {
      sleepUntil(data, lapAt); // the lead VU opens the lap, as the lecturer would
      const unlocked = api("POST", `/quiz-runs/${data.runId}/unlock`, { lap }, data.token, "unlock");
      check(unlocked, { "lap unlocked (200)": (r) => r.status === 200 });
    }
    sleepUntil(data, lapAt + 1 + Math.random() * 3);
    const served = api("GET", `/quiz-runs/${data.runId}/laps/${lap}`, undefined, token, "lap");
    if (!check(served, { "lap served (200)": (r) => r.status === 200 })) continue;
    lapsOk.add(1);
    const questions = served.json("questions") || [];
    if (questions.length !== QUESTIONS) console.warn(`lap ${lap} served ${questions.length} questions, not ${QUESTIONS}`);
    questions.forEach((q, n) => {
      sleepUntil(data, lapAt + LAP_LEAD_S + n * SLOT_S + Math.random() * ANSWER_WINDOW_S);
      const res = api("POST", `/quiz-runs/${data.runId}/answers`,
        { answers: [{ questionId: q.id, option: letters[Math.floor(Math.random() * 4)] }] }, token, "answer");
      if (check(res, { "answer stored (200)": (r) => r.status === 200 })) answersOk.add(1);
    });
  }
  if (i !== 0) return;
  // the lead VU ends the lecture, which ends every stream (a fresh token: HOLD_MINUTES may outlast the first)
  sleepUntil(data, END_AT);
  const staff = staffToken();
  check(api("POST", `/quiz-runs/${data.runId}/end`, undefined, staff, "control"),
    { "quiz ended (200)": (r) => r.status === 200 });
  check(api("POST", `/quiz-runs/${data.runId}/release-answers`, undefined, staff, "control"),
    { "answers released (200)": (r) => r.status === 200 });
  check(api("POST", `/lecture-sessions/${data.sessionId}/close`, undefined, staff, "control"),
    { "lecture closed": (r) => r.status === 200 || r.status === 204 });
}

export function teardown(data) {
  const staff = staffToken();
  const live = api("GET", `/lecture-sessions/${data.sessionId}`, undefined, staff, "teardown");
  console.log(`lecture ${data.code}: ${live.json("checkedIn")} of ${live.json("registerSize")} checked in, `
    + `status ${live.json("status")}; expected ${STUDENTS} check-ins, ${STUDENTS * LAPS} laps, `
    + `${STUDENTS * LAPS * QUESTIONS} answers`);
  // safety net if the lead VU never got that far: leave nothing open
  if (live.json("status") === "open") {
    api("POST", `/quiz-runs/${data.runId}/end`, undefined, staff, "teardown");
    api("POST", `/lecture-sessions/${data.sessionId}/close`, undefined, staff, "teardown");
  }
}
