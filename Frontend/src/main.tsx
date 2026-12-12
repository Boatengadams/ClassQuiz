import React, { lazy, Suspense } from "react";
import "./install/prompt";
import { createRoot } from "react-dom/client";
import CelebrationLayer from "./components/CelebrationLayer";
import { ToastHost } from "./components/Toast";
import UpdateBar, { startUpdateChecks } from "./components/UpdateBar";
import { initSentry } from "./observability/sentry";
import "./index.css";

initSentry();
startUpdateChecks();

const prototypeBuild = import.meta.env.VITE_PROTOTYPE === "true";
const DesignSystem = prototypeBuild ? lazy(() => import("./App")) : null;
const StudentEntryFlow = lazy(() => import("./StudentEntryFlow"));
const LecturerApp = lazy(() => import("./LecturerApp"));
const SignUpScreen = lazy(() => import("./SignUpScreen"));
const StudentSignIn = lazy(() => import("./student/SignIn"));
const AdminApp = lazy(() => import("./admin/AdminApp"));

const pathname = window.location.pathname;
const Root =
  prototypeBuild && pathname === "/design-system" && DesignSystem
    ? DesignSystem
    : pathname === "/signup"
      ? SignUpScreen
      : pathname === "/login" || pathname.startsWith("/lecturer")
        ? LecturerApp
        : pathname === "/student" || pathname.startsWith("/student/")
          ? StudentSignIn
          : pathname === "/admin" || pathname.startsWith("/admin/")
            ? AdminApp
            : StudentEntryFlow;

createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <Suspense fallback={null}>
      <Root />
    </Suspense>
    <CelebrationLayer />
    <ToastHost />
    <UpdateBar />
  </React.StrictMode>,
);
