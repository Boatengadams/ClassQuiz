import { clickAttr, track } from "../observability/analytics";
import { lazy, Suspense, useEffect, useRef, useState, type FormEvent, type ReactNode } from "react";
import { Button, Icon, TextInput } from "../components/Foundation";
import { ApiError } from "../api/client";
import {
  accuracyLevel,
  alreadyCheckedInAt,
  checkIn,
  checkInProblem,
  checkInVenue,
  codeFromAddress,
  normalizeCode,
  outlinePoints,
  roomLookupCode,
  validateCheckIn,
  bestFix,
  watchLocation,
  CODE_PATTERN,
  FIX_WINDOW_MS,
  LocationError,
  type CheckInFormErrors,
  type CheckInProblem,
  type MapPoint,
  type TimedFix,
} from "../api/checkin";
import type { CheckInResult } from "../api/types";
import { preloadBundles } from "../api/lapBundle";
import Modal from "../components/Modal";
import { SignInLayout, SignInMessage } from "./SignInParts";

/** The map (and Leaflet) loads only when the student opens it. */
const RoomMap = lazy(() => import("../components/RoomMap"));

/** The lecture of the code typed: looked up while the student types their index number. */
type Lookup =
  | { code: string; state: "loading" }
  | { code: string; state: "ready"; name: string; outline: MapPoint[]; marginM: number }
  | { code: string; state: "failed" };

/** How long Check in waits for a first reading after tracking restarts. */
const FIRST_FIX_WAIT_MS = 15_000;

/** `done` holds the best reading of the last 30 s (F39: tracked live while the screen is open). */
type Reading =
  | { state: "idle" }
  | { state: "reading" }
  | { state: "done"; fix: TimedFix }
  | { state: "failed"; message: string };

/** What the server answered when the student is in: a fresh check-in, or one they already had. */
export type CheckedIn = { result: CheckInResult | null; checkedInAt: string | null };

/**
 * The lecturer's code, the student's index number and their location. Location is required: it is tracked live
 * while the screen is open (the most accurate reading of the last 30 s is sent), and Check in waits for a reading.
 * The student can see it on a map and restart tracking. The server makes every decision (inside the room or not);
 * this screen explains each answer.
 */
