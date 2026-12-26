import { useEffect, useState, type FormEvent } from "react";
import { Button, EmptyState } from "../../components/Foundation";
import { SkeletonList } from "../../components/Skeleton";
import { describeActivity, listActivity, type ActivityFilters } from "../../api/adminOps";
import type { ActivityRow } from "../../api/types";

const ACTORS = ["", "ADMIN", "LECTURER", "TA", "STUDENT", "SYSTEM"];

/** F90 (B62): the activity log: who did what, when and why, with filters and "Load more". */
export default function AdminActivity() {
  const [filters, setFilters] = useState<ActivityFilters>({});
  const [draft, setDraft] = useState<ActivityFilters>({});
  const [rows, setRows] = useState<ActivityRow[] | null>(null);
  const [cursor, setCursor] = useState<string | null>(null);
  const [problem, setProblem] = useState("");
  const [busy, setBusy] = useState(false);

  async function load(next: ActivityFilters, more = false) {
    setBusy(true);
    setProblem("");
    try {
      const page = await listActivity({ ...next, cursor: more ? cursor : null });
      setRows((old) => (more && old ? [...old, ...page.items] : page.items));
      setCursor(page.nextCursor ?? null);
    } catch (error) {
      setProblem(error instanceof Error ? error.message : "Couldn't load the log.");
    } finally {
      setBusy(false);
    }
  }

  useEffect(() => {
    void load({});
  }, []);

  function submit(event: FormEvent) {
    event.preventDefault();
    setFilters(draft);
    void load(draft);
  }

  const field = (key: keyof ActivityFilters) => (value: string) =>
    setDraft((d) => ({ ...d, [key]: value }));

  return (
    <div className="admin-page">
      <header className="admin-page__head">
        <div>
          <h1>Activity log</h1>
          <p>
            Who did what and when: sign-ins and links, check-in fixes, phone changes, quiz runs,
            exports and settings.
          </p>
        </div>
      </header>
      <form className="admin-card ops-filters" onSubmit={submit}>
        <label className="field">
          <span>Who</span>
          <select
            value={draft.actorType ?? ""}
            onChange={(e) => field("actorType")(e.currentTarget.value)}
          >
            {ACTORS.map((a) => (
              <option key={a} value={a}>
                {a === ""
                  ? "Anyone"
                  : a === "SYSTEM"
                    ? "ClassQuiz (automatic)"
                    : a.charAt(0) + a.slice(1).toLowerCase()}
              </option>
            ))}
          </select>
        </label>
        <label className="field">
          <span>Action (or a start like student.)</span>
          <input
            value={draft.action ?? ""}
            maxLength={60}
            onInput={(e) => field("action")(e.currentTarget.value)}
          />
        </label>
        <label className="field">
          <span>From</span>
          <input
            type="date"
            value={draft.from ?? ""}
            onInput={(e) => field("from")(e.currentTarget.value)}
          />
        </label>
        <label className="field">
          <span>To</span>
          <input
            type="date"
            value={draft.to ?? ""}
            onInput={(e) => field("to")(e.currentTarget.value)}
          />
        </label>
        <Button type="submit" variant="secondary" loading={busy && rows === null}>
          Show
        </Button>
      </form>
      {problem && (
        <p className="field-error" role="alert">
          {problem}
        </p>
      )}
      {rows === null ? (
        <SkeletonList rows={6} label="Loading the activity log" />
      ) : rows.length === 0 ? (
        <EmptyState
          icon="inbox"
          title="Nothing here"
          description="No activity matches these filters."
        />
      ) : (
        <ol className="ops-log">
          {rows.map((row) => (
            <li key={row.id}>
              <time dateTime={row.at}>
                {new Date(row.at).toLocaleString(undefined, {
                  dateStyle: "medium",
                  timeStyle: "short",
                })}
              </time>
              <strong>{describeActivity(row)}</strong>
              {row.reason && <span>Reason: {row.reason}</span>}
            </li>
          ))}
        </ol>
      )}
      {cursor && (
        <Button variant="secondary" loading={busy} onClick={() => void load(filters, true)}>
          Load more
        </Button>
      )}
    </div>
  );
}
