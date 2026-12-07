import { lazy, Suspense, useEffect, useRef, useState, type FormEvent } from "react";
import { Button, Icon, TextInput } from "../components/Foundation";
import { ApiError } from "../api/client";
import {
  accuracyLevel,
  alreadyCheckedInAt,
  checkIn,
  checkInProblem,
  checkInVenue,
  formatAccuracy,
  normalizeCode,
  outlinePoints,
  readLocation,
  roomLookupCode,
  validateCheckIn,
  MAX_ACCURACY_M,
  type CheckInFormErrors,
  type CheckInProblem,
  type Fix,
  type MapPoint,
} from "../api/checkin";
import type { CheckInResult } from "../api/types";
import { SignInLayout, SignInMessage } from "./SignInParts";

/** The map (and Leaflet) loads only once there is a room to show. */
const RoomMap = lazy(() => import("../components/RoomMap"));

/** The room of the code typed, for the map. Lookup errors stay quiet: check-in itself explains them. */
type Room = { code: string; name: string; outline: MapPoint[] };

/** A reading older than this is taken again before sending. */
const FIX_MAX_AGE_MS = 30_000;

type Reading =
  | { state: "idle" }
  | { state: "reading" }
  | { state: "done"; fix: Fix; at: number }
  | { state: "failed" };

/** What the server answered when the student is in: a fresh check-in, or one they already had. */
export type CheckedIn = { result: CheckInResult | null; checkedInAt: string | null };

/**
 * The lecturer's code, the student's index number and a fresh location. The server makes every decision; this
 * screen explains each answer and what to do next.
 */
export default function CheckIn({
  offline,
  onCheckedIn,
  onSignIn,
}: {
  offline: boolean;
  onCheckedIn: (value: CheckedIn) => void;
  onSignIn: (reason: "passkey" | "expired") => void;
}) {
  const [code, setCode] = useState("");
  const [indexNumber, setIndexNumber] = useState("");
  const [errors, setErrors] = useState<CheckInFormErrors>({});
  const [reading, setReading] = useState<Reading>({ state: "idle" });
  const [problem, setProblem] = useState<CheckInProblem | null>(null);
  const [sending, setSending] = useState(false);
  const codeInput = useRef<HTMLInputElement>(null);
  const [room, setRoom] = useState<Room | null>(null);
  const lookedUp = useRef<string | null>(null);

  // a complete code loads its room's outline once (lookups share check-in's rate limit)
  useEffect(() => {
    if (offline) return;
    const next = roomLookupCode(code, lookedUp.current);
    if (!next) return;
    lookedUp.current = next;
    let current = true;
    checkInVenue(next)
      .then((venue) => {
        if (current) setRoom({ code: next, name: venue.venueName, outline: outlinePoints(venue.area) });
      })
      .catch(() => {
        if (current) setRoom(null);
      });
    return () => {
      current = false;
    };
  }, [code, offline]);

  const shownRoom = room && room.code === normalizeCode(code) && room.outline.length >= 3 ? room : null;

  async function locate(): Promise<Fix> {
    setReading({ state: "reading" });
    try {
      const fix = await readLocation();
      setReading({ state: "done", fix, at: Date.now() });
      return fix;
    } catch (error) {
      setReading({ state: "failed" });
      throw error;
    }
  }

  async function checkLocation() {
    setProblem(null);
    try {
      await locate();
    } catch (error) {
      setProblem(checkInProblem(error));
    }
  }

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
    setSending(true);
    try {
      const fix =
        reading.state === "done" && Date.now() - reading.at < FIX_MAX_AGE_MS
          ? reading.fix
          : await locate();
      const result = await checkIn({
        code: normalizeCode(code),
        indexNumber: indexNumber.trim(),
        lat: fix.lat,
        lng: fix.lng,
        accuracy: fix.accuracy,
      });
      onCheckedIn({ result, checkedInAt: result.checkedInAt });
    } catch (error) {
      const already = alreadyCheckedInAt(error);
      if (already !== undefined) {
        onCheckedIn({ result: null, checkedInAt: already });
        return;
      }
      const next = checkInProblem(error);
      if (next.next === "sign-in") {
        onSignIn(
          error instanceof ApiError && error.code === "passkey_required" ? "passkey" : "expired",
        );
        return;
      }
      // a rough reading isn't reused: the next try reads again
      if (next.field === "location") setReading((r) => (r.state === "done" ? { ...r, at: 0 } : r));
      if (next.field === "code") setErrors({ code: next.message });
      else if (next.field === "indexNumber") setErrors({ indexNumber: next.message });
      else setProblem(next);
    } finally {
      setSending(false);
    }
  }

  const label = sending
    ? reading.state === "reading"
      ? "Finding your location"
      : "Checking in"
    : "Check in";

  return (
    <SignInLayout
      offline={offline}
      action={
        <Button type="submit" form="checkin-form" loading={sending} disabled={offline}>
          {label}
        </Button>
      }
    >
      <h1 className="checkin-title">Check in to your lecture</h1>
      <p className="checkin-lead">
        Enter the code on your lecturer's screen and your index number. We check your location once,
        when you check in.
      </p>

      {problem && <SignInMessage>{problem.message}</SignInMessage>}

      <form id="checkin-form" className="signin-form" onSubmit={submit} noValidate>
        <label className={`checkin-code ${errors.code ? "has-error" : ""}`}>
          <span>Lecture code</span>
          <input
            ref={codeInput}
            value={code}
            onInput={(e) => setCode(normalizeCode(e.currentTarget.value))}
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
          hint="The index number on your student ID."
        />

        <LocationPanel reading={reading} busy={sending} onCheck={() => void checkLocation()} />

        {shownRoom && (
          <figure className="checkin-room">
            <Suspense fallback={<div className="room-map checkin-room__map is-loading" aria-hidden="true" />}>
              <RoomMap
                className="checkin-room__map"
                outline={shownRoom.outline}
                reading={reading.state === "done" ? reading.fix : null}
                label={`Map of ${shownRoom.name}${reading.state === "done" ? " with your location" : ""}`}
              />
            </Suspense>
            <figcaption>
              <strong>{shownRoom.name}</strong>
              <span>
                {reading.state === "done"
                  ? "The dot is your phone's reading and the circle how rough it is. "
                  : "Press Check location to see where you are on it. "}
                Your lecturer's system decides when you press Check in.
              </span>
            </figcaption>
          </figure>
        )}
      </form>
    </SignInLayout>
  );
}

