/**
 * F68: the installed app always opens at "/" (the manifest's start_url), which is the student entry. When a
 * lecturer or admin opens it, send them to their own area instead.
 */

type Session = { user?: { role?: string } } | null;

/** Only a bare "/" in the installed app is checked: links with a path, query or #fragment open as they are. */
export function checksStart(
  location: { pathname: string; search: string; hash: string },
  installed: boolean,
): boolean {
  return installed && location.pathname === "/" && location.search === "" && location.hash === "";
}

/** Where a signed-in role starts, or null to stay on the student entry. */
export function startPathFor(role: string | undefined): string | null {
  if (role === "ADMIN") return "/admin";
  if (role === "LECTURER" || role === "TA") return "/lecturer";
  return null;
}

/**
 * Restores the session once and returns the staff area to open, or null. Any failure (offline, no session, a
 * student) keeps the student entry, which then restores its own session after this has finished.
 */
export async function resolveStart(restore: () => Promise<Session>): Promise<string | null> {
  try {
    const session = await restore();
    return startPathFor(session?.user?.role);
  } catch {
    return null;
  }
}

/** True when running as the installed app (Android/desktop display mode, or iOS home-screen). */
export function runningInstalled(): boolean {
  const iosStandalone = (navigator as Navigator & { standalone?: boolean }).standalone === true;
  return iosStandalone || window.matchMedia("(display-mode: standalone)").matches;
}
