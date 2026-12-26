import { useEffect, useState, type FormEvent } from "react";
import { inviteLink } from "../api/admin";
import {
  assistantErrorMessage,
  courseCodes,
  inviteAssistant,
  listMyAssistants,
  removeAssistant,
  setAssistantExport,
  revokeAssistantInvite,
  setAssistantCourses,
  toggledCourse,
} from "../api/assistants";
import { listCourses } from "../api/courses";
import type {
  Assistant,
  AssistantInvite,
  AssistantInviteCreated,
  AssistantList,
  Course,
} from "../api/types";
import { Button, Card, EmptyState, Icon, OfflineBanner, TextInput } from "../components/Foundation";
import Modal from "../components/Modal";
import { SkeletonList } from "../components/Skeleton";
import { showToast } from "../components/toast";
import { useOnline } from "./CourseOnline";

type Load<T> =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; data: T };

const dateTime = (iso: string) =>
  new Date(iso).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });

/** The course tick list used by the invite form and the "Change courses" dialog. */
function CourseTicks({
  courses,
  selected,
  onToggle,
  label,
}: {
  courses: Course[];
  selected: string[];
  onToggle: (id: string) => void;
  label: string;
}) {
  return (
    <fieldset className="course-lecturer-picker assistants__ticks">
      <legend>{label}</legend>
      {courses.map((course) => (
        <label key={course.id} className="course-lecturer-option">
          <input
            type="checkbox"
            checked={selected.includes(course.id)}
            onChange={() => onToggle(course.id)}
          />
          <span>
            <strong>{course.code}</strong>
            <small>{course.title}</small>
          </span>
        </label>
      ))}
    </fieldset>
  );
}

/**
 * F66: /lecturer/assistants. A lecturer invites teaching assistants for some of their courses, changes the ticks,
 * revokes invites and removes assistants (B46). Lecturers only; the server checks again.
 */
