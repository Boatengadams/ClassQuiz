/** Paths of the admin portal. Everything lives under /admin; anything unknown opens Venues. */
export type AdminRoute =
  | { page: "venues" }
  | { page: "invites" }
  | { page: "courses" }
  | { page: "course"; id: string }
  | { page: "students" }
  | { page: "lectures" }
  | { page: "lecturers" };

export type AdminSection = "venues" | "lecturers" | "courses" | "students";

/** The sub-tabs of Lecturers: the staff list, invites and the lectures held. */
export const LECTURER_TABS = [
  { page: "lecturers", label: "Lecturers" },
  { page: "invites", label: "Invites" },
  { page: "lectures", label: "Lecture history" },
] as const satisfies readonly { page: AdminRoute["page"]; label: string }[];

export function parseAdminRoute(pathname: string): AdminRoute {
  const path = pathname.replace(/\/+$/, "");
  if (path === "/admin/invites") return { page: "invites" };
  if (path === "/admin/students") return { page: "students" };
  if (path === "/admin/courses") return { page: "courses" };
  if (path === "/admin/lectures") return { page: "lectures" };
  if (path === "/admin/lecturers") return { page: "lecturers" };
  const course = path.match(/^\/admin\/courses\/([^/]+)$/);
  if (course) return { page: "course", id: decodeURIComponent(course[1]) };
  return { page: "venues" };
}

export function adminPath(route: AdminRoute): string {
  return route.page === "course"
    ? `/admin/courses/${encodeURIComponent(route.id)}`
    : `/admin/${route.page}`;
}

/** The menu entry a route belongs to (a course belongs to Courses; invites and lectures to Lecturers). */
export function sectionOf(route: AdminRoute): AdminSection {
  switch (route.page) {
    case "course":
      return "courses";
    case "invites":
    case "lectures":
      return "lecturers";
    default:
      return route.page;
  }
}
