import { useEffect, useState } from "react";
import { courseErrorMessage, listCourses, listLecturerAccounts } from "../api/courses";
import { Button, EmptyState, Icon } from "../components/Foundation";
import { SkeletonList } from "../components/Skeleton";
import {
  courseCount,
  lecturersWithCourses,
  matchesLecturer,
  type LecturerRow,
} from "./lecturerList";

type Load =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; rows: LecturerRow[] };

/**
 * /admin/lecturers: every lecturer account and the courses each one teaches. New lecturers join with an invite;
 * who teaches a course is set on the course's page.
 */
export default function AdminLecturers({
  onOpenCourse,
  onInvite,
}: {
  onOpenCourse: (id: string) => void;
  onInvite: () => void;
}) {
  const [load, setLoad] = useState<Load>({ state: "loading" });
  const [filter, setFilter] = useState("");

  function refresh() {
    setLoad({ state: "loading" });
    Promise.all([listLecturerAccounts(), listCourses()])
      .then(([lecturers, courses]) =>
        setLoad({ state: "ready", rows: lecturersWithCourses(lecturers, courses) }),
      )
      .catch((error: unknown) => setLoad({ state: "error", message: courseErrorMessage(error) }));
  }

  useEffect(refresh, []);

  const shown =
    load.state === "ready" ? load.rows.filter((row) => matchesLecturer(row, filter)) : [];

  return (
    <div className="admin-page">
      <header className="admin-page__head admin-page__head--action">
        <div>
          <h1>Lecturers{load.state === "ready" ? ` (${load.rows.length})` : ""}</h1>
          <p>
            Everyone who can sign in to the lecturer area, and the courses they teach. Invite new
            lecturers under Invites; choose who teaches a course on the course's page.
          </p>
        </div>
        <Button variant="secondary" onClick={onInvite}>
          Invite a lecturer
        </Button>
      </header>

      {load.state === "loading" && <SkeletonList rows={4} label="Loading lecturers" />}
      {load.state === "error" && (
        <EmptyState
          icon="warning"
          title="Couldn't load the lecturers"
          description={load.message}
          action={
            <Button variant="secondary" onClick={refresh}>
              <Icon name="refresh" size={18} /> Try again
            </Button>
          }
        />
      )}
      {load.state === "ready" && load.rows.length === 0 && (
        <EmptyState
          icon="inbox"
          title="No lecturers yet"
          description="Send an invite; lecturers appear here as soon as they sign up with it."
          action={<Button onClick={onInvite}>Invite a lecturer</Button>}
        />
      )}
      {load.state === "ready" && load.rows.length > 0 && (
        <>
          <label className="field admin-filter">
            <span>Filter by name, email or course</span>
            <input value={filter} onInput={(event) => setFilter(event.currentTarget.value)} />
          </label>
          {shown.length === 0 ? (
            <p className="admin-muted">No lecturer matches “{filter.trim()}”.</p>
          ) : (
            <ul className="admin-list">
              {shown.map((row) => (
                <li key={row.id} className="admin-list__item lecturer-row">
                  <div>
                    <strong>{row.name}</strong>
                    <small>
                      {row.email} · {courseCount(row.courses.length)}
                    </small>
                  </div>
                  {row.courses.length > 0 && (
                    <ul
                      className="lecturer-row__courses"
                      aria-label={`Courses ${row.name} teaches`}
                    >
                      {row.courses.map((course) => (
                        <li key={course.id}>
                          <button
                            type="button"
                            onClick={() => onOpenCourse(course.id)}
                            title={course.title}
                          >
                            {course.code}
                          </button>
                        </li>
                      ))}
                    </ul>
                  )}
                </li>
              ))}
            </ul>
          )}
        </>
      )}
    </div>
  );
}
