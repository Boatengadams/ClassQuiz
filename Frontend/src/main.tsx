import React, { lazy, Suspense } from "react";
import "./install/prompt";
import { createRoot } from "react-dom/client";
import CelebrationLayer from "./components/CelebrationLayer";
import { SkeletonList } from "./components/Skeleton";
import { ToastHost } from "./components/Toast";
import UpdateBar, { startUpdateChecks } from "./components/UpdateBar";
import { refreshSession } from "./api/client";
import { checksStart, resolveStart, runningInstalled } from "./startRoute";
import "./index.css";

startSentryLater();
startUpdateChecks();

/**
 * F83: error reporting is a separate download that starts after the first screen, so it never delays a student on 3G.
 * Errors before then are kept (at most 20) and sent once Sentry is up.
 */
function startSentryLater() {
  const dsn: string | undefined = import.meta.env.VITE_SENTRY_DSN;
  if (!dsn) return;
  const early: unknown[] = [];
  const keep = (error: unknown) => {
    if (early.length < 20) early.push(error);
  };
  const onError = (event: ErrorEvent) => keep(event.error ?? event.message);
  const onRejection = (event: PromiseRejectionEvent) => keep(event.reason);
  window.addEventListener("error", onError);
  window.addEventListener("unhandledrejection", onRejection);
  const load = () => {
    void import("./observability/sentry").then(({ initSentry, captureEarly }) => {
      window.removeEventListener("error", onError);
      window.removeEventListener("unhandledrejection", onRejection);
      if (initSentry(dsn)) captureEarly(early);
    });
  };
  const later = () => {
    if (typeof window.requestIdleCallback === "function")
      window.requestIdleCallback(load, { timeout: 4000 });
    else setTimeout(load, 1500);
  };
  if (document.readyState === "complete") later();
  else window.addEventListener("load", later, { once: true });
}

const prototypeBuild = import.meta.env.VITE_PROTOTYPE === "true";
const DesignSystem = prototypeBuild ? lazy(() => import("./App")) : null;
const StudentEntryFlow = lazy(() => import("./StudentEntryFlow"));
const LecturerApp = lazy(() => import("./LecturerApp"));
const SignUpScreen = lazy(() => import("./SignUpScreen"));
const StudentSignIn = lazy(() => import("./student/SignIn"));
const AdminApp = lazy(() => import("./admin/AdminApp"));

function rootFor(pathname: string) {
  if (prototypeBuild && pathname === "/design-system" && DesignSystem) return DesignSystem;
  if (pathname === "/signup") return SignUpScreen;
  if (pathname === "/login" || pathname.startsWith("/lecturer")) return LecturerApp;
  if (pathname === "/student" || pathname.startsWith("/student/")) return StudentSignIn;
  if (pathname === "/admin" || pathname.startsWith("/admin/")) return AdminApp;
  return StudentEntryFlow;
}

const root = createRoot(document.getElementById("root")!);

function render(content: React.ReactNode) {
  root.render(
    <React.StrictMode>
      {content}
      <CelebrationLayer />
      <ToastHost />
      <UpdateBar />
    </React.StrictMode>,
  );
}

/**
 * F68: the installed app opens at "/". A signed-in lecturer or admin goes to their own area (replaceState, so Back
 * doesn't loop). The check finishes before any area loads, so the area's own session restore runs after it with
 * the rotated refresh cookie: two refreshes in a row, never at the same time.
 */
async function start() {
  if (checksStart(window.location, runningInstalled())) {
    render(<SkeletonList rows={3} label="Opening ClassQuiz" />);
    const target = await resolveStart(refreshSession);
    if (target) window.history.replaceState(null, "", target);
  }
  const Root = rootFor(window.location.pathname);
  render(
    <Suspense fallback={null}>
      <Root />
    </Suspense>,
  );
}

void start();
