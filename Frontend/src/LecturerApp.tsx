import { useEffect, useMemo, useRef, useState, type FormEvent, type ReactNode } from "react";
import {
  AIBadge,
  Button,
  Card,
  Icon,
  LoadingSkeleton,
  TextInput,
  type IconName,
} from "./components/Foundation";
import Modal from "./components/Modal";
import type {
  AiUsage,
  AnalyticsScreenName,
  Course,
  QuizDetail,
  QuizStatus,
  QuizSummary,
} from "./api/types";
import { ReportsScreen, SessionsScreen } from "./LecturerOperations";
import ClassQuizLogo from "./components/ClassQuizLogo";
import UserProfileDialog from "./components/UserProfileDialog";
import ChangePasswordDialog from "./components/ChangePasswordDialog";
import { ToastItem, ToastRegion } from "./components/Toast";
import { clearStoredUser, getUserInitials } from "./auth";
import { login } from "./api/auth";
import {
  LETTERS,
  MAX_LAPS,
  MAX_QUESTIONS,
  SECONDS_CHOICES,
  applyApproval,
  approveQuestions,
  createQuiz as createQuizRequest,
  deleteQuiz,
  draftIds,
  duplicateInput,
  emptyQuestion,
  fromDetail,
  getQuiz,
  lapCounts,
  listQuizzes,
  mergeSaved,
  newKey,
  newQuizInput,
  normalise,
  poolProblems,
  quizErrorMessage,
  readyProblems,
  rebaseOnLatest,
  setLapCount,
  toInput,
  updateQuiz,
  validateQuestion,
  type EditableQuestion,
  type EditableQuiz,
  type Options,
  type QuestionErrors,
} from "./api/quizzes";
import {
  AI_MAX_COUNT,
  aiErrorMessage,
  aiTotal,
  AI_STYLES,
  rewriteQuestion,
  type AiRewriteMode,
  type AiStyle,
  generateQuestions,
  getAiUsage,
  usageText,
  validateAiForm,
  type AiDifficulty,
  type AiForm,
  type AiFormErrors,
} from "./api/ai";
import { courseErrorMessage, listCourses } from "./api/courses";
import { authErrorMessage, restoreSession, updateProfile, type StaffUser } from "./api/auth";
import { assistantLine, isAssistant } from "./api/assistants";
import Assistants from "./lecturer/Assistants";
import { ApiError, onSignedOut } from "./api/client";
import CourseListScreen from "./lecturer/CourseListScreen";
import CourseScreen from "./lecturer/CourseScreen";
import ClassesArea from "./classes/ClassesArea";
import { request } from "./api/client";
import { PushPermissionCard, PushSettings } from "./push/Notifications";
import { turnOffPushBeforeSignOut } from "./api/push";
import "./lecturer.css";
import { showToast } from "./components/toast";
import InstallInvite from "./install/InstallInvite";
import {
  SHARE_USAGE_HINT,
  clickAttr,
  saveUsageSharing,
  setUsageSharing,
  startAnalytics,
  track,
  trackScreen,
} from "./observability/analytics";

type LecturerPage =
  | "login"
  | "quizzes"
  | "editor"
  | "sessions"
  | "reports"
  | "courses"
  | "course"
  | "classes"
  | "class"
  | "assistants";
type LibraryFilter = "All" | "Draft" | "Ready";

type LecturerFlags = { loading: boolean; libraryError: boolean };
const initialFlags: LecturerFlags = { loading: false, libraryError: false };

function parseLecturerRoute(): { page: LecturerPage; id?: string } {
  const path = window.location.pathname;
  if (path === "/login" || path === "/lecturer/login") return { page: "login" };
  if (path === "/lecturer/sessions") return { page: "sessions" };
  if (path === "/lecturer/reports") return { page: "reports" };
  if (path === "/lecturer/courses") return { page: "courses" };
  if (path === "/lecturer/classes") return { page: "classes" };
  if (path === "/lecturer/assistants") return { page: "assistants" };
  const schoolClass = path.match(/^\/lecturer\/classes\/([^/]+)$/);
  if (schoolClass) return { page: "class", id: decodeURIComponent(schoolClass[1]) };
  const course = path.match(/^\/lecturer\/courses\/([^/]+)$/);
  if (course) return { page: "course", id: decodeURIComponent(course[1]) };
  const match = path.match(/^\/lecturer\/quizzes\/([^/]+)$/);
  if (match) return { page: "editor", id: decodeURIComponent(match[1]) };
  return { page: "quizzes" };
}

/** F70: the names recorded when a page opens. */
const LECTURER_SCREENS: Record<Exclude<LecturerPage, "login">, AnalyticsScreenName> = {
  quizzes: "lecturer/quizzes",
  editor: "lecturer/quizzes/id",
  sessions: "lecturer/sessions",
  reports: "lecturer/reports",
  courses: "lecturer/courses",
  course: "lecturer/courses/id",
  classes: "lecturer/classes",
  class: "lecturer/classes/id",
  assistants: "lecturer/assistants",
};

function navigate(path: string) {
  window.history.pushState({}, "", path);
  window.dispatchEvent(new PopStateEvent("popstate"));
}

function LecturerNavigation({
  page,
  onNavigate,
  assistant = false,
}: {
  page: LecturerPage;
  onNavigate: (page: LecturerPage) => void;
  /** F66: a teaching assistant has no Classes; only a lecturer has Assistants. */
  assistant?: boolean;
}) {
  const shared: { page: LecturerPage; label: string; icon: IconName }[] = [
    { page: "quizzes", label: "Quizzes", icon: "quiz" },
    { page: "sessions", label: "Sessions", icon: "play" },
    { page: "reports", label: "Reports", icon: "chart" },
    { page: "courses", label: "Courses", icon: "user" },
  ];
  const items = assistant
    ? shared
    : [...shared, { page: "classes" as const, label: "Classes", icon: "menu" as const }];
  // the wider layouts also list Assistants; on a phone it is in the profile menu (the bar is full)
  const wideItems = assistant
    ? items
    : [...items, { page: "assistants" as const, label: "Assistants", icon: "check" as const }];
  const isActive = (item: LecturerPage) =>
    item === page ||
    (page === "editor" && item === "quizzes") ||
    (page === "course" && item === "courses") ||
    (page === "class" && item === "classes");
  return (
    <>
      <nav
        className="lecturer-mobile-nav"
        aria-label="Lecturer navigation"
        style={assistant ? { gridTemplateColumns: "repeat(5, minmax(0, 1fr))" } : undefined}
      >
        <a className="mobile-home-tab" href="/" aria-label="Go to Home">
          <Icon name="home" size={24} />
        </a>
        {items
          .filter((item) => item.page !== "sessions")
          .map((item) => (
            <button
              className={`mobile-nav-item is-${item.page} ${isActive(item.page) ? "is-active" : ""}`}
              onClick={() => onNavigate(item.page)}
              key={item.page}
            >
              <Icon name={item.icon} />
              <span>{item.label}</span>
            </button>
          ))}
        <button
          className={`mobile-session-tab ${isActive("sessions") ? "is-active" : ""}`}
          onClick={() => onNavigate("sessions")}
          aria-label="Sessions"
        >
          <Icon name="play" size={32} />
        </button>
      </nav>
      <nav className="lecturer-tablet-rail" aria-label="Lecturer navigation">
        <span className="lecturer-brand-mark">
          <ClassQuizLogo />
        </span>
        {wideItems.map((item) => (
          <button
            className={isActive(item.page) ? "is-active" : ""}
            onClick={() => onNavigate(item.page)}
            key={item.page}
            aria-label={item.label}
          >
            <Icon name={item.icon} />
          </button>
        ))}
      </nav>
      <nav className="lecturer-desktop-sidebar" aria-label="Lecturer navigation">
        <div className="lecturer-brand">
          <span className="lecturer-brand-mark">
            <ClassQuizLogo />
          </span>
          <span>
            <strong>Class Quiz</strong>
            <small>{assistant ? "Assistant" : "Lecturer"}</small>
          </span>
        </div>
        <div className="lecturer-nav-items">
          {wideItems.map((item) => (
            <button
              className={isActive(item.page) ? "is-active" : ""}
              onClick={() => onNavigate(item.page)}
              key={item.page}
            >
              <Icon name={item.icon} />
              <span>{item.label}</span>
            </button>
          ))}
        </div>
      </nav>
    </>
  );
}

