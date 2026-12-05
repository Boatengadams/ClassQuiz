import { defineConfig } from "@playwright/test";

/**
 * End-to-end tests (F11): a whole lecture in real browsers against the real backend.
 * Start the backend first with the dev profile on :8080 (`./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`
 * in backend_DB); `pnpm e2e` starts Vite on :5173 if it isn't running. See e2e/README.md.
 */
export default defineConfig({
  testDir: "e2e",
  testMatch: "**/*.e2e.ts",
  timeout: 180_000,
  expect: { timeout: 15_000 },
  fullyParallel: false,
  workers: 1,
  retries: 0,
  reporter: [["list"]],
  use: {
    baseURL: process.env.E2E_BASE_URL ?? "http://localhost:5173",
    channel: process.env.E2E_CHANNEL ?? "chrome",
    headless: true,
    trace: "retain-on-failure",
  },
  outputDir: "e2e/.results",
  webServer: {
    command: "pnpm dev --port 5173 --strictPort",
    url: "http://localhost:5173",
    reuseExistingServer: true,
    timeout: 60_000,
  },
});
