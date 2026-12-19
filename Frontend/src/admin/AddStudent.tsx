import { useEffect, useId, useState, type FormEvent } from "react";
import {
  addStudent,
  addStudentError,
  validateNewStudent,
  type NewStudentErrors,
  type NewStudentTarget,
} from "../api/admin";
import type { Course, SchoolClass } from "../api/types";
import { Button, Icon, TextInput } from "../components/Foundation";
import Modal from "../components/Modal";
import { showToast } from "../components/toast";
import { clickAttr } from "../observability/analytics";

type Props = {
  open: boolean;
  courses: Course[];
  classes: SchoolClass[];
  onClose: () => void;
  onAdded: () => void;
};

/** "course:12" or "class:3" in the select; empty when nothing is picked. */
function parseTarget(value: string): NewStudentTarget | null {
  const [kind, id] = value.split(":");
  return (kind === "course" || kind === "class") && id ? { kind, id } : null;
}

/**
 * Admin → Students → Add student (F67). Adds one student to a course register or a class with the existing
 * register and class-member routes, so their rules and errors apply. The server makes the student's account.
 */
export default function AddStudent({ open, courses, classes, onClose, onAdded }: Props) {
  const formId = useId();
  const [name, setName] = useState("");
  const [indexNumber, setIndexNumber] = useState("");
  const [refId, setRefId] = useState("");
  const [target, setTarget] = useState("");
  const [errors, setErrors] = useState<NewStudentErrors>({});
  const [failure, setFailure] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!open) {
      setName("");
      setIndexNumber("");
      setRefId("");
      setTarget("");
      setErrors({});
      setFailure("");
      setBusy(false);
    }
  }, [open]);

  const manageable = classes.filter((item) => item.canManage);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    const form = { name, indexNumber, refId, target: parseTarget(target) };
    const found = validateNewStudent(form);
    setErrors(found);
    setFailure("");
    if (Object.keys(found).length || !form.target) return;
    setBusy(true);
    try {
      await addStudent(form);
      const where =
        form.target.kind === "course"
          ? courses.find((c) => c.id === form.target?.id)?.code
          : classes.find((c) => c.id === form.target?.id)?.name;
      showToast(`Added ${name.trim()}`, where ? { description: `To ${where}.` } : undefined);
      onAdded();
      onClose();
    } catch (error) {
      setFailure(addStudentError(form.target.kind, error));
    } finally {
      setBusy(false);
    }
  }

  const clear = (field: keyof NewStudentErrors) => {
    setErrors((current) => ({ ...current, [field]: undefined }));
    setFailure("");
  };

  return (
    <Modal
      open={open}
      onClose={() => {
        if (!busy) onClose();
      }}
      title="Add a student"
      description="They go on the course's register, or into the class and its courses. They then link their Google account with their index and ref number, or with a link code from you."
      actions={
        <>
          <Button variant="secondary" onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button type="submit" form={formId} loading={busy} {...clickAttr("student.add")}>
            {busy ? "Adding" : "Add student"}
          </Button>
        </>
      }
    >
      <form id={formId} className="add-student" onSubmit={(event) => void submit(event)} noValidate>
        <TextInput
          label="Name"
          autoComplete="off"
          maxLength={120}
          value={name}
          error={errors.name}
          onInput={(event) => {
            setName(event.currentTarget.value);
            clear("name");
          }}
        />
        <TextInput
          label="Index number"
          autoComplete="off"
          autoCapitalize="characters"
          spellcheck={false}
          maxLength={30}
          value={indexNumber}
          error={errors.indexNumber}
          onInput={(event) => {
            setIndexNumber(event.currentTarget.value);
            clear("indexNumber");
          }}
        />
        <TextInput
          label="Ref number"
          autoComplete="off"
          autoCapitalize="characters"
          spellcheck={false}
          maxLength={30}
          value={refId}
          error={errors.refId}
          hint="Never shown again after you save."
          onInput={(event) => {
            setRefId(event.currentTarget.value);
            clear("refId");
          }}
        />
        <label className={`field is-${errors.target ? "error" : "default"}`}>
          <span>Add to</span>
          <select
            value={target}
            aria-invalid={errors.target ? true : undefined}
            onChange={(event) => {
              setTarget(event.currentTarget.value);
              clear("target");
            }}
          >
            <option value="">Pick a course or a class</option>
            {courses.length > 0 && (
              <optgroup label="Courses">
                {courses.map((item) => (
                  <option key={item.id} value={`course:${item.id}`}>
                    {item.code} – {item.title}
                  </option>
                ))}
              </optgroup>
            )}
            {manageable.length > 0 && (
              <optgroup label="Classes">
                {manageable.map((item) => (
                  <option key={item.id} value={`class:${item.id}`}>
                    {item.name}
                  </option>
                ))}
              </optgroup>
            )}
          </select>
          {errors.target && (
            <small>
              <Icon name="warning" size={16} /> {errors.target}
            </small>
          )}
        </label>
        {courses.length === 0 && manageable.length === 0 && (
          <p className="field-hint">
            There are no courses or classes yet. Create one first, then add students to it.
          </p>
        )}
      </form>
      {failure && (
        <p className="venue-alert" role="alert">
          <Icon name="warning" size={20} /> {failure}
        </p>
      )}
    </Modal>
  );
}