export function LecturerAppShell({
  page,
  children,
  user,
  onUserUpdate,
  onNavigate,
  onSignOut,
}: {
  page: LecturerPage;
  children: ReactNode;
  user: StaffUser;
  onUserUpdate: (user: StaffUser) => void;
  onNavigate: (page: LecturerPage) => void;
  onSignOut: () => void;
}) {
  const [profileOpen, setProfileOpen] = useState(false);
  const assistant = isAssistant(user);
  const [passwordOpen, setPasswordOpen] = useState(false);
  const [passwordChanged, setPasswordChanged] = useState(false);
  return (
    <div className="lecturer-shell">
      <LecturerNavigation page={page} onNavigate={onNavigate} assistant={assistant} />
      <div className="lecturer-main">
        <header className="lecturer-topbar">
          <a href="/" className="creator-home-button" aria-label="Go to Home">
            <Icon name="home" size={20} />
          </a>
          {assistant && (
            <p className="lecturer-assistant-line">{assistantLine(user.lecturerName)}</p>
          )}
          <div className="lecturer-profile">
            <button
              className="lecturer-profile-button"
              onClick={() => setProfileOpen(true)}
              aria-label={`Open ${user.name}'s settings`}
            >
              <span className="lecturer-avatar">{getUserInitials(user.name)}</span>
            </button>
          </div>
        </header>
        <main className="lecturer-content">{children}</main>
      </div>
      {profileOpen && (
        <UserProfileDialog
          user={user}
          onUpdate={(updated) => {
            void updateProfile({ name: updated.name }).then((saved) => {
              onUserUpdate(saved);
              setProfileOpen(false);
            });
          }}
          onClose={() => setProfileOpen(false)}
          onSignOut={() => {
            // F60: turn push off on this device first (never waits more than 2 s)
            void turnOffPushBeforeSignOut().finally(onSignOut);
          }}
          onChangePassword={() => {
            setProfileOpen(false);
            setPasswordOpen(true);
          }}
        >
          {!assistant && (
            <button
              className="profile-signout profile-change-password"
              onClick={() => {
                setProfileOpen(false);
                onNavigate("assistants");
              }}
            >
              Teaching assistants
            </button>
          )}
          <UsageSwitch user={user} onSaved={onUserUpdate} />
          {/* B46: assistants get no notifications */}
          {!assistant && <PushSettings requester={request} />}
        </UserProfileDialog>
      )}
      <ChangePasswordDialog
        open={passwordOpen}
        onClose={() => setPasswordOpen(false)}
        onChanged={() => {
          setPasswordOpen(false);
          setPasswordChanged(true);
        }}
      />
      {passwordChanged && (
        <ToastRegion>
          <ToastItem
            title="Password changed"
            description="Your other devices are signed out."
            onClose={() => setPasswordChanged(false)}
          />
        </ToastRegion>
      )}
    </div>
  );
}

export function LoginScreen({ onSuccess }: { onSuccess: (user: StaffUser) => void }) {
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  function submit(event: FormEvent) {
    event.preventDefault();
    setLoading(true);
    setError("");
    void login({ email: email.trim(), password })
      .then((user) => {
        // Admins have their own portal (F16).
        if (user.role === "ADMIN") window.location.replace("/admin");
        else onSuccess(user);
      })
      .catch((failure: unknown) => setError(authErrorMessage(failure)))
      .finally(() => setLoading(false));
  }

  return (
    <main className="lecturer-login">
      <div className="login-panel">
        <a href="/" className="prototype-return">
          Back to join
        </a>
        <span className="lecturer-brand-mark login-mark">
          <ClassQuizLogo />
        </span>
        <span className="screen-kicker">Lecturer sign in</span>
        <h1>Sign in to Class Quiz</h1>
        <p>Join classes, revisit results and create quizzes with one account.</p>
        <div className="auth-divider">
          <span>Sign in with email</span>
        </div>
        {error && (
          <div className="login-error" role="alert">
            <Icon name="warning" />
            <span>
              <strong>Couldn’t sign in</strong>
              <small>{error}</small>
            </span>
          </div>
        )}
        <form onSubmit={submit}>
          <TextInput
            label="Email"
            type="email"
            value={email}
            onChange={(event) => setEmail(event.currentTarget.value)}
            autoComplete="email"
          />
          <label className="password-field">
            <span>Password</span>
            <span>
              <input
                type={(showPassword ? "text" : "password") as unknown as "password"}
                value={password}
                onChange={(event) => setPassword(event.currentTarget.value)}
                autoComplete="current-password"
              />
              <button type="button" onClick={() => setShowPassword((current) => !current)}>
                {showPassword ? "Hide" : "Show"}
              </button>
            </span>
          </label>
          <Button type="submit" visualState={loading ? "loading" : "default"} disabled={loading}>
            {loading ? "Signing in" : "Sign in"}
          </Button>
        </form>
        <p className="account-link">Have an invite link? Check your email from the admin.</p>
        <p className="account-link">
          {/* One span, so the flex row keeps the space before the link. */}
          <span>
            Admin? Use the <a href="/admin">admin portal</a>.
          </span>
        </p>
      </div>
    </main>
  );
}

function QuizStatusBadge({ status }: { status: QuizStatus }) {
  return (
    <span className={`quiz-status is-${status}`}>
      <span />
      {status === "ready" ? "Ready" : "Draft"}
    </span>
  );
}

const formatEdited = (iso: string) =>
  new Date(iso).toLocaleDateString(undefined, { day: "numeric", month: "short", year: "numeric" });

function LibraryEmpty({ noResults, onNew }: { noResults: boolean; onNew: () => void }) {
  return (
    <div className="library-state">
      <span>
        <Icon name={noResults ? "quiz" : "inbox"} />
      </span>
      <h2>{noResults ? "No quizzes found" : "Create your first quiz"}</h2>
      <p>
        {noResults ? "Try a different search or filter." : "Build a quiz for one of your courses."}
      </p>
      {!noResults && <Button onClick={onNew}>New quiz</Button>}
    </div>
  );
}

function LibraryError({ onRetry }: { onRetry: () => void }) {
  return (
    <div className="library-state is-error" role="alert">
      <span>
        <Icon name="warning" />
      </span>
      <h2>Couldn’t load quizzes</h2>
      <p>Check your connection and try loading the library again.</p>
      <Button variant="secondary" onClick={onRetry}>
        <Icon name="refresh" size={18} />
        Retry
      </Button>
    </div>
  );
}

export function QuizLibraryScreen({
  quizzes,
  flags,
  actionError,
  onOpen,
  onNew,
  onDuplicate,
  onDelete,
  onRetry,
}: {
  quizzes: QuizSummary[];
  flags: LecturerFlags;
  actionError: string;
  onOpen: (id: string) => void;
  onNew: () => void;
  onDuplicate: (id: string) => void;
  onDelete: (id: string) => void;
  onRetry: () => void;
}) {
  const [search, setSearch] = useState("");
  const [filter, setFilter] = useState<LibraryFilter>("All");
  const [deleteId, setDeleteId] = useState<string | null>(null);
  const visible = useMemo(() => {
    const term = search.trim().toLowerCase();
    return quizzes.filter(
      (quiz) =>
        (quiz.title.toLowerCase().includes(term) || quiz.courseCode.toLowerCase().includes(term)) &&
        (filter === "All" || quiz.status === filter.toLowerCase()),
    );
  }, [quizzes, search, filter]);
  const toDelete = quizzes.find((quiz) => quiz.id === deleteId);
  const counts = (quiz: QuizSummary) =>
    `${quiz.questionCount} question${quiz.questionCount === 1 ? "" : "s"}` +
    (quiz.draftCount > 0 ? ` (${quiz.draftCount} to approve)` : "");

  return (
    <div className="library-screen">
      <header className="lecturer-page-heading">
        <div>
          <span className="screen-kicker">Quiz management</span>
          <h1>Your quizzes</h1>
          <p>Each quiz belongs to a course and can run in that course's lectures.</p>
        </div>
        <Button onClick={onNew}>New quiz</Button>
      </header>
      <div className="library-toolbar">
        <TextInput
          label="Search quizzes"
          value={search}
          onChange={(event) => setSearch(event.currentTarget.value)}
          placeholder="Search by title or course"
        />
        <div className="library-filters" role="group" aria-label="Filter quizzes">
          {(["All", "Draft", "Ready"] as const).map((item) => (
            <button
              className={filter === item ? "is-active" : ""}
              aria-pressed={filter === item}
              onClick={() => setFilter(item)}
              key={item}
            >
              {item}
            </button>
          ))}
        </div>
      </div>
      {actionError && (
        <p className="quiz-action-error" role="alert">
          <Icon name="warning" size={16} />
          {actionError}
        </p>
      )}
      {flags.loading ? (
        <div className="library-loading">
          {[1, 2, 3].map((item) => (
            <LoadingSkeleton key={item} />
          ))}
        </div>
      ) : flags.libraryError ? (
        <LibraryError onRetry={onRetry} />
      ) : visible.length === 0 ? (
        <LibraryEmpty noResults={Boolean(search) || filter !== "All"} onNew={onNew} />
      ) : (
        <>
          <div className="quiz-table">
            <div className="quiz-table-head">
              <span>Quiz</span>
              <span>Questions</span>
              <span>Laps</span>
              <span>Status</span>
              <span>Last edited</span>
              <span>Actions</span>
            </div>
            {visible.map((quiz) => (
              <div className="quiz-table-row" key={quiz.id}>
                <button className="quiz-title-button" onClick={() => onOpen(quiz.id)}>
                  {quiz.title}
                  <small>{quiz.courseCode}</small>
                </button>
                <span className="quiz-count">
                  {quiz.questionCount}
                  {quiz.draftCount > 0 && <small>{quiz.draftCount} to approve</small>}
                </span>
                <span>{quiz.laps.length}</span>
                <QuizStatusBadge status={quiz.status} />
                <span>{formatEdited(quiz.updatedAt)}</span>
                <div className="row-actions">
                  <button onClick={() => onOpen(quiz.id)}>Open</button>
                  <button onClick={() => onDuplicate(quiz.id)}>Duplicate</button>
                  <button className="delete-action" onClick={() => setDeleteId(quiz.id)}>
                    Delete
                  </button>
                </div>
              </div>
            ))}
          </div>
          <div className="quiz-card-list">
            {visible.map((quiz) => (
              <Card className="quiz-library-card" key={quiz.id}>
                <div className="quiz-card-heading">
                  <span className="quiz-library-icon">
                    <Icon name="quiz" />
                  </span>
                  <span>
                    <h2>{quiz.title}</h2>
                    <p>
                      {quiz.courseCode} · {counts(quiz)} · {quiz.laps.length} lap
                      {quiz.laps.length === 1 ? "" : "s"}
                    </p>
                    <small>Edited {formatEdited(quiz.updatedAt)}</small>
                  </span>
                  <QuizStatusBadge status={quiz.status} />
                </div>
                <div className="quiz-card-actions">
                  <Button variant="secondary" onClick={() => onOpen(quiz.id)}>
                    Open
                  </Button>
                  <button onClick={() => onDuplicate(quiz.id)}>Duplicate</button>
                  <button className="delete-action" onClick={() => setDeleteId(quiz.id)}>
                    Delete
                  </button>
                </div>
              </Card>
            ))}
          </div>
        </>
      )}
      <Modal
        open={Boolean(toDelete)}
        onClose={() => setDeleteId(null)}
        icon={<Icon name="warning" />}
        title={`Delete ${toDelete?.title ?? "this quiz"}?`}
        description="This removes the quiz and its questions. A quiz that has run in a lecture can't be deleted, so its reports are kept."
        actions={
          <>
            <Button variant="secondary" onClick={() => setDeleteId(null)}>
              Keep quiz
            </Button>
            <Button
              variant="danger"
              onClick={() => {
                if (deleteId) onDelete(deleteId);
                setDeleteId(null);
              }}
            >
              Delete quiz
            </Button>
          </>
        }
      />
    </div>
  );
}

