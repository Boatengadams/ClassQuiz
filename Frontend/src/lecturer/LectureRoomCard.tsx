import { lazy, Suspense, useEffect, useState } from "react";
import { Card } from "../components/Foundation";
import { outlinePoints, type MapPoint } from "../api/checkin";
import { getVenueRecord, lectureErrorMessage, roomCounts } from "../api/lecture";
import type { LectureLive } from "../api/types";

/** Leaflet loads with the card, not with the lecturer area. */
const RoomMap = lazy(() => import("../components/RoomMap"));

type Outline =
  | { state: "loading" }
  | { state: "ready"; points: MapPoint[]; marginM: number }
  | { state: "failed"; message: string };

/**
 * The lecture's room on a satellite map, with how many students are in, were turned away or are flagged.
 * Counts only: student positions aren't kept, so none are drawn.
 */
export default function LectureRoomCard({
  venueId,
  venueName,
  live,
}: {
  venueId: string;
  venueName: string;
  live: Pick<LectureLive, "checkedIn" | "refused" | "flagged"> | null;
}) {
  const [outline, setOutline] = useState<Outline>({ state: "loading" });

  useEffect(() => {
    let current = true;
    setOutline({ state: "loading" });
    getVenueRecord(venueId)
      .then(
        (venue) =>
          current &&
          setOutline({ state: "ready", points: outlinePoints(venue.area), marginM: venue.marginM }),
      )
      .catch(
        (error) => current && setOutline({ state: "failed", message: lectureErrorMessage(error) }),
      );
    return () => {
      current = false;
    };
  }, [venueId]);

  const counts = roomCounts(live);

  return (
    <Card className="room-card">
      <div className="room-card__head">
        <h2>Room</h2>
        <p>{venueName}</p>
      </div>
      {outline.state === "ready" ? (
        <Suspense fallback={<div className="room-card__map is-loading" aria-hidden="true" />}>
          <RoomMap
            className="room-card__map"
            outline={outline.points}
            marginM={outline.marginM}
            label={`Map of ${venueName}`}
          />
        </Suspense>
      ) : outline.state === "loading" ? (
        <div
          className="room-card__map is-loading"
          role="status"
          aria-label="Loading the room's map"
        />
      ) : (
        <p className="room-card__problem" role="alert">
          {outline.message}
        </p>
      )}
      <ul className="room-card__counts" aria-label="Check-ins for this room">
        {counts
          ? counts.map((c) => (
              <li key={c.key} className={`is-${c.key}`} title={c.detail}>
                <strong>{c.value}</strong>
                <span>{c.label}</span>
              </li>
            ))
          : ["Checked in", "Turned away", "Flagged"].map((label) => (
              <li key={label}>
                <strong>–</strong>
                <span>{label}</span>
              </li>
            ))}
      </ul>
      <p className="room-card__note">
        Students must be inside the outline or its shaded margin. Counts only: student positions
        aren't shown.
      </p>
    </Card>
  );
}
