import { readdirSync, readFileSync } from "node:fs";
import { join, relative, resolve } from "node:path";
import { defineConfig, loadEnv, type Plugin } from "vite";
import preact from "@preact/preset-vite";
import tailwindcss from "@tailwindcss/vite";
import { VitePWA } from "vite-plugin-pwa";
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

/**
 * Fails `vite build` if an output file is a Git LFS pointer instead of the real file. Railway builds from Git without
 * fetching LFS files, so LFS images shipped as text and the favicon and logo broke (F15). Checks everything written
 * to the output folder, including the copied public/ files.
 */
function checkNoLfsPointers(): Plugin {
  const pointer = Buffer.from("version https://git-lfs.github.com/spec/v1");
  let outDir = "dist";
  const files = (dir: string): string[] =>
    readdirSync(dir, { withFileTypes: true }).flatMap((entry) =>
      entry.isDirectory() ? files(join(dir, entry.name)) : [join(dir, entry.name)],
    );
  return {
    name: "classquiz:check-no-lfs-pointers",
    apply: "build",
    configResolved(config) {
      outDir = resolve(config.root, config.build.outDir);
    },
    writeBundle() {
      const pointers = files(outDir).filter((file) =>
        readFileSync(file).subarray(0, pointer.length).equals(pointer),
      );
      if (pointers.length > 0) {
        this.error(
          `Git LFS pointers instead of real files: ${pointers.map((file) => relative(outDir, file)).join(", ")}. ` +
            `Keep web assets out of LFS (see .gitattributes) or run "git lfs pull".`,
        );
      }
    },
  };
}

export default defineConfig({
  plugins: [
    preact(),
    tailwindcss(),
    // F50: a service worker caches the app shell, so a dropped signal never blanks the screen. Nothing under /api/
    // is cached. "prompt" (not "autoUpdate", which forces skipWaiting + clientsClaim) makes a new version wait
    // until every ClassQuiz tab is closed, so it never swaps in the middle of a quiz.
    VitePWA({
      registerType: "prompt",
      // F69: the app registers the worker itself (components/UpdateBar.tsx) to show "A new version is ready".
      injectRegister: false,
      manifest: {
        id: "/",
        start_url: "/",
        scope: "/",
        name: "ClassQuiz",
        short_name: "ClassQuiz",
        display: "standalone",
        theme_color: "#11162a",
        background_color: "#11162a",
        icons: [
          { src: "/icons/icon-192.png", sizes: "192x192", type: "image/png", purpose: "any" },
          { src: "/icons/icon-512.png", sizes: "512x512", type: "image/png", purpose: "any" },
          {
            src: "/icons/maskable-512.png",
            sizes: "512x512",
            type: "image/png",
            purpose: "maskable",
          },
        ],
      },
      workbox: {
        importScripts: ["/push-sw.js"],
        navigateFallback: "/index.html",
        navigateFallbackDenylist: [/^\/api\//],
        globPatterns: ["**/*.{js,css,html,svg,png,woff2}"],
        // F83: a student's first visit precaches only what students use. The lecturer, admin and sign-up areas are
        // cached the first time they are opened (runtimeCaching below). A new chunk not listed here is precached,
        // so leaving one off this list costs bytes, never a broken student screen.
        globIgnores: [
          "**/node_modules/**",
          "**/assets/{AdminApp,AdminAssistants,AdminCourses,AdminInvites,AdminLecturers,AdminLectures}-*",
          "**/assets/{AdminStudents,AdminVenues,admin,adminRoutes,assistants,ClassesArea,classes}-*",
          "**/assets/{CourseOnline,CourseScreen,courses,lecture,LecturerApp,lecturer,LectureRoomCard}-*",
          "**/assets/{RegisterImportDialog,SignUpScreen,StudentDetail,SystemHealth,venueApi,VenueMap}-*",
        ],
        runtimeCaching: [
          {
            // hashed build files never change, so the first copy is good until the next release
            urlPattern: ({ url, sameOrigin }) => sameOrigin && url.pathname.startsWith("/assets/"),
            handler: "CacheFirst",
            options: {
              cacheName: "classquiz-staff-assets",
              expiration: { maxEntries: 80, purgeOnQuotaError: true },
            },
          },
        ],
        skipWaiting: false,
        clientsClaim: false,
      },
    }),
    checkApiUrls(),
    checkNoLfsPointers(),
  ],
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