/** A new quiz always starts in one of the lecturer's courses: its lectures are where it can run. */
function NewQuizDialog({
  open,
  onClose,
  onCreated,
  onManageCourses,
}: {
  open: boolean;
  onClose: () => void;
  onCreated: (quiz: QuizDetail) => void;
  onManageCourses: () => void;
}) {
  const [courses, setCourses] = useState<Course[] | null>(null);
  const [loadError, setLoadError] = useState("");
  const [courseId, setCourseId] = useState("");
  const [title, setTitle] = useState("");
  const [errors, setErrors] = useState<{ courseId?: string; title?: string }>({});
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState("");

  useEffect(() => {
    if (!open) return;
    let alive = true;
    setCourses(null);
    setLoadError("");
    setSaveError("");
    setErrors({});
    setTitle("");
    void listCourses()
      .then((items) => {
        if (!alive) return;
        setCourses(items);
        setCourseId(items.length === 1 ? items[0].id : "");
      })
      .catch((error) => alive && setLoadError(courseErrorMessage(error)));
    return () => {
      alive = false;
    };
  }, [open]);

  function create(event: FormEvent) {
    event.preventDefault();
    const next: typeof errors = {};
    if (!courseId) next.courseId = "Choose the course this quiz is for.";
    if (!title.trim()) next.title = "Give the quiz a title.";
    else if (title.trim().length > 200) next.title = "Keep the title under 200 characters.";
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    setSaving(true);
    setSaveError("");
    void createQuizRequest(newQuizInput(courseId, title))
      .then(onCreated)
      .catch((error) => setSaveError(quizErrorMessage(error)))
      .finally(() => setSaving(false));
  }

  return (
    <Modal
      open={open}
      onClose={onClose}
      title="New quiz"
      description="Choose the course: the quiz can then run in that course's lectures, and AI questions use its content."
    >
      {courses === null && !loadError && <LoadingSkeleton />}
      {loadError && (
        <p className="quiz-action-error" role="alert">
          <Icon name="warning" size={16} />
          {loadError}
        </p>
      )}
      {courses !== null && courses.length === 0 && (
        <div className="new-quiz-empty">
          <p>You don't have a course yet. Add one with its register first.</p>
          <Button onClick={onManageCourses}>Go to courses</Button>
        </div>
      )}
      {courses !== null && courses.length > 0 && (
        <form className="new-quiz-form" onSubmit={create} noValidate>
          <label className={errors.courseId ? "has-error" : ""}>
            <span>Course</span>
            <select
              value={courseId}
              onChange={(event) => setCourseId(event.currentTarget.value)}
              aria-invalid={Boolean(errors.courseId)}
            >
              <option value="">Choose a course</option>
              {courses.map((course) => (
                <option key={course.id} value={course.id}>
                  {course.code} · {course.title}
                </option>
              ))}
            </select>
            {errors.courseId && (
              <small role="alert">
                <Icon name="warning" size={15} />
                {errors.courseId}
              </small>
            )}
          </label>
          <label className={errors.title ? "has-error" : ""}>
            <span>Title</span>
            <input
              value={title}
              maxLength={200}
              onInput={(event) => setTitle(event.currentTarget.value)}
              placeholder="For example, Week 3: Pricing"
              aria-invalid={Boolean(errors.title)}
            />
            {errors.title && (
              <small role="alert">
                <Icon name="warning" size={15} />
                {errors.title}
              </small>
            )}
          </label>
          {saveError && (
            <p className="quiz-action-error" role="alert">
              <Icon name="warning" size={16} />
              {saveError}
            </p>
          )}
          <div className="new-quiz-actions">
            <Button type="button" variant="secondary" onClick={onClose}>
              Cancel
            </Button>
            <Button type="submit" loading={saving} {...clickAttr("quiz.create")}>
              Create quiz
            </Button>
          </div>
        </form>
      )}
    </Modal>
  );
}

type SaveState = "saved" | "saving" | "unsaved" | "failed" | "blocked" | "conflict";

function SaveIndicator({
  state,
  message,
  onRetry,
  onReload,
  onKeepMine,
}: {
  state: SaveState;
  message: string;
  onRetry: () => void;
  onReload: () => void;
  onKeepMine: () => void;
}) {
  const content = {
    saved: { icon: "check" as const, text: "Saved" },
    saving: { icon: "refresh" as const, text: "Saving" },
    unsaved: { icon: "info" as const, text: "Unsaved changes" },
    failed: { icon: "warning" as const, text: "Not saved" },
    blocked: { icon: "warning" as const, text: "Not saved" },
    conflict: { icon: "warning" as const, text: "Changed elsewhere" },
  }[state];
  const alert = state === "failed" || state === "blocked" || state === "conflict";
  return (
    <div
      className={`save-indicator is-${state === "blocked" || state === "conflict" ? "failed" : state}`}
      role={alert ? "alert" : "status"}
    >
      <Icon name={content.icon} size={16} />
      <span>{content.text}</span>
      {alert && message && <span className="save-message">{message}</span>}
      {state === "failed" && <button onClick={onRetry}>Retry</button>}
      {state === "conflict" && (
        <>
          <button onClick={onKeepMine}>Keep my changes</button>
          <button onClick={onReload}>Load latest</button>
        </>
      )}
    </div>
  );
}

const DIFFICULTIES: { value: AiDifficulty; label: string }[] = [
  { value: "easy", label: "Easy" },
  { value: "medium", label: "Medium" },
  { value: "hard", label: "Hard" },
];

/**
 * Drafts questions with AI into this quiz. The quiz's course scopes the prompt; the drafts are saved as `draft`
 * and are only played once the lecturer approves them in the editor.
 */
