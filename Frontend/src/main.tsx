import React, { lazy, Suspense } from "react";
import { createRoot } from "react-dom/client";
import CelebrationLayer from "./components/CelebrationLayer";
import "./index.css";

const prototypeBuild = import.meta.env.VITE_PROTOTYPE === "true";
const DesignSystem = prototypeBuild ? lazy(() => import("./App")) : null;
const StudentEntryFlow = lazy(() => import("./StudentEntryFlow"));
const LecturerApp = lazy(() => import("./LecturerApp"));
const SignUpScreen = lazy(() => import("./SignUpScreen"));
const StudentSignIn = lazy(() => import("./student/SignIn"));
const AdminVenues = lazy(() => import("./admin/AdminVenues"));

const pathname = window.location.pathname;
const Root = prototypeBuild && pathname === "/design-system" && DesignSystem
  ? DesignSystem
  : pathname === "/signup"
    ? SignUpScreen
    : pathname === "/login" || pathname.startsWith("/lecturer")
      ? LecturerApp
      : pathname === "/student" || pathname.startsWith("/student/")
        ? StudentSignIn
        : pathname === "/admin" || pathname.startsWith("/admin/")
          ? AdminVenues
          : StudentEntryFlow;

createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <Suspense fallback={null}>
      <Root />
    </Suspense>
    <CelebrationLayer />
  </React.StrictMode>,
);
