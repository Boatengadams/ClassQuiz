import { useEffect, useState, type FormEvent } from "react";
import {
  createCourse,
  courseErrorMessage,
  listLecturerAccounts,
  roomOf,
  setCourseLecturers,
  updateCourse,
} from "../api/courses";
import { listVenueOptions } from "../api/lecture";
import type { Course, LecturerAccount, VenueRecord } from "../api/types";
import { Button, TextInput } from "../components/Foundation";
import Modal from "../components/Modal";
import { clickAttr } from "../observability/analytics";

type Props = {
  /** The course to edit, or undefined to create one. */
  course?: Course;
  /** The admin also picks who teaches a new course (lecturers become its first lecturer themselves). */
  admin?: boolean;
  onClose: () => void;
  onSaved: (course: Course) => void;
};

/**
 * Create or edit a course: code, title, term, the content that scopes AI questions and its usual room. When the
 * admin creates one, they also tick its lecturers.
 */
export default function CourseFormDialog({ course, admin = false, onClose, onSaved }: Props) {
  const [code, setCode] = useState(course?.code ?? "");
  const [title, setTitle] = useState(course?.title ?? "");
  const [term, setTerm] = useState(course?.term ?? "");
  const [description, setDescription] = useState(course?.description ?? "");
  const [room, setRoom] = useState(roomOf(course));
  const [venues, setVenues] = useState<VenueRecord[] | null>(null);
  const [venuesFailed, setVenuesFailed] = useState(false);
  const pickLecturers = admin && !course;
  const [lecturers, setLecturers] = useState<LecturerAccount[] | null>(null);
  const [picked, setPicked] = useState<string[]>([]);
  const [saving, setSaving] = useState(false);
  /** Set when the course was created but its lecturers couldn't be saved. */
  const [created, setCreated] = useState<Course | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let alive = true;
    listVenueOptions()
      .then((list) => alive && setVenues(list))
      .catch(() => alive && setVenuesFailed(true));
    if (pickLecturers) {
      listLecturerAccounts()
        .then((list) => alive && setLecturers(list))
        .catch(() => alive && setLecturers([]));
    }
    return () => {
      alive = false;
    };
  }, [pickLecturers]);

  const tooShort = (value: string) => value.trim().length < 2;
  const invalid = tooShort(code) || tooShort(title) || tooShort(term);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (invalid) {
      setError("Enter a code, title and term of at least 2 characters each.");
      return;
    }
    setSaving(true);
    setError(null);
    const body = {
      code: code.trim(),
      title: title.trim(),
      term: term.trim(),
      description: description.trim() || undefined,
      venueId: room || null,
    };
    let saved: Course;
    try {
      saved = course ? await updateCourse(course.id, body) : await createCourse(body);
    } catch (failure) {
      setError(courseErrorMessage(failure));
      setSaving(false);
      return;
    }
    if (pickLecturers && picked.length > 0) {
      try {
        saved = await setCourseLecturers(saved.id, picked);
      } catch (failure) {
        // The course exists now; the admin can add lecturers on its page.
        setError(
          `The course was created, but its lecturers weren't saved: ${courseErrorMessage(failure)} ` +
            "Add them on the course's page.",
        );
        setSaving(false);
        setCreated(saved);
        return;
      }
    }
    onSaved(saved);
  }

  function toggle(id: string) {
    setPicked((list) => (list.includes(id) ? list.filter((x) => x !== id) : [...list, id]));
  }

  return (
    <Modal
      open
      onClose={onClose}
      title={course ? "Edit course" : "New course"}
      description="Students are added to each course's own register."
    >
      <form className="course-form" onSubmit={submit} noValidate>
        <TextInput
          label="Course code"
          value={code}
          maxLength={20}
          placeholder="BMGT 351"
          autoComplete="off"
          onChange={(event) => setCode(event.currentTarget.value)}
        />
        <TextInput
          label="Title"
          value={title}
          maxLength={200}
          placeholder="Strategic Management"
          autoComplete="off"
          onChange={(event) => setTitle(event.currentTarget.value)}
        />
        <TextInput
          label="Term"
          value={term}
          maxLength={30}
          placeholder="2026/27 Semester 1"
          autoComplete="off"
          onChange={(event) => setTerm(event.currentTarget.value)}
        />
        <label className="field">
          <span>Usual room (optional)</span>
          <select
            value={room}
            disabled={!venues}
            onChange={(event) => setRoom(event.currentTarget.value)}
          >
            <option value="">No usual room</option>
            {/* Keep the current room listed while the venues load, so it isn't cleared by accident. */}
            {!venues && course?.venueId && (
              <option value={course.venueId}>{course.venueName ?? "Current room"}</option>
            )}
            {venues?.map((v) => (
              <option key={v.id} value={v.id}>
                {v.name}
              </option>
            ))}
          </select>
          <small className="field-hint">
            {venuesFailed
              ? "Couldn't load the rooms. The current room is kept."
              : "One of the rooms the admin drew on the map. It's pre-selected when a lecture opens."}
          </small>
        </label>
        {pickLecturers && (
          <fieldset className="course-lecturer-picker">
            <legend>Lecturers (optional)</legend>
            {lecturers === null && <p className="field-hint">Loading lecturers…</p>}
            {lecturers?.length === 0 && (
              <p className="field-hint">
                No lecturer accounts yet. Invite lecturers under Invites, then add them here.
              </p>
            )}
            {lecturers?.map((l) => (
              <label key={l.id} className="course-lecturer-option">
                <input
                  type="checkbox"
                  checked={picked.includes(l.id)}
                  onChange={() => toggle(l.id)}
                />
                <span>
                  <strong>{l.name}</strong>
                  <small>{l.email}</small>
                </span>
              </label>
            ))}
          </fieldset>
        )}
        <label className="field">
          <span>Course content (optional)</span>
          <textarea
            value={description}
            maxLength={5000}
            rows={4}
            onInput={(event) => setDescription(event.currentTarget.value)}
          />
          <small className="field-hint">
            Topics and readings. AI questions are framed around this content.
          </small>
        </label>
        {error && (
          <p className="form-error" role="alert">
            {error}
          </p>
        )}
        <div className="dialog-actions">
          <Button type="button" variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          {created ? (
            <Button type="button" onClick={() => onSaved(created)}>
              Open the course
            </Button>
          ) : (
            <Button type="submit" loading={saving} {...(course ? {} : clickAttr("course.create"))}>
              {course ? "Save course" : "Create course"}
            </Button>
          )}
        </div>
      </form>
    </Modal>
  );
}
