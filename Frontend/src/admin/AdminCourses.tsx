import { useEffect, useState } from "react";
import { courseErrorMessage, lecturerNames, listCourses } from "../api/courses";
import type { Course } from "../api/types";
import { Button, EmptyState, Icon } from "../components/Foundation";
import { SkeletonList } from "../components/Skeleton";
import CourseFormDialog from "../lecturer/CourseFormDialog";
import CourseScreen from "../lecturer/CourseScreen";
import "../lecturer.css";

type Load =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; courses: Course[] };

/**
 * /admin/courses: every course. The admin creates courses, sets their usual room and who teaches them, and manages
 * each register (the same course screen lecturers use, plus a Lecturers panel). Lecturers can create courses too.
 */
export default function AdminCourses({
  courseId,
  onOpen,
  onBack,
}: {
  courseId: string | null;
  onOpen: (id: string) => void;
  onBack: () => void;
}) {
  if (courseId) return <CourseScreen key={courseId} courseId={courseId} onBack={onBack} admin />;
  return <CourseList onOpen={onOpen} />;
}

function CourseList({ onOpen }: { onOpen: (id: string) => void }) {
  const [load, setLoad] = useState<Load>({ state: "loading" });
  const [filter, setFilter] = useState("");
  const [creating, setCreating] = useState(false);

  function refresh() {
    setLoad({ state: "loading" });
    listCourses()
      .then((courses) => setLoad({ state: "ready", courses }))
      .catch((error: unknown) => setLoad({ state: "error", message: courseErrorMessage(error) }));
  }

  useEffect(refresh, []);

  const needle = filter.trim().toLowerCase();
  const shown =
    load.state === "ready"
      ? load.courses.filter((course) =>
          [
            course.code,
            course.title,
            course.term,
            lecturerNames(course),
            course.venueName ?? "",
          ].some((text) => text.toLowerCase().includes(needle)),
        )
      : [];

  return (
    <div className="admin-page">
      <header className="admin-page__head admin-page__head--action">
        <div>
          <h1>Courses</h1>
          <p>
            Create a course, give it a usual room and its lecturers, then open it to import the
            student register. Lecturers can create their own courses too.
          </p>
        </div>
        <Button onClick={() => setCreating(true)}>New course</Button>
      </header>
      {creating && (
        <CourseFormDialog
          admin
          onClose={() => setCreating(false)}
          onSaved={(course) => {
            setCreating(false);
            onOpen(course.id);
          }}
        />
      )}

      {load.state === "loading" && <SkeletonList rows={4} label="Loading courses" />}
      {load.state === "error" && (
        <EmptyState
          icon="warning"
          title="Couldn't load the courses"
          description={load.message}
          action={
            <Button variant="secondary" onClick={refresh}>
              <Icon name="refresh" size={18} /> Try again
            </Button>
          }
        />
      )}
      {load.state === "ready" && load.courses.length === 0 && (
        <EmptyState
          icon="inbox"
          title="No courses yet"
          description="Create the first course, or invite lecturers under Invites so they can create theirs."
          action={<Button onClick={() => setCreating(true)}>New course</Button>}
        />
      )}
      {load.state === "ready" && load.courses.length > 0 && (
        <>
          <label className="field admin-filter">
            <span>Filter by code, title, term, lecturer or room</span>
            <input value={filter} onInput={(event) => setFilter(event.currentTarget.value)} />
          </label>
          {shown.length === 0 ? (
            <p className="admin-muted">No course matches “{filter.trim()}”.</p>
          ) : (
            <ul className="course-list">
              {shown.map((course) => (
                <li key={course.id}>
                  <button className="course-card" onClick={() => onOpen(course.id)}>
                    <span className="course-code">{course.code}</span>
                    <span className="course-card-title">{course.title}</span>
                    <span className="course-card-meta">
                      <span>
                        {course.term} · {lecturerNames(course)}
                        {course.venueName ? ` · ${course.venueName}` : ""}
                      </span>
                      <span className="numeric">
                        {course.studentCount} {course.studentCount === 1 ? "student" : "students"}
                      </span>
                    </span>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </>
      )}
    </div>
  );
}
