import { useEffect, useState } from "react";
import { Button, EmptyState } from "../../components/Foundation";
import { SkeletonList } from "../../components/Skeleton";
import { listLive } from "../../api/adminOps";
import type { LiveLectureSummary } from "../../api/types";

/**
 * F90 (B62): lectures with check-in open and quizzes still running. A snapshot: it reloads when the admin taps
 * Refresh or comes back to the tab (never on a timer).
 */
export default function AdminLive() {
  const [rows, setRows] = useState<LiveLectureSummary[] | null>(null);
  const [problem, setProblem] = useState("");
  const [at, setAt] = useState<Date | null>(null);

  const load = () =>
    listLive()
      .then((r) => {
        setRows(r);
        setAt(new Date());
        setProblem("");
      })
      .catch((error) => setProblem(error instanceof Error ? error.message : "Couldn't load."));

  useEffect(() => {
    void load();
    const onVisible = () => document.visibilityState === "visible" && void load();
    document.addEventListener("visibilitychange", onVisible);
    return () => document.removeEventListener("visibilitychange", onVisible);
  }, []);

  return (
    <div className="admin-page">
      <header className="admin-page__head admin-page__head--action">
        <div>
          <h1>Live now</h1>
          <p>
            Lectures with check-in open and quizzes still running
            {at ? ` · as of ${at.toLocaleTimeString(undefined, { timeStyle: "short" })}` : ""}.
          </p>
        </div>
        <Button variant="secondary" onClick={() => void load()}>
          Refresh
        </Button>
      </header>
      {problem && (
        <p className="field-error" role="alert">
          {problem}
        </p>
      )}
      {rows === null ? (
        <SkeletonList rows={3} label="Loading what's running" />
      ) : rows.length === 0 ? (
        <EmptyState
          icon="inbox"
          title="Nothing running"
          description="No lecture has check-in open and no quiz is running."
        />
      ) : (
        <ul className="ops-live">
          {rows.map((l) => (
            <li key={l.lectureSessionId} className="admin-card">
              <div>
                <strong>
                  {l.courseCode} · {l.courseTitle}
                </strong>
                <span>
                  {l.venueName} · {l.lecturerName}
                </span>
              </div>
              <dl>
                <div>
                  <dt>Checked in</dt>
                  <dd>
                    {l.checkedIn} / {l.registerSize}
                  </dd>
                </div>
                <div>
                  <dt>Flagged</dt>
                  <dd>{l.flagged}</dd>
                </div>
                <div>
                  <dt>Check-in</dt>
                  <dd>{l.checkInOpen ? "Open" : "Closed"}</dd>
                </div>
                {l.quiz && (
                  <div>
                    <dt>Quiz</dt>
                    <dd>
                      {l.quiz.unlockedLap === 0
                        ? "Not started"
                        : `Lap ${l.quiz.unlockedLap} of ${l.quiz.laps}`}{" "}
                      · {l.quiz.playing} playing
                    </dd>
                  </div>
                )}
              </dl>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
