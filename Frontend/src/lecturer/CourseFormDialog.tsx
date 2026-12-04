import { useState, type FormEvent } from "react";
import { createCourse, courseErrorMessage, updateCourse } from "../api/courses";
import type { Course } from "../api/types";
import { Button, TextInput } from "../components/Foundation";
import Modal from "../components/Modal";

type Props = {
  /** The course to edit, or undefined to create one. */
  course?: Course;
  onClose: () => void;
  onSaved: (course: Course) => void;
};

/** Create or edit a course: code, title, term and the content that scopes AI questions. */
export default function CourseFormDialog({ course, onClose, onSaved }: Props) {
  const [code, setCode] = useState(course?.code ?? "");
  const [title, setTitle] = useState(course?.title ?? "");
  const [term, setTerm] = useState(course?.term ?? "");
  const [description, setDescription] = useState(course?.description ?? "");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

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
    };
    try {
      onSaved(course ? await updateCourse(course.id, body) : await createCourse(body));
    } catch (failure) {
      setError(courseErrorMessage(failure));
      setSaving(false);
    }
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
          <Button type="submit" loading={saving}>
            {course ? "Save course" : "Create course"}
          </Button>
        </div>
      </form>
    </Modal>
  );
}
