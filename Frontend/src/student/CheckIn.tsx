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
import Modal from "../components/Modal";
import { SignInLayout, SignInMessage } from "./SignInParts";

/** The map (and Leaflet) loads only when the student opens it. */
const RoomMap = lazy(() => import("../components/RoomMap"));

/** The room of the code typed, for the map. Lookup errors stay quiet: check-in itself explains them. */
type Room = { code: string; name: string; outline: MapPoint[] };

/** A reading older than this is taken again before sending. */
const FIX_MAX_AGE_MS = 30_000;

type Reading =
  | { state: "idle" }
  | { state: "reading" }
  /** `at` decides whether the reading is reused (0 forces a new one); `takenAt` is when it was taken. */
  | { state: "done"; fix: Fix; at: number; takenAt: number }
  | { state: "failed"; message: string };

/** What the server answered when the student is in: a fresh check-in, or one they already had. */
export type CheckedIn = { result: CheckInResult | null; checkedInAt: string | null };

/**
 * The lecturer's code, the student's index number and their location. Location is required: it is read as soon as
 * the screen opens, and Check in stays off until there is a reading. The student can open it on a map and take a
 * fresh reading. The server makes every decision (inside the room or not); this screen explains each answer.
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
  const [mapOpen, setMapOpen] = useState(false);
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
      const now = Date.now();
      setReading({ state: "done", fix, at: now, takenAt: now });
      return fix;
    } catch (error) {
      const found = checkInProblem(error);
      setReading({ state: "failed", message: found.message });
      throw error;
    }
  }

  async function refreshLocation() {
    setProblem(null);
    try {
      await locate();
    } catch {
      // the location card explains what went wrong
    }
  }

  // location is required: ask for it as soon as the screen opens
  useEffect(() => {
    void refreshLocation();
    // once per visit; Refresh location takes a new reading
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
    if (reading.state !== "done") {
      void refreshLocation();
      return;
    }
    setSending(true);
    try {
      const fix = Date.now() - reading.at < FIX_MAX_AGE_MS ? reading.fix : await locate();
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
      // a refused reading isn't reused: the next try reads again
      if (next.field === "location") setReading((r) => (r.state === "done" ? { ...r, at: 0 } : r));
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
    <SignInLayout
      offline={offline}
      action={
        <Button
          type="submit"
          form="checkin-form"
          loading={sending}
          disabled={offline || (!located && reading.state === "reading")}
        >
          {label}
        </Button>
      }
    >
      <h1 className="checkin-title">Check in to your lecture</h1>
      <p className="checkin-lead">
        Enter the code on your lecturer's screen and your index number. Check-in needs your location,
        from inside the room.
      </p>

      {problem && (
        <div className="checkin-problem">
          <SignInMessage>{problem.message}</SignInMessage>
          {problem.field === "location" && (
            <Button variant="secondary" size="sm" onClick={() => setMapOpen(true)}>
              <Icon name="location" size={18} /> Show my location and refresh
            </Button>
          )}
        </div>
      )}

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

        <LocationCard
          reading={reading}
          busy={sending}
          onOpen={() => setMapOpen(true)}
          onRetry={() => void refreshLocation()}
        />
      </form>

      <Modal
        open={mapOpen}
        onClose={() => setMapOpen(false)}
        variant="sheet"
        title="Your location"
        description={
          shownRoom
            ? `The outline is ${shownRoom.name}. The dot is your phone's reading; the circle shows how rough it is.`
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
              onClick={() => void refreshLocation()}
            >
              <Icon name="refresh" size={18} /> Refresh location
            </Button>
          </>
        }
      >
        <div className="checkin-map">
          {located ? (
            <Suspense fallback={<div className="room-map checkin-map__map is-loading" aria-hidden="true" />}>
              <RoomMap
                className="checkin-map__map"
                outline={shownRoom?.outline ?? []}
                reading={reading.fix}
                label={shownRoom ? `Map of ${shownRoom.name} with your location` : "Map of your location"}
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
              ? `${formatAccuracy(reading.fix.accuracy)} · taken at ${new Date(reading.takenAt).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit" })}. If you're in the room but it looks wrong, move near a window or the door and refresh.`
              : ""}
          </p>
        </div>
      </Modal>
    </SignInLayout>
  );
}

/** The location, required for check-in: a pin button that opens the map, or what to do when there is none. */
function LocationCard({
  reading,
  busy,
  onOpen,
  onRetry,
}: {
  reading: Reading;
  busy: boolean;
  onOpen: () => void;
  onRetry: () => void;
}) {
  if (reading.state === "done") {
    const level = accuracyLevel(reading.fix.accuracy);
    return (
      <button
        type="button"
        className={`checkin-location checkin-location--button is-${level}`}
        onClick={onOpen}
        disabled={busy}
        aria-label={`Your location, ${formatAccuracy(reading.fix.accuracy)}. Show it on the map`}
      >
        <span className="checkin-location__pin" aria-hidden="true">
          <Icon name="location" size={24} />
        </span>
        <span className="checkin-location__text">
          <strong>
            {level === "poor"
              ? "Location too rough"
              : level === "fair"
                ? "Location usable"
                : "Location found"}{" "}
            <span className="checkin-location__value">{formatAccuracy(reading.fix.accuracy)}</span>
          </strong>
          <span>
            {level === "poor"
              ? `Check-in needs ${MAX_ACCURACY_M} m or better. Open the map and refresh near a window.`
              : "Tap to see it on the map, or refresh it."}
          </span>
        </span>
        <span className="checkin-location__open" aria-hidden="true">
          ›
        </span>
      </button>
    );
  }
  if (reading.state === "failed") {
    return (
      <div className="checkin-location is-poor" role="alert">
        <span className="checkin-location__pin" aria-hidden="true">
          <Icon name="location" size={24} />
        </span>
        <span className="checkin-location__text">
          <strong>Location is required to check in</strong>
          <span>{reading.message}</span>
        </span>
        <Button type="button" variant="secondary" size="sm" onClick={onRetry} disabled={busy}>
          <Icon name="refresh" size={16} /> Try again
        </Button>
      </div>
    );
  }
  return (
    <div className="checkin-location" role="status">
      <span className="checkin-location__pin" aria-hidden="true">
        <span className="spinner" />
      </span>
      <span className="checkin-location__text">
        <strong>Finding your location…</strong>
        <span>
          Allow location when your browser asks. Only whether you're in the room, the accuracy and a rounded
          position are kept.
        </span>
      </span>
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