export default function Assistants() {
  const online = useOnline();
  const [courses, setCourses] = useState<Load<Course[]>>({ state: "loading" });
  const [list, setList] = useState<Load<AssistantList>>({ state: "loading" });

  const [email, setEmail] = useState("");
  const [picked, setPicked] = useState<string[]>([]);
  const [formError, setFormError] = useState("");
  const [inviting, setInviting] = useState(false);
  const [created, setCreated] = useState<AssistantInviteCreated | null>(null);
  const [copied, setCopied] = useState(false);

  const [editing, setEditing] = useState<Assistant | null>(null);
  const [editPicked, setEditPicked] = useState<string[]>([]);
  const [removing, setRemoving] = useState<Assistant | null>(null);
  const [revoking, setRevoking] = useState<AssistantInvite | null>(null);
  const [busy, setBusy] = useState(false);
  const [dialogError, setDialogError] = useState("");

  function load() {
    setList({ state: "loading" });
    listMyAssistants()
      .then((data) => setList({ state: "ready", data }))
      .catch((error: unknown) =>
        setList({ state: "error", message: assistantErrorMessage(error) }),
      );
  }

  function loadCourses() {
    setCourses({ state: "loading" });
    listCourses()
      .then((data) => setCourses({ state: "ready", data }))
      .catch((error: unknown) =>
        setCourses({ state: "error", message: assistantErrorMessage(error) }),
      );
  }

  useEffect(() => {
    load();
    loadCourses();
  }, []);

  async function invite(event: FormEvent) {
    event.preventDefault();
    if (!email.trim()) return setFormError("Type the assistant's email.");
    if (picked.length === 0) return setFormError("Tick at least one course they help on.");
    setInviting(true);
    setFormError("");
    try {
      const result = await inviteAssistant(email, picked);
      setCreated(result);
      setCopied(false);
      setEmail("");
      setPicked([]);
      load();
    } catch (error) {
      setFormError(assistantErrorMessage(error));
    } finally {
      setInviting(false);
    }
  }

  async function copy(link: string) {
    try {
      await navigator.clipboard.writeText(link);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  }

  function closeDialogs() {
    if (busy) return;
    setEditing(null);
    setRemoving(null);
    setRevoking(null);
    setDialogError("");
  }

  async function act(work: () => Promise<unknown>, done: string) {
    setBusy(true);
    setDialogError("");
    try {
      await work();
      setBusy(false);
      setEditing(null);
      setRemoving(null);
      setRevoking(null);
      showToast(done, { tone: "success" });
      load();
    } catch (error) {
      setBusy(false);
      setDialogError(assistantErrorMessage(error));
    }
  }

  const link = created ? inviteLink(created.token) : "";
  const ownCourses = courses.state === "ready" ? courses.data : [];

  return (
    <div className="course-screen assistants">
      {!online && <OfflineBanner />}
      <header className="lecturer-page-heading">
        <div>
          <span className="screen-kicker">Teaching assistants</span>
          <h1>Assistants</h1>
          <p>
            An assistant can do everything you can on the courses you tick: lectures, quick marks,
            quizzes and AI (from your monthly allowance), the register and reports.
          </p>
        </div>
      </header>

      <Card className="assistants__card">
        <h2>Invite an assistant</h2>
        <form className="assistants__form" onSubmit={(event) => void invite(event)} noValidate>
          <TextInput
            label="Assistant's email"
            type="email"
            autoComplete="off"
            value={email}
            onInput={(event) => {
              setEmail(event.currentTarget.value);
              setFormError("");
            }}
          />
          {courses.state === "loading" && <SkeletonList rows={2} label="Loading your courses" />}
          {courses.state === "error" && (
            <p className="form-error" role="alert">
              {courses.message}{" "}
              <button type="button" className="course-lecturers__retry" onClick={loadCourses}>
                <Icon name="refresh" size={16} /> Try again
              </button>
            </p>
          )}
          {courses.state === "ready" && courses.data.length === 0 && (
            <p className="field-hint">
              You don't teach any courses yet, so there is nothing to tick.
            </p>
          )}
          {ownCourses.length > 0 && (
            <CourseTicks
              courses={ownCourses}
              selected={picked}
              onToggle={(id) => {
                setPicked((current) => toggledCourse(current, id));
                setFormError("");
              }}
              label="Courses they help on"
            />
          )}
          {formError && (
            <p className="form-error" role="alert">
              {formError}
            </p>
          )}
          <Button type="submit" loading={inviting} disabled={inviting || !online}>
            Create invite
          </Button>
        </form>
      </Card>

      {created && (
        <Card className="assistants__card assistants__link">
          <div aria-live="polite">
            <h2>Invite for {created.email}</h2>
            <p>
              Send this link to them privately. It is shown only once, works only for that email,
              and expires {dateTime(created.expiresAt)}. Courses: {courseCodes(created.courses)}.
            </p>
          </div>
          <label className="field">
            <span>Sign-up link</span>
            <input readOnly value={link} onFocus={(event) => event.currentTarget.select()} />
          </label>
          <div className="assistants__actions">
            <Button onClick={() => void copy(link)}>{copied ? "Copied" : "Copy link"}</Button>
            <Button variant="secondary" onClick={() => setCreated(null)}>
              Done
            </Button>
          </div>
        </Card>
      )}

      <section className="assistants__section" aria-labelledby="assistants-title">
        <div className="assistants__section-head">
          <h2 id="assistants-title">Your assistants</h2>
          <Button variant="secondary" size="sm" onClick={load}>
            <Icon name="refresh" size={18} /> Reload
          </Button>
        </div>
        {list.state === "loading" && <SkeletonList rows={2} label="Loading assistants" />}
        {list.state === "error" && (
          <EmptyState
            icon="warning"
            title="Couldn't load your assistants"
            description={list.message}
            action={
              <Button variant="secondary" onClick={load}>
                Try again
              </Button>
            }
          />
        )}
        {list.state === "ready" && list.data.assistants.length === 0 && (
          <p className="field-hint">No assistants yet. They appear here once they sign up.</p>
        )}
        {list.state === "ready" && list.data.assistants.length > 0 && (
          <ul className="assistants__list">
            {list.data.assistants.map((assistant) => (
              <li key={assistant.id} className="assistants__item">
                <div className="assistants__who">
                  <strong>{assistant.name}</strong>
                  <small>{assistant.email}</small>
                  <small>{courseCodes(assistant.courses)}</small>
                  <label className="assistants__export">
                    <input
                      type="checkbox"
                      checked={assistant.mayExport === true}
                      disabled={!online}
                      onChange={(event) => {
                        const on = event.currentTarget.checked;
                        void setAssistantExport(assistant.id, on)
                          .then((saved) =>
                            setList((l) =>
                              l.state === "ready"
                                ? {
                                    state: "ready",
                                    data: {
                                      ...l.data,
                                      assistants: l.data.assistants.map((a) => (a.id === saved.id ? saved : a)),
                                    },
                                  }
                                : l,
                            ),
                          )
                          .catch((error) => setDialogError(assistantErrorMessage(error)));
                      }}
                    />
                    May download attendance exports
                  </label>
                </div>
                <div className="assistants__actions">
                  <Button
                    variant="secondary"
                    size="sm"
                    disabled={!online}
                    onClick={() => {
                      setDialogError("");
                      setEditPicked(assistant.courses.map((course) => course.id));
                      setEditing(assistant);
                    }}
                  >
                    Change courses
                  </Button>
                  <Button
                    variant="ghost"
                    size="sm"
                    disabled={!online}
                    onClick={() => {
                      setDialogError("");
                      setRemoving(assistant);
                    }}
                  >
                    Remove
                  </Button>
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>

      {list.state === "ready" && list.data.invites.length > 0 && (
        <section className="assistants__section" aria-labelledby="assistant-invites-title">
          <div className="assistants__section-head">
            <h2 id="assistant-invites-title">Waiting to sign up</h2>
          </div>
          <ul className="assistants__list">
            {list.data.invites.map((pending) => (
              <li key={pending.id} className="assistants__item">
                <div className="assistants__who">
                  <strong>{pending.email}</strong>
                  <small>{courseCodes(pending.courses)}</small>
                  <small>Expires {dateTime(pending.expiresAt)}</small>
                </div>
                <div className="assistants__actions">
                  <Button
                    variant="ghost"
                    size="sm"
                    disabled={!online}
                    onClick={() => {
                      setDialogError("");
                      setRevoking(pending);
                    }}
                  >
                    Revoke
                  </Button>
                </div>
              </li>
            ))}
          </ul>
        </section>
      )}

      <Modal
        open={editing !== null}
        onClose={closeDialogs}
        title={editing ? `Courses for ${editing.name}` : ""}
        description="They can work only on the courses ticked here. Unticking takes a course away at once."
        actions={
          <>
            <Button variant="secondary" onClick={closeDialogs} disabled={busy}>
              Cancel
            </Button>
            <Button
              loading={busy}
              onClick={() =>
                editing &&
                void act(() => setAssistantCourses(editing.id, editPicked), "Courses saved")
              }
            >
              Save courses
            </Button>
          </>
        }
      >
        {ownCourses.length > 0 ? (
          <CourseTicks
            courses={ownCourses}
            selected={editPicked}
            onToggle={(id) => setEditPicked((current) => toggledCourse(current, id))}
            label="Courses they help on"
          />
        ) : (
          <p className="field-hint">Your courses couldn't be loaded. Close and try again.</p>
        )}
        {dialogError && (
          <p className="form-error" role="alert">
            {dialogError}
          </p>
        )}
      </Modal>

      <Modal
        open={removing !== null}
        onClose={closeDialogs}
        icon={<Icon name="warning" />}
        title={removing ? `Remove ${removing.name}?` : ""}
        description="They are signed out everywhere and lose these courses."
        actions={
          <>
            <Button variant="secondary" onClick={closeDialogs} disabled={busy}>
              Keep assistant
            </Button>
            <Button
              variant="danger"
              loading={busy}
              onClick={() =>
                removing && void act(() => removeAssistant(removing.id), "Assistant removed")
              }
            >
              Remove assistant
            </Button>
          </>
        }
      >
        {dialogError && (
          <p className="form-error" role="alert">
            {dialogError}
          </p>
        )}
      </Modal>

      <Modal
        open={revoking !== null}
        onClose={closeDialogs}
        title={revoking ? `Revoke the invite for ${revoking.email}?` : ""}
        description="The sign-up link stops working. You can invite them again later."
        actions={
          <>
            <Button variant="secondary" onClick={closeDialogs} disabled={busy}>
              Keep invite
            </Button>
            <Button
              variant="danger"
              loading={busy}
              onClick={() =>
                revoking && void act(() => revokeAssistantInvite(revoking.id), "Invite revoked")
              }
            >
              Revoke invite
            </Button>
          </>
        }
      >
        {dialogError && (
          <p className="form-error" role="alert">
            {dialogError}
          </p>
        )}
      </Modal>
    </div>
  );
}
