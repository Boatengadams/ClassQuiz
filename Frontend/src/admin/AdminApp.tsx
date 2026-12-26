import { lazy, Suspense, useEffect, useState, type FormEvent, type ReactNode } from "react";
import { authErrorMessage, login, logout, restoreSession, type StaffUser } from "../api/auth";
import { onSignedOut } from "../api/client";
import ChangePasswordDialog from "../components/ChangePasswordDialog";
import ClassQuizLogo from "../components/ClassQuizLogo";
import { Button, EmptyState, Icon, OfflineBanner, TextInput } from "../components/Foundation";
import { SkeletonList } from "../components/Skeleton";
import { ToastItem, ToastRegion } from "../components/Toast";
import { useOnline } from "../lecturer/CourseOnline";
import {
  adminPath,
  parseAdminRoute,
  sectionOf,
  type AdminRoute,
  type AdminSection,
  HEALTH_TABS,
  LECTURER_TABS,
} from "./adminRoutes";
import "./admin.css";
import { request } from "../api/client";
import {
  SHARE_USAGE_HINT,
  saveUsageSharing,
  setUsageSharing,
  startAnalytics,
  track,
  trackScreen,
} from "../observability/analytics";
import type { AnalyticsScreenName } from "../api/types";

const AdminVenues = lazy(() => import("./AdminVenues"));
const AdminInvites = lazy(() => import("./AdminInvites"));
const AdminAssistants = lazy(() => import("./AdminAssistants"));
const AdminCourses = lazy(() => import("./AdminCourses"));
const AdminLectures = lazy(() => import("./AdminLectures"));
const AdminLecturers = lazy(() => import("./AdminLecturers"));
const ClassesArea = lazy(() => import("../classes/ClassesArea"));
const AdminStudents = lazy(() => import("./AdminStudents"));
const StudentDetail = lazy(() => import("./StudentDetail"));
const SystemHealth = lazy(() => import("./SystemHealth"));
const AdminActivity = lazy(() => import("./ops/AdminActivity"));
const AdminLive = lazy(() => import("./ops/AdminLive"));
const AdminSettings = lazy(() => import("./ops/AdminSettings"));

type Gate =
  | { state: "checking" }
  | { state: "signed-out" }
  | { state: "not-admin"; user: StaffUser }
  | { state: "admin"; user: StaffUser };

const SECTIONS: { section: AdminSection; label: string }[] = [
  { section: "venues", label: "Venues" },
  { section: "lecturers", label: "Lecturers" },
  { section: "courses", label: "Courses" },
  { section: "classes", label: "Classes" },
  { section: "students", label: "Students" },
  { section: "health", label: "System health" },
];

/** F70: the names recorded when a page opens. */
const ADMIN_SCREENS: Record<AdminRoute["page"], AnalyticsScreenName> = {
  venues: "admin/venues",
  invites: "admin/invites",
  courses: "admin/courses",
  course: "admin/courses/id",
  students: "admin/students",
  student: "admin/students/id",
  lectures: "admin/lectures",
  lecturers: "admin/lecturers",
  assistants: "admin/assistants",
  classes: "admin/classes",
  class: "admin/classes/id",
  health: "admin/health",
  // F90: the contract's screen list is fixed, so the new System health tabs count as System health
  activity: "admin/health",
  live: "admin/health",
  settings: "admin/health",
};

/**
 * The admin portal (/admin/**): its own sign-in, menu and sign-out, separate from the lecturer area.
 * The server checks the ADMIN role on every admin call; this screen only keeps the two areas apart.
 */
