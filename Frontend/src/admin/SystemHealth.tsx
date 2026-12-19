import { useEffect, useState, type ReactNode } from "react";
import {
  defaultFilters,
  filterProblem,
  healthAlerts,
  healthDevices,
  healthDifficulties,
  healthErrorMessage,
  healthFunnels,
  healthOverview,
  healthSpeed,
  healthVisits,
  RULE_LABELS,
  type HealthFilters,
} from "../api/health";
import type { HealthAlert } from "../api/types";
import { Button, EmptyState, Icon } from "../components/Foundation";
import { SkeletonList } from "../components/Skeleton";
import {
  DevicesView,
  DifficultiesView,
  FunnelsView,
  OverviewView,
  SpeedView,
} from "./health/Views";
import VisitsView from "./health/VisitsView";

const VIEWS = [
  { id: "overview", label: "Overview" },
  { id: "visits", label: "Visits" },
  { id: "funnels", label: "Funnels" },
  { id: "difficulties", label: "Difficulties" },
  { id: "speed", label: "Speed" },
  { id: "devices", label: "Devices" },
] as const;
type View = (typeof VIEWS)[number]["id"];

type Load<T> =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; data: T };

const when = (iso: string) =>
  new Date(iso).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });

/** F62: /admin/health. Pseudonymous usage counts and timings (B42); alerts in red at the top. */
export default function SystemHealth({ offline }: { offline: boolean }) {
  const [view, setView] = useState<View>("overview");
  const [draft, setDraft] = useState<HealthFilters>(() => defaultFilters());
  const [filters, setFilters] = useState<HealthFilters>(draft);
  const [filterError, setFilterError] = useState("");
  const [alerts, setAlerts] = useState<Load<HealthAlert[]>>({ state: "loading" });
  // the data is tagged with its view, so a view never draws another view's data while it loads
  const [data, setData] = useState<Load<{ view: View; value: unknown }>>({ state: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let alive = true;
    setAlerts({ state: "loading" });
    healthAlerts()
      .then((list) => alive && setAlerts({ state: "ready", data: list }))
      .catch(
        (error: unknown) =>
          alive && setAlerts({ state: "error", message: healthErrorMessage(error) }),
      );
    return () => {
      alive = false;
    };
  }, [attempt]);

  useEffect(() => {
    let alive = true;
    setData({ state: "loading" });
    const call: Promise<unknown> =
      view === "overview"
        ? healthOverview()
        : view === "visits"
          ? healthVisits(filters)
          : view === "funnels"
            ? healthFunnels(filters)
            : view === "difficulties"
              ? healthDifficulties(filters)
              : view === "speed"
                ? healthSpeed(filters)
                : healthDevices(filters);
    call
      .then((value) => alive && setData({ state: "ready", data: { view, value } }))
      .catch(
        (error: unknown) =>
          alive && setData({ state: "error", message: healthErrorMessage(error) }),
      );
    return () => {
      alive = false;
    };
  }, [view, filters, attempt]);

  function apply(event: Event) {
    event.preventDefault();
    // Visits hides the course and lecture fields, so what was typed there can't stop it
    const { courseId, lectureSessionId } = view === "visits" ? filters : draft;
    const next = { ...draft, courseId, lectureSessionId };
    const problem = filterProblem(next);
    setFilterError(problem);
    if (!problem) setFilters(next);
  }

  const active = alerts.state === "ready" ? alerts.data.filter((a) => a.active) : [];
  const recent = alerts.state === "ready" ? alerts.data.filter((a) => !a.active) : [];
  const set = (key: keyof HealthFilters) => (event: Event) =>
    setDraft((d) => ({ ...d, [key]: (event.currentTarget as HTMLInputElement).value }));

  let body: ReactNode = null;
  if (data.state === "loading" || (data.state === "ready" && data.data.view !== view)) body = <SkeletonList rows={4} label="Loading System health" />;
  else if (data.state === "error")
    body = (
      <EmptyState
        icon="warning"
        title="Couldn't load System health"
        description={offline ? "You're offline. Reconnect and try again." : data.message}
        action={
          <Button variant="secondary" disabled={offline} onClick={() => setAttempt((n) => n + 1)}>
            Try again
          </Button>
        }
      />
    );
  else {
    const d = data.data.value as never;
    body =
      view === "overview" ? (
        <OverviewView data={d} />
      ) : view === "visits" ? (
        <VisitsView data={d} />
      ) : view === "funnels" ? (
        <FunnelsView data={d} />
      ) : view === "difficulties" ? (
        <DifficultiesView data={d} />
      ) : view === "speed" ? (
        <SpeedView data={d} />
      ) : (
        <DevicesView data={d} />
      );
  }

  return (
    <div className="admin-page health-page">
      <header className="admin-page__head admin-page__head--action">
        <div>
          <h1>System health</h1>
          <p>
            How ClassQuiz is used and how well it works: counts and timings only, never who. A group
            of fewer than 5 accounts shows as "fewer than 5".
          </p>
        </div>
        <Button
          variant="secondary"
          size="sm"
          disabled={offline}
          onClick={() => setAttempt((n) => n + 1)}
        >
          <Icon name="refresh" size={18} /> Reload
        </Button>
      </header>

      {alerts.state === "error" && (
        <p className="health-alerts__problem" role="alert">
          Couldn't load the alerts. {alerts.message}
        </p>
      )}
      {active.length > 0 && (
        <section className="health-alerts" aria-labelledby="health-alerts-title">
          <h2 id="health-alerts-title">
            <Icon name="warning" size={18} /> {active.length} active alert
            {active.length === 1 ? "" : "s"}
          </h2>
          <ul>
            {active.map((a) => (
              <li key={a.id}>
                <strong>{RULE_LABELS[a.rule]}</strong> {a.message}
                <small>Since {when(a.firstAt)}</small>
              </li>
            ))}
          </ul>
        </section>
      )}
      {alerts.state === "ready" && active.length === 0 && (
        <p className="health-ok">
          <Icon name="check" size={18} /> No active alerts.
        </p>
      )}
      {recent.length > 0 && (
        <details className="health-recent">
          <summary>Alerts cleared in the last 7 days ({recent.length})</summary>
          <ul>
            {recent.map((a) => (
              <li key={a.id}>
                <strong>{RULE_LABELS[a.rule]}</strong> {a.message}
                <small>
                  {when(a.firstAt)} – {when(a.lastAt)}
                </small>
              </li>
            ))}
          </ul>
        </details>
      )}

      <nav className="admin-subnav health-views" aria-label="System health views">
        {VIEWS.map((v) => (
          <a
            key={v.id}
            href={`#${v.id}`}
            className={v.id === view ? "is-active" : ""}
            aria-current={v.id === view ? "page" : undefined}
            onClick={(event) => {
              event.preventDefault();
              setView(v.id);
            }}
          >
            {v.label}
          </a>
        ))}
      </nav>

      {view !== "overview" && (
        <form className="health-filters" onSubmit={apply} aria-label="Filters">
          <label>
            <span>From</span>
            <input type="date" value={draft.from} onChange={set("from")} />
          </label>
          <label>
            <span>To</span>
            <input type="date" value={draft.to} onChange={set("to")} />
          </label>
          <label>
            <span>Device</span>
            <select value={draft.device} onChange={set("device")}>
              <option value="">All</option>
              <option value="phone">Phone</option>
              <option value="tablet">Tablet</option>
              <option value="desktop">Desktop</option>
            </select>
          </label>
          <label>
            <span>App</span>
            <select value={draft.installed} onChange={set("installed")}>
              <option value="">Both</option>
              <option value="true">Installed app</option>
              <option value="false">Browser</option>
            </select>
          </label>
          {/* F71: screen views carry no course or lecture */}
          {view !== "visits" && (
            <>
              <label>
                <span>Course id</span>
                <input
                  inputMode="numeric"
                  value={draft.courseId}
                  onChange={set("courseId")}
                  placeholder="Any"
                />
              </label>
              <label>
                <span>Lecture id</span>
                <input
                  inputMode="numeric"
                  value={draft.lectureSessionId}
                  onChange={set("lectureSessionId")}
                  placeholder="Any"
                />
              </label>
            </>
          )}
          <Button type="submit" size="sm" disabled={offline}>
            Apply
          </Button>
          {filterError && (
            <p className="health-filters__error" role="alert">
              {filterError}
            </p>
          )}
        </form>
      )}

      <div className="health-body">{body}</div>
    </div>
  );
}
