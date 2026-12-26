import PhoneChangeRequests from "../components/PhoneChangeRequests";
import { useEffect, useState } from "react";
import { courseErrorMessage, listCourses } from "../api/courses";
import type { Course } from "../api/types";
import { Button, EmptyState, Icon, OfflineBanner } from "../components/Foundation";
import { SkeletonList } from "../components/Skeleton";
import CourseFormDialog from "./CourseFormDialog";
import { useOnline } from "./CourseOnline";

type Load =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; courses: Course[] };

/** The lecturer's courses (an admin sees all), newest term first. */
export default function CourseListScreen({
  onOpen,
  assistant = false,
}: {
  onOpen: (courseId: string) => void;
  /** F66: a teaching assistant sees the courses they help on and can't create one. */
  assistant?: boolean;
}) {
  const [load, setLoad] = useState<Load>({ state: "loading" });
  const [creating, setCreating] = useState(false);
  const online = useOnline();

  function refresh() {
    setLoad({ state: "loading" });
    listCourses()
      .then((courses) => setLoad({ state: "ready", courses }))
      .catch((error: unknown) => setLoad({ state: "error", message: courseErrorMessage(error) }));
  }

  useEffect(refresh, []);

  return (
    <div className="course-screen">
      {!online && <OfflineBanner />}
      <header className="lecturer-page-heading">
        <div>
          <span className="screen-kicker">Courses and registers</span>
          <h1>{assistant ? "Courses you help on" : "Your courses"}</h1>
          <p>Each course keeps its own student register for attendance and quizzes.</p>
        </div>
        {!assistant && <Button onClick={() => setCreating(true)}>New course</Button>}
      </header>
      <PhoneChangeRequests />

      {load.state === "loading" && <SkeletonList rows={3} label="Loading courses" />}
      {load.state === "error" && (
        <EmptyState
          icon="warning"
          title="Couldn't load your courses"
          description={load.message}
          action={
            <Button variant="secondary" onClick={refresh}>
              <Icon name="refresh" size={18} />
              Try again
            </Button>
          }
        />
      )}
      {load.state === "ready" && load.courses.length === 0 && (
        <EmptyState
          icon="inbox"
          title={assistant ? "No courses yet" : "Add your first course"}
          description={
            assistant
              ? "Your lecturer hasn't ticked any courses for you yet."
              : "Create a course, then import its student register from a CSV file."
          }
          action={
            assistant ? undefined : <Button onClick={() => setCreating(true)}>New course</Button>
          }
        />
      )}
      {load.state === "ready" && load.courses.length > 0 && (
        <ul className="course-list">
          {load.courses.map((course) => (
            <li key={course.id}>
              <button className="course-card" onClick={() => onOpen(course.id)}>
                <span className="course-code">{course.code}</span>
                <span className="course-card-title">{course.title}</span>
                <span className="course-card-meta">
                  <span>{course.term}</span>
                  <span className="numeric">
                    {course.studentCount} {course.studentCount === 1 ? "student" : "students"}
                  </span>
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}

      {creating && (
        <CourseFormDialog
          onClose={() => setCreating(false)}
          onSaved={(course) => {
            setCreating(false);
            onOpen(course.id);
          }}
        />
      )}
    </div>
  );
}