function AIQuestionGeneratorDialog({
  quiz,
  onClose,
  onGenerated,
}: {
  quiz: EditableQuiz;
  onClose: () => void;
  onGenerated: (count: number) => void;
}) {
  const room = Math.max(0, Math.min(AI_MAX_COUNT, MAX_QUESTIONS - quiz.questions.length));
  const [form, setForm] = useState<AiForm>({
    quizId: quiz.id,
    source: "topic",
    topic: "",
    notes: "",
    file: null,
    count: Math.min(5, room),
    difficulty: "medium",
    laps: quiz.laps.length,
    seconds: quiz.defaultSeconds,
    realWorld: true,
    style: "mixed",
    perLap: false,
  });
  const [errors, setErrors] = useState<AiFormErrors>({});
  // with "the same number in every lap" the choice is per lap, within what the quiz can still hold
  const maxChoice = form.perLap ? Math.floor(room / Math.max(1, form.laps)) : room;
  const [usage, setUsage] = useState<AiUsage | null>(null);
  const [usageError, setUsageError] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    let alive = true;
    void getAiUsage()
      .then((value) => alive && setUsage(value))
      .catch(() => alive && setUsageError(true));
    return () => {
      alive = false;
    };
  }, []);

  const update = (patch: Partial<AiForm>) => {
    setForm((current) => ({ ...current, ...patch }));
    setErrors({});
    setError("");
  };
  const capReached = usage !== null && usage.remaining <= 0;

  function generate() {
    const next = validateAiForm(form);
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    setLoading(true);
    setError("");
    void generateQuestions(form)
      .then((result) => {
        setUsage(result.usage);
        onGenerated(result.questions.length);
      })
      .catch((e: unknown) => {
        setError(aiErrorMessage(e));
        if (e instanceof ApiError && e.code === "ai_cap_reached") {
          void getAiUsage()
            .then(setUsage)
            .catch(() => undefined);
        }
      })
      .finally(() => setLoading(false));
  }

  return (
    <Modal
      open
      onClose={() => {
        if (!loading) onClose();
      }}
      icon={<AIBadge />}
      title="Draft questions with AI"
      description={`For ${quiz.courseCode}. The course's details shape the questions. Drafts aren't played until you approve them.`}
    >
      <div className="ai-generator-body">
        <p className={`ai-usage ${capReached ? "is-capped" : ""}`} role="status">
          <Icon name="info" size={16} />
          {usage
            ? usageText(usage)
            : usageError
              ? "Couldn't load this month's AI use."
              : "Checking this month's AI use…"}
        </p>
        <fieldset className="ai-source">
          <legend>Source</legend>
          <div className="ai-source-tabs" role="radiogroup" aria-label="Source">
            {(
              [
                ["topic", "Topic"],
                ["notes", "Notes"],
                ["pdf", "PDF"],
              ] as const
            ).map(([value, label]) => (
              <label key={value} className={form.source === value ? "is-active" : ""}>
                <input
                  type="radio"
                  name="ai-source"
                  value={value}
                  checked={form.source === value}
                  onChange={() => update({ source: value })}
                />
                {label}
              </label>
            ))}
          </div>
          {form.source === "topic" && (
            <label className={errors.topic ? "has-error" : ""}>
              <span>Topic</span>
              <input
                value={form.topic}
                maxLength={200}
                onInput={(event) => update({ topic: event.currentTarget.value })}
                placeholder="For example, Break-even analysis"
                aria-invalid={Boolean(errors.topic)}
              />
              {errors.topic && (
                <small role="alert">
                  <Icon name="warning" size={15} />
                  {errors.topic}
                </small>
              )}
            </label>
          )}
          {form.source === "notes" && (
            <label className={errors.notes ? "has-error" : ""}>
              <span>Lecture notes</span>
              <textarea
                value={form.notes}
                rows={6}
                maxLength={50000}
                onInput={(event) => update({ notes: event.currentTarget.value })}
                placeholder="Paste the notes or learning goals for this lecture"
                aria-invalid={Boolean(errors.notes)}
              />
              {errors.notes && (
                <small role="alert">
                  <Icon name="warning" size={15} />
                  {errors.notes}
                </small>
              )}
            </label>
          )}
          {form.source === "pdf" && (
            <div className={`ai-reference-upload ${errors.file ? "has-error" : ""}`}>
              <label>
                <input
                  type="file"
                  accept=".pdf,application/pdf"
                  onChange={(event) => {
                    update({ file: event.currentTarget.files?.[0] ?? null });
                    event.currentTarget.value = "";
                  }}
                />
                <span className="ai-upload-icon">
                  <Icon name="quiz" />
                </span>
                <span>
                  <strong>{form.file ? form.file.name : "Choose a PDF"}</strong>
                  <small>
                    {form.file
                      ? `${(form.file.size / 1024 / 1024).toFixed(1)} MB`
                      : "Slides or notes with text, up to 20 MB"}
                  </small>
                </span>
              </label>
              {errors.file && (
                <p className="ai-file-error" role="alert">
                  <Icon name="warning" size={16} />
                  {errors.file}
                </p>
              )}
            </div>
          )}
        </fieldset>
        <div className="ai-generator-grid">
          <label className={errors.count ? "has-error" : ""}>
            <span>{form.perLap ? "Questions per lap" : "Questions"}</span>
            <select
              value={form.count}
              onChange={(event) => update({ count: Number(event.currentTarget.value) })}
            >
              {Array.from({ length: Math.max(1, maxChoice) }, (_, i) => i + 1).map((value) => (
                <option value={value} key={value}>
                  {value}
                </option>
              ))}
            </select>
            {errors.count && (
              <small role="alert">
                <Icon name="warning" size={15} />
                {errors.count}
              </small>
            )}
          </label>
          <label>
            <span>Difficulty</span>
            <select
              value={form.difficulty}
              onChange={(event) =>
                update({ difficulty: event.currentTarget.value as AiDifficulty })
              }
            >
              {DIFFICULTIES.map((d) => (
                <option key={d.value} value={d.value}>
                  {d.label}
                </option>
              ))}
            </select>
          </label>
          <label>
            <span>Question style</span>
            <select
              value={form.style}
              onChange={(event) => update({ style: event.currentTarget.value as AiStyle })}
            >
              {AI_STYLES.map((s) => (
                <option key={s.value} value={s.value}>
                  {s.label}
                </option>
              ))}
            </select>
            <small className="field-hint">
              {AI_STYLES.find((s) => s.value === form.style)?.hint}
            </small>
          </label>
        </div>
        {form.laps > 1 && (
          <label className="quiz-switch">
            <input
              type="checkbox"
              role="switch"
              checked={form.perLap}
              onChange={(event) => {
                const perLap = event.currentTarget.checked;
                const most = perLap ? Math.floor(room / form.laps) : room;
                update({ perLap, count: Math.max(1, Math.min(form.count, most)) });
              }}
            />
            <span>
              <strong>The same number in every lap</strong>
              <small>Each of the {form.laps} laps gets exactly the number you choose.</small>
            </span>
          </label>
        )}
        <label className="quiz-switch">
          <input
            type="checkbox"
            role="switch"
            checked={form.realWorld}
            onChange={(event) => update({ realWorld: event.currentTarget.checked })}
          />
          <span>
            <strong>Frame around real-world business problems</strong>
            <small>Questions are set in situations a business might face, not just recall.</small>
          </span>
        </label>
        <p className="ai-generator-summary">
          <Icon name="info" size={16} />
          <span>
            {form.perLap
              ? `${form.count} in each of ${form.laps} laps (${aiTotal(form)} in all), ${form.seconds} seconds each.`
              : `Spread over ${form.laps} lap${form.laps === 1 ? "" : "s"}, ${form.seconds} seconds each.`}
          </span>
        </p>
        {room === 0 && (
          <p className="quiz-action-error" role="alert">
            This quiz has the most questions it can hold.
          </p>
        )}
        {error && (
          <p className="quiz-action-error" role="alert">
            <Icon name="warning" size={16} />
            {error}
          </p>
        )}
        <div className="ai-generator-actions">
          <Button variant="secondary" onClick={onClose} disabled={loading}>
            Cancel
          </Button>
          <Button
            onClick={generate}
            loading={loading}
            disabled={capReached || room === 0}
            {...clickAttr("quiz.ai_generate")}
          >
            <Icon name="sparkles" size={18} />
            {loading ? "Drafting questions" : "Draft questions"}
          </Button>
        </div>
        <small className="ai-generator-note">
          Check every draft for accuracy before you approve it.
        </small>
      </div>
    </Modal>
  );
}

