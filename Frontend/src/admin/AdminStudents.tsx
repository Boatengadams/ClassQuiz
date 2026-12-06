import { useState, type FormEvent } from "react";
import {
  adminErrorMessage,
  canSearchStudents,
  reasonError,
  resetStudentPasskeys,
  searchStudents,
  unlinkStudent,
  type StudentSearch,
} from "../api/admin";
import type { StudentAccount } from "../api/types";
import { Button, EmptyState, Icon } from "../components/Foundation";
import Modal from "../components/Modal";
import { SkeletonList } from "../components/Skeleton";

type Results =
  | { state: "idle" }
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; items: StudentAccount[]; nextCursor: string | null; loadingMore: boolean };

type Action = { kind: "unlink" | "reset"; student: StudentAccount };

const ACTION_TEXT = {
  unlink: {
    title: "Unlink the Google account",
    description:
      "Removes the Google link and clears every link lock on this index, and signs the student out. They link again with Google, their index number and ref number.",
    button: "Unlink",
  },
  reset: {
    title: "Reset the passkeys",
    description:
      "Deletes all of this student's passkeys (lost or new phone) and signs them out. They sign in with Google and register a new passkey.",
    button: "Reset passkeys",
  },
} as const;

/** /admin/students: find a student's account and fix linking or passkey problems. */
export default function AdminStudents() {
  const [query, setQuery] = useState("");
  const [filters, setFilters] = useState({ refConflict: false, locked: false, alerts: false });
  const [hint, setHint] = useState("");
  const [search, setSearch] = useState<StudentSearch | null>(null);
  const [results, setResults] = useState<Results>({ state: "idle" });
  const [action, setAction] = useState<Action | null>(null);
  const [reason, setReason] = useState("");
  const [actionError, setActionError] = useState("");
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState("");

  function run(next: StudentSearch) {
    setSearch(next);
    setNotice("");
    setResults({ state: "loading" });
    searchStudents(next)
      .then((page) =>
        setResults({
          state: "ready",
          items: page.items,
          nextCursor: page.nextCursor,
          loadingMore: false,
        }),
      )
      .catch((error: unknown) => setResults({ state: "error", message: adminErrorMessage(error) }));
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    const next = { q: query, ...filters };
    if (!canSearchStudents(next)) {
      setHint("Type a name or index number (at least 2 characters), or pick a filter.");
      return;
    }
    setHint("");
    run(next);
  }

  function loadMore() {
    if (results.state !== "ready" || !results.nextCursor || !search) return;
    const current = results;
    setResults({ ...current, loadingMore: true });
    searchStudents({ ...search, cursor: current.nextCursor })
      .then((page) =>
        setResults({
          state: "ready",
          items: [...current.items, ...page.items],
          nextCursor: page.nextCursor,
          loadingMore: false,
        }),
      )
      .catch(() => setResults({ ...current, loadingMore: false }));
  }

  function open(kind: Action["kind"], student: StudentAccount) {
    setAction({ kind, student });
    setReason("");
    setActionError("");
  }

  async function confirm() {
    if (!action) return;
    const problem = reasonError(reason);
    if (problem) {
      setActionError(problem);
      return;
    }
    setBusy(true);
    setActionError("");
    try {
      const call = action.kind === "unlink" ? unlinkStudent : resetStudentPasskeys;
      const updated = await call(action.student.studentId, reason);
      setResults((current) =>
        current.state === "ready"
          ? {
              ...current,
              items: current.items.map((item) =>
                item.studentId === updated.studentId ? updated : item,
              ),
            }
          : current,
      );
      setNotice(
        action.kind === "unlink"
          ? `Unlinked ${updated.indexNumber}. The student can link again.`
          : `Passkeys reset for ${updated.indexNumber}.`,
      );
      setAction(null);
    } catch (error) {
      setActionError(adminErrorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  const toggle = (key: keyof typeof filters) =>
    setFilters((current) => ({ ...current, [key]: !current[key] }));

  return (
    <div className="admin-page">
      <header className="admin-page__head">
        <h1>Students</h1>
        <p>
          Find a student by name or index number, or list the cases to resolve. Ref numbers are
          never shown. Every change is kept in the audit log with your reason.
        </p>
      </header>

      <form className="admin-card admin-student-search" onSubmit={submit} noValidate>
        <label className="field">
          <span>Name or index number</span>
          <input
            type="search"
            value={query}
            maxLength={100}
            onInput={(event) => {
              setQuery(event.currentTarget.value);
              setHint("");
            }}
          />
        </label>
        <fieldset className="admin-filters">
          <legend>Or only show</legend>
          <label>
            <input
              type="checkbox"
              checked={filters.refConflict}
              onChange={() => toggle("refConflict")}
            />
            Ref conflicts
          </label>
          <label>
            <input type="checkbox" checked={filters.locked} onChange={() => toggle("locked")} />
            Locked out of linking
          </label>
          <label>
            <input type="checkbox" checked={filters.alerts} onChange={() => toggle("alerts")} />
            Many failed attempts (24 h)
          </label>
        </fieldset>
        {hint && (
          <p className="venue-alert" role="alert">
            <Icon name="warning" size={20} /> {hint}
          </p>
        )}
        <Button type="submit" loading={results.state === "loading"}>
          Search
        </Button>
      </form>

      {notice && (
        <p className="admin-notice" role="status">
          <Icon name="check" size={20} /> {notice}
        </p>
      )}

      {results.state === "loading" && <SkeletonList rows={3} label="Searching students" />}
      {results.state === "error" && (
        <EmptyState
          icon="warning"
          title="Couldn't search the students"
          description={results.message}
          action={
            search ? (
              <Button variant="secondary" onClick={() => run(search)}>
                Try again
              </Button>
            ) : null
          }
        />
      )}
      {results.state === "ready" && results.items.length === 0 && (
        <EmptyState
          icon="inbox"
          title="No students found"
          description="Check the spelling or the index number. Students appear once they are on a course register."
          action={null}
        />
      )}
      {results.state === "ready" && results.items.length > 0 && (
        <>
          <ul className="admin-list">
            {results.items.map((student) => (
              <li key={student.studentId} className="admin-list__item admin-student">
                <div>
                  <strong className="numeric">{student.indexNumber}</strong>
                  <span>{student.names.join(" / ") || "No name on the register"}</span>
                  <small>
                    {student.courses.length ? student.courses.join(", ") : "On no register"}
                  </small>
                  <span className="admin-tags">
                    <span
                      className={`admin-status admin-status--${student.linked ? "used" : "pending"}`}
                    >
                      {student.linked ? "Linked" : "Not linked"}
                    </span>
                    <span className="admin-status">
                      {student.passkeyCount} {student.passkeyCount === 1 ? "passkey" : "passkeys"}
                    </span>
                    {student.refConflict && (
                      <span className="admin-status admin-status--revoked">Ref conflict</span>
                    )}
                    {student.locked && (
                      <span className="admin-status admin-status--revoked">
                        Locked ({student.lockedAccounts})
                      </span>
                    )}
                    {student.alert && (
                      <span className="admin-status admin-status--revoked">
                        {student.failedAttempts24h} failed attempts
                      </span>
                    )}
                  </span>
                </div>
                <div className="admin-row-actions">
                  {(student.linked || student.locked) && (
                    <Button variant="secondary" size="sm" onClick={() => open("unlink", student)}>
                      {student.linked ? "Unlink Google" : "Clear locks"}
                    </Button>
                  )}
                  {student.passkeyCount > 0 && (
                    <Button variant="secondary" size="sm" onClick={() => open("reset", student)}>
                      Reset passkeys
                    </Button>
                  )}
                </div>
              </li>
            ))}
          </ul>
          {results.nextCursor && (
            <Button variant="secondary" loading={results.loadingMore} onClick={loadMore}>
              Load more
            </Button>
          )}
        </>
      )}

      <Modal
        open={action !== null}
        onClose={() => setAction(null)}
        title={action ? `${ACTION_TEXT[action.kind].title} for ${action.student.indexNumber}?` : ""}
        description={action ? ACTION_TEXT[action.kind].description : undefined}
        actions={
          <>
            <Button variant="secondary" onClick={() => setAction(null)} disabled={busy}>
              Cancel
            </Button>
            <Button variant="danger" loading={busy} onClick={() => void confirm()}>
              {action ? ACTION_TEXT[action.kind].button : ""}
            </Button>
          </>
        }
      >
        <label className="field">
          <span>Reason (kept in the audit log)</span>
          <textarea
            rows={3}
            maxLength={500}
            value={reason}
            onInput={(event) => {
              setReason(event.currentTarget.value);
              setActionError("");
            }}
          />
        </label>
        {actionError && (
          <p className="venue-alert" role="alert">
            <Icon name="warning" size={20} /> {actionError}
          </p>
        )}
      </Modal>
    </div>
  );
}
