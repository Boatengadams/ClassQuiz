import { useEffect, useRef, useState, type FormEvent } from "react";
import {
  addRegisterRow,
  courseErrorMessage,
  listRegister,
  removeRegisterRow,
  updateRegisterRow,
} from "../api/courses";
import type { RegisterRow } from "../api/types";
import { Button, EmptyState, Icon, TextInput } from "../components/Foundation";
import Modal from "../components/Modal";
import { SkeletonList } from "../components/Skeleton";
import { ToastItem, ToastRegion } from "../components/Toast";
import { clickAttr } from "../observability/analytics";
import RegisterImportDialog from "./RegisterImportDialog";

const PAGE_SIZE = 50;
const ID_PATTERN = /^[A-Za-z0-9/-]{1,30}$/;

type List = {
  state: "loading" | "ready" | "error";
  items: RegisterRow[];
  nextCursor: string | null;
  total: number;
  error?: string;
  loadingMore?: boolean;
};

type Toast = { tone: "success" | "error"; title: string; description?: string };

/** A course's register: search, paging, add, edit, remove and CSV import. */
export default function RegisterPanel({
  courseId,
  onCountChange,
}: {
  courseId: string;
  onCountChange: (count: number) => void;
}) {
  const [query, setQuery] = useState("");
  const [list, setList] = useState<List>({
    state: "loading",
    items: [],
    nextCursor: null,
    total: 0,
  });
  const [editing, setEditing] = useState<RegisterRow | "new" | null>(null);
  const [removing, setRemoving] = useState<RegisterRow | null>(null);
  const [importing, setImporting] = useState(false);
  const [toast, setToast] = useState<Toast | null>(null);
  const request = useRef(0);

  function load(q: string) {
    const id = ++request.current;
    setList((current) => ({ ...current, state: "loading" }));
    listRegister(courseId, { q, limit: PAGE_SIZE })
      .then((page) => {
        if (id !== request.current) return;
        setList({
          state: "ready",
          items: page.items,
          nextCursor: page.nextCursor ?? null,
          total: page.total,
        });
        if (!q.trim()) onCountChange(page.total);
      })
      .catch((error: unknown) => {
        if (id === request.current) {
          setList({
            state: "error",
            items: [],
            nextCursor: null,
            total: 0,
            error: courseErrorMessage(error),
          });
        }
      });
  }

  function loadMore() {
    if (!list.nextCursor) return;
    const id = request.current;
    setList((current) => ({ ...current, loadingMore: true }));
    listRegister(courseId, { q: query, limit: PAGE_SIZE, cursor: list.nextCursor })
      .then((page) => {
        if (id !== request.current) return;
        setList((current) => ({
          ...current,
          items: [...current.items, ...page.items],
          nextCursor: page.nextCursor ?? null,
          total: page.total,
          loadingMore: false,
        }));
      })
      .catch((error: unknown) => {
        setList((current) => ({ ...current, loadingMore: false }));
        setToast({
          tone: "error",
          title: "Couldn't load more students",
          description: courseErrorMessage(error),
        });
      });
  }

  // Search waits for a pause in typing.
  useEffect(() => {
    const timer = window.setTimeout(() => load(query), query ? 300 : 0);
    return () => window.clearTimeout(timer);
  }, [courseId, query]);

  useEffect(() => {
    if (!toast) return;
    const timer = window.setTimeout(() => setToast(null), toast.tone === "error" ? 8000 : 4000);
    return () => window.clearTimeout(timer);
  }, [toast]);

  function changed(title: string) {
    setToast({ tone: "success", title });
    load(query);
  }

  const searching = query.trim().length > 0;

  return (
    <section className="register-panel" aria-labelledby="register-title">
      <div className="register-header">
        <div>
          <h2 id="register-title">Register</h2>
          <p className="numeric">
            {list.state === "ready"
              ? `${list.total} ${searching ? "matching" : list.total === 1 ? "student" : "students"}`
              : " "}
          </p>
        </div>
        <div className="register-actions">
          <Button variant="secondary" onClick={() => setImporting(true)}>
            Import CSV
          </Button>
          <Button onClick={() => setEditing("new")}>Add student</Button>
        </div>
      </div>

      <div className="register-search">
        <TextInput
          label="Search the register"
          type="search"
          value={query}
          maxLength={100}
          placeholder="Name or index number"
          onInput={(event) => setQuery(event.currentTarget.value)}
        />
      </div>

      {list.state === "loading" && <SkeletonList rows={4} label="Loading the register" />}
      {list.state === "error" && (
        <EmptyState
          icon="warning"
          title="Couldn't load the register"
          description={list.error}
          action={
            <Button variant="secondary" onClick={() => load(query)}>
              <Icon name="refresh" size={18} />
              Try again
            </Button>
          }
        />
      )}
      {list.state === "ready" &&
        list.items.length === 0 &&
        (searching ? (
          <EmptyState
            icon="inbox"
            title="No students match"
            description={`Nobody on this register matches "${query.trim()}".`}
            action={
              <Button variant="secondary" onClick={() => setQuery("")}>
                Clear search
              </Button>
            }
          />
        ) : (
          <EmptyState
            icon="inbox"
            title="The register is empty"
            description="Import the class list as a CSV file with the columns name, refId and indexNumber, or add students one by one."
            action={<Button onClick={() => setImporting(true)}>Import CSV</Button>}
          />
        ))}
      {list.state === "ready" && list.items.length > 0 && (
        <>
          <table className="register-table">
            <thead>
              <tr>
                <th scope="col">Name</th>
                <th scope="col">Index number</th>
                <th scope="col">Account</th>
                <th scope="col">
                  <span className="visually-hidden">Actions</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {list.items.map((row) => (
                <tr key={row.id}>
                  <td className="register-name">{row.name}</td>
                  <td className="numeric register-index">{row.indexNumber}</td>
                  <td>
                    {row.linked ? (
                      <span className="badge badge--complete">
                        <span />
                        Linked
                      </span>
                    ) : (
                      <span className="register-unlinked">Not linked yet</span>
                    )}
                  </td>
                  <td className="register-row-actions">
                    <Button
                      size="sm"
                      variant="ghost"
                      onClick={() => setEditing(row)}
                      aria-label={`Edit ${row.name}`}
                    >
                      Edit
                    </Button>
                    <Button
                      size="sm"
                      variant="ghost"
                      onClick={() => setRemoving(row)}
                      aria-label={`Remove ${row.name}`}
                    >
                      Remove
                    </Button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          {list.nextCursor && (
            <div className="register-more">
              <Button variant="secondary" loading={list.loadingMore} onClick={loadMore}>
                Show more ({list.total - list.items.length} left)
              </Button>
            </div>
          )}
        </>
      )}

      {editing && (
        <RowDialog
          courseId={courseId}
          row={editing === "new" ? undefined : editing}
          onClose={() => setEditing(null)}
          onSaved={(saved, isNew) => {
            setEditing(null);
            changed(isNew ? `Added ${saved.name}` : `Saved ${saved.name}`);
          }}
        />
      )}
      {removing && (
        <RemoveDialog
          courseId={courseId}
          row={removing}
          onClose={() => setRemoving(null)}
          onRemoved={() => {
            const name = removing.name;
            setRemoving(null);
            changed(`Removed ${name}`);
          }}
        />
      )}
      {importing && (
        <RegisterImportDialog
          courseId={courseId}
          onClose={(imported) => {
            setImporting(false);
            if (imported > 0)
              changed(`Imported ${imported} ${imported === 1 ? "student" : "students"}`);
          }}
        />
      )}
      <ToastRegion>
        {toast && (
          <ToastItem
            tone={toast.tone}
            title={toast.title}
            description={toast.description}
            onClose={() => setToast(null)}
          />
        )}
      </ToastRegion>
    </section>
  );
}

function RowDialog({
  courseId,
  row,
  onClose,
  onSaved,
}: {
  courseId: string;
  row?: RegisterRow;
  onClose: () => void;
  onSaved: (row: RegisterRow, isNew: boolean) => void;
}) {
  const [name, setName] = useState(row?.name ?? "");
  const [indexNumber, setIndexNumber] = useState(row?.indexNumber ?? "");
  const [refId, setRefId] = useState("");
  const [reason, setReason] = useState("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [touched, setTouched] = useState(false);

  const nameError =
    name.trim().length < 2 ? "Enter the student's name (2 to 120 characters)." : undefined;
  const indexError = ID_PATTERN.test(indexNumber.trim())
    ? undefined
    : "Use letters, digits, / or - (up to 30).";
  const refError =
    !row && !refId.trim()
      ? "Enter the ref ID."
      : refId.trim() && !ID_PATTERN.test(refId.trim())
        ? "Use letters, digits, / or - (up to 30)."
        : undefined;
  const changesIdentity = Boolean(row && (indexNumber.trim() !== row.indexNumber || refId.trim()));
  const needsReason = Boolean(row?.linked && changesIdentity);

  async function submit(event: FormEvent) {
    event.preventDefault();
    setTouched(true);
    if (nameError || indexError || refError) return;
    setSaving(true);
    setError(null);
    try {
      const saved = row
        ? await updateRegisterRow(courseId, row.id, {
            name: name.trim(),
            indexNumber: indexNumber.trim(),
            refId: refId.trim() || undefined,
            reason: reason.trim() || undefined,
          })
        : await addRegisterRow(courseId, {
            name: name.trim(),
            indexNumber: indexNumber.trim(),
            refId: refId.trim(),
          });
      onSaved(saved, !row);
    } catch (failure) {
      setError(courseErrorMessage(failure));
      setSaving(false);
    }
  }

  return (
    <Modal
      open
      onClose={onClose}
      title={row ? `Edit ${row.name}` : "Add a student"}
      description={
        row
          ? "Changes apply to this course's register only."
          : "The student is added to this course's register only."
      }
    >
      <form className="course-form" onSubmit={submit} noValidate>
        <TextInput
          label="Full name"
          value={name}
          maxLength={120}
          autoComplete="off"
          error={touched ? nameError : undefined}
          onInput={(event) => setName(event.currentTarget.value)}
        />
        <TextInput
          label="Index number"
          value={indexNumber}
          maxLength={30}
          autoComplete="off"
          inputMode="text"
          error={touched ? indexError : undefined}
          onInput={(event) => setIndexNumber(event.currentTarget.value)}
        />
        <TextInput
          label={row ? "New ref ID (optional)" : "Ref ID"}
          value={refId}
          maxLength={30}
          autoComplete="off"
          hint={
            row
              ? "The stored ref is never shown. Leave this empty to keep it."
              : "Students use it once to link their account. It is never shown again."
          }
          error={touched ? refError : undefined}
          onInput={(event) => setRefId(event.currentTarget.value)}
        />
        {needsReason && (
          <label className="field">
            <span>Reason for the change</span>
            <textarea
              value={reason}
              rows={3}
              maxLength={500}
              onInput={(event) => setReason(event.currentTarget.value)}
            />
            <small className="field-hint">
              This student has linked their account, so only an admin can change their index or ref,
              with a reason.
            </small>
          </label>
        )}
        {error && (
          <p className="form-error" role="alert">
            {error}
          </p>
        )}
        <div className="dialog-actions">
          <Button type="button" variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" loading={saving} {...(row ? {} : clickAttr("student.add"))}>
            {row ? "Save changes" : "Add student"}
          </Button>
        </div>
      </form>
    </Modal>
  );
}

function RemoveDialog({
  courseId,
  row,
  onClose,
  onRemoved,
}: {
  courseId: string;
  row: RegisterRow;
  onClose: () => void;
  onRemoved: () => void;
}) {
  const [reason, setReason] = useState("");
  const [removing, setRemoving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function remove() {
    setRemoving(true);
    setError(null);
    try {
      await removeRegisterRow(courseId, row.id, reason.trim() || undefined);
      onRemoved();
    } catch (failure) {
      setError(courseErrorMessage(failure));
      setRemoving(false);
    }
  }

  return (
    <Modal
      open
      onClose={onClose}
      icon={<Icon name="warning" />}
      title={`Remove ${row.name}?`}
      description={`${row.name} (${row.indexNumber}) leaves this course's register. Past attendance and their account are kept.`}
      actions={
        <>
          <Button variant="secondary" onClick={onClose}>
            Keep
          </Button>
          <Button variant="danger" loading={removing} onClick={() => void remove()}>
            Remove
          </Button>
        </>
      }
    >
      {row.linked && (
        <label className="field register-reason">
          <span>Reason for removing</span>
          <textarea
            value={reason}
            rows={3}
            maxLength={500}
            onInput={(event) => setReason(event.currentTarget.value)}
          />
          <small className="field-hint">
            This student has linked their account, so only an admin can remove them, with a reason.
          </small>
        </label>
      )}
      {error && (
        <p className="form-error" role="alert">
          {error}
        </p>
      )}
    </Modal>
  );
}
