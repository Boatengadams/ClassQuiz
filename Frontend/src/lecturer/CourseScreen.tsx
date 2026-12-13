import { useEffect, useState } from "react";
import { courseErrorMessage, deleteCourse, getCourse, lecturerNames } from "../api/courses";
import type { Course } from "../api/types";
import { Button, EmptyState, Icon, OfflineBanner } from "../components/Foundation";
import Modal from "../components/Modal";
import { Skeleton } from "../components/Skeleton";
import CourseFormDialog from "./CourseFormDialog";
import CourseLecturersPanel from "./CourseLecturersPanel";
import { useOnline } from "./CourseOnline";
import RegisterPanel from "./RegisterPanel";

type Load =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; course: Course };

/** One course: its details, its student register and, for the admin, who teaches it. */
export default function CourseScreen({
  courseId,
  onBack,
  admin = false,
  assistant = false,
}: {
  courseId: string;
  onBack: () => void;
  /** The admin portal also shows the Lecturers panel. */
  admin?: boolean;
  /** F66: a teaching assistant can't edit or delete the course. */
  assistant?: boolean;
}) {
  const [load, setLoad] = useState<Load>({ state: "loading" });
  const [editing, setEditing] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [deleteError, setDeleteError] = useState<string | null>(null);
  const online = useOnline();

  function refresh() {
    setLoad({ state: "loading" });
    getCourse(courseId)
      .then((course) => setLoad({ state: "ready", course }))
      .catch((error: unknown) => setLoad({ state: "error", message: courseErrorMessage(error) }));
  }

  useEffect(refresh, [courseId]);

  async function remove() {
    setDeleting(true);
    setDeleteError(null);
    try {
      await deleteCourse(courseId);
      onBack();
    } catch (error) {
      setDeleteError(courseErrorMessage(error));
      setDeleting(false);
    }
  }

  const back = (
    <button className="course-back" onClick={onBack}>
      <span aria-hidden="true">‹</span> All courses
    </button>
  );

  if (load.state === "loading") {
    return (
      <div className="course-screen" aria-busy="true">
        {back}
        <div className="course-heading-skeleton" role="status" aria-label="Loading course">
          <Skeleton width={96} />
          <Skeleton width="55%" height={32} variant="block" />
          <Skeleton width={160} />
        </div>
      </div>
    );
  }

  if (load.state === "error") {
    return (
      <div className="course-screen">
        {back}
        <EmptyState
          icon="warning"
          title="Couldn't open this course"
          description={load.message}
          action={
            <Button variant="secondary" onClick={refresh}>
              <Icon name="refresh" size={18} />
              Try again
            </Button>
          }
        />
      </div>
    );
  }

  const { course } = load;
  return (
    <div className="course-screen">
      {!online && <OfflineBanner />}
      {back}
      <header className="lecturer-page-heading course-heading">
        <div>
          <span className="course-code">{course.code}</span>
          <h1>{course.title}</h1>
          <p>
            {course.term} · {course.lecturers.length ? "taught by " : ""}
            {lecturerNames(course)}
          </p>
          <p className="course-room">
            <Icon name="home" size={16} />
            {course.venueName ? `Usual room: ${course.venueName}` : "No usual room set"}
          </p>
        </div>
        {!assistant && (
          <div className="course-heading-actions">
            <Button variant="secondary" onClick={() => setEditing(true)}>
              Edit course
            </Button>
            <Button
              variant="ghost"
              className="course-delete"
              onClick={() => {
                setDeleteError(null);
                setConfirmDelete(true);
              }}
            >
              Delete
            </Button>
          </div>
        )}
      </header>
      {course.description && <p className="course-description">{course.description}</p>}

      {admin && (
        <CourseLecturersPanel
          course={course}
          onSaved={(saved) => setLoad({ state: "ready", course: saved })}
        />
      )}

      <RegisterPanel
        courseId={course.id}
        onCountChange={(studentCount) =>
          setLoad({ state: "ready", course: { ...course, studentCount } })
        }
      />

      {editing && (
        <CourseFormDialog
          course={course}
          admin={admin}
          onClose={() => setEditing(false)}
          onSaved={(saved) => {
            setEditing(false);
            setLoad({ state: "ready", course: saved });
          }}
        />
      )}
      <Modal
        open={confirmDelete}
        onClose={() => setConfirmDelete(false)}
        icon={<Icon name="warning" />}
        title={`Delete ${course.code}?`}
        description={`This removes the course and its register of ${course.studentCount} students. Students' accounts are kept. A course with lecture sessions or quizzes can't be deleted.`}
        actions={
          <>
            <Button variant="secondary" onClick={() => setConfirmDelete(false)}>
              Keep course
            </Button>
            <Button variant="danger" loading={deleting} onClick={() => void remove()}>
              Delete course
            </Button>
          </>
        }
      >
        {deleteError && (
          <p className="form-error" role="alert">
            {deleteError}
          </p>
        )}
      </Modal>
    </div>
  );
}
