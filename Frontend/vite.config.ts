import { defineConfig, loadEnv, type Plugin } from "vite";
import preact from "@preact/preset-vite";
import tailwindcss from "@tailwindcss/vite";
import { resolveApiBase } from "./src/api/base";

/**
 * Fails `vite build` if API or OAuth URLs would miss the /api prefix (the Railway bug: refresh went to Caddy's file
 * server and Google sign-in looped). Two checks:
 * - the prefix the app will use, worked out with the app's own resolveApiBase and this build's env, isn't empty;
 * - no built JS or HTML fetches "/auth/…" or links to "/oauth2/…" directly, without going through apiBase().
 */
function checkApiUrls(): Plugin {
  const unprefixed = [
    /\b(?:fetch|EventSource)\(\s*["'`]\/(?:auth|oauth2)\//,
    /\b(?:href|src|action)\s*[=:]\s*["'`]?\/(?:auth|oauth2)\//,
    /\.(?:assign|replace|open)\(\s*["'`]\/(?:auth|oauth2)\//,
  ];
  let mode = "production";
  return {
    name: "classquiz:check-api-urls",
    apply: "build",
    configResolved(config) {
      mode = config.mode;
    },
    buildStart() {
      const raw = loadEnv(mode, process.cwd(), "VITE_").VITE_API_BASE_URL;
      if (!resolveApiBase(raw)) {
        this.error(
          `VITE_API_BASE_URL=${JSON.stringify(raw)} leaves API URLs without a prefix (refresh would go to /auth/refresh). ` +
            `Leave it unset for /api, or set the full prefix.`,
        );
      }
    },
    generateBundle(_, bundle) {
      for (const file of Object.values(bundle)) {
        const text =
          file.type === "chunk" ? file.code : typeof file.source === "string" ? file.source : "";
        if (!/\.(?:js|mjs|html)$/.test(file.fileName)) continue;
        for (const pattern of unprefixed) {
          const match = pattern.exec(text);
          if (match) {
            this.error(
              `${file.fileName} uses an API/OAuth URL without the /api prefix: ${match[0]}. Build it with apiBase().`,
            );
          }
        }
      }
    },
  };
}

export default defineConfig({
  plugins: [preact(), tailwindcss(), checkApiUrls()],
  server: {
    host: "0.0.0.0",
    port: Number(process.env.PORT ?? 5173),
    strictPort: true,
    proxy: {
      "/api": "http://localhost:8080",
    },
  },
  preview: {
    host: "0.0.0.0",
    port: Number(process.env.PORT ?? 4173),
    strictPort: true,
  },
});
