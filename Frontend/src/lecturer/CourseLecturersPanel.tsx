import { useEffect, useState } from "react";
import { courseErrorMessage, listLecturerAccounts, setCourseLecturers } from "../api/courses";
import type { Course, LecturerAccount } from "../api/types";
import { Button, Card, Icon } from "../components/Foundation";
import { showToast } from "../components/toast";

/**
 * Admin only: who teaches this course. Ticking a lecturer gives them the whole course (register, quizzes, lectures,
 * reports); unticking takes it away at once. The server checks the ADMIN role again.
 */
export default function CourseLecturersPanel({
  course,
  onSaved,
}: {
  course: Course;
  onSaved: (course: Course) => void;
}) {
  const current = course.lecturers.map((l) => l.id);
  const [accounts, setAccounts] = useState<LecturerAccount[] | null>(null);
  const [loadError, setLoadError] = useState("");
  const [picked, setPicked] = useState<string[]>(current);
  const [saving, setSaving] = useState(false);
  const [message, setMessage] = useState<{ tone: "ok" | "error"; text: string } | null>(null);

  function load() {
    setLoadError("");
    setAccounts(null);
    listLecturerAccounts()
      .then(setAccounts)
      .catch((error: unknown) => setLoadError(courseErrorMessage(error)));
  }

  useEffect(load, []);

  const changed = picked.length !== current.length || picked.some((id) => !current.includes(id));

  function toggle(id: string) {
    setMessage(null);
    setPicked((list) => (list.includes(id) ? list.filter((x) => x !== id) : [...list, id]));
  }

  async function save() {
    setSaving(true);
    setMessage(null);
    try {
      const saved = await setCourseLecturers(course.id, picked);
      setPicked(saved.lecturers.map((l) => l.id));
      showToast("Lecturers saved.");
      onSaved(saved);
    } catch (error) {
      setMessage({ tone: "error", text: courseErrorMessage(error) });
    } finally {
      setSaving(false);
    }
  }

  return (
    <Card className="course-lecturers">
      <div className="course-lecturers__head">
        <div>
          <h2>Lecturers</h2>
          <p>Everyone ticked here runs this course: its register, quizzes, lectures and reports.</p>
        </div>
        <Button onClick={() => void save()} loading={saving} disabled={!changed || !accounts}>
          Save lecturers
        </Button>
      </div>
      {accounts === null && !loadError && <p className="field-hint">Loading lecturers…</p>}
      {loadError && (
        <p className="form-error" role="alert">
          {loadError}{" "}
          <button className="course-lecturers__retry" onClick={load}>
            <Icon name="refresh" size={16} /> Try again
          </button>
        </p>
      )}
      {accounts?.length === 0 && (
        <p className="field-hint">
          No lecturer accounts yet. Invite lecturers under Invites first.
        </p>
      )}
      {accounts && accounts.length > 0 && (
        <div className="course-lecturer-picker" role="group" aria-label="Lecturers of this course">
          {accounts.map((l) => (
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
        </div>
      )}
      {message && (
        <p
          className={message.tone === "ok" ? "course-lecturers__ok" : "form-error"}
          role={message.tone === "ok" ? "status" : "alert"}
        >
          {message.text}
        </p>
      )}
    </Card>
  );
}
