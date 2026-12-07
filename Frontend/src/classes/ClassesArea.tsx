import { useEffect, useState, type FormEvent } from "react";
import {
  addClassMember,
  addExistingMembers,
  assignClassCourse,
  classErrorMessage,
  classNameProblem,
  classReasonText,
  createClass,
  deleteClass,
  getClass,
  importClassMembers,
  listClasses,
  removeClassMember,
  renameClass,
  searchCandidates,
  syncText,
  unassignClassCourse,
} from "../api/classes";
import { listCourses } from "../api/courses";
import type { ClassCandidate, ClassDetail, Course, ImportReport, SchoolClass } from "../api/types";
import { Button, Card, EmptyState, Icon, TextInput } from "../components/Foundation";
import Modal from "../components/Modal";
import { SkeletonList } from "../components/Skeleton";
import RegisterImportDialog from "../lecturer/RegisterImportDialog";
import "../lecturer.css";

/**
 * Classes (F30): the list, and one class's courses and students. The same screens serve the admin portal and the
 * lecturer area; what each person may do comes from the server (`canManage`, `canSeeMembers`) and from the courses
 * they manage.
 */
export default function ClassesArea({
  classId,
  onOpen,
  onBack,
}: {
  classId: string | null;
  onOpen: (id: string) => void;
  onBack: () => void;
}) {
  if (classId) return <ClassPage key={classId} classId={classId} onBack={onBack} />;
  return <ClassList onOpen={onOpen} />;
}

type Load<T> = { state: "loading" } | { state: "error"; message: string } | { state: "ready"; value: T };

const students = (n: number) => (n === 1 ? "1 student" : `${n} students`);

// ── the list ──