function QuestionListItem({
  question,
  number,
  active,
  canUp,
  canDown,
  busy,
  onEdit,
  onMove,
  onDuplicate,
  onDelete,
  onApprove,
}: {
  question: EditableQuestion;
  number: number;
  active: boolean;
  canUp: boolean;
  canDown: boolean;
  busy: boolean;
  onEdit: () => void;
  onMove: (direction: -1 | 1) => void;
  onDuplicate: () => void;
  onDelete: () => void;
  onApprove: () => void;
}) {
  const draft = question.status === "draft";
  return (
    <div className={`question-list-item ${active ? "is-active" : ""} ${draft ? "is-draft" : ""}`}>
      <button className="question-list-main" onClick={onEdit}>
        <span>{number}</span>
        <span>
          <strong>{question.text || "Untitled question"}</strong>
          <small>
            {draft && <em className="draft-badge">Draft · not played</em>}
            {question.aiGenerated && !draft && <em className="ai-tag">AI</em>}
            {question.topic || "No topic"} · Correct: {question.correct || "not set"}
          </small>
        </span>
        <Icon name="arrowRight" size={18} />
      </button>
      <div className="question-item-actions">
        {draft && (
          <button className="approve-action" disabled={busy || !question.id} onClick={onApprove}>
            Approve
          </button>
        )}
        <button
          disabled={!canUp}
          onClick={() => onMove(-1)}
          aria-label={`Move question ${number} up`}
        >
          Move up
        </button>
        <button
          disabled={!canDown}
          onClick={() => onMove(1)}
          aria-label={`Move question ${number} down`}
        >
          Move down
        </button>
        {!draft && <button onClick={onDuplicate}>Duplicate</button>}
        <button className="delete-action" onClick={onDelete}>
          Delete
        </button>
      </div>
    </div>
  );
}

/** B20: ask the AI to redo one saved draft. `disabled` says why it can't right now. */
type RewriteControl = {
  busy: AiRewriteMode | null;
  disabled: string;
  error: string;
  onRewrite: (mode: AiRewriteMode) => void;
};

const REWRITE_MODES: ReadonlyArray<{ mode: AiRewriteMode; label: string }> = [
  { mode: "rewrite", label: "Rewrite" },
  { mode: "harder", label: "Make harder" },
  { mode: "easier", label: "Make easier" },
];

function QuestionForm({
  question,
  laps,
  onChange,
  onSave,
  onCancel,
  errors,
  rewrite,
}: {
  question: EditableQuestion;
  laps: number;
  onChange: (question: EditableQuestion) => void;
  onSave: () => void;
  onCancel: () => void;
  errors: QuestionErrors;
  rewrite?: RewriteControl;
}) {
  const updateOption = (index: number, value: string) => {
    const options = [...question.options] as Options;
    options[index] = value;
    onChange({ ...question, options });
  };
  const seconds = SECONDS_CHOICES.includes(question.seconds)
    ? SECONDS_CHOICES
    : [...SECONDS_CHOICES, question.seconds].sort((a, b) => a - b);
  const fieldError = (key: keyof QuestionErrors) =>
    errors[key] && (
      <small role="alert">
        <Icon name="warning" size={15} />
        {errors[key]}
      </small>
    );
  return (
    <div className="question-form">
      <div className="question-form-heading">
        <div>
          <span className="screen-kicker">Question editor</span>
          <h2>{question.id ? "Edit question" : "New question"}</h2>
        </div>
      </div>
      {question.status === "draft" && (
        <p className="draft-note">
          <Icon name="info" size={16} />
          An AI draft. It stays a draft after you edit it, and isn't played until you approve it.
        </p>
      )}
      {question.status === "draft" && question.id && rewrite && (
        <div className="ai-rewrite" role="group" aria-label="Ask AI to change this draft">
          <span className="ai-rewrite__label">
            <Icon name="sparkles" size={16} /> Ask AI
          </span>
          {REWRITE_MODES.map(({ mode, label }) => (
            <Button
              key={mode}
              type="button"
              variant="secondary"
              size="sm"
              loading={rewrite.busy === mode}
              disabled={rewrite.busy !== null || Boolean(rewrite.disabled)}
              onClick={() => rewrite.onRewrite(mode)}
            >
              {label}
            </Button>
          ))}
          {(rewrite.error || rewrite.disabled) && (
            <small
              className={rewrite.error ? "ai-rewrite__error" : "field-hint"}
              role={rewrite.error ? "alert" : undefined}
            >
              {rewrite.error || rewrite.disabled}
            </small>
          )}
        </div>
      )}
      <label className={errors.text ? "has-error" : ""}>
        <span>Question</span>
        <textarea
          value={question.text}
          maxLength={2000}
          onInput={(event) => onChange({ ...question, text: event.currentTarget.value })}
          rows={4}
        />
        {fieldError("text")}
      </label>
      <fieldset>
        <legend>Answer options</legend>
        {question.options.map((option, index) => {
          const key = `option${index}` as keyof QuestionErrors;
          return (
            <label className={errors[key] ? "has-error option-field" : "option-field"} key={index}>
              <span>{LETTERS[index]}</span>
              <input
                value={option}
                maxLength={500}
                onInput={(event) => updateOption(index, event.currentTarget.value)}
                aria-label={`Option ${LETTERS[index]}`}
              />
              {fieldError(key)}
            </label>
          );
        })}
      </fieldset>
      <div className="question-form-grid">
        <label className={errors.correct ? "has-error" : ""}>
          <span>Correct answer</span>
          <select
            value={question.correct}
            onChange={(event) =>
              onChange({
                ...question,
                correct: event.currentTarget.value as EditableQuestion["correct"],
              })
            }
          >
            <option value="">Choose</option>
            {LETTERS.map((letter) => (
              <option key={letter}>{letter}</option>
            ))}
          </select>
          {fieldError("correct")}
        </label>
        <label className={errors.topic ? "has-error" : ""}>
          <span>Topic (optional)</span>
          <input
            value={question.topic}
            maxLength={100}
            onInput={(event) => onChange({ ...question, topic: event.currentTarget.value })}
            placeholder="For example, Pricing"
          />
          {fieldError("topic")}
        </label>
        <label>
          <span>Seconds</span>
          <select
            value={question.seconds}
            onChange={(event) =>
              onChange({ ...question, seconds: Number(event.currentTarget.value) })
            }
          >
            {seconds.map((value) => (
              <option key={value} value={value}>
                {value} seconds
              </option>
            ))}
          </select>
        </label>
        <label>
          <span>Lap</span>
          <select
            value={question.lap}
            onChange={(event) => onChange({ ...question, lap: Number(event.currentTarget.value) })}
          >
            {Array.from({ length: laps }, (_, index) => (
              <option key={index + 1} value={index + 1}>
                Lap {index + 1}
              </option>
            ))}
          </select>
        </label>
      </div>
      <label className={errors.explanation ? "has-error" : ""}>
        <span>Explanation (optional, shown when answers are released)</span>
        <textarea
          value={question.explanation}
          maxLength={2000}
          rows={2}
          onInput={(event) => onChange({ ...question, explanation: event.currentTarget.value })}
        />
        {fieldError("explanation")}
      </label>
      <div className="question-form-actions">
        <Button variant="secondary" onClick={onCancel}>
          Cancel
        </Button>
        <Button onClick={onSave}>Save question</Button>
      </div>
    </div>
  );
}

/** Each lap's optional "questions per student" (x of n). */
function LapSettings({
  quiz,
  onChange,
}: {
  quiz: EditableQuiz;
  onChange: (laps: EditableQuiz["laps"]) => void;
}) {
  const counts = lapCounts(quiz);
  return (
    <div className="lap-settings">
      <div className="lap-settings-heading">
        <h3>Questions per student</h3>
        <p>
          Optional. Each student gets this many of a lap's questions, picked for them and the same
          if they reload. Scores count only the questions each student was given.
        </p>
      </div>
      <ul>
        {quiz.laps.map((lap) => {
          const count = counts.find((c) => c.lap === lap.lap) ?? { total: 0, approved: 0 };
          const x = lap.questionsPerStudent ?? null;
          return (
            <li key={lap.lap}>
              <label>
                <span>Lap {lap.lap}</span>
                <select
                  value={x == null ? "" : String(x)}
                  disabled={count.total === 0}
                  onChange={(event) => {
                    const value = event.currentTarget.value;
                    onChange(
                      quiz.laps.map((l) =>
                        l.lap === lap.lap
                          ? { lap: l.lap, questionsPerStudent: value ? Number(value) : null }
                          : l,
                      ),
                    );
                  }}
                >
                  <option value="">All {count.total}</option>
                  {Array.from({ length: Math.max(0, count.total - 1) }, (_, i) => i + 1).map(
                    (value) => (
                      <option key={value} value={value}>
                        {value} of {count.total}
                      </option>
                    ),
                  )}
                </select>
              </label>
              <small>
                {count.total === 0
                  ? "No questions yet"
                  : `${count.approved} approved${count.total > count.approved ? `, ${count.total - count.approved} draft` : ""}`}
              </small>
            </li>
          );
        })}
      </ul>
    </div>
  );
}

