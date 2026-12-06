/**
 * The prefix every API and OAuth URL starts with. VITE_API_BASE_URL overrides it (for example a full
 * `https://…/api`); unset or empty means "/api", the path the dev proxy, Compose and Railway all serve the API on.
 * Kept free of other imports so vite.config.ts can use it to check the build.
 */
export const DEFAULT_API_BASE = "/api";

export function resolveApiBase(fromEnv: string | undefined): string {
  const base = fromEnv?.trim() || DEFAULT_API_BASE;
  return base.replace(/\/+$/, "");
}