function ClassList({ onOpen }: { onOpen: (id: string) => void }) {
  const [load, setLoad] = useState<Load<SchoolClass[]>>({ state: "loading" });
  const [creating, setCreating] = useState(false);
  const [filter, setFilter] = useState("");

  function refresh() {
    setLoad({ state: "loading" });
    listClasses()
      .then((value) => setLoad({ state: "ready", value }))
      .catch((error: unknown) => setLoad({ state: "error", message: classErrorMessage(error) }));
  }
  useEffect(refresh, []);

  const needle = filter.trim().toLowerCase();
  const shown =
    load.state === "ready"
      ? load.value.filter((c) =>
          [c.name, ...c.courses.map((k) => k.code)].some((t) => t.toLowerCase().includes(needle)),
        )
      : [];

  return (
    <div className="course-screen">
      <header className="lecturer-page-heading class-heading">
        <div>
          <h1>Classes</h1>
          <p>
            A class is a group of students, like CS1 or CS2. Assign its courses and its students are put on those
            courses' registers, and kept in step when you add or remove students.
          </p>
        </div>
        <Button onClick={() => setCreating(true)}>New class</Button>
      </header>
      {creating && (
        <NameDialog
          title="New class"
          onClose={() => setCreating(false)}
          onSave={async (name) => {
            const made = await createClass(name);
            setCreating(false);
            onOpen(made.id);
          }}
        />
      )}
      {load.state === "loading" && <SkeletonList rows={3} label="Loading classes" />}
      {load.state === "error" && (
        <EmptyState
          icon="warning"
          title="Couldn't load the classes"
          description={load.message}
          action={
            <Button variant="secondary" onClick={refresh}>
              <Icon name="refresh" size={18} /> Try again
            </Button>
          }
        />
      )}
      {load.state === "ready" && load.value.length === 0 && (
        <EmptyState
          icon="inbox"
          title="No classes yet"
          description="Create a class such as CS1, add its students, then assign the courses it takes."
          action={<Button onClick={() => setCreating(true)}>New class</Button>}
        />
      )}
      {load.state === "ready" && load.value.length > 0 && (
        <>
          <label className="field class-filter">
            <span>Filter by class or course</span>
            <input value={filter} onInput={(e) => setFilter(e.currentTarget.value)} />
          </label>
          {shown.length === 0 ? (
            <p className="field-hint">No class matches “{filter.trim()}”.</p>
          ) : (
            <ul className="course-list">
              {shown.map((c) => (
                <li key={c.id}>
                  <button className="course-card" onClick={() => onOpen(c.id)}>
                    <span className="course-code">{students(c.studentCount)}</span>
                    <span className="course-card-title">{c.name}</span>
                    <span className="course-card-meta">
                      <span>
                        {c.courses.length ? c.courses.map((k) => k.code).join(", ") : "No courses yet"}
                      </span>
                      <span>by {c.createdBy}</span>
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

// ── one class ──

type Confirm =
  | { kind: "member"; indexNumber: string; name: string; linked: boolean }
  | { kind: "course"; courseId: string; code: string }
  | { kind: "class" }
  | null;

function ClassPage({ classId, onBack }: { classId: string; onBack: () => void }) {
  const [load, setLoad] = useState<Load<ClassDetail>>({ state: "loading" });
  const [myCourses, setMyCourses] = useState<Course[]>([]);
  const [notice, setNotice] = useState("");
  const [problem, setProblem] = useState("");
  const [renaming, setRenaming] = useState(false);
  const [adding, setAdding] = useState(false);
  const [picking, setPicking] = useState(false);
  const [importing, setImporting] = useState(false);
  const [confirm, setConfirm] = useState<Confirm>(null);
  const [assignId, setAssignId] = useState("");
  const [busy, setBusy] = useState(false);
  const [filter, setFilter] = useState("");

  function refresh() {
    getClass(classId)
      .then((value) => setLoad({ state: "ready", value }))
      .catch((error: unknown) => setLoad({ state: "error", message: classErrorMessage(error) }));
  }
  useEffect(() => {
    refresh();
    listCourses()
      .then(setMyCourses)
      .catch(() => setMyCourses([]));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [classId]);

  const back = (
    <button className="course-back" onClick={onBack}>
      <span aria-hidden="true">‹</span> All classes
    </button>
  );

  if (load.state === "loading") {
    return (
      <div className="course-screen" aria-busy="true">
        {back}
        <SkeletonList rows={3} label="Loading the class" />
      </div>
    );
  }
  if (load.state === "error") {
    return (
      <div className="course-screen">
        {back}
        <EmptyState
          icon="warning"
          title="Couldn't open this class"
          description={load.message}
          action={
            <Button variant="secondary" onClick={refresh}>
              <Icon name="refresh" size={18} /> Try again
            </Button>
          }
        />
      </div>
    );
  }

  const c = load.value;
  const mine = new Set(myCourses.map((k) => k.id));
  const assignable = myCourses.filter((k) => !c.courses.some((x) => x.id === k.id));
  const needle = filter.trim().toLowerCase();
  const members = c.members.filter(
    (m) => !needle || m.name.toLowerCase().includes(needle) || m.indexNumber.toLowerCase().includes(needle),
  );

  async function act(work: () => Promise<string | void>) {
    setBusy(true);
    setProblem("");
    setNotice("");
    try {
      const message = await work();
      if (message) setNotice(message);
      refresh();
    } catch (error) {
      setProblem(classErrorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="course-screen">
      {back}
      <header className="lecturer-page-heading class-heading">
        <div>
          <span className="course-code">Class</span>
          <h1>{c.name}</h1>
          <p>
            {students(c.studentCount)} · created by {c.createdBy}
          </p>
        </div>
        {c.canManage && (
          <div className="course-heading-actions">
            <Button variant="secondary" onClick={() => setRenaming(true)}>
              Rename
            </Button>
            <Button variant="ghost" className="course-delete" onClick={() => setConfirm({ kind: "class" })}>
              Delete
            </Button>
          </div>
        )}
      </header>

      {(notice || problem) && (
        <p className={problem ? "form-error" : "class-notice"} role={problem ? "alert" : "status"}>
          {problem || notice}
        </p>
      )}

      <Card className="class-section">
        <div className="class-section__head">
          <div>
            <h2>Courses</h2>
            <p className="field-hint">The class's students are on each of these courses' registers.</p>
          </div>
        </div>
        {c.courses.length === 0 ? (
          <p className="field-hint">No courses yet.</p>
        ) : (
          <ul className="class-courses">
            {c.courses.map((k) => (
              <li key={k.id}>
                <span>
                  <strong>{k.code}</strong> {k.title}
                </span>
                {mine.has(k.id) && (
                  <button
                    type="button"
                    className="class-chip-remove"
                    aria-label={`Unassign ${k.code}`}
                    onClick={() => setConfirm({ kind: "course", courseId: k.id, code: k.code })}
                  >
                    <Icon name="close" size={16} />
                  </button>
                )}
              </li>
            ))}
          </ul>
        )}
        {c.canManage && assignable.length > 0 && (
          <form
            className="class-assign"
            onSubmit={(e) => {
              e.preventDefault();
              const course = assignable.find((k) => k.id === assignId);
              if (!course) return;
              void act(async () => {
                const sync = await assignClassCourse(c.id, course.id);
                setAssignId("");
                return syncText(sync, course.code);
              });
            }}
          >
            <label className="field">
              <span>Assign a course</span>
              <select value={assignId} onChange={(e) => setAssignId(e.currentTarget.value)}>
                <option value="">Choose a course…</option>
                {assignable.map((k) => (
                  <option key={k.id} value={k.id}>
                    {k.code} · {k.title} ({k.term})
                  </option>
                ))}
              </select>
            </label>
            <Button type="submit" disabled={!assignId} loading={busy}>
              Assign
            </Button>
          </form>
        )}
      </Card>

      <Card className="class-section">
        <div className="class-section__head">
          <div>
            <h2>Students</h2>
            <p className="field-hint">
              {c.canSeeMembers
                ? "Adding or removing a student here updates the registers of the class's courses."
                : "Only the class's creator, an admin and the lecturers of its courses see its students."}
            </p>
          </div>
          {c.canManage && (
            <div className="register-actions">
              <Button variant="secondary" onClick={() => setImporting(true)}>
                Import CSV
              </Button>
              <Button variant="secondary" onClick={() => setPicking(true)}>
                Add existing
              </Button>
              <Button onClick={() => setAdding(true)}>Add student</Button>
            </div>
          )}
        </div>
        {c.canSeeMembers && c.members.length === 0 && <p className="field-hint">No students yet.</p>}
        {c.canSeeMembers && c.members.length > 0 && (
          <>
            <label className="field register-search">
              <span>Search the class</span>
              <input
                value={filter}
                placeholder="Name or index number"
                onInput={(e) => setFilter(e.currentTarget.value)}
              />
            </label>
            <ul className="class-members">
              {members.map((m) => (
                <li key={m.indexNumber}>
                  <span>
                    <strong>{m.name}</strong>
                    <span className="numeric">{m.indexNumber}</span>
                  </span>
                  {m.linked && <span className="badge badge--complete">Linked</span>}
                  {c.canManage && (
                    <Button
                      variant="ghost"
                      size="sm"
                      onClick={() =>
                        setConfirm({ kind: "member", indexNumber: m.indexNumber, name: m.name, linked: m.linked })
                      }
                    >
                      Remove
                    </Button>
                  )}
                </li>
              ))}
            </ul>
          </>
        )}
      </Card>

      {renaming && (
        <NameDialog
          title="Rename the class"
          initial={c.name}
          onClose={() => setRenaming(false)}
          onSave={async (name) => {
            await renameClass(c.id, name);
            setRenaming(false);
            refresh();
          }}
        />
      )}
      {adding && (
        <AddStudentDialog
          onClose={() => setAdding(false)}
          onSave={async (body) => {
            await addClassMember(c.id, body);
            setAdding(false);
            setNotice(`${body.name} added to ${c.name} and its courses.`);
            refresh();
          }}
        />
      )}
      {picking && (
        <ExistingDialog
          classId={c.id}
          onClose={(report) => {
            setPicking(false);
            if (report) {
              setNotice(`${students(report.imported)} added.${report.skipped ? ` ${report.skipped} skipped.` : ""}`);
              refresh();
            }
          }}
        />
      )}
      {importing && (
        <RegisterImportDialog
          courseId=""
          title={`Import students into ${c.name}`}
          upload={(file) => importClassMembers(c.id, file)}
          reasonText={classReasonText}
          onClose={(imported) => {
            setImporting(false);
            if (imported) setNotice(`${students(imported)} added to ${c.name} and its courses.`);
            refresh();
          }}
        />
      )}
      {confirm && (
        <ConfirmDialog
          confirm={confirm}
          className={c.name}
          onClose={() => setConfirm(null)}
          onConfirm={async (reason) => {
            if (confirm.kind === "member") {
              await removeClassMember(c.id, confirm.indexNumber, reason);
              setNotice(`${confirm.name} removed from ${c.name} and the registers it added them to.`);
              refresh();
            } else if (confirm.kind === "course") {
              const sync = await unassignClassCourse(c.id, confirm.courseId, reason);
              setNotice(syncText(sync, confirm.code));
              refresh();
            } else {
              await deleteClass(c.id, reason);
              onBack();
            }
            setConfirm(null);
          }}
        />
      )}
    </div>
  );
}

// ── dialogs ──

function NameDialog({
  title,
  initial = "",
  onClose,
  onSave,
}: {
  title: string;
  initial?: string;
  onClose: () => void;
  onSave: (name: string) => Promise<void>;
}) {
  const [name, setName] = useState(initial);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  async function submit(e: FormEvent) {
    e.preventDefault();
    const found = classNameProblem(name);
    if (found) return setError(found);
    setBusy(true);
    try {
      await onSave(name);
    } catch (err) {
      setError(classErrorMessage(err));
      setBusy(false);
    }
  }
  return (
    <Modal open onClose={onClose} title={title}>
      <form className="course-form" onSubmit={submit} noValidate>
        <TextInput
          label="Class name"
          value={name}
          maxLength={60}
          placeholder="CS1"
          onInput={(e) => setName(e.currentTarget.value)}
          error={error || undefined}
          autoFocus
        />
        <div className="dialog-actions">
          <Button type="button" variant="secondary" onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button type="submit" loading={busy}>
            Save
          </Button>
        </div>
      </form>
    </Modal>
  );
}

function AddStudentDialog({
  onClose,
  onSave,
}: {
  onClose: () => void;
  onSave: (body: { name: string; refId: string; indexNumber: string }) => Promise<void>;
}) {
  const [form, setForm] = useState({ name: "", refId: "", indexNumber: "" });
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const set = (key: keyof typeof form) => (e: { currentTarget: HTMLInputElement }) =>
    setForm((f) => ({ ...f, [key]: e.currentTarget.value }));
  async function submit(e: FormEvent) {
    e.preventDefault();
    const body = { name: form.name.trim(), refId: form.refId.trim(), indexNumber: form.indexNumber.trim() };
    if (body.name.length < 2 || !body.refId || !body.indexNumber) {
      return setError("Fill in the name, ref ID and index number.");
    }
    setBusy(true);
    setError("");
    try {
      await onSave(body);
    } catch (err) {
      setError(classErrorMessage(err));
      setBusy(false);
    }
  }
  return (
    <Modal
      open
      onClose={onClose}
      title="Add a student"
      description="They join the class and the registers of all its courses."
    >
      <form className="course-form" onSubmit={submit} noValidate>
        <TextInput label="Name" value={form.name} maxLength={120} onInput={set("name")} autoFocus />
        <TextInput
          label="Ref ID"
          value={form.refId}
          maxLength={30}
          onInput={set("refId")}
          autoComplete="off"
          hint="Used only when the student links their account. It isn't shown again."
        />
        <TextInput label="Index number" value={form.indexNumber} maxLength={30} onInput={set("indexNumber")} />
        {error && (
          <p className="form-error" role="alert">
            {error}
          </p>
        )}
        <div className="dialog-actions">
          <Button type="button" variant="secondary" onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button type="submit" loading={busy}>
            Add student
          </Button>
        </div>
      </form>
    </Modal>
  );
}

function ExistingDialog({
  classId,
  onClose,
}: {
  classId: string;
  onClose: (report: ImportReport | null) => void;
}) {
  const [q, setQ] = useState("");
  const [found, setFound] = useState<ClassCandidate[] | null>(null);
  const [picked, setPicked] = useState<Map<string, string>>(new Map());
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [report, setReport] = useState<ImportReport | null>(null);

  useEffect(() => {
    const query = q.trim();
    if (query.length < 2) {
      setFound(null);
      return;
    }
    let alive = true;
    const timer = window.setTimeout(() => {
      searchCandidates(classId, query)
        .then((items) => alive && setFound(items))
        .catch((err: unknown) => alive && setError(classErrorMessage(err)));
    }, 250);
    return () => {
      alive = false;
      window.clearTimeout(timer);
    };
  }, [q, classId]);

  function toggle(c: ClassCandidate) {
    setPicked((m) => {
      const next = new Map(m);
      if (next.has(c.indexNumber)) next.delete(c.indexNumber);
      else next.set(c.indexNumber, c.name);
      return next;
    });
  }

  async function add() {
    setBusy(true);
    setError("");
    try {
      setReport(await addExistingMembers(classId, [...picked.keys()]));
    } catch (err) {
      setError(classErrorMessage(err));
    } finally {
      setBusy(false);
    }
  }

  if (report) {
    const skipped = report.rows.filter((r) => r.status === "skipped");
    return (
      <Modal open onClose={() => onClose(report)} title="Students added">
        <p role="status">
          {students(report.imported)} added.{report.skipped ? ` ${report.skipped} skipped:` : ""}
        </p>
        {skipped.length > 0 && (
          <ul className="class-skipped">
            {skipped.map((r) => (
              <li key={r.row}>
                <strong className="numeric">{r.indexNumber}</strong> {classReasonText(r.reason)}
              </li>
            ))}
          </ul>
        )}
        <div className="dialog-actions">
          <Button onClick={() => onClose(report)}>Done</Button>
        </div>
      </Modal>
    );
  }

  return (
    <Modal
      open
      onClose={() => onClose(null)}
      title="Add existing students"
      description="Students already on a course register you can see. Their name and ref are copied by the server."
    >
      <div className="course-form">
        <label className="field">
          <span>Search by name or index number</span>
          <input value={q} autoFocus placeholder="At least 2 characters" onInput={(e) => setQ(e.currentTarget.value)} />
        </label>
        {found && found.length === 0 && <p className="field-hint">No student matches.</p>}
        {found && found.length > 0 && (
          <ul className="class-candidates">
            {found.map((c) => (
              <li key={c.indexNumber}>
                <label>
                  <input
                    type="checkbox"
                    checked={picked.has(c.indexNumber)}
                    disabled={Boolean(c.className)}
                    onChange={() => toggle(c)}
                  />
                  <span>
                    <strong>{c.name}</strong> <span className="numeric">{c.indexNumber}</span>
                    {c.className && <small> · in {c.className}</small>}
                  </span>
                </label>
              </li>
            ))}
          </ul>
        )}
        {picked.size > 0 && <p className="field-hint">{students(picked.size)} chosen.</p>}
        {error && (
          <p className="form-error" role="alert">
            {error}
          </p>
        )}
        <div className="dialog-actions">
          <Button variant="secondary" onClick={() => onClose(null)} disabled={busy}>
            Cancel
          </Button>
          <Button onClick={() => void add()} disabled={picked.size === 0} loading={busy}>
            Add {picked.size || ""}
          </Button>
        </div>
      </div>
    </Modal>
  );
}

function ConfirmDialog({
  confirm,
  className,
  onClose,
  onConfirm,
}: {
  confirm: NonNullable<Confirm>;
  className: string;
  onClose: () => void;
  onConfirm: (reason?: string) => Promise<void>;
}) {
  const [reason, setReason] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [askReason, setAskReason] = useState(confirm.kind === "member" && confirm.linked);

  const text =
    confirm.kind === "member"
      ? {
          title: `Remove ${confirm.name} from ${className}?`,
          body: "They come off the registers this class added them to. Their past attendance and quiz results stay.",
          action: "Remove",
        }
      : confirm.kind === "course"
        ? {
            title: `Unassign ${confirm.code} from ${className}?`,
            body: "The class's students come off this course's register (unless the course had them already).",
            action: "Unassign",
          }
        : {
            title: `Delete ${className}?`,
            body: "The class's students come off the registers it added them to. Past attendance and results stay.",
            action: "Delete class",
          };

  async function go() {
    if (askReason && reason.trim().length < 5) return setError("Give a reason of at least 5 characters.");
    setBusy(true);
    setError("");
    try {
      await onConfirm(askReason ? reason : undefined);
    } catch (err) {
      const code = (err as { code?: string }).code;
      if (code === "reason_required") setAskReason(true);
      setError(classErrorMessage(err));
      setBusy(false);
    }
  }

  return (
    <Modal open onClose={onClose} title={text.title} description={text.body}>
      <div className="course-form">
        {askReason && (
          <label className="field register-reason">
            <span>Reason (a linked student is affected)</span>
            <textarea value={reason} maxLength={500} onInput={(e) => setReason(e.currentTarget.value)} />
          </label>
        )}
        {error && (
          <p className="form-error" role="alert">
            {error}
          </p>
        )}
        <div className="dialog-actions">
          <Button variant="secondary" onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button variant="danger" loading={busy} onClick={() => void go()}>
            {text.action}
          </Button>
        </div>
      </div>
    </Modal>
  );
}