export function QuizEditorScreen({
  initial,
  onBack,
  onReload,
}: {
  initial: EditableQuiz;
  onBack: () => void;
  onReload: () => void;
}) {
  const [quiz, setQuizState] = useState<EditableQuiz>(initial);
  const quizRef = useRef(initial);
  const dirty = useRef(false);
  const busy = useRef(false);
  const timer = useRef<number | null>(null);
  const [saveState, setSaveState] = useState<SaveState>("saved");
  const [saveMessage, setSaveMessage] = useState("");
  const [working, setWorking] = useState(false);
  const [selectedKey, setSelectedKey] = useState<string | null>(initial.questions[0]?.key ?? null);
  const [draft, setDraft] = useState<EditableQuestion | null>(initial.questions[0] ?? null);
  const [formOpen, setFormOpen] = useState(false);
  const [errors, setErrors] = useState<QuestionErrors>({});
  const [deleteKey, setDeleteKey] = useState<string | null>(null);
  const [aiOpen, setAiOpen] = useState(false);
  const [rewriting, setRewriting] = useState<AiRewriteMode | null>(null);
  const [rewriteError, setRewriteError] = useState("");
  const notify = (text: string) => {
    if (text) showToast(text);
  };
  const [actionError, setActionError] = useState("");
  const [lapError, setLapError] = useState("");

  const setQuiz = (next: EditableQuiz) => {
    quizRef.current = next;
    setQuizState(next);
  };

  useEffect(() => {
    const warn = (event: BeforeUnloadEvent) => {
      if (dirty.current || busy.current) event.preventDefault();
    };
    window.addEventListener("beforeunload", warn);
    return () => {
      window.removeEventListener("beforeunload", warn);
      if (timer.current !== null) window.clearTimeout(timer.current);
    };
  }, []);

  function schedule(ms: number) {
    if (timer.current !== null) window.clearTimeout(timer.current);
    timer.current = window.setTimeout(() => {
      timer.current = null;
      void flush();
    }, ms);
  }

  async function flush() {
    if (busy.current || !dirty.current) return;
    const snapshot = quizRef.current;
    if (!snapshot.title.trim()) {
      setSaveState("blocked");
      setSaveMessage("Give the quiz a title to save it.");
      return;
    }
    const problems = poolProblems(snapshot);
    if (problems.length > 0) {
      setSaveState("blocked");
      setSaveMessage(problems[0]);
      return;
    }
    busy.current = true;
    dirty.current = false;
    setWorking(true);
    setSaveState("saving");
    setSaveMessage("");
    try {
      const saved = await updateQuiz(snapshot.id, toInput(snapshot));
      setQuiz(mergeSaved(quizRef.current, snapshot.questions, saved));
      setSaveState(dirty.current ? "unsaved" : "saved");
    } catch (error) {
      dirty.current = true;
      setSaveMessage(quizErrorMessage(error));
      setSaveState(
        error instanceof ApiError && error.code === "quiz_edit_conflict" ? "conflict" : "failed",
      );
      busy.current = false;
      setWorking(false);
      return;
    }
    busy.current = false;
    setWorking(false);
    if (dirty.current) schedule(0);
  }

  /** Every change goes through here: it keeps the quiz valid and saves it shortly after. */
  function change(next: EditableQuiz, delay = 600) {
    setQuiz(normalise(next));
    dirty.current = true;
    notify("");
    setActionError("");
    if (saveState !== "conflict") {
      setSaveState("unsaved");
      schedule(delay);
    }
  }

  const ready = saveState === "saved" && !working;

  /** After a conflict: load the latest version, put my edits on top of it and save them over it. */
  async function keepMine() {
    if (busy.current) return;
    busy.current = true;
    setWorking(true);
    setSaveState("saving");
    setSaveMessage("");
    try {
      const latest = fromDetail(await getQuiz(quizRef.current.id));
      setQuiz(rebaseOnLatest(quizRef.current, latest));
    } catch (error) {
      setSaveMessage(quizErrorMessage(error));
      setSaveState("conflict");
      return;
    } finally {
      busy.current = false;
      setWorking(false);
    }
    dirty.current = true;
    await flush();
  }

  async function approve(ids: string[]) {
    if (!ready || ids.length === 0) return;
    busy.current = true;
    setWorking(true);
    setActionError("");
    try {
      const result = await approveQuestions(quizRef.current.id, ids);
      setQuiz(applyApproval(quizRef.current, result));
      notify(`${ids.length} question${ids.length === 1 ? "" : "s"} approved.`);
    } catch (error) {
      notify("");
      if (error instanceof ApiError && error.code === "quiz_edit_conflict") {
        setSaveMessage(quizErrorMessage(error));
        setSaveState("conflict");
      } else {
        setActionError(`Couldn't approve: ${quizErrorMessage(error)}`);
      }
    } finally {
      busy.current = false;
      setWorking(false);
    }
  }

  /** B20: the AI redoes the open draft on the server; the quiz is reloaded so its version stays current. */
  async function rewriteDraft(mode: AiRewriteMode) {
    const id = draft?.id;
    if (!ready || !id) return;
    busy.current = true;
    setWorking(true);
    setRewriting(mode);
    setRewriteError("");
    try {
      await rewriteQuestion(id, mode);
      const fresh = fromDetail(await getQuiz(quizRef.current.id));
      setQuiz(fresh);
      const same = fresh.questions.find((q) => q.id === id);
      if (same) {
        setSelectedKey(same.key);
        setDraft({ ...same, options: [...same.options] as Options });
        setErrors({});
      }
      notify(
        mode === "rewrite"
          ? "Draft rewritten. Check it, then approve it."
          : `Draft made ${mode}. Check it, then approve it.`,
      );
    } catch (error) {
      setRewriteError(aiErrorMessage(error));
    } finally {
      busy.current = false;
      setWorking(false);
      setRewriting(null);
    }
  }

  function saveQuestion() {
    if (!draft) return;
    const found = validateQuestion(draft);
    setErrors(found);
    if (Object.keys(found).length > 0) return;
    const exists = quiz.questions.some((q) => q.key === draft.key);
    if (!exists && quiz.questions.length >= MAX_QUESTIONS) return;
    change(
      {
        ...quiz,
        questions: exists
          ? quiz.questions.map((q) => (q.key === draft.key ? draft : q))
          : [...quiz.questions, draft],
      },
      0,
    );
    setSelectedKey(draft.key);
    setFormOpen(false);
  }

  function editQuestion(question: EditableQuestion) {
    setRewriteError("");
    setSelectedKey(question.key);
    setDraft({ ...question, options: [...question.options] as Options });
    setErrors({});
    setFormOpen(true);
  }

  function moveQuestion(key: string, direction: -1 | 1) {
    const inLap = (lap: number) => quiz.questions.filter((q) => q.lap === lap);
    const question = quiz.questions.find((q) => q.key === key);
    if (!question) return;
    const lap = inLap(question.lap);
    const target = lap[lap.indexOf(question) + direction];
    if (!target) return;
    const questions = [...quiz.questions];
    const a = questions.indexOf(question);
    const b = questions.indexOf(target);
    [questions[a], questions[b]] = [questions[b], questions[a]];
    change({ ...quiz, questions }, 0);
  }

  function duplicateQuestion(key: string) {
    if (quiz.questions.length >= MAX_QUESTIONS) return;
    const source = quiz.questions.find((q) => q.key === key);
    if (!source || source.status === "draft") return;
    const copy: EditableQuestion = {
      ...source,
      key: newKey(),
      id: null,
      aiGenerated: false,
      status: "approved",
      text: `${source.text} (copy)`.slice(0, 2000),
      options: [...source.options] as Options,
    };
    const questions = [...quiz.questions];
    questions.splice(questions.indexOf(source) + 1, 0, copy);
    change({ ...quiz, questions }, 0);
  }

  function deleteQuestion(key: string) {
    change({ ...quiz, questions: quiz.questions.filter((q) => q.key !== key) }, 0);
    if (selectedKey === key) {
      setSelectedKey(null);
      setDraft(null);
      setFormOpen(false);
    }
  }

  function setLaps(count: number) {
    const result = setLapCount(quiz, count);
    if ("error" in result) {
      setLapError(result.error);
      return;
    }
    setLapError("");
    change(result.quiz, 0);
  }

  async function afterGeneration(count: number) {
    setAiOpen(false);
    try {
      const fresh = fromDetail(await getQuiz(quiz.id));
      setQuiz(fresh);
      const firstDraft = fresh.questions.find((q) => q.status === "draft");
      if (firstDraft) {
        setSelectedKey(firstDraft.key);
        setDraft(firstDraft);
      }
      notify(
        `${count} draft question${count === 1 ? "" : "s"} added. Check each one, then approve it.`,
      );
    } catch (error) {
      setActionError(
        `The drafts were saved, but the quiz couldn't be reloaded: ${quizErrorMessage(error)} Reload the page to see them.`,
      );
    }
  }

  const drafts = draftIds(quiz);
  const problems = readyProblems(quiz);
  const grouped = quiz.laps.map(({ lap }) => ({
    lap,
    questions: quiz.questions.filter((q) => q.lap === lap),
  }));
  const deleting = quiz.questions.find((q) => q.key === deleteKey);
  const full = quiz.questions.length >= MAX_QUESTIONS;
  let number = 0;

  return (
    <div className={`editor-screen ${formOpen ? "is-form-open" : ""}`}>
      <header className="editor-header">
        <button className="back-to-library" onClick={onBack}>
          <Icon name="arrowRight" size={18} />
          Quizzes
        </button>
        <div>
          <span className="screen-kicker">{quiz.courseCode} quiz</span>
          <h1>{quiz.title || "Untitled quiz"}</h1>
        </div>
        <SaveIndicator
          state={saveState}
          message={saveMessage}
          onRetry={() => void flush()}
          onReload={onReload}
          onKeepMine={() => void keepMine()}
        />
      </header>
      <Card className="quiz-settings">
        <h2>Quiz settings</h2>
        <div>
          <label>
            <span>Title</span>
            <input
              value={quiz.title}
              maxLength={200}
              onInput={(event) => change({ ...quiz, title: event.currentTarget.value })}
            />
          </label>
          <label>
            <span>Default seconds</span>
            <select
              value={quiz.defaultSeconds}
              onChange={(event) =>
                change({ ...quiz, defaultSeconds: Number(event.currentTarget.value) }, 0)
              }
            >
              {(SECONDS_CHOICES.includes(quiz.defaultSeconds)
                ? SECONDS_CHOICES
                : [...SECONDS_CHOICES, quiz.defaultSeconds].sort((a, b) => a - b)
              ).map((value) => (
                <option key={value} value={value}>
                  {value}
                </option>
              ))}
            </select>
          </label>
          <label>
            <span>Number of laps</span>
            <select
              value={quiz.laps.length}
              onChange={(event) => setLaps(Number(event.currentTarget.value))}
            >
              {Array.from({ length: MAX_LAPS }, (_, i) => i + 1).map((value) => (
                <option key={value} value={value}>
                  {value}
                </option>
              ))}
            </select>
          </label>
        </div>
        {lapError && (
          <p className="quiz-action-error" role="alert">
            <Icon name="warning" size={16} />
            {lapError}
          </p>
        )}
        <label className="quiz-switch">
          <input
            type="checkbox"
            role="switch"
            checked={quiz.randomise}
            onChange={(event) => change({ ...quiz, randomise: event.currentTarget.checked }, 0)}
          />
          <span>
            <strong>Randomise questions</strong>
            <small>
              Each student gets their own order within each lap. It stays the same if they reload.
            </small>
          </span>
        </label>
        <label className="quiz-switch">
          <input
            type="checkbox"
            role="switch"
            checked={quiz.instantFeedback}
            onChange={(event) =>
              change({ ...quiz, instantFeedback: event.currentTarget.checked }, 0)
            }
          />
          <span>
            <strong>Show right/wrong after each answer</strong>
            <small>Students may share answers with classmates.</small>
          </span>
        </label>
        <label className="quiz-switch">
          <input
            type="checkbox"
            role="switch"
            checked={quiz.lapMode === "lecturer"}
            onChange={(event) =>
              change({ ...quiz, lapMode: event.currentTarget.checked ? "lecturer" : "auto" }, 0)
            }
          />
          <span>
            <strong>Wait for me to open each lap</strong>
            <small>
              Off: after you start the quiz, the next lap opens on its own when everyone has finished.
            </small>
          </span>
        </label>
        <label className="field quiz-coach">
          <span>AI coach during the quiz</span>
          <select
            value={quiz.aiCoach}
            onChange={(event) =>
              change({ ...quiz, aiCoach: event.currentTarget.value as EditableQuiz["aiCoach"] }, 0)
            }
          >
            <option value="off">Off</option>
            <option value="questions">A note after each question</option>
            <option value="end">A summary after the quiz</option>
            <option value="both">Both</option>
          </select>
          <small>
            Explains what the class seems to misunderstand, with a real-world example for their programme. It
            sees only counts, never names.
          </small>
        </label>
        <LapSettings quiz={quiz} onChange={(laps) => change({ ...quiz, laps }, 0)} />
      </Card>
      <div className="editor-summary">
        <span>
          {quiz.questions.length} question{quiz.questions.length === 1 ? "" : "s"} ·{" "}
          {quiz.laps.length} lap{quiz.laps.length === 1 ? "" : "s"}
          {drafts.length > 0 && ` · ${drafts.length} to approve`}
        </span>
        <QuizStatusBadge status={quiz.status} />
        {quiz.status === "ready" ? (
          <Button variant="secondary" onClick={() => change({ ...quiz, status: "draft" }, 0)}>
            Back to draft
          </Button>
        ) : (
          <Button
            variant="secondary"
            disabled={problems.length > 0}
            onClick={() => change({ ...quiz, status: "ready" }, 0)}
          >
            Mark as ready
          </Button>
        )}
      </div>
      {quiz.status === "draft" && problems.length > 0 && (
        <div className="ready-reasons">
          <strong>Before marking ready:</strong>
          <ul>
            {problems.map((reason) => (
              <li key={reason}>
                <Icon name="warning" size={15} />
                {reason}
              </li>
            ))}
          </ul>
        </div>
      )}
      {actionError && (
        <p className="quiz-action-error" role="alert">
          <Icon name="warning" size={16} />
          {actionError}
        </p>
      )}
      <div className="editor-layout">
        <section className="question-list-panel">
          <div className="panel-heading">
            <div>
              <h2>Questions</h2>
            </div>
            <div className="panel-heading-actions">
              <button
                className="ai-generate-button"
                disabled={!ready || full}
                title={ready ? undefined : "Wait until your changes are saved"}
                onClick={() => setAiOpen(true)}
              >
                <Icon name="sparkles" size={18} />
                Draft with AI
              </button>
              <Button
                disabled={full}
                onClick={() => {
                  const question = emptyQuestion(1, quiz.defaultSeconds);
                  setDraft(question);
                  setSelectedKey(question.key);
                  setErrors({});
                  setFormOpen(true);
                }}
              >
                Add question
              </Button>
            </div>
          </div>
          {drafts.length > 0 && (
            <div className="approve-bar">
              <span>
                {drafts.length} AI draft{drafts.length === 1 ? "" : "s"} waiting. Drafts are never
                played until approved.
              </span>
              <Button
                variant="secondary"
                size="sm"
                disabled={!ready}
                onClick={() => void approve(drafts)}
              >
                <Icon name="check" size={16} />
                Approve all {drafts.length}
              </Button>
            </div>
          )}
          {grouped.map((group) => (
            <div className="lap-group" key={group.lap}>
              <h3>
                Lap {group.lap}
                <span>{group.questions.length}</span>
              </h3>
              {group.questions.length === 0 ? (
                <p className="empty-lap">No questions in this lap.</p>
              ) : (
                group.questions.map((question, index) => {
                  number += 1;
                  return (
                    <QuestionListItem
                      key={question.key}
                      question={question}
                      number={number}
                      active={selectedKey === question.key}
                      canUp={index > 0}
                      canDown={index < group.questions.length - 1}
                      busy={!ready}
                      onEdit={() => editQuestion(question)}
                      onMove={(direction) => moveQuestion(question.key, direction)}
                      onDuplicate={() => duplicateQuestion(question.key)}
                      onDelete={() => setDeleteKey(question.key)}
                      onApprove={() => question.id && void approve([question.id])}
                    />
                  );
                })
              )}
            </div>
          ))}
        </section>
        <section className="question-form-panel">
          {draft ? (
            <QuestionForm
              question={draft}
              laps={quiz.laps.length}
              onChange={setDraft}
              onSave={saveQuestion}
              onCancel={() => setFormOpen(false)}
              errors={errors}
              rewrite={{
                busy: rewriting,
                error: rewriteError,
                disabled:
                  rewriting !== null ? "" : !ready ? "Wait until your changes are saved." : "",
                onRewrite: (mode) => void rewriteDraft(mode),
              }}
            />
          ) : (
            <div className="select-question-state">
              <Icon name="quiz" />
              <h2>Select a question</h2>
              <p>Choose a question to edit or add a new one.</p>
            </div>
          )}
        </section>
      </div>
      {aiOpen && (
        <AIQuestionGeneratorDialog
          quiz={quiz}
          onClose={() => setAiOpen(false)}
          onGenerated={(count) => void afterGeneration(count)}
        />
      )}
      <Modal
        open={Boolean(deleting)}
        onClose={() => setDeleteKey(null)}
        icon={<Icon name="warning" />}
        title="Delete this question?"
        description="It's removed from the quiz when your changes are saved."
        actions={
          <>
            <Button variant="secondary" onClick={() => setDeleteKey(null)}>
              Keep question
            </Button>
            <Button
              variant="danger"
              onClick={() => {
                if (deleteKey) deleteQuestion(deleteKey);
                setDeleteKey(null);
              }}
            >
              Delete question
            </Button>
          </>
        }
      />
    </div>
  );
}