function LocationPanel({
  reading,
  busy,
  onCheck,
}: {
  reading: Reading;
  busy: boolean;
  onCheck: () => void;
}) {
  if (reading.state === "done") {
    const level = accuracyLevel(reading.fix.accuracy);
    return (
      <div className={`checkin-location is-${level}`} aria-live="polite">
        <span className="checkin-location__value">{formatAccuracy(reading.fix.accuracy)}</span>
        <div>
          <strong>
            {level === "poor"
              ? "Location too rough"
              : level === "fair"
                ? "Location usable"
                : "Location precise"}
          </strong>
          <p>
            {level === "poor"
              ? `Check-in needs ${MAX_ACCURACY_M} m or better. Turn on precise location or move near a window.`
              : "How close your phone's reading is. Smaller is better."}
          </p>
        </div>
        <Button type="button" variant="secondary" size="sm" onClick={onCheck} disabled={busy}>
          <Icon name="refresh" size={16} />
          Again
        </Button>
      </div>
    );
  }
  return (
    <div className="checkin-location" aria-live="polite">
      <span className="checkin-location__value" aria-hidden="true">
        {reading.state === "reading" ? <span className="spinner" /> : "± m"}
      </span>
      <div>
        <strong>{reading.state === "reading" ? "Finding your location" : "Location"}</strong>
        <p>
          {reading.state === "reading"
            ? "This takes up to 15 seconds."
            : "Your browser will ask to share your location. Only whether you're in the room, the accuracy and a rounded position are kept."}
        </p>
      </div>
      <Button
        type="button"
        variant="secondary"
        size="sm"
        onClick={onCheck}
        disabled={busy || reading.state === "reading"}
      >
        Check location
      </Button>
    </div>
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