export default function AdminApp() {
  const [gate, setGate] = useState<Gate>({ state: "checking" });
  const [route, setRoute] = useState<AdminRoute>(() => parseAdminRoute(window.location.pathname));
  const online = useOnline();
  const [passwordOpen, setPasswordOpen] = useState(false);
  const [passwordChanged, setPasswordChanged] = useState(false);

  useEffect(() => {
    let alive = true;
    void restoreSession().then((user) => {
      if (alive) setGate(gateFor(user));
    });
    const stop = onSignedOut(() => setGate({ state: "signed-out" }));
    const onPop = () => setRoute(parseAdminRoute(window.location.pathname));
    window.addEventListener("popstate", onPop);
    return () => {
      alive = false;
      stop();
      window.removeEventListener("popstate", onPop);
    };
  }, []);

  function go(next: AdminRoute) {
    window.history.pushState({}, "", adminPath(next));
    setRoute(next);
    window.scrollTo(0, 0);
  }

  // F61: usage events follow the signed-in admin's "Share usage data" setting
  const admin = gate.state === "admin" ? gate.user : null;
  useEffect(() => setUsageSharing(admin ? admin.shareUsage !== false : null), [admin]);
  const adminId = admin?.id;
  useEffect(() => {
    if (!adminId) return;
    startAnalytics();
    track("app.open");
  }, [adminId]);
  // F70: a fixed name per page, never the id in the address
  useEffect(() => {
    if (adminId) trackScreen(ADMIN_SCREENS[route.page]);
  }, [adminId, admin?.shareUsage, route.page]);

  async function signOut() {
    await logout().catch(() => undefined);
    setGate({ state: "signed-out" });
  }

  if (gate.state === "checking") {
    return (
      <PortalFrame offline={!online}>
        <SkeletonList rows={4} label="Checking your account" />
      </PortalFrame>
    );
  }
  if (gate.state === "signed-out") {
    return (
      <PortalFrame offline={!online}>
        <AdminSignIn onAdmin={(user) => setGate({ state: "admin", user })} />
      </PortalFrame>
    );
  }
  if (gate.state === "not-admin") {
    return (
      <PortalFrame offline={!online}>
        <div className="admin-refused">
          <EmptyState
            icon="warning"
            title="This is the admin portal"
            description={`You're signed in as ${gate.user.name}, a lecturer. Lecturers use the lecturer area.`}
            action={
              <div className="admin-refused__actions">
                <Button onClick={() => window.location.assign("/lecturer")}>
                  Go to the lecturer area
                </Button>
                <Button variant="secondary" onClick={() => void signOut()}>
                  Sign out
                </Button>
              </div>
            }
          />
        </div>
      </PortalFrame>
    );
  }

  const section = sectionOf(route);
  let content: ReactNode;
  if (route.page === "invites") content = <AdminInvites />;
  else if (route.page === "assistants") content = <AdminAssistants />;
  else if (route.page === "health") content = <SystemHealth offline={!online} />;
  else if (route.page === "activity") content = <AdminActivity />;
  else if (route.page === "live") content = <AdminLive />;
  else if (route.page === "settings") content = <AdminSettings />;
  else if (route.page === "students")
    content = <AdminStudents onOpen={(id) => go({ page: "student", id })} />;
  else if (route.page === "student")
    content = (
      <StudentDetail key={route.id} studentId={route.id} onBack={() => go({ page: "students" })} />
    );
  else if (route.page === "lectures") content = <AdminLectures />;
  else if (route.page === "classes" || route.page === "class")
    content = (
      <ClassesArea
        classId={route.page === "class" ? route.id : null}
        onOpen={(id) => go({ page: "class", id })}
        onBack={() => go({ page: "classes" })}
      />
    );
  else if (route.page === "lecturers")
    content = (
      <AdminLecturers
        onOpenCourse={(id) => go({ page: "course", id })}
        onInvite={() => go({ page: "invites" })}
      />
    );
  else if (route.page === "courses" || route.page === "course")
    content = (
      <AdminCourses
        courseId={route.page === "course" ? route.id : null}
        onOpen={(id) => go({ page: "course", id })}
        onBack={() => go({ page: "courses" })}
      />
    );
  else content = <AdminVenues offline={!online} />;

  return (
    <PortalFrame
      offline={!online}
      user={gate.user}
      onSignOut={() => void signOut()}
      onChangePassword={() => setPasswordOpen(true)}
      onUserUpdate={(user) => setGate({ state: "admin", user })}
    >
      <nav className="admin-nav" aria-label="Admin">
        {SECTIONS.map((item) => (
          <a
            key={item.section}
            href={adminPath({ page: item.section })}
            className={item.section === section ? "is-active" : ""}
            aria-current={item.section === section ? "page" : undefined}
            onClick={(event) => {
              if (event.metaKey || event.ctrlKey || event.shiftKey || event.button !== 0) return;
              event.preventDefault();
              go({ page: item.section });
            }}
          >
            {item.label}
          </a>
        ))}
      </nav>
      {section === "lecturers" && (
        <nav className="admin-subnav" aria-label="Lecturers">
          {LECTURER_TABS.map((tab) => (
            <a
              key={tab.page}
              href={adminPath({ page: tab.page })}
              className={route.page === tab.page ? "is-active" : ""}
              aria-current={route.page === tab.page ? "page" : undefined}
              onClick={(event) => {
                if (event.metaKey || event.ctrlKey || event.shiftKey || event.button !== 0) return;
                event.preventDefault();
                go({ page: tab.page });
              }}
            >
              {tab.label}
            </a>
          ))}
        </nav>
      )}
      {section === "health" && (
        <nav className="admin-subnav" aria-label="System health">
          {HEALTH_TABS.map((tab) => (
            <a
              key={tab.page}
              href={adminPath({ page: tab.page })}
              className={route.page === tab.page ? "is-active" : ""}
              aria-current={route.page === tab.page ? "page" : undefined}
              onClick={(event) => {
                if (event.metaKey || event.ctrlKey || event.shiftKey || event.button !== 0) return;
                event.preventDefault();
                go({ page: tab.page });
              }}
            >
              {tab.label}
            </a>
          ))}
        </nav>
      )}
      <Suspense fallback={<SkeletonList rows={4} label="Loading" />}>{content}</Suspense>
      <ChangePasswordDialog
        open={passwordOpen}
        onClose={() => setPasswordOpen(false)}
        onChanged={(user) => {
          setPasswordOpen(false);
          setPasswordChanged(true);
          setGate({ state: "admin", user });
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
    </PortalFrame>
  );
}

function gateFor(user: StaffUser | null): Gate {
  if (!user) return { state: "signed-out" };
  return user.role === "ADMIN" ? { state: "admin", user } : { state: "not-admin", user };
}

function PortalFrame({
  children,
  offline,
  user,
  onSignOut,
  onChangePassword,
  onUserUpdate,
}: {
  children: ReactNode;
  offline: boolean;
  user?: StaffUser;
  onSignOut?: () => void;
  onChangePassword?: () => void;
  onUserUpdate?: (user: StaffUser) => void;
}) {
  return (
    <div className="admin-shell">
      {offline && <OfflineBanner />}
      <header className="admin-header">
        <a className="admin-brand" href="/admin">
          <span className="app-mark app-mark--small">
            <ClassQuizLogo />
          </span>
          <strong>Class Quiz</strong>
          <span className="admin-badge">Admin</span>
        </a>
        {user && onSignOut && (
          <div className="admin-account">
            <span className="admin-user">{user.name}</span>
            {onChangePassword && (
              <Button variant="ghost" size="sm" onClick={onChangePassword}>
                Change password
              </Button>
            )}
            {onUserUpdate && <UsageSwitch user={user} onSaved={onUserUpdate} />}
            <Button variant="ghost" size="sm" onClick={onSignOut}>
              Sign out
            </Button>
          </div>
        )}
      </header>
      <main className="admin-main">{children}</main>
    </div>
  );
}

/** The admin's own sign-in. A lecturer account is refused here and signed out again at once. */
function AdminSignIn({ onAdmin }: { onAdmin: (user: StaffUser) => void }) {
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  async function submit(event: FormEvent) {
    event.preventDefault();
    setLoading(true);
    setError("");
    try {
      const user = await login({ email: email.trim(), password });
      if (user.role === "ADMIN") {
        onAdmin(user);
        return;
      }
      await logout().catch(() => undefined);
      setError("This isn't an admin account. Lecturers sign in at /login.");
    } catch (failure) {
      setError(authErrorMessage(failure));
    } finally {
      setLoading(false);
    }
  }

  return (
    <section className="admin-signin" aria-labelledby="admin-signin-title">
      <span className="admin-signin__kicker">ClassQuiz admin portal</span>
      <h1 id="admin-signin-title">Admin sign in</h1>
      <p>
        For ClassQuiz admins only. Lecturers sign in at <a href="/login">the lecturer sign-in</a>.
      </p>
      {error && (
        <p className="venue-alert" role="alert">
          <Icon name="warning" size={20} /> {error}
        </p>
      )}
      <form onSubmit={(event) => void submit(event)}>
        <TextInput
          label="Admin email"
          type="email"
          autoComplete="username"
          required
          value={email}
          onInput={(event) => setEmail(event.currentTarget.value)}
        />
        <TextInput
          label="Password"
          type="password"
          autoComplete="current-password"
          required
          value={password}
          onInput={(event) => setPassword(event.currentTarget.value)}
        />
        <Button type="submit" loading={loading} disabled={loading}>
          Sign in
        </Button>
      </form>
    </section>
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
