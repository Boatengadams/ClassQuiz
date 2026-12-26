import PhoneChangeRequests from "../components/PhoneChangeRequests";
import { useEffect, useRef, useState, type FormEvent } from "react";
import {
  adminErrorMessage,
  percentText,
  searchStudents,
  studentQueryProblem,
  type SortOrder,
  type StudentSearch,
  type StudentSort,
} from "../api/admin";
import { listClasses } from "../api/classes";
import { listCourses } from "../api/courses";
import type { Course, SchoolClass, StudentAccount } from "../api/types";
import { Button, EmptyState, Icon } from "../components/Foundation";
import { SkeletonList } from "../components/Skeleton";
import AddStudent from "./AddStudent";
import { adminPath } from "./adminRoutes";

type Results =
  | { state: "loading" }
  | { state: "error"; message: string }
  | { state: "ready"; items: StudentAccount[]; nextCursor: string | null; loadingMore: boolean };

type Filters = {
  q: string;
  classId: string;
  courseId: string;
  sort: StudentSort;
  order: SortOrder;
  refConflict: boolean;
  locked: boolean;
  alerts: boolean;
};

const DEFAULT_FILTERS: Filters = {
  q: "",
  classId: "",
  courseId: "",
  sort: "index",
  order: "asc",
  refConflict: false,
  locked: false,
  alerts: false,
};

/**
 * The last filters used, kept in memory only (never in storage) so Back from a student's page returns to the
 * same list. Reloading the page starts fresh.
 */
let remembered: Filters = DEFAULT_FILTERS;

const SORT_LABELS: Record<StudentSort, string> = {
  name: "Name",
  index: "Index number",
  attendance: "Attendance %",
};

function toSearch(filters: Filters): StudentSearch {
  return {
    q: filters.q.trim() || undefined,
    classId: filters.classId || undefined,
    courseId: filters.courseId || undefined,
    sort: filters.sort,
    order: filters.order,
    refConflict: filters.refConflict,
    locked: filters.locked,
    alerts: filters.alerts,
  };
}

