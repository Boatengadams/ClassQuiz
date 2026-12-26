/** Paths of the admin portal. Everything lives under /admin; anything unknown opens Venues. */
export type AdminRoute =
  | { page: "venues" }
  | { page: "invites" }
  | { page: "courses" }
  | { page: "course"; id: string }
  | { page: "students" }
  | { page: "student"; id: string }
  | { page: "lectures" }
  | { page: "lecturers" }
  | { page: "assistants" }
  | { page: "classes" }
  | { page: "class"; id: string }
  | { page: "health" }
  | { page: "activity" }
  | { page: "live" }
  | { page: "settings" };

export type AdminSection = "venues" | "lecturers" | "courses" | "classes" | "students" | "health";

/** The sub-tabs of Lecturers: the staff list, teaching assistants (F66), invites and the lectures held. */
export const LECTURER_TABS = [
  { page: "lecturers", label: "Lecturers" },
  { page: "assistants", label: "Assistants" },
  { page: "invites", label: "Invites" },
  { page: "lectures", label: "Lecture history" },
] as const satisfies readonly { page: AdminRoute["page"]; label: string }[];

/** F90: the sub-tabs of System health: usage, the activity log, what's running now and the settings. */
export const HEALTH_TABS = [
  { page: "health", label: "Usage" },
  { page: "activity", label: "Activity log" },
  { page: "live", label: "Live now" },
  { page: "settings", label: "Settings" },
] as const satisfies readonly { page: AdminRoute["page"]; label: string }[];

export function parseAdminRoute(pathname: string): AdminRoute {
  const path = pathname.replace(/\/+$/, "");
  if (path === "/admin/invites") return { page: "invites" };
  if (path === "/admin/students") return { page: "students" };
  if (path === "/admin/courses") return { page: "courses" };
  if (path === "/admin/lectures") return { page: "lectures" };
  if (path === "/admin/lecturers") return { page: "lecturers" };
  if (path === "/admin/assistants") return { page: "assistants" };
  if (path === "/admin/classes") return { page: "classes" };
  if (path === "/admin/health") return { page: "health" };
  if (path === "/admin/activity") return { page: "activity" };
  if (path === "/admin/live") return { page: "live" };
  if (path === "/admin/settings") return { page: "settings" };
  const schoolClass = path.match(/^\/admin\/classes\/([^/]+)$/);
  if (schoolClass) return { page: "class", id: decodeURIComponent(schoolClass[1]) };
  const student = path.match(/^\/admin\/students\/([^/]+)$/);
  if (student) return { page: "student", id: decodeURIComponent(student[1]) };
  const course = path.match(/^\/admin\/courses\/([^/]+)$/);
  if (course) return { page: "course", id: decodeURIComponent(course[1]) };
  return { page: "venues" };
}

export function adminPath(route: AdminRoute): string {
  if (route.page === "course") return `/admin/courses/${encodeURIComponent(route.id)}`;
  if (route.page === "student") return `/admin/students/${encodeURIComponent(route.id)}`;
  if (route.page === "class") return `/admin/classes/${encodeURIComponent(route.id)}`;
  return `/admin/${route.page}`;
}

/**
 * The menu entry a route belongs to (a course belongs to Courses, a student to Students; invites, assistants and
 * lectures to Lecturers).
 */
export function sectionOf(route: AdminRoute): AdminSection {
  switch (route.page) {
    case "course":
      return "courses";
    case "class":
      return "classes";
    case "student":
      return "students";
    case "invites":
    case "assistants":
    case "lectures":
      return "lecturers";
    case "activity":
    case "live":
    case "settings":
      return "health";
    default:
      return route.page;
  }
}
