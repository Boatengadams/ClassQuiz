import { useEffect, useState } from "react";
import { Button, EmptyState, Icon } from "../components/Foundation";
import { SkeletonList } from "../components/Skeleton";
import {
  headcount,
  lectureErrorMessage,
  listRecentLectureSessions,
  openLectureLive,
} from "../api/lecture";
import type { LectureLive, LectureSession } from "../api/types";
import QuickMark from "../attendance/QuickMark";
import LectureRoomCard from "../lecturer/LectureRoomCard";
import "../lecturer.css";

type Load =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; sessions: LectureSession[] };

const when = (iso: string) =>
  new Date(iso).toLocaleString([], {
    day: "numeric",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
  });

/**
 * /admin/lectures: recent lectures of every course. Opening one shows its room on the map and how many students
 * checked in, were turned away or are flagged (counts only, live while the lecture runs).
 */
export default function AdminLectures() {
  const [load, setLoad] = useState<Load>({ state: "loading" });
  const [open, setOpen] = useState<LectureSession | null>(null);

  function refresh() {
    setLoad({ state: "loading" });
    listRecentLectureSessions()
      .then((page) => setLoad({ state: "ready", sessions: page.items }))
      .catch((error: unknown) => setLoad({ state: "error", message: lectureErrorMessage(error) }));
  }

  useEffect(refresh, []);

  if (open) return <LectureDetail key={open.id} session={open} onBack={() => setOpen(null)} />;

  return (
    <div className="admin-page">
      <header className="admin-page__head">
        <h1>Lecture history</h1>
        <p>
          Recent lectures of every course. Open one to see its room on the map and its check-in
          counts.
        </p>
      </header>
      {load.state === "loading" && <SkeletonList rows={4} label="Loading lectures" />}
      {load.state === "error" && (
        <EmptyState
          icon="warning"
          title="Couldn't load the lectures"
          description={load.message}
          action={
            <Button variant="secondary" onClick={refresh}>
              <Icon name="refresh" size={18} /> Try again
            </Button>
          }
        />
      )}
      {load.state === "ready" && load.sessions.length === 0 && (
        <EmptyState
          icon="inbox"
          title="No lectures yet"
          description="Lectures appear here once a lecturer opens check-in."
          action={null}
        />
      )}
      {load.state === "ready" && load.sessions.length > 0 && (
        <ul className="course-list">
          {load.sessions.map((s) => (
            <li key={s.id}>
              <button className="course-card" onClick={() => setOpen(s)}>
                <span className="course-code">{s.courseCode}</span>
                <span className="course-card-title">{s.courseTitle}</span>
                <span className="course-card-meta">
                  <span>
                    {when(s.opensAt)} · {s.venueName}
                    {s.status === "open" ? " · check-in open" : ""}
                  </span>
                  <span className="numeric">
                    {headcount(s).text} in{s.flagged > 0 ? ` · ${s.flagged} flagged` : ""}
                  </span>
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

function LectureDetail({ session, onBack }: { session: LectureSession; onBack: () => void }) {
  const [live, setLive] = useState<LectureLive | null>(null);
  const [problem, setProblem] = useState("");

  // one snapshot for a finished lecture, updates while it runs
  useEffect(() => {
    const stream = openLectureLive(session.id, {
      onSnapshot: setLive,
      onFatal: (error) => setProblem(lectureErrorMessage(error)),
    });
    return () => stream.close();
  }, [session.id]);

  return (
    <div className="admin-page admin-lecture">
      <button type="button" className="course-back" onClick={onBack}>
        <span aria-hidden="true">‹</span> All lectures
      </button>
      <header className="admin-page__head">
        <h1>
          {session.courseCode} · {session.courseTitle}
        </h1>
        <p>
          {when(session.opensAt)} · code {session.code} ·{" "}
          {(live?.status ?? session.status) === "open" ? "check-in open" : "check-in closed"}
        </p>
      </header>
      {problem && (
        <p className="room-card__problem" role="alert">
          {problem}
        </p>
      )}
      <LectureRoomCard venueId={session.venueId} venueName={session.venueName} live={live} />
      <QuickMark lectureSessionId={session.id} />
    </div>
  );
}