export default function CheckIn({
  offline,
  onCheckedIn,
  onSignIn,
  corner,
  tabs,
}: {
  offline: boolean;
  onCheckedIn: (value: CheckedIn) => void;
  onSignIn: (reason: "passkey" | "expired") => void;
  /** The profile button, top right. */
  corner?: ReactNode;
  /** The bottom bar (F32). */
  tabs?: ReactNode;
}) {
  // F84: the projector's QR opens ClassQuiz with the code typed in; the address is cleaned at once
  const [code, setCode] = useState(() => codeFromAddress(window.location.search));
  useEffect(() => {
    if (new URLSearchParams(window.location.search).has("code"))
      window.history.replaceState(null, "", window.location.pathname);
  }, []);
  const [indexNumber, setIndexNumber] = useState("");
  const [errors, setErrors] = useState<CheckInFormErrors>({});
  const [reading, setReading] = useState<Reading>({ state: "idle" });
  const [problem, setProblem] = useState<CheckInProblem | null>(null);
  const [sending, setSending] = useState(false);
  const [mapOpen, setMapOpen] = useState(false);
  const codeInput = useRef<HTMLInputElement>(null);
  const [lookup, setLookup] = useState<Lookup | null>(null);
  const signInRef = useRef(onSignIn);
  signInRef.current = onSignIn;
  const lookedUp = useRef<string | null>(null);

  // a complete code finds its lecture once, while the student types the index number
  // (lookups share check-in's rate limit, so a code is looked up only once)
  useEffect(() => {
    if (offline) return;
    const next = roomLookupCode(code, lookedUp.current);
    if (!next) return;
    lookedUp.current = next;
    // F86: the quiz's locked laps download while the index is typed (best effort, never shown)
    void preloadBundles(next);
    let current = true;
    setLookup({ code: next, state: "loading" });
    checkInVenue(next)
      .then((venue) => {
        if (current)
          setLookup({
            code: next,
            state: "ready",
            name: venue.venueName,
            outline: outlinePoints(venue.area),
            marginM: venue.marginM,
          });
      })
      .catch((error: unknown) => {
        if (!current) return;
        setLookup({ code: next, state: "failed" });
        const found = checkInProblem(error);
        if (found.next === "sign-in") {
          signInRef.current(
            error instanceof ApiError && error.code === "passkey_required" ? "passkey" : "expired",
          );
        } else if (found.field === "code" || found.field === "indexNumber") {
          // an unknown or closed code, or not on this course's register: say so on the code box
          setErrors((e) => ({ ...e, code: found.message }));
        }
      });
    return () => {
      current = false;
    };
  }, [code, offline]);

  const codeComplete = CODE_PATTERN.test(normalizeCode(code));
  const current = lookup && lookup.code === normalizeCode(code) ? lookup : null;
  // the index field waits until the server has confirmed the code (its lecture was found). If the lookup itself
  // couldn't be made (network, rate limit) without refusing the code, the field shows and check-in decides.
  const askIndex =
    codeComplete && !errors.code && (current?.state === "ready" || current?.state === "failed");
  const indexBox = useRef<HTMLDivElement>(null);

  // the index number is asked for once the code is complete: move the cursor there
  useEffect(() => {
    if (askIndex) indexBox.current?.querySelector("input")?.focus();
  }, [askIndex]);
  const shownRoom = current?.state === "ready" && current.outline.length >= 3 ? current : null;

  // ── live location (F39) ──
  const fixes = useRef<TimedFix[]>([]);
  const stopTracking = useRef<() => void>(() => undefined);
  /** Check in waiting for the first reading after a restart. */
  const waiters = useRef<Array<{ ok: (fix: TimedFix) => void; fail: (error: unknown) => void }>>(
    [],
  );

  /** (Re)starts tracking from scratch: earlier readings are dropped, so a refused one is never sent again. */
  function startTracking() {
    stopTracking.current();
    fixes.current = [];
    setReading({ state: "reading" });
    stopTracking.current = watchLocation(
      (fix) => {
        const now = Date.now();
        fixes.current = [...fixes.current.filter((f) => now - f.at <= FIX_WINDOW_MS), fix];
        const best = bestFix(fixes.current, now) ?? fix;
        setReading({ state: "done", fix: best });
        const waiting = waiters.current;
        waiters.current = [];
        waiting.forEach((w) => w.ok(best));
      },
      (error) => {
        // a slow or briefly lost reading while good ones are coming in doesn't matter (only "blocked" does)
        if (error.problem !== "denied" && bestFix(fixes.current, Date.now())) return;
        setReading({ state: "failed", message: checkInProblem(error).message });
        const waiting = waiters.current;
        waiters.current = [];
        waiting.forEach((w) => w.fail(error));
        if (error.problem === "denied" || error.problem === "unsupported") stopTracking.current();
      },
    );
  }

  /** The reading to send: the best of the last 30 s, or the first one after restarting tracking. */
  function freshFix(): Promise<TimedFix> {
    const best = bestFix(fixes.current, Date.now());
    if (best) return Promise.resolve(best);
    startTracking();
    return new Promise((ok, fail) => {
      const waiter = { ok, fail };
      waiters.current.push(waiter);
      window.setTimeout(() => {
        if (!waiters.current.includes(waiter)) return;
        waiters.current = waiters.current.filter((w) => w !== waiter);
        const error = new LocationError("timeout");
        setReading({ state: "failed", message: checkInProblem(error).message });
        fail(error);
      }, FIRST_FIX_WAIT_MS);
    });
  }

  function refreshLocation() {
    setProblem(null);
    startTracking();
  }

  // location is required: track it while the screen is open, and stop when it closes
  useEffect(() => {
    startTracking();
    return () => {
      stopTracking.current();
      waiters.current = [];
    };
    // once per visit; Refresh restarts tracking
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (sending) return;
    const found = validateCheckIn({ code, indexNumber });
    setErrors(found);
    setProblem(null);
    if (Object.keys(found).length) {
      if (found.code) codeInput.current?.focus();
      return;
    }
    if (reading.state === "failed") {
      refreshLocation();
      return;
    }
    setSending(true);
    try {
      const fix = await freshFix();
      const result = await checkIn({
        code: normalizeCode(code),
        indexNumber: indexNumber.trim(),
        lat: fix.lat,
        lng: fix.lng,
        accuracy: fix.accuracy,
      });
      track("student.checkin_ok", { lectureSessionId: result.lectureSessionId });
      onCheckedIn({ result, checkedInAt: result.checkedInAt });
    } catch (error) {
      if (error instanceof ApiError) track("student.checkin_refused", { code: error.code });
      const already = alreadyCheckedInAt(error);
      if (already !== undefined) {
        onCheckedIn({ result: null, checkedInAt: already });
        return;
      }
      const next = checkInProblem(error, current?.state === "ready" ? current.name : undefined);
      if (next.next === "sign-in") {
        onSignIn(
          error instanceof ApiError && error.code === "passkey_required" ? "passkey" : "expired",
        );
        return;
      }
      // a refused reading isn't reused: tracking starts again for the next try
      if (next.field === "location" && error instanceof ApiError) startTracking();
      if (next.field === "code") setErrors({ code: next.message });
      else if (next.field === "indexNumber") setErrors({ indexNumber: next.message });
      else setProblem(next);
    } finally {
      setSending(false);
    }
  }

  const located = reading.state === "done";
  const label = sending
    ? reading.state === "reading"
      ? "Finding your location"
      : "Checking in"
    : located
      ? "Check in"
      : reading.state === "reading"
        ? "Finding your location…"
        : "Allow location to check in";

  return (
    <>
      <SignInLayout
        offline={offline}
        corner={corner}
        action={
          <Button
            type="submit"
            form="checkin-form"
            loading={sending}
            disabled={offline}
            {...clickAttr("checkin.submit")}
          >
            {label}
          </Button>
        }
      >
        <h1 className="code-only__title">Enter code to join</h1>

        {problem && (
          <div className="checkin-problem">
            <SignInMessage>{problem.message}</SignInMessage>
          </div>
        )}

        <form id="checkin-form" className="signin-form" onSubmit={submit} noValidate>
          <label className={`checkin-code ${errors.code ? "has-error" : ""}`}>
            <span className="visually-hidden">Lecture code</span>
            <input
              ref={codeInput}
              value={code}
              onInput={(e) => {
                setCode(normalizeCode(e.currentTarget.value));
                if (errors.code) setErrors((x) => ({ ...x, code: undefined }));
              }}
              inputMode="text"
              autoCapitalize="characters"
              autoComplete="off"
              autoCorrect="off"
              spellcheck={false}
              enterKeyHint="next"
              maxLength={6}
              placeholder="K7MQ2X"
              aria-invalid={errors.code ? true : undefined}
              aria-describedby={errors.code ? "checkin-code-error" : undefined}
            />
            {errors.code && (
              <small id="checkin-code-error">
                <Icon name="warning" size={16} /> {errors.code}
              </small>
            )}
          </label>

          {current && !errors.code && (
            <p className={`checkin-session is-${current.state}`} role="status">
              {current.state === "loading" ? (
                <>
                  <span className="spinner" aria-hidden="true" /> Finding your lecture…
                </>
              ) : current.state === "ready" ? (
                <>
                  <Icon name="check" size={16} /> {current.name}
                </>
              ) : null}
            </p>
          )}

          {askIndex && (
            <div ref={indexBox} className="checkin-more">
              <div className="checkin-index-row">
                <TextInput
                  label="Index number"
                  value={indexNumber}
                  onInput={(e) => setIndexNumber(e.currentTarget.value)}
                  autoComplete="off"
                  autoCapitalize="characters"
                  spellcheck={false}
                  enterKeyHint="go"
                  maxLength={30}
                  error={errors.indexNumber}
                />
                <LocationButton
                  reading={reading}
                  busy={sending}
                  onOpen={() => {
                    setMapOpen(true);
                    if (reading.state === "failed") refreshLocation();
                  }}
                />
              </div>
              {reading.state === "failed" && (
                <p className="checkin-location-help" role="alert">
                  {reading.message}
                </p>
              )}
            </div>
          )}
        </form>

        <Modal
          open={mapOpen}
          onClose={() => setMapOpen(false)}
          variant="sheet"
          title="Your location"
          description={
            shownRoom
              ? `The outline is ${shownRoom.name}; the shaded edge round it counts too. The dot is your phone's live reading; the circle shows how rough it is.`
              : "The dot is your phone's reading; the circle shows how rough it is. Type the lecture code to see the room."
          }
          actions={
            <>
              <Button variant="secondary" onClick={() => setMapOpen(false)}>
                Done
              </Button>
              <Button
                loading={reading.state === "reading"}
                disabled={offline || sending}
                onClick={refreshLocation}
              >
                <Icon name="refresh" size={18} /> Refresh location
              </Button>
            </>
          }
        >
          <div className="checkin-map">
            {located ? (
              <Suspense
                fallback={
                  <div className="room-map checkin-map__map is-loading" aria-hidden="true" />
                }
              >
                <RoomMap
                  className="checkin-map__map"
                  outline={shownRoom?.outline ?? []}
                  marginM={shownRoom?.marginM ?? 0}
                  reading={reading.fix}
                  label={
                    shownRoom
                      ? `Map of ${shownRoom.name} with your location`
                      : "Map of your location"
                  }
                />
              </Suspense>
            ) : (
              <div className="room-map checkin-map__map is-loading" role="status">
                <p>
                  {reading.state === "reading"
                    ? "Finding your location…"
                    : reading.state === "failed"
                      ? reading.message
                      : "No location yet."}
                </p>
              </div>
            )}
            <p className="checkin-map__note" aria-live="polite">
              {located
                ? `Live · best reading from ${new Date(reading.fix.at).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit" })}. If you're in the room but it looks wrong, move near a window or the door and refresh.`
                : ""}
            </p>
          </div>
        </Modal>
      </SignInLayout>
      {tabs}
    </>
  );
}

/**
 * The location, required for check-in: one round button with the location icon. A dot shows the reading's state
 * (green clear, amber usable, red too rough or failed); the button opens the map, where the student can refresh.
 * No distances are shown: the server decides whether the student is in the room.
 */
function LocationButton({
  reading,
  busy,
  onOpen,
}: {
  reading: Reading;
  busy: boolean;
  onOpen: () => void;
}) {
  const state =
    reading.state === "done"
      ? accuracyLevel(reading.fix.accuracy)
      : reading.state === "failed"
        ? "poor"
        : "reading";
  const label =
    reading.state === "done"
      ? state === "poor"
        ? "Your location isn't clear yet. Show it on the map and refresh"
        : "Your location. Show it on the map"
      : reading.state === "failed"
        ? "Location is off. Try again"
        : "Finding your location. Show the map";
  return (
    <button
      type="button"
      className={`checkin-location-button is-${state}`}
      onClick={onOpen}
      disabled={busy}
      aria-label={label}
      title={label}
    >
      {reading.state === "reading" || reading.state === "idle" ? (
        <span className="spinner" aria-hidden="true" />
      ) : (
        <Icon name="location" size={24} />
      )}
      <span className="checkin-location-button__dot" aria-hidden="true" />
    </button>
  );
}

/** In. Lap 1 opens from here once the quiz screen takes the run. */
export function CheckedInScreen({
  offline,
  courseCode,
  courseTitle,
  checkedInAt,
  hasQuiz,
  onStartQuiz,
}: {
  offline: boolean;
  courseCode?: string;
  courseTitle?: string;
  checkedInAt: string | null;
  hasQuiz: boolean;
  onStartQuiz?: () => void;
}) {
  const time = checkedInAt
    ? new Date(checkedInAt).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })
    : null;
  return (
    <SignInLayout
      offline={offline}
      action={
        hasQuiz && onStartQuiz ? (
          <Button onClick={onStartQuiz}>
            <Icon name="play" size={20} />
            Start lap 1
          </Button>
        ) : undefined
      }
    >
      <div className="signin-ready" role="status">
        <span className="signin-ready__mark" aria-hidden="true">
          <Icon name="check" size={32} />
        </span>
        <h1>Checked in</h1>
        {(courseCode || time) && (
          <dl>
            {courseCode && (
              <div>
                <dt>Course</dt>
                <dd>{courseTitle ? `${courseCode} · ${courseTitle}` : courseCode}</dd>
              </div>
            )}
            {time && (
              <div>
                <dt>Recorded at</dt>
                <dd>{time}</dd>
              </div>
            )}
          </dl>
        )}
        <p>
          {hasQuiz
            ? onStartQuiz
              ? "Your attendance is recorded. Lap 1 of the quiz is ready."
              : "Your attendance is recorded. The quiz opens on this screen."
            : "Your attendance is recorded. There's no quiz for this lecture, so you're done."}
        </p>
      </div>
    </SignInLayout>
  );
}