/** /admin/students: every student, with filters, search and sort. A row opens the student's page. */
export default function AdminStudents({ onOpen }: { onOpen: (studentId: string) => void }) {
  const [filters, setFilters] = useState<Filters>(remembered);
  const [query, setQuery] = useState(remembered.q);
  const [hint, setHint] = useState("");
  const [results, setResults] = useState<Results>({ state: "loading" });
  const [classes, setClasses] = useState<SchoolClass[]>([]);
  const [courses, setCourses] = useState<Course[]>([]);
  const [adding, setAdding] = useState(false);
  const request = useRef(0);

  useEffect(() => {
    let alive = true;
    listClasses()
      .then((items) => alive && setClasses(items))
      .catch(() => undefined);
    listCourses()
      .then((items) => alive && setCourses(items))
      .catch(() => undefined);
    return () => {
      alive = false;
    };
  }, []);

  useEffect(() => {
    remembered = filters;
    const id = ++request.current;
    setResults({ state: "loading" });
    searchStudents(toSearch(filters))
      .then((page) => {
        if (id !== request.current) return;
        setResults({
          state: "ready",
          items: page.items,
          nextCursor: page.nextCursor,
          loadingMore: false,
        });
      })
      .catch((error: unknown) => {
        if (id !== request.current) return;
        setResults({ state: "error", message: adminErrorMessage(error) });
      });
  }, [filters]);

  const change = (patch: Partial<Filters>) => setFilters((current) => ({ ...current, ...patch }));

  function submit(event: FormEvent) {
    event.preventDefault();
    const problem = studentQueryProblem(query);
    setHint(problem);
    if (!problem) change({ q: query.trim() });
  }

  function retry() {
    setFilters((current) => ({ ...current }));
  }

  function loadMore() {
    if (results.state !== "ready" || !results.nextCursor) return;
    const current = results;
    const id = request.current;
    setResults({ ...current, loadingMore: true });
    searchStudents({ ...toSearch(filters), cursor: current.nextCursor })
      .then((page) => {
        if (id !== request.current) return;
        setResults({
          state: "ready",
          items: [...current.items, ...page.items],
          nextCursor: page.nextCursor,
          loadingMore: false,
        });
      })
      .catch(() => {
        if (id === request.current) setResults({ ...current, loadingMore: false });
      });
  }

  const toggle = (key: "refConflict" | "locked" | "alerts") => change({ [key]: !filters[key] });
  const filtered =
    filters.q !== "" ||
    filters.classId !== "" ||
    filters.courseId !== "" ||
    filters.refConflict ||
    filters.locked ||
    filters.alerts;

  return (
    <div className="admin-page">
      <header className="admin-page__head admin-page__head--action">
        <div>
          <h1>Students</h1>
          <p>
            Every student on a course register. Open one to see their devices, attendance and quiz
            results, or to fix their account. Ref numbers are never shown.
          </p>
        </div>
        <Button onClick={() => setAdding(true)}>Add student</Button>
      </header>
      <PhoneChangeRequests />
      <AddStudent
        open={adding}
        courses={courses}
        classes={classes}
        onClose={() => setAdding(false)}
        onAdded={retry}
      />

      <form className="admin-card student-filters" onSubmit={submit} noValidate>
        <div className="student-filters__search">
          <label className="field">
            <span>Name or index number</span>
            <input
              type="search"
              value={query}
              maxLength={100}
              aria-describedby={hint ? "student-search-hint" : undefined}
              onInput={(event) => {
                const value = event.currentTarget.value;
                setQuery(value);
                setHint("");
                if (value === "" && filters.q !== "") change({ q: "" });
              }}
            />
          </label>
          <Button type="submit" variant="secondary">
            Search
          </Button>
        </div>
        {hint && (
          <p id="student-search-hint" className="venue-alert" role="alert">
            <Icon name="warning" size={20} /> {hint}
          </p>
        )}
        <div className="student-filters__selects">
          <label className="field">
            <span>Class</span>
            <select
              value={filters.classId}
              onChange={(event) => change({ classId: event.currentTarget.value })}
            >
              <option value="">All classes</option>
              {classes.map((item) => (
                <option key={item.id} value={item.id}>
                  {item.name}
                </option>
              ))}
            </select>
          </label>
          <label className="field">
            <span>Course</span>
            <select
              value={filters.courseId}
              onChange={(event) => change({ courseId: event.currentTarget.value })}
            >
              <option value="">All courses</option>
              {courses.map((item) => (
                <option key={item.id} value={item.id}>
                  {item.code} – {item.title}
                </option>
              ))}
            </select>
          </label>
          <label className="field">
            <span>Sort by</span>
            <select
              value={filters.sort}
              onChange={(event) => change({ sort: event.currentTarget.value as StudentSort })}
            >
              {(Object.keys(SORT_LABELS) as StudentSort[]).map((key) => (
                <option key={key} value={key}>
                  {SORT_LABELS[key]}
                </option>
              ))}
            </select>
          </label>
          <label className="field">
            <span>Order</span>
            <select
              value={filters.order}
              onChange={(event) => change({ order: event.currentTarget.value as SortOrder })}
            >
              <option value="asc">
                {filters.sort === "attendance" ? "Lowest first" : "A → Z"}
              </option>
              <option value="desc">
                {filters.sort === "attendance" ? "Highest first" : "Z → A"}
              </option>
            </select>
          </label>
        </div>
        <fieldset className="admin-filters">
          <legend>Only show</legend>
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
        {filtered && (
          <Button
            type="button"
            variant="ghost"
            size="sm"
            onClick={() => {
              setQuery("");
              setHint("");
              setFilters(DEFAULT_FILTERS);
            }}
          >
            Clear filters
          </Button>
        )}
      </form>

      {results.state === "loading" && <SkeletonList rows={5} label="Loading students" />}
      {results.state === "error" && (
        <EmptyState
          icon="warning"
          title="Couldn't load the students"
          description={results.message}
          action={
            <Button variant="secondary" onClick={retry}>
              Try again
            </Button>
          }
        />
      )}
      {results.state === "ready" && results.items.length === 0 && (
        <EmptyState
          icon="inbox"
          title={filtered ? "No students match" : "No students yet"}
          description={
            filtered
              ? "Check the spelling or the index number, or clear a filter."
              : "Students appear here once they are on a course register."
          }
          action={null}
        />
      )}
      {results.state === "ready" && results.items.length > 0 && (
        <>
          <table className="student-table">
            <caption className="visually-hidden">
              Students, sorted by {SORT_LABELS[filters.sort].toLowerCase()},{" "}
              {filters.order === "asc" ? "ascending" : "descending"}
            </caption>
            <thead>
              <tr>
                <th scope="col">Name</th>
                <th scope="col">Index</th>
                <th scope="col">Courses</th>
                <th scope="col">Linked</th>
                <th scope="col">Devices</th>
                <th scope="col">Attendance</th>
                <th scope="col">Alerts</th>
              </tr>
            </thead>
            <tbody>
              {results.items.map((student) => (
                <StudentRow key={student.studentId} student={student} onOpen={onOpen} />
              ))}
            </tbody>
          </table>
          {results.nextCursor && (
            <Button variant="secondary" loading={results.loadingMore} onClick={loadMore}>
              Load more
            </Button>
          )}
        </>
      )}
    </div>
  );
}

function StudentRow({
  student,
  onOpen,
}: {
  student: StudentAccount;
  onOpen: (studentId: string) => void;
}) {
  const name = student.names.join(" / ") || "No name on the register";
  const alerts = [
    student.refConflict && "Ref conflict",
    student.locked && `Locked (${student.lockedAccounts})`,
    student.alert && `${student.failedAttempts24h} failed attempts`,
  ].filter((text): text is string => Boolean(text));

  return (
    <tr>
      <th scope="row" data-label="Name">
        <a
          className="student-table__open"
          href={adminPath({ page: "student", id: student.studentId })}
          onClick={(event) => {
            if (event.metaKey || event.ctrlKey || event.shiftKey || event.button !== 0) return;
            event.preventDefault();
            onOpen(student.studentId);
          }}
        >
          {name}
        </a>
      </th>
      <td data-label="Index" className="numeric">
        {student.indexNumber}
      </td>
      <td data-label="Courses">{student.courses.length ? student.courses.join(", ") : "None"}</td>
      <td data-label="Linked">
        <span className={`admin-status admin-status--${student.linked ? "used" : "pending"}`}>
          {student.linked ? "Linked" : "Not linked"}
        </span>
      </td>
      <td data-label="Devices" className="numeric">
        {student.passkeyCount}
      </td>
      <td data-label="Attendance" className="numeric">
        {percentText(student.attendancePercent)}
      </td>
      <td data-label="Alerts">
        {alerts.length ? (
          <span className="admin-tags">
            {alerts.map((text) => (
              <span key={text} className="admin-status admin-status--revoked">
                {text}
              </span>
            ))}
          </span>
        ) : (
          <span className="admin-muted">None</span>
        )}
      </td>
    </tr>
  );
}