/** Loads a quiz for the editor; "Load latest" after a conflict loads it again. */
function QuizEditorRoute({ id, onBack }: { id: string; onBack: () => void }) {
  const [state, setState] = useState<
    | { kind: "loading" }
    | { kind: "error"; message: string }
    | { kind: "ready"; quiz: EditableQuiz; loadedAt: number }
  >({ kind: "loading" });
  const load = () => {
    setState({ kind: "loading" });
    void getQuiz(id)
      .then((quiz) => setState({ kind: "ready", quiz: fromDetail(quiz), loadedAt: Date.now() }))
      .catch((error) => setState({ kind: "error", message: quizErrorMessage(error) }));
  };
  useEffect(load, [id]);

  if (state.kind === "loading") {
    return (
      <div className="library-loading" aria-busy="true">
        {[1, 2, 3].map((item) => (
          <LoadingSkeleton key={item} />
        ))}
      </div>
    );
  }
  if (state.kind === "error") {
    return (
      <div className="library-state is-error" role="alert">
        <span>
          <Icon name="warning" />
        </span>
        <h2>Couldn’t open this quiz</h2>
        <p>{state.message}</p>
        <div className="library-state-actions">
          <Button variant="secondary" onClick={onBack}>
            Back to quizzes
          </Button>
          <Button onClick={load}>
            <Icon name="refresh" size={18} />
            Try again
          </Button>
        </div>
      </div>
    );
  }
  return (
    <QuizEditorScreen key={state.loadedAt} initial={state.quiz} onBack={onBack} onReload={load} />
  );
}

