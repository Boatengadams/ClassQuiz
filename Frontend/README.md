# ClassQuiz frontend

ClassQuiz is a Preact single-page application built with Vite, TypeScript, and Tailwind CSS 4. It calls a Java Spring Boot API configured with `VITE_API_BASE_URL`.

## Requirements

- Node.js 22.12 or newer
- pnpm 10 or newer

The project toolchain is also recorded in `.mise.toml`.

## Run locally

```sh
pnpm install
cp .env.example .env.local
pnpm dev
```

Open [http://localhost:5173](http://localhost:5173). Vite reloads the page as you edit. Stop the server with `Ctrl+C`.
`.env.local` uses the Vite `/api` proxy to `http://localhost:8080`; keep the Spring Boot API on port 8080. No API secrets belong in this frontend environment file. `.env.local` is ignored by Git.

## Build and preview

```sh
pnpm build
pnpm preview
```

Vite writes the production bundle to `dist/`. The preview server is available at [http://localhost:4173](http://localhost:4173).

The Design System route is included only in prototype builds. Build that version with:

```sh
VITE_PROTOTYPE=true pnpm build
```

Or use `pnpm build:prototype`.

## Deploy to Vercel

Import the GitHub repository into Vercel. Vercel can detect the Vite app automatically; use `pnpm build` as the build command and `dist` as the output directory if prompted. The app is configured for the site root. Set frontend environment variables in Vercel when the Spring Boot API is connected; do not commit secrets to this repository.
