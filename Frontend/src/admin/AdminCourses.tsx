import { useEffect, useState } from "react";
import { courseErrorMessage, listCourses } from "../api/courses";
import type { Course } from "../api/types";
import { Button, EmptyState, Icon } from "../components/Foundation";
import { SkeletonList } from "../components/Skeleton";
import CourseScreen from "../lecturer/CourseScreen";
import "../lecturer.css";

type Load =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; courses: Course[] };

/**
 * /admin/courses: every lecturer's courses. Lecturers create their own courses; the admin opens one to manage its
 * register (the same course screen lecturers use).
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
  if (courseId) return <CourseScreen key={courseId} courseId={courseId} onBack={onBack} />;
  return <CourseList onOpen={onOpen} />;
}

function CourseList({ onOpen }: { onOpen: (id: string) => void }) {
  const [load, setLoad] = useState<Load>({ state: "loading" });
  const [filter, setFilter] = useState("");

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
          [course.code, course.title, course.term, course.lecturerName].some((text) =>
            text.toLowerCase().includes(needle),
          ),
        )
      : [];

  return (
    <div className="admin-page">
      <header className="admin-page__head">
        <h1>Courses</h1>
        <p>
          Every lecturer's courses. Lecturers create their own courses; open one to import or fix
          its student register.
        </p>
      </header>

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
          description="Courses appear here once a lecturer creates one. Invite lecturers under Invites."
          action={null}
        />
      )}
      {load.state === "ready" && load.courses.length > 0 && (
        <>
          <label className="field admin-filter">
            <span>Filter by code, title, term or lecturer</span>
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
                        {course.term} · {course.lecturerName}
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