export default function LecturerPrototype() {
  const initialRoute = parseLecturerRoute();
  const [route, setRoute] = useState(initialRoute);
  const [user, setUser] = useState<StaffUser | null>(null);
  // F61: usage events follow the signed-in user's "Share usage data" setting
  useEffect(() => setUsageSharing(user ? user.shareUsage !== false : null), [user]);
  const userId = user?.id;
  useEffect(() => {
    if (!userId) return;
    startAnalytics();
    track("app.open");
  }, [userId]);
  // F70: a fixed name per page, never the id in the address
  useEffect(() => {
    if (userId && route.page !== "login") trackScreen(LECTURER_SCREENS[route.page]);
  }, [userId, user?.shareUsage, route.page]);
  const [quizzes, setQuizzes] = useState<QuizSummary[]>([]);
  const [flags, setFlags] = useState<LecturerFlags>({ ...initialFlags, loading: true });
  const [actionError, setActionError] = useState("");
  const [newQuizOpen, setNewQuizOpen] = useState(false);
  const [showInstallInvite, setShowInstallInvite] = useState(false);

  useEffect(() => {
    const onPopState = () => setRoute(parseLecturerRoute());
    window.addEventListener("popstate", onPopState);
    return () => window.removeEventListener("popstate", onPopState);
  }, []);

  const refreshQuizzes = () => {
    setFlags((current) => ({ ...current, loading: true, libraryError: false }));
    void listQuizzes()
      .then((items) => {
        setQuizzes(items);
        setFlags({ loading: false, libraryError: false });
      })
      .catch(() => setFlags({ loading: false, libraryError: true }));
  };
  // the library is reloaded each time it is shown, so it reflects saves made in the editor
  useEffect(() => {
    if (user && route.page === "quizzes") refreshQuizzes();
  }, [user, route.page]);
  const [restoring, setRestoring] = useState(true);
  // After a reload the access token is gone: get a new one from the HttpOnly refresh cookie.
  useEffect(() => {
    let alive = true;
    void restoreSession()
      .then((restored) => {
        // Admins have their own portal (F16): keep showing "Loading" while the browser moves there.
        if (restored?.role === "ADMIN") {
          alive = false;
          window.location.replace("/admin");
          return;
        }
        if (alive && restored) setUser((current) => current ?? restored);
      })
      .finally(() => {
        if (alive) setRestoring(false);
      });
    const stopListening = onSignedOut(() => setUser(null));
    return () => {
      alive = false;
      stopListening();
    };
  }, []);

  function go(page: LecturerPage, id?: string) {
    setActionError("");
    const path =
      page === "login"
        ? "/login"
        : page === "quizzes"
          ? "/lecturer/quizzes"
          : page === "editor"
            ? `/lecturer/quizzes/${encodeURIComponent(id ?? "")}`
            : page === "course"
              ? `/lecturer/courses/${encodeURIComponent(id ?? "")}`
              : page === "class"
                ? `/lecturer/classes/${encodeURIComponent(id ?? "")}`
                : `/lecturer/${page}`;
    navigate(path);
  }

  function duplicate(id: string) {
    setActionError("");
    void getQuiz(id)
      .then((source) => {
        const { input, skippedDrafts } = duplicateInput(source);
        return createQuizRequest(input).then((copy) => {
          refreshQuizzes();
          if (skippedDrafts > 0)
            setActionError(
              `Copied without its ${skippedDrafts} unapproved draft${skippedDrafts === 1 ? "" : "s"}.`,
            );
          return copy;
        });
      })
      .catch((error) => setActionError(quizErrorMessage(error)));
  }

  function remove(id: string) {
    setActionError("");
    void deleteQuiz(id)
      .then(() => setQuizzes((current) => current.filter((quiz) => quiz.id !== id)))
      .catch((error) => setActionError(quizErrorMessage(error)));
  }

  if (!user && restoring) {
    return (
      <main className="lecturer-login" aria-busy="true">
        <p role="status">Loading your account…</p>
      </main>
    );
  }
  if (!user || route.page === "login")
    return (
      <LoginScreen
        onSuccess={(signedInUser) => {
          setUser(signedInUser);
          setShowInstallInvite(true);
          go("quizzes");
        }}
      />
    );
  let content: ReactNode;
  // SessionsScreen (F8) no longer reads its legacy `quizzes` prop: it lists each course's quizzes itself.
  if (route.page === "sessions") content = <SessionsScreen quizzes={[]} />;
  else if (route.page === "reports") content = <ReportsScreen />;
  else if (route.page === "courses")
    content = <CourseListScreen assistant={isAssistant(user)} onOpen={(id) => go("course", id)} />;
  else if (route.page === "assistants" && !isAssistant(user)) content = <Assistants />;
  else if (!isAssistant(user) && (route.page === "classes" || (route.page === "class" && route.id)))
    content = (
      <ClassesArea
        classId={route.page === "class" ? (route.id ?? null) : null}
        onOpen={(id) => go("class", id)}
        onBack={() => go("classes")}
      />
    );
  else if (route.page === "course" && route.id)
    content = (
      <CourseScreen
        key={route.id}
        courseId={route.id}
        assistant={isAssistant(user)}
        onBack={() => go("courses")}
      />
    );
  else if (route.page === "editor" && route.id)
    content = <QuizEditorRoute key={route.id} id={route.id} onBack={() => go("quizzes")} />;
  else
    content = (
      <>
        <QuizLibraryScreen
          quizzes={quizzes}
          flags={flags}
          actionError={actionError}
          onOpen={(id) => go("editor", id)}
          onNew={() => setNewQuizOpen(true)}
          onDuplicate={duplicate}
          onDelete={remove}
          onRetry={refreshQuizzes}
        />
        <NewQuizDialog
          open={newQuizOpen}
          onClose={() => setNewQuizOpen(false)}
          onCreated={(quiz) => {
            setNewQuizOpen(false);
            go("editor", quiz.id);
          }}
          onManageCourses={() => {
            setNewQuizOpen(false);
            go("courses");
          }}
        />
      </>
    );

  return (
    <LecturerAppShell
      page={route.page}
      user={user}
      onUserUpdate={setUser}
      onNavigate={(page) => go(page)}
      onSignOut={() => {
        clearStoredUser();
        setUser(null);
        go("login");
      }}
    >
      {showInstallInvite && <InstallInvite />}
      {!isAssistant(user) && <PushPermissionCard requester={request} />}
      {content}
    </LecturerAppShell>
  );
}

/** F61: the staff "Share usage data" switch (B41). */
function UsageSwitch({ user, onSaved }: { user: StaffUser; onSaved: (user: StaffUser) => void }) {
  const [on, setOn] = useState(user.shareUsage !== false);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState("");
  async function change(next: boolean) {
    setOn(next);
    setBusy(true);
    setProblem("");
    try {
      const saved = await saveUsageSharing(request, next);
      setOn(saved.shareUsage !== false);
      onSaved({ ...user, shareUsage: saved.shareUsage });
    } catch {
      setOn(user.shareUsage !== false);
      setProblem("That couldn't be saved. Try again.");
    } finally {
      setBusy(false);
    }
  }
  return (
    <>
      <label className="toggle-row profile-setting">
        <span>
          Share usage data
          <span className="profile-setting__hint">{SHARE_USAGE_HINT}</span>
        </span>
        <input
          type="checkbox"
          role="switch"
          checked={on}
          disabled={busy}
          onChange={(event) => void change(event.currentTarget.checked)}
        />
        <span className="toggle-track" aria-hidden="true">
          <span />
        </span>
      </label>
      {problem && <p role="alert">{problem}</p>}
    </>
  );
}
