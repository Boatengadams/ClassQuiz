/** Paths of the admin portal. Everything lives under /admin; anything unknown opens Venues. */
export type AdminRoute =
  | { page: "venues" }
  | { page: "invites" }
  | { page: "courses" }
  | { page: "course"; id: string }
  | { page: "students" }
  | { page: "lectures" }
  | { page: "lecturers" };

export type AdminSection = "venues" | "invites" | "lecturers" | "courses" | "students" | "lectures";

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

/** The menu entry a route belongs to (a course belongs to Courses). */
export function sectionOf(route: AdminRoute): AdminSection {
  return route.page === "course" ? "courses" : route.page;
}
